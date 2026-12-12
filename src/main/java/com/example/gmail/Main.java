package com.example.gmail;

import java.time.Clock;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication(proxyBeanMethods = false)
public final class Main {
    private static final Logger LOG = Logger.getLogger(Main.class.getName());

    public static void main(String[] args) {
        SpringApplication app = new SpringApplication(Main.class);
        app.setWebApplicationType(WebApplicationType.NONE);
        app.run(args);
    }

    @Bean
    ApplicationRunner mailReader() {
        return args -> runReader();
    }

    private void runReader() throws Exception {
        Config config = Config.fromEnvironment(System.getenv());
        Store store = new Store(config.jdbcUrl(), config.dbUser(), config.dbPassword());
        store.initialize();
        Mailbox mailbox = GmailMailbox.authorize(config);
        SyncService sync = new SyncService(mailbox, new OpenAiClassifier(config.apiKey(), config.model()),
                store, Clock.systemUTC());
        LOG.info("Starting Gmail synchronization");
        while (!Thread.currentThread().isInterrupted()) {
            try {
                sync.sync();
            } catch (HistoryExpiredException | IllegalStateException e) {
                throw e;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                LOG.log(Level.SEVERE, "Synchronization failed; will retry without advancing the cursor", e);
            }
            Thread.sleep(config.pollInterval().toMillis());
        }
    }
}
