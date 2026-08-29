package com.mewcode.sandbox.windows;

import com.mewcode.sandbox.SandboxAvailability;
import com.mewcode.sandbox.SandboxFailureStage;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.AclFileAttributeView;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Side-effect-free Windows/AppContainer prerequisites probe. */
public final class WindowsSandboxProbe {
    public record Result(SandboxAvailability availability, Path bashPath) {}
    private volatile Result cached;

    public Result probe(Path workDir) {
        Result current = cached;
        if (current != null && current.availability().available()) return current;
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (!os.contains("windows")) return unavailable(SandboxFailureStage.UNSUPPORTED_PLATFORM,
                "Windows AppContainer sandbox is only available on Windows");
        if (parseMajor(System.getProperty("os.version", "0")) < 10) {
            return unavailable(SandboxFailureStage.UNSUPPORTED_WINDOWS_VERSION,
                    "Windows 10 or newer is required for the MiniCode sandbox");
        }
        Path absolute = workDir.toAbsolutePath().normalize();
        if (Files.getFileAttributeView(absolute, AclFileAttributeView.class) == null) {
            return unavailable(SandboxFailureStage.UNSUPPORTED_FILESYSTEM,
                    "The project must be stored on an ACL-capable NTFS/ReFS volume");
        }
        Path bash = findGitBash();
        if (bash == null) return unavailable(SandboxFailureStage.BASH_NOT_FOUND,
                "Git Bash was not found; install Git for Windows or add its bin directory to PATH");
        try {
            WindowsNativeApi.kernel32();
            WindowsNativeApi.userenv();
        } catch (Throwable e) {
            return unavailable(SandboxFailureStage.NATIVE_API_UNAVAILABLE,
                    "Required Windows AppContainer APIs are unavailable: " + safeMessage(e));
        }
        Result result = new Result(SandboxAvailability.ready(), bash);
        cached = result;
        return result;
    }

    static Path findGitBash() {
        List<Path> candidates = new ArrayList<>();
        String path = System.getenv("PATH");
        if (path != null) for (String entry : path.split(java.io.File.pathSeparator)) {
            if (!entry.isBlank()) {
                Path directory = Path.of(entry);
                candidates.add(directory.resolve("bash.exe"));
                // Git for Windows commonly exposes only <Git>/cmd on PATH while
                // bash.exe lives in <Git>/bin.
                if (Files.isRegularFile(directory.resolve("git.exe")) && directory.getParent() != null) {
                    candidates.add(directory.getParent().resolve("bin").resolve("bash.exe"));
                    candidates.add(directory.getParent().resolve("usr").resolve("bin").resolve("bash.exe"));
                }
            }
        }
        String programFiles = System.getenv("ProgramFiles");
        if (programFiles != null) {
            candidates.add(Path.of(programFiles, "Git", "bin", "bash.exe"));
            candidates.add(Path.of(programFiles, "Git", "usr", "bin", "bash.exe"));
        }
        String local = System.getenv("LOCALAPPDATA");
        if (local != null) candidates.add(Path.of(local, "Programs", "Git", "bin", "bash.exe"));
        for (Path candidate : candidates) {
            try {
                Path real = candidate.toRealPath();
                String lower = real.toString().toLowerCase(Locale.ROOT);
                if (Files.isRegularFile(real) && (lower.contains("\\git\\") || lower.contains("/git/"))) return real;
            } catch (Exception ignored) {}
        }
        return null;
    }

    private static int parseMajor(String version) {
        try { return Integer.parseInt(version.split("\\.")[0]); }
        catch (RuntimeException ignored) { return 0; }
    }

    private static String safeMessage(Throwable e) {
        String message = e.getMessage();
        return message == null || message.isBlank() ? e.getClass().getSimpleName() : message;
    }

    private static Result unavailable(SandboxFailureStage stage, String message) {
        return new Result(SandboxAvailability.unavailable(stage, message), null);
    }
}
