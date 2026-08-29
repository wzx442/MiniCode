package com.mewcode.tool.impl;

import com.mewcode.sandbox.*;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class BashToolSandboxTest {
    private static final SandboxConfig CONFIG = new SandboxConfig(List.of(), List.of(), false);

    @Test void unavailableSandboxFailsClosedWithoutLaunching() {
        AtomicInteger launches = new AtomicInteger();
        Sandbox sandbox = new Sandbox() {
            public SandboxAvailability availability() {
                return SandboxAvailability.unavailable(SandboxFailureStage.BASH_NOT_FOUND, "missing Git Bash");
            }
            public SandboxProcess launch(SandboxLaunchRequest request) { launches.incrementAndGet(); return null; }
        };
        BashTool tool = configured(sandbox);
        var result = tool.execute(Map.of("command", "echo should-not-run"));
        assertTrue(result.isError());
        assertTrue(result.output().contains("BASH_NOT_FOUND"));
        assertEquals(0, launches.get());
    }

    @Test void launchFailureKeepsStableStage() {
        Sandbox sandbox = new Sandbox() {
            public SandboxAvailability availability() { return SandboxAvailability.ready(); }
            public SandboxProcess launch(SandboxLaunchRequest request) throws SandboxException {
                throw new SandboxException(SandboxFailureStage.JOB_ASSIGN_FAILED, "injected failure");
            }
        };
        var result = configured(sandbox).execute(Map.of("command", "echo should-not-run"));
        assertTrue(result.isError());
        assertTrue(result.output().contains("JOB_ASSIGN_FAILED"));
    }

    @Test void readsLargeOutputAndPreservesNonZeroExitHint() {
        String output = "x".repeat(256_000);
        FakeProcess process = new FakeProcess(output, true, 1);
        var result = configured(sandbox(process)).execute(Map.of("command", "grep missing file"));
        assertFalse(result.isError());
        assertTrue(result.output().startsWith("x".repeat(100)));
        assertTrue(result.output().endsWith("Exit code 1 (no matches found)\n"));
        assertTrue(process.closed.get());
    }

    @Test void timeoutTerminatesTreeAndClosesProcess() {
        FakeProcess process = new FakeProcess("", false, 0);
        var result = configured(sandbox(process)).execute(Map.of("command", "sleep 10", "timeout", 0));
        assertTrue(result.isError());
        assertTrue(result.output().contains("timed out"));
        assertTrue(process.terminated.get());
        assertTrue(process.closed.get());
    }

    private static BashTool configured(Sandbox sandbox) {
        BashTool tool = new BashTool(System.getProperty("user.dir"));
        tool.setSandbox(sandbox);
        tool.setSandboxConfig(CONFIG);
        return tool;
    }

    private static Sandbox sandbox(FakeProcess process) {
        return new Sandbox() {
            public SandboxAvailability availability() { return SandboxAvailability.ready(); }
            public SandboxProcess launch(SandboxLaunchRequest request) { return process; }
        };
    }

    private static final class FakeProcess implements SandboxProcess {
        final InputStream output;
        final boolean finishes;
        final int exit;
        final AtomicBoolean terminated = new AtomicBoolean();
        final AtomicBoolean closed = new AtomicBoolean();
        FakeProcess(String output, boolean finishes, int exit) {
            this.output = new ByteArrayInputStream(output.getBytes(StandardCharsets.UTF_8));
            this.finishes = finishes;
            this.exit = exit;
        }
        public InputStream combinedOutput() { return output; }
        public boolean waitFor(long timeout, TimeUnit unit) { return finishes; }
        public int exitValue() { return exit; }
        public void terminateTree() { terminated.set(true); }
        public boolean isAlive() { return !finishes && !terminated.get(); }
        public void close() { closed.set(true); try { output.close(); } catch (Exception ignored) {} }
    }
}
