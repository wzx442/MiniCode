package com.mewcode.sandbox.windows;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.AclFileAttributeView;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@Tag("windows-integration")
class WindowsAclManagerTest {
    @TempDir Path temp;

    @Test void appContainerProfileAndTemporaryAcesAreReversible() throws Exception {
        Assumptions.assumeTrue(System.getProperty("os.name").toLowerCase().contains("windows"));
        Assumptions.assumeTrue(Files.getFileAttributeView(temp, AclFileAttributeView.class) != null);
        String profileName = "MewCode.Sandbox." + UUID.randomUUID();
        WindowsAppContainerManager.AppContainerLease profile =
                new WindowsAppContainerManager().create(profileName, false);
        try {
            Path protectedFile = Files.createFile(temp.resolve("protected.txt"));
            List<WindowsPathPolicy.AccessRule> rules = List.of(
                    new WindowsPathPolicy.AccessRule(temp,
                            WindowsPathPolicy.WindowsAccessMode.READ_WRITE_EXECUTE),
                    new WindowsPathPolicy.AccessRule(protectedFile,
                            WindowsPathPolicy.WindowsAccessMode.DENY_WRITE));
            WindowsAclManager.AclLease acl = new WindowsAclManager().apply(profile.sidString(), rules);
            try {
                assertTrue(hasPrincipal(temp, profile.sidString()));
                assertTrue(hasPrincipal(protectedFile, profile.sidString()));
            } finally {
                acl.close();
            }
            assertNull(acl.cleanupFailure());
            assertFalse(hasPrincipal(temp, profile.sidString()));
            assertFalse(hasPrincipal(protectedFile, profile.sidString()), () -> aclDump(protectedFile));
        } finally {
            profile.close();
        }
        assertNull(profile.cleanupFailure());
    }

    @Test void networkCapabilityIsExactlyInternetClientWhenEnabled() throws Exception {
        Assumptions.assumeTrue(System.getProperty("os.name").toLowerCase().contains("windows"));
        var disabled = new WindowsAppContainerManager().create(
                "MewCode.Sandbox." + UUID.randomUUID(), false);
        try {
            disabled.securityCapabilities().read();
            assertEquals(0, disabled.securityCapabilities().CapabilityCount.intValue());
        } finally {
            disabled.close();
        }
        assertNull(disabled.cleanupFailure());

        var enabled = new WindowsAppContainerManager().create(
                "MewCode.Sandbox." + UUID.randomUUID(), true);
        try {
            enabled.securityCapabilities().read();
            assertEquals(1, enabled.securityCapabilities().CapabilityCount.intValue());
            assertNotNull(enabled.securityCapabilities().Capabilities);
        } finally {
            enabled.close();
        }
        assertNull(enabled.cleanupFailure());
    }

    @Test void createProcessWMappingWorksWithoutExtendedAttributes() throws Exception {
        Assumptions.assumeTrue(System.getProperty("os.name").toLowerCase().contains("windows"));
        Path cmd = Path.of(System.getenv("SystemRoot"), "System32", "cmd.exe");
        var startup = new WindowsNativeApi.STARTUPINFOEX();
        startup.cb = new com.sun.jna.platform.win32.WinDef.DWORD(startup.size());
        startup.write();
        var info = new com.sun.jna.platform.win32.WinBase.PROCESS_INFORMATION();
        boolean created = WindowsNativeApi.kernel32().CreateProcessW(cmd.toString(),
                WindowsCommandLine.mutableBuffer(WindowsCommandLine.build(List.of(cmd.toString(), "/c", "exit", "0"))),
                null, null, false, new com.sun.jna.platform.win32.WinDef.DWORD(0), null,
                temp.toString(), startup, info);
        assertTrue(created, "CreateProcessW error=" + com.sun.jna.Native.getLastError());
        try {
            assertEquals(WindowsNativeApi.WAIT_OBJECT_0,
                    WindowsNativeApi.kernel32().WaitForSingleObject(info.hProcess, 10_000));
        } finally {
            WindowsNativeApi.kernel32().CloseHandle(info.hThread);
            WindowsNativeApi.kernel32().CloseHandle(info.hProcess);
        }
    }

    private static boolean hasPrincipal(Path path, String sid) throws Exception {
        var view = Files.getFileAttributeView(path, AclFileAttributeView.class);
        return view.getAcl().stream().anyMatch(entry -> entry.principal().getName().equalsIgnoreCase(sid));
    }

    private static String aclDump(Path path) {
        try { return Files.getFileAttributeView(path, AclFileAttributeView.class).getAcl().toString(); }
        catch (Exception e) { return e.toString(); }
    }
}
