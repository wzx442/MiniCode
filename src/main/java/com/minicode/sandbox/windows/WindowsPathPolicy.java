package com.mewcode.sandbox.windows;

import com.mewcode.sandbox.SandboxConfig;
import com.mewcode.sandbox.SandboxException;
import com.mewcode.sandbox.SandboxFailureStage;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.AclFileAttributeView;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** Normalizes the roots that receive a temporary package-SID ACL. */
public final class WindowsPathPolicy {
    public enum WindowsAccessMode { READ_EXECUTE, READ_WRITE_EXECUTE, DENY_WRITE }
    public record AccessRule(Path path, WindowsAccessMode mode) {}
    public record Policy(String invocationId, String profileName, Path workDir, Path bashPath,
                         List<AccessRule> rules) {}

    private static final List<String> SAFE_MISSING_DENIES = List.of(
            "config.yaml", "permissions.local.yaml", "skills");

    public Policy create(Path workDir, Path bash, SandboxConfig config) throws SandboxException {
        Path project = realDirectory(workDir, "workDir");
        requireAcl(project);
        Path effectiveBash = prepareBashRuntime(bash);
        LinkedHashMap<String, AccessRule> rules = new LinkedHashMap<>();
        put(rules, project, WindowsAccessMode.READ_WRITE_EXECUTE);

        for (String raw : config.getAllowWrite()) {
            Path path = normalizeConfigured(raw, project, true);
            if (!path.startsWith(project)) {
                throw invalid("allowWrite is outside the project: " + path);
            }
            put(rules, path, WindowsAccessMode.READ_WRITE_EXECUTE);
        }

        // Windows and standard Java installations already grant read/execute to
        // ALL APPLICATION PACKAGES. Git user installations do not always do so,
        // therefore grant the complete Git root instead of only bash.exe (which
        // would omit usr/bin DLLs and locale files).
        addRuntimeRoot(rules, gitRoot(effectiveBash));

        List<AccessRule> denies = new ArrayList<>();
        for (String raw : config.getDenyWrite()) {
            Path path = normalizeConfigured(raw, project, false);
            if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
                String name = path.getFileName() == null ? "" : path.getFileName().toString();
                if (!SAFE_MISSING_DENIES.contains(name)) throw invalid("denyWrite target does not exist: " + path);
                try {
                    if ("skills".equals(name)) Files.createDirectories(path); else Files.createFile(path);
                } catch (IOException e) {
                    throw new SandboxException(SandboxFailureStage.PATH_POLICY_INVALID,
                            "Unable to create protected placeholder: " + path, e);
                }
            }
            denies.add(new AccessRule(path.toAbsolutePath().normalize(), WindowsAccessMode.DENY_WRITE));
        }

        List<AccessRule> ordered = new ArrayList<>(denies);
        ordered.addAll(rules.values());
        ordered.sort(Comparator.comparing((AccessRule r) -> r.mode() == WindowsAccessMode.DENY_WRITE ? 0 : 1)
                .thenComparing(r -> r.path().toString().toLowerCase(Locale.ROOT)));
        String id = UUID.randomUUID().toString();
        return new Policy(id, "MiniCode.Sandbox." + id, project, effectiveBash, List.copyOf(ordered));
    }

    private static void addRuntimeRoot(LinkedHashMap<String, AccessRule> rules, Path path) throws SandboxException {
        if (path == null || !Files.exists(path)) return;
        try { put(rules, path.toRealPath(), WindowsAccessMode.READ_EXECUTE); }
        catch (IOException e) { throw invalid("Unable to resolve runtime path: " + path); }
    }

    private static Path gitRoot(Path bash) {
        Path parent = bash.toAbsolutePath().normalize().getParent();
        if (parent == null) return bash;
        if (parent.getFileName() != null && "bin".equalsIgnoreCase(parent.getFileName().toString())) {
            Path above = parent.getParent();
            if (above != null && above.getFileName() != null
                    && "usr".equalsIgnoreCase(above.getFileName().toString())) {
                return above.getParent() == null ? above : above.getParent();
            }
            return above == null ? parent : above;
        }
        return parent;
    }

    private static Path prepareBashRuntime(Path bash) throws SandboxException {
        Path sourceBash;
        try { sourceBash = bash.toRealPath(); }
        catch (IOException e) { throw invalid("Unable to resolve Git Bash: " + bash); }
        Path sourceRoot = gitRoot(sourceBash);
        if (canSetAcl(sourceRoot)) return sourceBash;

        String local = System.getenv("LOCALAPPDATA");
        if (local == null || local.isBlank()) {
            throw new SandboxException(SandboxFailureStage.ACL_GRANT_FAILED,
                    "Git Bash is installed in a protected directory and LOCALAPPDATA is unavailable for a user runtime cache");
        }
        Path cacheBase = Path.of(local, "MiniCode", "sandbox-runtime").toAbsolutePath().normalize();
        String key = runtimeKey(sourceRoot, sourceBash);
        Path targetRoot = cacheBase.resolve("git-" + key);
        Path targetBash = targetRoot.resolve(sourceRoot.relativize(sourceBash));
        Path marker = targetRoot.resolve(".mewcode-runtime-complete");
        try {
            Files.createDirectories(cacheBase);
            Path lockPath = cacheBase.resolve("git-" + key + ".lock");
            try (var channel = java.nio.channels.FileChannel.open(lockPath,
                    java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.WRITE);
                 var ignored = channel.lock()) {
                if (Files.isRegularFile(marker) && Files.isRegularFile(targetBash)) return targetBash.toRealPath();
                if (Files.exists(targetRoot)) deleteTree(targetRoot);
                Path staging = cacheBase.resolve("git-" + key + ".staging-" + UUID.randomUUID());
                try {
                    copyTree(sourceRoot, staging);
                    Files.writeString(staging.resolve(".mewcode-runtime-complete"),
                            sourceRoot + System.lineSeparator(), java.nio.charset.StandardCharsets.UTF_8,
                            java.nio.file.StandardOpenOption.CREATE_NEW);
                    try {
                        Files.move(staging, targetRoot, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
                    } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                        Files.move(staging, targetRoot);
                    }
                } catch (Exception e) {
                    try { deleteTree(staging); } catch (Exception ignoredCleanup) {}
                    throw e;
                }
                return targetBash.toRealPath();
            }
        } catch (Exception e) {
            if (e instanceof SandboxException sandboxException) throw sandboxException;
            throw new SandboxException(SandboxFailureStage.ACL_GRANT_FAILED,
                    "Unable to prepare the user-level Git Bash runtime cache: " + e.getMessage(), e);
        }
    }

    private static boolean canSetAcl(Path path) {
        try {
            AclFileAttributeView view = Files.getFileAttributeView(path, AclFileAttributeView.class);
            if (view == null) return false;
            List<java.nio.file.attribute.AclEntry> acl = view.getAcl();
            view.setAcl(acl);
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    private static String runtimeKey(Path root, Path bash) throws SandboxException {
        try {
            var digest = java.security.MessageDigest.getInstance("SHA-256");
            String identity = root.toRealPath() + "\n" + Files.getLastModifiedTime(root).toMillis()
                    + "\n" + Files.getLastModifiedTime(bash).toMillis() + "\n" + Files.size(bash);
            return java.util.HexFormat.of().formatHex(digest.digest(
                    identity.getBytes(java.nio.charset.StandardCharsets.UTF_8)), 0, 12);
        } catch (Exception e) {
            throw new SandboxException(SandboxFailureStage.PATH_POLICY_INVALID,
                    "Unable to fingerprint the Git Bash runtime", e);
        }
    }

    private static void copyTree(Path source, Path target) throws IOException {
        try (var paths = Files.walk(source)) {
            for (Path path : paths.toList()) {
                Path destination = target.resolve(source.relativize(path));
                if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
                    Files.createDirectories(destination);
                } else {
                    Files.createDirectories(destination.getParent());
                    Files.copy(path, destination, LinkOption.NOFOLLOW_LINKS,
                            java.nio.file.StandardCopyOption.COPY_ATTRIBUTES,
                            java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    private static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) return;
        try (var paths = Files.walk(root)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
        }
    }

    static String readMsysObjectName(Path bash) {
        try {
            Path marker = msysMarker(bash);
            if (!Files.isRegularFile(marker)) return null;
            String value = Files.readString(marker).strip();
            return value.matches("msys-[A-Za-z0-9.-]{1,96}") ? value : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    static void writeMsysObjectName(Path bash, String value) throws SandboxException {
        if (value == null || !value.matches("msys-[A-Za-z0-9.-]{1,96}")) {
            throw new SandboxException(SandboxFailureStage.PROCESS_CREATE_FAILED,
                    "Git Bash returned an unsafe MSYS object-directory name");
        }
        try {
            Path marker = msysMarker(bash);
            Files.createDirectories(marker.getParent());
            Files.writeString(marker, value, java.nio.charset.StandardCharsets.UTF_8,
                    java.nio.file.StandardOpenOption.CREATE,
                    java.nio.file.StandardOpenOption.TRUNCATE_EXISTING);
        } catch (Exception e) {
            throw new SandboxException(SandboxFailureStage.PROCESS_CREATE_FAILED,
                    "Unable to persist the MSYS AppContainer compatibility metadata", e);
        }
    }

    private static Path msysMarker(Path bash) throws SandboxException {
        String local = System.getenv("LOCALAPPDATA");
        if (local == null || local.isBlank()) throw new SandboxException(
                SandboxFailureStage.PROCESS_CREATE_FAILED, "LOCALAPPDATA is unavailable");
        Path root = gitRoot(bash);
        return Path.of(local, "MiniCode", "sandbox-runtime", "msys-names",
                runtimeKey(root, bash) + ".txt");
    }

    private static Path normalizeConfigured(String raw, Path project, boolean mustExist) throws SandboxException {
        Path path = Path.of(raw);
        if (!path.isAbsolute()) path = project.resolve(path);
        path = path.toAbsolutePath().normalize();
        if (mustExist && !Files.exists(path, LinkOption.NOFOLLOW_LINKS)) throw invalid("Path does not exist: " + path);
        try {
            if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return path.toRealPath(LinkOption.NOFOLLOW_LINKS);
        } catch (IOException e) {
            throw invalid("Unable to resolve path: " + path);
        }
        return path;
    }

    private static Path realDirectory(Path path, String label) throws SandboxException {
        try {
            Path real = path.toRealPath();
            if (!Files.isDirectory(real)) throw invalid(label + " is not a directory: " + real);
            return real;
        } catch (IOException e) {
            throw new SandboxException(SandboxFailureStage.PATH_POLICY_INVALID,
                    "Unable to resolve " + label + ": " + path, e);
        }
    }

    private static void requireAcl(Path path) throws SandboxException {
        if (Files.getFileAttributeView(path, AclFileAttributeView.class) == null) {
            throw new SandboxException(SandboxFailureStage.UNSUPPORTED_FILESYSTEM,
                    "Windows sandbox requires an ACL-capable filesystem: " + path);
        }
    }

    private static void put(LinkedHashMap<String, AccessRule> rules, Path path, WindowsAccessMode mode) {
        Path normalized = path.toAbsolutePath().normalize();
        String key = normalized.toString().toLowerCase(Locale.ROOT);
        AccessRule existing = rules.get(key);
        if (existing == null || accessRank(mode) > accessRank(existing.mode())) {
            rules.put(key, new AccessRule(normalized, mode));
        }
    }

    private static int accessRank(WindowsAccessMode mode) {
        return switch (mode) {
            case READ_EXECUTE -> 1;
            case READ_WRITE_EXECUTE -> 2;
            case DENY_WRITE -> 3;
        };
    }

    private static SandboxException invalid(String message) {
        return new SandboxException(SandboxFailureStage.PATH_POLICY_INVALID, message);
    }
}
