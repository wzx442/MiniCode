package com.mewcode.sandbox.windows;

import com.mewcode.sandbox.SandboxConfig;
import com.mewcode.sandbox.SandboxLaunchRequest;
import com.mewcode.sandbox.SandboxProcess;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@Tag("windows-integration")
class WindowsSandboxIntegrationTest {
    @TempDir Path temp;

    @Test void fileBoundaryAndCleanup() throws Exception {
        WindowsSandbox sandbox = availableSandbox();
        Path project = Files.createDirectory(temp.resolve("project"));
        Path outside = Files.createDirectory(temp.resolve("outside"));
        Files.writeString(project.resolve("input.txt"), "inside");
        Files.writeString(outside.resolve("secret.txt"), "outside");
        Path protectedFile = Files.createFile(project.resolve("config.yaml"));
        var config = new SandboxConfig(List.of(project.toString()), List.of(protectedFile.toString()), false);

        String command = "cat input.txt && printf written > output.txt; "
                + "printf blocked > '" + bashPath(outside.resolve("escape.txt")) + "'";
        Result result = run(sandbox, project, config, command, 20);
        assertNotEquals(0, result.exitCode());
        assertTrue(result.output().contains("inside"), result::output);
        assertEquals("written", Files.readString(project.resolve("output.txt")));
        assertFalse(Files.exists(outside.resolve("escape.txt")));
        assertTrue(sandbox.availability().available());
    }

    @Test void timeoutKillsJobAndAllowsNextInvocation() throws Exception {
        WindowsSandbox sandbox = availableSandbox();
        Path project = Files.createDirectory(temp.resolve("project-timeout"));
        var config = new SandboxConfig(List.of(project.toString()), List.of(), false);
        SandboxProcess process = sandbox.launch(new SandboxLaunchRequest("sleep 30 & wait", project, config));
        assertFalse(process.waitFor(100, TimeUnit.MILLISECONDS));
        process.terminateTree();
        process.close();
        Result next = run(sandbox, project, config, "printf ok", 20);
        assertEquals(0, next.exitCode());
        assertEquals("ok", next.output());
    }

    private WindowsSandbox availableSandbox() {
        Assumptions.assumeTrue(System.getProperty("os.name").toLowerCase().contains("windows"));
        WindowsSandbox sandbox = new WindowsSandbox();
        var availability = sandbox.availability();
        Assumptions.assumeTrue(availability.available(), availability.stage() + ": " + availability.message());
        return sandbox;
    }

    private static Result run(WindowsSandbox sandbox, Path workDir, SandboxConfig config,
                              String command, int timeoutSeconds) throws Exception {
        try (SandboxProcess process = sandbox.launch(new SandboxLaunchRequest(command, workDir, config))) {
            CompletableFuture<String> output = CompletableFuture.supplyAsync(() -> {
                try { return new String(process.combinedOutput().readAllBytes(), StandardCharsets.UTF_8); }
                catch (Exception e) { throw new RuntimeException(e); }
            });
            assertTrue(process.waitFor(timeoutSeconds, TimeUnit.SECONDS));
            return new Result(process.exitValue(), output.get(5, TimeUnit.SECONDS));
        }
    }

    private static String bashPath(Path path) { return path.toString().replace('\\', '/').replace("'", "'\\''"); }
    private record Result(int exitCode, String output) {}
}
