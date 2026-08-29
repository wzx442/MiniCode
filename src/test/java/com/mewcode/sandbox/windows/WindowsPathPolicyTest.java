package com.mewcode.sandbox.windows;

import com.mewcode.sandbox.SandboxConfig;
import com.mewcode.sandbox.SandboxException;
import com.mewcode.sandbox.SandboxFailureStage;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.AclFileAttributeView;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class WindowsPathPolicyTest {
    @TempDir Path temp;

    @Test void createsOrderedDenyAndAllowRules() throws Exception {
        requireWindowsAcl();
        Path project = Files.createDirectory(temp.resolve("project"));
        Path protectedFile = Files.createFile(project.resolve("config.yaml"));
        Path bash = Files.createFile(project.resolve("bash.exe"));
        var policy = new WindowsPathPolicy().create(project, bash,
                new SandboxConfig(List.of(project.toString()), List.of(protectedFile.toString()), false));
        Path realProject = project.toRealPath();
        assertTrue(policy.profileName().startsWith("MewCode.Sandbox."));
        assertTrue(policy.profileName().length() <= 64);
        assertEquals(WindowsPathPolicy.WindowsAccessMode.DENY_WRITE, policy.rules().getFirst().mode());
        assertTrue(policy.rules().stream().anyMatch(r -> r.path().equals(realProject)
                && r.mode() == WindowsPathPolicy.WindowsAccessMode.READ_WRITE_EXECUTE));
    }

    @Test void rejectsProjectExternalWriteRoot() throws Exception {
        requireWindowsAcl();
        Path project = Files.createDirectory(temp.resolve("project"));
        Path outside = Files.createDirectory(temp.resolve("outside"));
        Path bash = Files.createFile(project.resolve("bash.exe"));
        SandboxException error = assertThrows(SandboxException.class, () -> new WindowsPathPolicy().create(
                project, bash, new SandboxConfig(List.of(outside.toString()), List.of(), false)));
        assertEquals(SandboxFailureStage.PATH_POLICY_INVALID, error.stage());
    }

    @Test void createsOnlyKnownMissingProtectedPlaceholders() throws Exception {
        requireWindowsAcl();
        Path project = Files.createDirectory(temp.resolve("project"));
        Path bash = Files.createFile(project.resolve("bash.exe"));
        Path known = project.resolve("skills");
        new WindowsPathPolicy().create(project, bash,
                new SandboxConfig(List.of(), List.of(known.toString()), false));
        assertTrue(Files.isDirectory(known));
        assertThrows(SandboxException.class, () -> new WindowsPathPolicy().create(project, bash,
                new SandboxConfig(List.of(), List.of(project.resolve("unknown").toString()), false)));
    }

    private void requireWindowsAcl() {
        Assumptions.assumeTrue(System.getProperty("os.name").toLowerCase().contains("windows"));
        Assumptions.assumeTrue(Files.getFileAttributeView(temp, AclFileAttributeView.class) != null);
    }
}
