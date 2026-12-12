package com.example.gmail;

import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.logging.Logger;

final class SyncService {
    private static final Logger LOG = Logger.getLogger(SyncService.class.getName());
    private final Mailbox mailbox;
    private final Classifier classifier;
    private final Store store;
    private final Clock clock;

    SyncService(Mailbox mailbox, Classifier classifier, Store store, Clock clock) {
        this.mailbox = mailbox;
        this.classifier = classifier;
        this.store = store;
        this.clock = clock;
    }

    void sync() throws Exception {
        String account = mailbox.accountEmail();
        Optional<String> storedAccount = store.state("mailbox");
        if (storedAccount.isPresent() && !storedAccount.get().equalsIgnoreCase(account)) {
            throw new IllegalStateException("Database belongs to a different Gmail account");
        }
        if (storedAccount.isEmpty()) store.setState("mailbox", account);
        Optional<String> cursor = store.state("history_id");
        if (cursor.isEmpty()) {
            Optional<String> bootstrap = store.state("bootstrap_history");
            if (bootstrap.isEmpty()) {
                String history = mailbox.currentHistoryId();
                long after = clock.instant().minus(Duration.ofDays(30)).getEpochSecond();
                store.setBootstrap(history, after);
                bootstrap = Optional.of(history);
            }
            long after = Long.parseLong(store.state("bootstrap_after")
                    .orElseThrow(() -> new IllegalStateException("Missing bootstrap cutoff")));
            String pageToken = null;
            do {
                Mailbox.Page page = mailbox.inbox(after, pageToken);
                for (String id : page.ids()) process(id);
                pageToken = page.nextPage();
            } while (pageToken != null);
            store.setState("history_id", bootstrap.get());
            cursor = bootstrap;
        }

        String pageToken = null;
        String latest = null;
        do {
            Mailbox.Page page = mailbox.changes(cursor.get(), pageToken);
            for (String id : page.ids()) process(id);
            pageToken = page.nextPage();
            latest = page.historyId();
        } while (pageToken != null);
        if (latest == null || latest.isBlank()) {
            throw new IllegalStateException("Gmail history response did not contain a cursor");
        }
        store.setState("history_id", latest);
    }

    private void process(String id) throws Exception {
        if (store.contains(id)) return;
        Optional<Email> email = mailbox.read(id);
        if (email.isEmpty()) {
            LOG.warning("A message was deleted before it could be read: " + id);
            return;
        }
        Classification classification = classifier.classify(email.get());
        store.insert(email.get(), classification);
    }
}
