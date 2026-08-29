package com.mewcode.sandbox.windows;

import com.sun.jna.Memory;
import com.sun.jna.Pointer;
import com.sun.jna.WString;
import com.sun.jna.platform.win32.BaseTSD;
import com.sun.jna.platform.win32.WinBase;
import com.sun.jna.platform.win32.WinDef;
import com.sun.jna.platform.win32.WinNT.HANDLE;
import com.sun.jna.platform.win32.WinNT.HANDLEByReference;
import com.mewcode.sandbox.SandboxException;
import com.mewcode.sandbox.SandboxFailureStage;

import java.nio.file.Path;
import java.util.List;

/** Creates a suspended AppContainer process, assigns it to a kill-on-close Job, then resumes it. */
public final class WindowsProcessLauncher {
    public WindowsNativeProcess launch(Path bash, String command, Path workDir,
                                       WindowsAppContainerManager.AppContainerLease appContainer,
                                       WindowsAclManager.AclLease aclLease,
                                       WindowsSandboxJournalStore journalStore,
                                       String invocationId) throws SandboxException {
        return launch(bash, command, workDir, appContainer, aclLease, journalStore,
                invocationId, true, null);
    }

    public WindowsNativeProcess launch(Path bash, String command, Path workDir,
                                       WindowsAppContainerManager.AppContainerLease appContainer,
                                       WindowsAclManager.AclLease aclLease,
                                       WindowsSandboxJournalStore journalStore,
                                       String invocationId, boolean ownsSandboxResources,
                                       String msysObjectName)
            throws SandboxException {
        var api = WindowsNativeApi.kernel32();
        HANDLEByReference readRef = new HANDLEByReference();
        HANDLEByReference writeRef = new HANDLEByReference();
        WinBase.SECURITY_ATTRIBUTES attributes = new WinBase.SECURITY_ATTRIBUTES();
        attributes.dwLength = new WinDef.DWORD(attributes.size());
        attributes.bInheritHandle = true;
        attributes.write();
        if (!api.CreatePipe(readRef, writeRef, attributes, 0)) {
            throw WindowsAppContainerManager.lastError(SandboxFailureStage.OUTPUT_PIPE_FAILED,
                    "CreatePipe failed");
        }
        WindowsNativeApi.NativeHandle read = new WindowsNativeApi.NativeHandle(readRef.getValue());
        WindowsNativeApi.NativeHandle write = new WindowsNativeApi.NativeHandle(writeRef.getValue());
        WindowsNativeApi.NativeHandle stdin = new WindowsNativeApi.NativeHandle(api.CreateFileW(
                new WString("NUL"), WindowsNativeApi.GENERIC_READ,
                WindowsNativeApi.FILE_SHARE_READ_WRITE, attributes,
                WindowsNativeApi.OPEN_EXISTING, WindowsNativeApi.FILE_ATTRIBUTE_NORMAL, null));
        WindowsNativeApi.NativeHandle process = null;
        WindowsNativeApi.NativeHandle thread = null;
        WindowsNativeApi.NativeHandle job = null;
        WindowsAppContainerManager.ObjectDirectoryLease objectDirectory = null;
        Pointer attributeList = null;
        boolean launched = false;
        try {
            if (!stdin.valid()) throw WindowsAppContainerManager.lastError(
                    SandboxFailureStage.OUTPUT_PIPE_FAILED, "Unable to open an isolated stdin handle");
            if (!api.SetHandleInformation(read.get(), WindowsNativeApi.HANDLE_FLAG_INHERIT, 0)) {
                throw WindowsAppContainerManager.lastError(SandboxFailureStage.OUTPUT_PIPE_FAILED,
                        "SetHandleInformation failed");
            }

            job = createJob();
            WindowsNativeApi.SizeTByReference attributeSize = new WindowsNativeApi.SizeTByReference();
            api.InitializeProcThreadAttributeList(Pointer.NULL, 2, 0, attributeSize);
            attributeList = new Memory(attributeSize.getValue().longValue());
            if (!api.InitializeProcThreadAttributeList(attributeList, 2, 0, attributeSize)) {
                throw WindowsAppContainerManager.lastError(SandboxFailureStage.PROCESS_CREATE_FAILED,
                        "InitializeProcThreadAttributeList failed");
            }
            var capabilities = appContainer.securityCapabilities();
            capabilities.write();
            if (!api.UpdateProcThreadAttribute(attributeList, 0,
                    Pointer.createConstant(WindowsNativeApi.PROC_THREAD_ATTRIBUTE_SECURITY_CAPABILITIES),
                    capabilities.getPointer(), new BaseTSD.SIZE_T(capabilities.size()), Pointer.NULL, Pointer.NULL)) {
                throw WindowsAppContainerManager.lastError(SandboxFailureStage.PROCESS_CREATE_FAILED,
                        "Unable to attach AppContainer security capabilities");
            }
            Memory handleList = WindowsNativeApi.pointerArray(write.get(), stdin.get());
            if (!api.UpdateProcThreadAttribute(attributeList, 0,
                    Pointer.createConstant(WindowsNativeApi.PROC_THREAD_ATTRIBUTE_HANDLE_LIST),
                    handleList, new BaseTSD.SIZE_T((long) com.sun.jna.Native.POINTER_SIZE * 2), Pointer.NULL, Pointer.NULL)) {
                throw WindowsAppContainerManager.lastError(SandboxFailureStage.OUTPUT_PIPE_FAILED,
                        "Unable to restrict inherited handles");
            }

            WindowsNativeApi.STARTUPINFOEX startup = new WindowsNativeApi.STARTUPINFOEX();
            startup.lpAttributeList = attributeList;
            startup.cb = new WinDef.DWORD(startup.size());
            startup.dwFlags = WindowsNativeApi.STARTF_USESTDHANDLES;
            startup.hStdInput = stdin.get();
            startup.hStdOutput = write.get();
            startup.hStdError = write.get();
            startup.write();

            WinBase.PROCESS_INFORMATION information = new WinBase.PROCESS_INFORMATION();
            String commandLine = WindowsCommandLine.build(List.of(bash.toString(), "--noprofile", "--norc", "-c", command));
            Memory environment = environmentBlock(appContainer.tempDirectory());
            int flags = WindowsNativeApi.EXTENDED_STARTUPINFO_PRESENT
                    | WindowsNativeApi.CREATE_SUSPENDED | WindowsNativeApi.CREATE_UNICODE_ENVIRONMENT;
            if (!api.CreateProcessW(bash.toString(), WindowsCommandLine.mutableBuffer(commandLine),
                    null, null, true, new WinDef.DWORD(flags), environment,
                    workDir.toString(), startup, information)) {
                throw WindowsAppContainerManager.lastError(SandboxFailureStage.PROCESS_CREATE_FAILED,
                        "CreateProcessW failed");
            }
            process = new WindowsNativeApi.NativeHandle(information.hProcess);
            thread = new WindowsNativeApi.NativeHandle(information.hThread);
            write.close();
            stdin.close();

            if (msysObjectName != null) {
                objectDirectory = WindowsAppContainerManager.createMsysObjectDirectory(
                        appContainer.sidString(), msysObjectName);
            }

            if (!api.AssignProcessToJobObject(job.get(), process.get())) {
                api.TerminateProcess(process.get(), 1);
                throw WindowsAppContainerManager.lastError(SandboxFailureStage.JOB_ASSIGN_FAILED,
                        "AssignProcessToJobObject failed");
            }
            if (api.ResumeThread(thread.get()) == -1) {
                api.TerminateProcess(process.get(), 1);
                throw WindowsAppContainerManager.lastError(SandboxFailureStage.PROCESS_CREATE_FAILED,
                        "ResumeThread failed");
            }
            thread.close();
            thread = null;
            WindowsNativeProcess result = new WindowsNativeProcess(process, job, read,
                    aclLease, appContainer, journalStore, invocationId,
                    ownsSandboxResources, objectDirectory);
            launched = true;
            objectDirectory = null; // ownership transferred to WindowsNativeProcess
            return result;
        } finally {
            if (attributeList != null) api.DeleteProcThreadAttributeList(attributeList);
            if (!launched) {
                if (thread != null) thread.close();
                if (process != null) process.close();
                if (job != null) job.close();
                read.close();
                write.close();
                stdin.close();
                if (objectDirectory != null) objectDirectory.close();
            }
        }
    }

    private static WindowsNativeApi.NativeHandle createJob() throws SandboxException {
        var api = WindowsNativeApi.kernel32();
        WindowsNativeApi.NativeHandle job = new WindowsNativeApi.NativeHandle(api.CreateJobObjectW(Pointer.NULL, null));
        if (!job.valid()) throw WindowsAppContainerManager.lastError(SandboxFailureStage.JOB_CONFIGURATION_FAILED,
                "CreateJobObjectW failed");
        var limits = new WindowsNativeApi.JOBOBJECT_EXTENDED_LIMIT_INFORMATION();
        limits.BasicLimitInformation.LimitFlags = new WinDef.DWORD(WindowsNativeApi.JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE);
        limits.write();
        if (!api.SetInformationJobObject(job.get(), WindowsNativeApi.JOB_OBJECT_EXTENDED_LIMIT_INFORMATION,
                limits, limits.size())) {
            job.close();
            throw WindowsAppContainerManager.lastError(SandboxFailureStage.JOB_CONFIGURATION_FAILED,
                    "SetInformationJobObject failed");
        }
        return job;
    }

    private static Memory environmentBlock(Path appContainerHome) {
        var environment = new java.util.TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
        environment.putAll(System.getenv());
        String home = appContainerHome.toString();
        environment.put("HOME", home);
        environment.put("TEMP", home);
        environment.put("TMP", home);
        environment.put("USERPROFILE", home);
        environment.put("LOCALAPPDATA", home);
        StringBuilder block = new StringBuilder();
        environment.forEach((key, value) -> block.append(key).append('=').append(value).append('\0'));
        block.append('\0');
        Memory memory = new Memory((long) block.length() * 2);
        for (int i = 0; i < block.length(); i++) memory.setChar((long) i * 2, block.charAt(i));
        return memory;
    }
}
