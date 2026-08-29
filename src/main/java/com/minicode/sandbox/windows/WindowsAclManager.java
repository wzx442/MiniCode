package com.mewcode.sandbox.windows;

import com.sun.jna.Pointer;
import com.sun.jna.WString;
import com.sun.jna.platform.win32.Advapi32;
import com.sun.jna.platform.win32.WinNT.PSID;
import com.sun.jna.platform.win32.WinNT.PSIDByReference;
import com.sun.jna.platform.win32.WinNT;
import com.sun.jna.ptr.PointerByReference;
import com.mewcode.sandbox.SandboxException;
import com.mewcode.sandbox.SandboxFailureStage;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;

/** Adds and revokes package-SID ACEs with Windows ACL APIs (dynamic package SIDs are not NIO principals). */
public final class WindowsAclManager {
    private static final int SE_FILE_OBJECT = 1;
    private static final int DACL_SECURITY_INFORMATION = 0x00000004;
    private static final int GRANT_ACCESS = 1;
    private static final int DENY_ACCESS = 3;
    private static final int REVOKE_ACCESS = 4;
    private static final int TRUSTEE_IS_SID = 0;
    private static final int SUB_CONTAINERS_AND_OBJECTS_INHERIT = 0x3;

    private static final int READ_EXECUTE = 0x00000001 | 0x00000008 | 0x00000020
            | 0x00000080 | 0x00020000 | 0x00100000;
    // Excludes DELETE_CHILD, WRITE_DAC and WRITE_OWNER so protected descendants cannot be bypassed.
    private static final int READ_WRITE_EXECUTE = READ_EXECUTE | 0x00000002 | 0x00000004
            | 0x00000010 | 0x00000100 | 0x00010000;
    private static final int WRITE_AND_SECURITY_CHANGES = 0x00000002 | 0x00000004 | 0x00000010
            | 0x00000040 | 0x00000100 | 0x00010000 | 0x00040000 | 0x00080000;

    private static final Map<String, ReentrantLock> LOCKS = new ConcurrentHashMap<>();

    public AclLease apply(String packageSid, List<WindowsPathPolicy.AccessRule> rules) throws SandboxException {
        List<Path> changed = new ArrayList<>();
        try {
            for (WindowsPathPolicy.AccessRule rule : rules) {
                withAcl(rule.path(), packageSid, rule.mode());
                changed.add(rule.path());
            }
            return new AclLease(packageSid, changed);
        } catch (SandboxException e) {
            try { revoke(packageSid, changed.reversed()); } catch (SandboxException ignored) {}
            throw e;
        }
    }

    static void revokeSid(String packageSid, List<String> paths) throws SandboxException {
        revoke(packageSid, paths.stream().map(Path::of).map(Path::toAbsolutePath).map(Path::normalize)
                .toList().reversed());
    }

    private static void revoke(String sidString, List<Path> paths) throws SandboxException {
        SandboxException last = null;
        java.util.LinkedHashSet<Path> processed = new java.util.LinkedHashSet<>();
        List<Path> ordered = paths.stream().distinct()
                .sorted(java.util.Comparator.comparingInt(Path::getNameCount)).toList();
        for (Path path : ordered) {
            if (!Files.exists(path)) continue;
            if (Files.isDirectory(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                // Remove the inheritable parent ACE first. Windows then drops the
                // inherited copies; a descendant pass removes explicit deny ACEs
                // and entries on files created while the command was running.
                try { withAcl(path, sidString, null); processed.add(path); }
                catch (SandboxException e) { last = e; }
                try (var descendants = Files.walk(path)) {
                    for (Path descendant : descendants.toList()) {
                        if (!processed.add(descendant)) continue;
                        try { withAcl(descendant, sidString, null); }
                        catch (SandboxException e) { last = e; }
                    }
                } catch (java.io.IOException e) {
                    last = new SandboxException(SandboxFailureStage.CLEANUP_FAILED,
                            "Unable to enumerate inherited AppContainer ACLs under " + path, e);
                }
            } else {
                if (!processed.add(path)) continue;
                try { withAcl(path, sidString, null); }
                catch (SandboxException e) { last = e; }
            }
        }
        if (last != null) throw new SandboxException(SandboxFailureStage.CLEANUP_FAILED,
                last.getMessage(), last);
    }

    private static void withAcl(Path path, String sidString,
                                WindowsPathPolicy.WindowsAccessMode mode) throws SandboxException {
        ReentrantLock lock = lockFor(path);
        lock.lock();
        WindowsNativeApi.NativeHandle mutex = null;
        boolean mutexOwned = false;
        PSID sid = null;
        Pointer securityDescriptor = null;
        Pointer newAcl = null;
        try {
            mutex = new WindowsNativeApi.NativeHandle(WindowsNativeApi.kernel32().CreateMutexW(
                    Pointer.NULL, false, new WString(mutexName(path))));
            if (!mutex.valid()) throw WindowsAppContainerManager.lastError(
                    SandboxFailureStage.ACL_GRANT_FAILED, "CreateMutexW failed for ACL update");
            int wait = WindowsNativeApi.kernel32().WaitForSingleObject(mutex.get(), 30_000);
            if (wait != WindowsNativeApi.WAIT_OBJECT_0) {
                throw new SandboxException(SandboxFailureStage.ACL_GRANT_FAILED,
                        "Timed out waiting for the cross-process ACL lock for " + path);
            }
            mutexOwned = true;
            PSIDByReference sidReference = new PSIDByReference();
            if (!Advapi32.INSTANCE.ConvertStringSidToSid(sidString, sidReference)) {
                throw WindowsAppContainerManager.lastError(SandboxFailureStage.ACL_GRANT_FAILED,
                        "ConvertStringSidToSid failed");
            }
            sid = sidReference.getValue();
            PointerByReference dacl = new PointerByReference();
            PointerByReference descriptor = new PointerByReference();
            int status = WindowsNativeApi.advapi32().GetNamedSecurityInfoW(new WString(path.toString()),
                    SE_FILE_OBJECT, DACL_SECURITY_INFORMATION, null, null, dacl, null, descriptor);
            if (status != 0) throw nativeAclFailure("GetNamedSecurityInfoW failed for " + path, status);
            securityDescriptor = descriptor.getValue();

            if (mode == null) {
                Pointer filtered = filterSidAces(dacl.getValue(), sid);
                try {
                    status = WindowsNativeApi.advapi32().SetNamedSecurityInfoW(new WString(path.toString()),
                            SE_FILE_OBJECT, DACL_SECURITY_INFORMATION, null, null, filtered, null);
                    if (status != 0) throw nativeAclFailure("SetNamedSecurityInfoW failed for " + path, status);
                } finally {
                    WindowsNativeApi.kernel32().LocalFree(filtered);
                }
                return;
            }

            WindowsNativeApi.EXPLICIT_ACCESS[] entries =
                    (WindowsNativeApi.EXPLICIT_ACCESS[]) new WindowsNativeApi.EXPLICIT_ACCESS().toArray(1);
            WindowsNativeApi.EXPLICIT_ACCESS entry = entries[0];
            entry.grfAccessMode = mode == null ? REVOKE_ACCESS
                    : mode == WindowsPathPolicy.WindowsAccessMode.DENY_WRITE ? DENY_ACCESS : GRANT_ACCESS;
            entry.grfAccessPermissions = permissions(mode);
            entry.grfInheritance = Files.isDirectory(path) ? SUB_CONTAINERS_AND_OBJECTS_INHERIT : 0;
            entry.Trustee.TrusteeForm = TRUSTEE_IS_SID;
            entry.Trustee.ptstrName = sid.getPointer();
            entry.write();
            PointerByReference merged = new PointerByReference();
            status = WindowsNativeApi.advapi32().SetEntriesInAclW(1, entries, dacl.getValue(), merged);
            if (status != 0) throw nativeAclFailure("SetEntriesInAclW failed for " + path, status);
            newAcl = merged.getValue();
            status = WindowsNativeApi.advapi32().SetNamedSecurityInfoW(new WString(path.toString()),
                    SE_FILE_OBJECT, DACL_SECURITY_INFORMATION, null, null, newAcl, null);
            if (status != 0) throw nativeAclFailure("SetNamedSecurityInfoW failed for " + path, status);
        } catch (SandboxException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SandboxException(SandboxFailureStage.ACL_GRANT_FAILED,
                    "Unable to update AppContainer ACL for " + path, e);
        } finally {
            if (newAcl != null) WindowsNativeApi.kernel32().LocalFree(newAcl);
            if (securityDescriptor != null) WindowsNativeApi.kernel32().LocalFree(securityDescriptor);
            if (sid != null) WindowsNativeApi.kernel32().LocalFree(sid.getPointer());
            if (mutexOwned) WindowsNativeApi.kernel32().ReleaseMutex(mutex.get());
            if (mutex != null) mutex.close();
            lock.unlock();
        }
    }

    private static Pointer filterSidAces(Pointer oldAclPointer, PSID sid) throws SandboxException {
        if (oldAclPointer == null) throw nativeAclFailure("Cannot filter a null DACL", 87);
        var info = new WindowsNativeApi.ACL_SIZE_INFORMATION();
        if (!WindowsNativeApi.advapi32().GetAclInformation(oldAclPointer, info, info.size(), 2)) {
            throw WindowsAppContainerManager.lastError(SandboxFailureStage.CLEANUP_FAILED,
                    "GetAclInformation failed");
        }
        info.read();
        // LocalAlloc-compatible memory is required because the caller releases it with LocalFree.
        Pointer memory = com.sun.jna.platform.win32.Kernel32.INSTANCE.LocalAlloc(0x0040,
                Math.max(info.AclBytesInUse, 8));
        if (memory == null) throw WindowsAppContainerManager.lastError(SandboxFailureStage.CLEANUP_FAILED,
                "LocalAlloc for filtered ACL failed");
        WinNT.ACL newAcl = new WinNT.ACL(memory);
        if (!Advapi32.INSTANCE.InitializeAcl(newAcl, Math.max(info.AclBytesInUse, 8), 2)) {
            WindowsNativeApi.kernel32().LocalFree(memory);
            throw WindowsAppContainerManager.lastError(SandboxFailureStage.CLEANUP_FAILED,
                    "InitializeAcl failed");
        }
        WinNT.ACL oldAcl = new WinNT.ACL(oldAclPointer);
        for (int i = 0; i < info.AceCount; i++) {
            PointerByReference aceReference = new PointerByReference();
            if (!Advapi32.INSTANCE.GetAce(oldAcl, i, aceReference)) {
                WindowsNativeApi.kernel32().LocalFree(memory);
                throw WindowsAppContainerManager.lastError(SandboxFailureStage.CLEANUP_FAILED,
                        "GetAce failed");
            }
            Pointer ace = aceReference.getValue();
            int type = Byte.toUnsignedInt(ace.getByte(0));
            int size = Short.toUnsignedInt(ace.getShort(2));
            boolean belongsToSid = (type == 0 || type == 1)
                    && Advapi32.INSTANCE.EqualSid(sid, new PSID(ace.share(8)));
            if (!belongsToSid && !Advapi32.INSTANCE.AddAce(newAcl, 2, 0xffffffff, ace, size)) {
                WindowsNativeApi.kernel32().LocalFree(memory);
                throw WindowsAppContainerManager.lastError(SandboxFailureStage.CLEANUP_FAILED,
                        "AddAce failed while filtering ACL");
            }
        }
        return memory;
    }

    private static int permissions(WindowsPathPolicy.WindowsAccessMode mode) {
        if (mode == null) return 0;
        return switch (mode) {
            case READ_EXECUTE -> READ_EXECUTE;
            case READ_WRITE_EXECUTE -> READ_WRITE_EXECUTE;
            case DENY_WRITE -> WRITE_AND_SECURITY_CHANGES;
        };
    }

    private static ReentrantLock lockFor(Path path) {
        return LOCKS.computeIfAbsent(path.toAbsolutePath().normalize().toString().toLowerCase(Locale.ROOT),
                ignored -> new ReentrantLock());
    }

    private static String mutexName(Path path) {
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(path.toAbsolutePath().normalize().toString().toLowerCase(Locale.ROOT)
                            .getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return "Local\\MiniCode.Sandbox.ACL." + java.util.HexFormat.of().formatHex(digest, 0, 16);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    private static SandboxException nativeAclFailure(String message, int code) {
        return new SandboxException(SandboxFailureStage.ACL_GRANT_FAILED,
                message + " (Windows error " + code + ")", code, null);
    }

    public static final class AclLease implements AutoCloseable {
        private final String packageSid;
        private final List<Path> paths;
        private final AtomicBoolean closed = new AtomicBoolean();
        private volatile SandboxException cleanupFailure;
        private AclLease(String packageSid, List<Path> paths) {
            this.packageSid = packageSid;
            this.paths = List.copyOf(paths);
        }
        public List<Path> paths() { return paths; }
        public SandboxException cleanupFailure() { return cleanupFailure; }
        @Override public void close() {
            if (!closed.compareAndSet(false, true)) return;
            try { revoke(packageSid, paths.reversed()); }
            catch (SandboxException e) { cleanupFailure = e; }
        }
    }
}
