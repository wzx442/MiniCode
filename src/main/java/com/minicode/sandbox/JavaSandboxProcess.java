package com.mewcode.sandbox;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** SandboxProcess adapter used by the POSIX wrappers and unsandboxed BashTool path. */
public final class JavaSandboxProcess implements SandboxProcess {
    private final Process process;
    private final AtomicBoolean closed = new AtomicBoolean();

    public JavaSandboxProcess(Process process) {
        this.process = java.util.Objects.requireNonNull(process);
    }

    @Override public InputStream combinedOutput() { return process.getInputStream(); }

    @Override
    public boolean waitFor(long timeout, TimeUnit unit) throws InterruptedException {
        return process.waitFor(timeout, unit);
    }

    @Override
    public int exitValue() {
        return process.exitValue();
    }

    @Override
    public void terminateTree() {
        var descendants = new ArrayList<>(process.descendants().toList());
        for (int i = descendants.size() - 1; i >= 0; i--) descendants.get(i).destroyForcibly();
        process.destroyForcibly();
    }

    @Override public boolean isAlive() { return process.isAlive(); }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) return;
        try { process.getInputStream().close(); } catch (Exception ignored) {}
        try { process.getOutputStream().close(); } catch (Exception ignored) {}
        try { process.getErrorStream().close(); } catch (Exception ignored) {}
    }
}
