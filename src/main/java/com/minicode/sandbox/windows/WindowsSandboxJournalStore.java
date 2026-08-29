package com.mewcode.sandbox.windows;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mewcode.sandbox.SandboxException;
import com.mewcode.sandbox.SandboxFailureStage;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Crash-recovery journal containing resource identifiers but never command text or output. */
public final class WindowsSandboxJournalStore {
    public enum Phase { PREPARING, PROFILE_CREATED, ACL_APPLIED, PROCESS_STARTED }
    public record Journal(String invocationId, String profileName, String packageSid,
                          Phase phase, List<String> aclPaths) {}
    public record RecoveryReport(int recovered, int failed, List<String> messages) {}
    @FunctionalInterface public interface RecoveryCleaner { void clean(Journal journal) throws Exception; }

    private static final ObjectMapper JSON = new ObjectMapper();
    private final Path directory;

    public WindowsSandboxJournalStore() throws SandboxException {
        this(defaultDirectory());
    }

    public WindowsSandboxJournalStore(Path directory) throws SandboxException {
        this.directory = directory.toAbsolutePath().normalize();
        try { Files.createDirectories(this.directory); }
        catch (IOException e) { throw cleanup("Unable to create sandbox recovery directory", e); }
    }

    public Path directory() { return directory; }

    public synchronized void save(Journal journal) throws SandboxException {
        validate(journal);
        Path target = pathFor(journal.invocationId());
        Path temporary;
        try {
            temporary = Files.createTempFile(directory, journal.invocationId(), ".tmp");
            JSON.writeValue(temporary.toFile(), journal);
            try {
                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            throw cleanup("Unable to persist sandbox recovery journal", e);
        }
    }

    public synchronized void delete(String invocationId) throws SandboxException {
        validateId(invocationId);
        try { Files.deleteIfExists(pathFor(invocationId)); }
        catch (IOException e) { throw cleanup("Unable to delete sandbox recovery journal", e); }
    }

    public synchronized List<Journal> readAll() throws SandboxException {
        List<Journal> result = new ArrayList<>();
        try (var files = Files.list(directory)) {
            for (Path file : files.filter(p -> p.getFileName().toString().endsWith(".sandbox.json")).toList()) {
                try {
                    Journal journal = JSON.readValue(file.toFile(), Journal.class);
                    validate(journal);
                    result.add(journal);
                } catch (Exception e) {
                    throw cleanup("Unsafe or corrupt sandbox journal: " + file.getFileName(), e);
                }
            }
        } catch (IOException e) {
            throw cleanup("Unable to scan sandbox recovery journals", e);
        }
        return List.copyOf(result);
    }

    public synchronized RecoveryReport recoverAll(RecoveryCleaner cleaner) {
        int recovered = 0;
        int failed = 0;
        List<String> messages = new ArrayList<>();
        List<Journal> journals;
        try { journals = readAll(); }
        catch (SandboxException e) { return new RecoveryReport(0, 1, List.of(e.getMessage())); }
        for (Journal journal : journals) {
            try {
                cleaner.clean(journal);
                delete(journal.invocationId());
                recovered++;
            } catch (Exception e) {
                failed++;
                messages.add(journal.invocationId() + ": " + e.getMessage());
            }
        }
        return new RecoveryReport(recovered, failed, List.copyOf(messages));
    }

    private Path pathFor(String id) { return directory.resolve(id + ".sandbox.json"); }

    private static void validate(Journal journal) throws SandboxException {
        if (journal == null || journal.phase() == null) throw cleanup("Sandbox journal is incomplete", null);
        validateId(journal.invocationId());
        if (journal.profileName() == null || !journal.profileName().equals("MiniCode.Sandbox." + journal.invocationId()))
            throw cleanup("Sandbox journal has an invalid profile name", null);
        if (journal.packageSid() != null && !journal.packageSid().matches("S-1-15-2-[0-9-]+"))
            throw cleanup("Sandbox journal has an invalid package SID", null);
        if (journal.aclPaths() != null && journal.aclPaths().size() > 256)
            throw cleanup("Sandbox journal contains too many ACL paths", null);
    }

    private static void validateId(String id) throws SandboxException {
        try { if (!UUID.fromString(id).toString().equals(id)) throw new IllegalArgumentException(); }
        catch (RuntimeException e) { throw cleanup("Sandbox journal has an invalid invocation id", e); }
    }

    private static Path defaultDirectory() throws SandboxException {
        String local = System.getenv("LOCALAPPDATA");
        if (local == null || local.isBlank()) throw cleanup("LOCALAPPDATA is unavailable", null);
        return Path.of(local, "MiniCode", "sandbox-state");
    }

    private static SandboxException cleanup(String message, Throwable cause) {
        return new SandboxException(SandboxFailureStage.CLEANUP_FAILED, message, cause);
    }
}
