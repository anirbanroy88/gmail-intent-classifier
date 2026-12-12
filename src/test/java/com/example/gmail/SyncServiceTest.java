package com.example.gmail;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SyncServiceTest {
    private Store store;
    private FakeMailbox mailbox;
    private final Instant now = Instant.parse("2026-01-31T12:00:00Z");
    private final Clock clock = Clock.fixed(now, ZoneOffset.UTC);

    @BeforeEach void setup() throws Exception {
        store = new Store("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        store.initialize();
        mailbox = new FakeMailbox();
    }

    @Test void importsThirtyDaysAndProcessesChangesWithoutDuplicates() throws Exception {
        List<String> classified = new ArrayList<>();
        SyncService sync = new SyncService(mailbox, email -> {
            classified.add(email.id());
            return new Classification("PERSONAL", "Respond to a request", true);
        }, store, clock);

        sync.sync();
        assertEquals(now.minusSeconds(30 * 86400L).getEpochSecond(), mailbox.after);
        assertEquals(List.of("old", "new"), classified);
        assertEquals("200", store.state("history_id").orElseThrow());
        assertTrue(store.contains("old"));
        assertTrue(store.contains("new"));

        sync.sync();
        assertEquals(List.of("old", "new"), classified);
        assertEquals(1, mailbox.inboxCalls);
        assertEquals("200", mailbox.lastStartHistory);
    }

    @Test void failureDoesNotAdvanceCursorAndRetryResumesWithoutReclassification() throws Exception {
        AtomicBoolean fail = new AtomicBoolean(true);
        List<String> classified = new ArrayList<>();
        SyncService sync = new SyncService(mailbox, email -> {
            classified.add(email.id());
            if (email.id().equals("new") && fail.getAndSet(false)) throw new IOException("unavailable");
            return new Classification("OTHER", "Information", false);
        }, store, clock);

        assertThrows(IOException.class, sync::sync);
        assertEquals("100", store.state("history_id").orElseThrow());
        assertTrue(store.contains("old"));
        assertFalse(store.contains("new"));

        sync.sync();
        assertEquals(List.of("old", "new", "new"), classified);
        assertEquals("200", store.state("history_id").orElseThrow());
    }

    @Test void failedBootstrapKeepsOriginalCutoffAndHistory() throws Exception {
        AtomicBoolean fail = new AtomicBoolean(true);
        SyncService sync = new SyncService(mailbox, email -> {
            if (fail.getAndSet(false)) throw new IOException("unavailable");
            return new Classification("OTHER", "Information", false);
        }, store, clock);
        assertThrows(IOException.class, sync::sync);
        assertEquals("100", store.state("bootstrap_history").orElseThrow());
        assertTrue(store.state("history_id").isEmpty());

        mailbox.history = "999";
        new SyncService(mailbox, email -> new Classification("OTHER", "Information", false), store,
                Clock.offset(clock, java.time.Duration.ofDays(1))).sync();
        assertEquals(now.minusSeconds(30 * 86400L).getEpochSecond(), mailbox.after);
        assertEquals("100", mailbox.lastStartHistory);
    }

    @Test void rejectsDifferentMailbox() throws Exception {
        store.setState("mailbox", "other@example.com");
        SyncService sync = new SyncService(mailbox, email -> new Classification("OTHER", "x", false),
                store, clock);
        assertThrows(IllegalStateException.class, sync::sync);
        assertEquals(0, mailbox.inboxCalls);
    }

    private static class FakeMailbox implements Mailbox {
        long after;
        int inboxCalls;
        String history = "100";
        String lastStartHistory;
        @Override public String accountEmail() { return "me@example.com"; }
        @Override public String currentHistoryId() { return history; }
        @Override public Page inbox(long cutoff, String token) {
            after = cutoff;
            inboxCalls++;
            return new Page(List.of("old"), null, null);
        }
        @Override public Page changes(String cursor, String token) {
            lastStartHistory = cursor;
            if (token == null) return new Page(List.of("old"), "next", "150");
            return new Page(List.of("new"), null, "200");
        }
        @Override public Optional<Email> read(String id) {
            return Optional.of(new Email(id, "thread", 123, "a", "b", "subject", "body"));
        }
    }
}
