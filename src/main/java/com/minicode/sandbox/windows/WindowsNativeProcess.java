package com.mewcode.sandbox.windows;

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.ptr.IntByReference;
import com.mewcode.sandbox.SandboxException;
import com.mewcode.sandbox.SandboxFailureStage;
import com.mewcode.sandbox.SandboxProcess;

import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Job-backed AppContainer process with a native combined-output pipe. */
public final class WindowsNativeProcess implements SandboxProcess {
    private final WindowsNativeApi.NativeHandle process;
    private final WindowsNativeApi.NativeHandle job;
    private final WindowsNativeApi.NativeHandle outputRead;
    private final WindowsAclManager.AclLease aclLease;
    private final WindowsAppContainerManager.AppContainerLease appContainer;
    private final WindowsSandboxJournalStore journalStore;
    private final String invocationId;
    private final boolean ownsSandboxResources;
    private final WindowsAppContainerManager.ObjectDirectoryLease objectDirectory;
    private final AtomicBoolean closed = new AtomicBoolean();
    private final AtomicBoolean terminated = new AtomicBoolean();
    private final InputStream output;

    WindowsNativeProcess(WindowsNativeApi.NativeHandle process, WindowsNativeApi.NativeHandle job,
                         WindowsNativeApi.NativeHandle outputRead, WindowsAclManager.AclLease aclLease,
                         WindowsAppContainerManager.AppContainerLease appContainer,
                         WindowsSandboxJournalStore journalStore, String invocationId,
                         boolean ownsSandboxResources,
                         WindowsAppContainerManager.ObjectDirectoryLease objectDirectory) {
        this.process = process;
        this.job = job;
        this.outputRead = outputRead;
        this.aclLease = aclLease;
        this.appContainer = appContainer;
        this.journalStore = journalStore;
        this.invocationId = invocationId;
        this.ownsSandboxResources = ownsSandboxResources;
        this.objectDirectory = objectDirectory;
        this.output = new NativePipeInputStream(outputRead);
    }

    @Override public InputStream combinedOutput() { return output; }

    @Override
    public boolean waitFor(long timeout, TimeUnit unit) throws SandboxException {
        long millis = Math.min(Integer.MAX_VALUE, Math.max(0, unit.toMillis(timeout)));
        int result = WindowsNativeApi.kernel32().WaitForSingleObject(process.get(), (int) millis);
        if (result == WindowsNativeApi.WAIT_TIMEOUT) return false;
        if (result != WindowsNativeApi.WAIT_OBJECT_0) {
            throw WindowsAppContainerManager.lastError(SandboxFailureStage.PROCESS_CREATE_FAILED,
                    "WaitForSingleObject failed");
        }
        // Bash may leave background children holding the pipe. End the remaining Job members now.
        terminateTree();
        return true;
    }

    @Override
    public int exitValue() throws SandboxException {
        IntByReference code = new IntByReference();
        if (!WindowsNativeApi.kernel32().GetExitCodeProcess(process.get(), code)) {
            throw WindowsAppContainerManager.lastError(SandboxFailureStage.PROCESS_CREATE_FAILED,
                    "GetExitCodeProcess failed");
        }
        if (code.getValue() == WindowsNativeApi.STILL_ACTIVE) throw new IllegalThreadStateException("process is still running");
        return code.getValue();
    }

    @Override public void terminateTree() {
        if (terminated.compareAndSet(false, true)) WindowsNativeApi.kernel32().TerminateJobObject(job.get(), 1);
    }

    @Override public boolean isAlive() {
        IntByReference code = new IntByReference();
        return WindowsNativeApi.kernel32().GetExitCodeProcess(process.get(), code)
                && code.getValue() == WindowsNativeApi.STILL_ACTIVE;
    }

    @Override public void close() {
        if (!closed.compareAndSet(false, true)) return;
        if (isAlive()) terminateTree();
        job.close();
        process.close();
        outputRead.close();
        if (objectDirectory != null) objectDirectory.close();
        if (!ownsSandboxResources) return;
        aclLease.close();
        appContainer.close();
        if (aclLease.cleanupFailure() == null && appContainer.cleanupFailure() == null) {
            try { journalStore.delete(invocationId); } catch (SandboxException ignored) {}
        }
    }

    private static final class NativePipeInputStream extends InputStream {
        private final WindowsNativeApi.NativeHandle handle;
        private final byte[] one = new byte[1];
        NativePipeInputStream(WindowsNativeApi.NativeHandle handle) { this.handle = handle; }

        @Override public int read() throws IOException {
            int count = read(one, 0, 1);
            return count < 0 ? -1 : Byte.toUnsignedInt(one[0]);
        }

        @Override public int read(byte[] bytes, int offset, int length) throws IOException {
            if (length == 0) return 0;
            byte[] buffer = offset == 0 && length == bytes.length ? bytes : new byte[length];
            IntByReference read = new IntByReference();
            boolean ok = WindowsNativeApi.kernel32().ReadFile(handle.get(), buffer, length, read, Pointer.NULL);
            if (!ok) {
                int error = Native.getLastError();
                if (error == WindowsNativeApi.ERROR_BROKEN_PIPE) return -1;
                throw new IOException("ReadFile failed (Windows error " + error + ")");
            }
            int count = read.getValue();
            if (count == 0) return -1;
            if (buffer != bytes) System.arraycopy(buffer, 0, bytes, offset, count);
            return count;
        }

        @Override public void close() { handle.close(); }
    }
}
