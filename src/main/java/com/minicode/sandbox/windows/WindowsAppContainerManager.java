package com.mewcode.sandbox.windows;

import com.sun.jna.Pointer;
import com.sun.jna.WString;
import com.sun.jna.platform.win32.Advapi32;
import com.sun.jna.platform.win32.Advapi32Util;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.WinNT;
import com.sun.jna.platform.win32.WinNT.PSID;
import com.sun.jna.platform.win32.WinNT.PSIDByReference;
import com.sun.jna.ptr.PointerByReference;
import com.mewcode.sandbox.SandboxException;
import com.mewcode.sandbox.SandboxFailureStage;

import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;

/** Creates a unique classic AppContainer identity for one command. */
public final class WindowsAppContainerManager {
    private static final String INTERNET_CLIENT_SID = "S-1-15-3-1";

    public AppContainerLease create(String profileName, boolean networkEnabled) throws SandboxException {
        PSIDByReference sidRef = new PSIDByReference();
        var hr = WindowsNativeApi.userenv().CreateAppContainerProfile(
                new WString(profileName), new WString("MiniCode command sandbox"),
                new WString("Transient MiniCode AppContainer"), Pointer.NULL, 0, sidRef);
        if (hr.intValue() < 0) {
            throw nativeFailure(SandboxFailureStage.PROFILE_CREATE_FAILED,
                    "CreateAppContainerProfile failed", hr.intValue());
        }
        PSID sid = sidRef.getValue();
        String sidString;
        try {
            sidString = sidToString(sid);
        } catch (SandboxException e) {
            WindowsNativeApi.advapi32().FreeSid(sid);
            WindowsNativeApi.userenv().DeleteAppContainerProfile(new WString(profileName));
            throw e;
        }
        Path temp = appContainerFolder(sidString);
        try { java.nio.file.Files.createDirectories(temp); }
        catch (java.io.IOException e) {
            WindowsNativeApi.advapi32().FreeSid(sid);
            WindowsNativeApi.userenv().DeleteAppContainerProfile(new WString(profileName));
            throw new SandboxException(SandboxFailureStage.PROFILE_CREATE_FAILED,
                    "Unable to create AppContainer temporary directory", e);
        }
        try {
            return new AppContainerLease(profileName, sid, sidString, temp, networkEnabled);
        } catch (SandboxException e) {
            WindowsNativeApi.advapi32().FreeSid(sid);
            WindowsNativeApi.userenv().DeleteAppContainerProfile(new WString(profileName));
            throw e;
        }
    }

    public static ObjectDirectoryLease createMsysObjectDirectory(String packageSid, String objectName)
            throws SandboxException {
        if (objectName == null || !objectName.matches("msys-[A-Za-z0-9.-]{1,96}")) {
            throw new SandboxException(SandboxFailureStage.PROCESS_CREATE_FAILED,
                    "MSYS2 returned an unsafe object directory name");
        }
        var api = WindowsNativeApi.kernel32();
        com.sun.jna.ptr.IntByReference session = new com.sun.jna.ptr.IntByReference();
        if (!api.ProcessIdToSessionId(api.GetCurrentProcessId(), session)) {
            throw lastError(SandboxFailureStage.PROCESS_CREATE_FAILED,
                    "ProcessIdToSessionId failed");
        }
        String nativePath = "\\Sessions\\" + session.getValue()
                + "\\AppContainerNamedObjects\\" + packageSid + "\\" + objectName;
        String userSid = currentUserSid();
        var name = new WindowsNativeApi.UNICODE_STRING(nativePath);
        PointerByReference descriptor = new PointerByReference();
        if (!WindowsNativeApi.advapi32().ConvertStringSecurityDescriptorToSecurityDescriptorW(
                // AppContainer processes run at low integrity.  The DACL alone is not
                // sufficient because the inherited medium label would still deny writes.
                // A LowBox token is checked once against its normal user SID and
                // again against its restricting package SID.
                new WString("D:(A;;GA;;;" + userSid + ")(A;;GA;;;" + packageSid
                        + ")S:(ML;;NW;;;LW)"), 1, descriptor,
                new com.sun.jna.ptr.IntByReference())) {
            throw lastError(SandboxFailureStage.PROCESS_CREATE_FAILED,
                    "Unable to build the private MSYS object-directory ACL");
        }
        try {
            var attributes = new WindowsNativeApi.OBJECT_ATTRIBUTES();
            attributes.Length = attributes.size();
            attributes.ObjectName = name.getPointer();
            attributes.Attributes = 0x40 | 0x80; // OBJ_CASE_INSENSITIVE | OBJ_OPENIF
            attributes.SecurityDescriptor = descriptor.getValue();
            attributes.write();
            com.sun.jna.platform.win32.WinNT.HANDLEByReference handle =
                    new com.sun.jna.platform.win32.WinNT.HANDLEByReference();
            int status = WindowsNativeApi.ntdll().NtCreateDirectoryObject(handle, 0x000F000F, attributes);
            if (status < 0) throw nativeFailure(SandboxFailureStage.PROCESS_CREATE_FAILED,
                    "Unable to create the private MSYS AppContainer object directory", status);
            return new ObjectDirectoryLease(new WindowsNativeApi.NativeHandle(handle.getValue()));
        } finally {
            api.LocalFree(descriptor.getValue());
        }
    }

    public static final class ObjectDirectoryLease implements AutoCloseable {
        private final WindowsNativeApi.NativeHandle handle;
        private ObjectDirectoryLease(WindowsNativeApi.NativeHandle handle) { this.handle = handle; }
        @Override public void close() { handle.close(); }
    }

    private static String currentUserSid() throws SandboxException {
        var token = new com.sun.jna.platform.win32.WinNT.HANDLEByReference();
        if (!Advapi32.INSTANCE.OpenProcessToken(Kernel32.INSTANCE.GetCurrentProcess(),
                WinNT.TOKEN_QUERY, token)) {
            throw lastError(SandboxFailureStage.PROCESS_CREATE_FAILED,
                    "Unable to query the sandbox owner token");
        }
        try {
            return Advapi32Util.getTokenAccount(token.getValue()).sidString;
        } catch (RuntimeException e) {
            throw new SandboxException(SandboxFailureStage.PROCESS_CREATE_FAILED,
                    "Unable to resolve the sandbox owner SID", e);
        } finally {
            Kernel32.INSTANCE.CloseHandle(token.getValue());
        }
    }

    private static String sidToString(PSID sid) throws SandboxException {
        PointerByReference text = new PointerByReference();
        if (!Advapi32.INSTANCE.ConvertSidToStringSid(sid, text)) {
            throw lastError(SandboxFailureStage.PROFILE_CREATE_FAILED, "Unable to format AppContainer SID");
        }
        try { return text.getValue().getWideString(0); }
        finally { WindowsNativeApi.kernel32().LocalFree(text.getValue()); }
    }

    private static Path appContainerFolder(String sid) throws SandboxException {
        PointerByReference path = new PointerByReference();
        var hr = WindowsNativeApi.userenv().GetAppContainerFolderPath(new WString(sid), path);
        if (hr.intValue() < 0) throw nativeFailure(SandboxFailureStage.PROFILE_CREATE_FAILED,
                "GetAppContainerFolderPath failed", hr.intValue());
        try { return Path.of(path.getValue().getWideString(0)).toAbsolutePath().normalize(); }
        finally { WindowsNativeApi.kernel32().LocalFree(path.getValue()); }
    }

    public static final class AppContainerLease implements AutoCloseable {
        private final String profileName;
        private final PSID packageSid;
        private final String sidString;
        private final Path tempDirectory;
        private final PSID capabilitySid;
        private final WindowsNativeApi.SID_AND_ATTRIBUTES capability;
        private final WindowsNativeApi.SECURITY_CAPABILITIES securityCapabilities;
        private final AtomicBoolean closed = new AtomicBoolean();
        private volatile SandboxException cleanupFailure;

        private AppContainerLease(String profileName, PSID packageSid, String sidString,
                                  Path tempDirectory, boolean networkEnabled) throws SandboxException {
            this.profileName = profileName;
            this.packageSid = packageSid;
            this.sidString = sidString;
            this.tempDirectory = tempDirectory;
            PSID capSid = null;
            WindowsNativeApi.SID_AND_ATTRIBUTES cap = null;
            if (networkEnabled) {
                PSIDByReference reference = new PSIDByReference();
                if (!Advapi32.INSTANCE.ConvertStringSidToSid(INTERNET_CLIENT_SID, reference)) {
                    throw lastError(SandboxFailureStage.PROFILE_CREATE_FAILED,
                            "Unable to build internetClient capability SID");
                }
                capSid = reference.getValue();
                cap = new WindowsNativeApi.SID_AND_ATTRIBUTES();
                cap.Sid = capSid.getPointer();
                cap.Attributes = 0;
                cap.write();
            }
            this.capabilitySid = capSid;
            this.capability = cap;
            this.securityCapabilities = new WindowsNativeApi.SECURITY_CAPABILITIES();
            securityCapabilities.AppContainerSid = packageSid.getPointer();
            securityCapabilities.Capabilities = cap == null ? Pointer.NULL : cap.getPointer();
            securityCapabilities.CapabilityCount = new com.sun.jna.platform.win32.WinDef.DWORD(cap == null ? 0 : 1);
            securityCapabilities.Reserved = new com.sun.jna.platform.win32.WinDef.DWORD(0);
            securityCapabilities.write();
        }

        public String profileName() { return profileName; }
        public PSID packageSid() { return packageSid; }
        public String sidString() { return sidString; }
        public Path tempDirectory() { return tempDirectory; }
        public WindowsNativeApi.SECURITY_CAPABILITIES securityCapabilities() { return securityCapabilities; }
        public SandboxException cleanupFailure() { return cleanupFailure; }

        @Override public void close() {
            if (!closed.compareAndSet(false, true)) return;
            if (capabilitySid != null) WindowsNativeApi.kernel32().LocalFree(capabilitySid.getPointer());
            WindowsNativeApi.advapi32().FreeSid(packageSid);
            var hr = WindowsNativeApi.userenv().DeleteAppContainerProfile(new WString(profileName));
            if (hr.intValue() < 0 && hr.intValue() != 0x80070490) {
                cleanupFailure = nativeFailure(SandboxFailureStage.CLEANUP_FAILED,
                        "DeleteAppContainerProfile failed", hr.intValue());
            }
        }
    }

    static SandboxException lastError(SandboxFailureStage stage, String message) {
        int code = com.sun.jna.Native.getLastError();
        return nativeFailure(stage, message, code);
    }

    static SandboxException nativeFailure(SandboxFailureStage stage, String message, int code) {
        return new SandboxException(stage, message + " (Windows error 0x" + Integer.toHexString(code) + ")", code, null);
    }
}
