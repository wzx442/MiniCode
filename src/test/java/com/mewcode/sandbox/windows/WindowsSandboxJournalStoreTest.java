package com.mewcode.sandbox.windows;

import com.mewcode.sandbox.SandboxException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class WindowsSandboxJournalStoreTest {
    @TempDir Path temp;

    @Test void writesReadsUpdatesAndDeletesAtomically() throws Exception {
        var store = new WindowsSandboxJournalStore(temp);
        String id = UUID.randomUUID().toString();
        var journal = new WindowsSandboxJournalStore.Journal(id, "MewCode.Sandbox." + id,
                "S-1-15-2-1-2-3", WindowsSandboxJournalStore.Phase.ACL_APPLIED, List.of("C:\\project"));
        store.save(journal);
        assertEquals(journal, store.readAll().getFirst());
        store.save(new WindowsSandboxJournalStore.Journal(id, journal.profileName(), journal.packageSid(),
                WindowsSandboxJournalStore.Phase.PROCESS_STARTED, journal.aclPaths()));
        assertEquals(WindowsSandboxJournalStore.Phase.PROCESS_STARTED, store.readAll().getFirst().phase());
        store.delete(id);
        assertTrue(store.readAll().isEmpty());
    }

    @Test void recoveryIsIdempotent() throws Exception {
        var store = new WindowsSandboxJournalStore(temp);
        String id = UUID.randomUUID().toString();
        store.save(new WindowsSandboxJournalStore.Journal(id, "MewCode.Sandbox." + id,
                null, WindowsSandboxJournalStore.Phase.PREPARING, List.of()));
        AtomicInteger calls = new AtomicInteger();
        assertEquals(1, store.recoverAll(j -> calls.incrementAndGet()).recovered());
        assertEquals(0, store.recoverAll(j -> calls.incrementAndGet()).recovered());
        assertEquals(1, calls.get());
    }

    @Test void rejectsUnsafeJournal() throws Exception {
        Files.writeString(temp.resolve("evil.sandbox.json"), "{\"invocationId\":\"..\",\"profileName\":\"x\",\"phase\":\"PREPARING\",\"aclPaths\":[]}");
        var store = new WindowsSandboxJournalStore(temp);
        assertThrows(SandboxException.class, store::readAll);
    }
}
