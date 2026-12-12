package com.example.gmail;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Optional;

final class Store {
    private final String url;
    private final String user;
    private final String password;

    Store(String url, String user, String password) {
        this.url = url;
        this.user = user;
        this.password = password;
    }

    private Connection connect() throws SQLException {
        return DriverManager.getConnection(url, user, password);
    }

    void initialize() throws SQLException {
        try (Connection c = connect(); Statement s = c.createStatement()) {
            s.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS emails (
                      gmail_id VARCHAR(128) PRIMARY KEY,
                      thread_id VARCHAR(128) NOT NULL,
                      received_at_ms BIGINT NOT NULL,
                      from_address TEXT NOT NULL,
                      to_address TEXT NOT NULL,
                      subject TEXT NOT NULL,
                      body LONGTEXT NOT NULL,
                      category VARCHAR(32) NOT NULL,
                      intent TEXT NOT NULL,
                      action_required BOOLEAN NOT NULL
                    )
                    """);
            s.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS sync_state (
                      state_key VARCHAR(64) PRIMARY KEY,
                      state_value VARCHAR(255) NOT NULL
                    )
                    """);
        }
    }

    Optional<String> state(String key) throws SQLException {
        try (Connection c = connect();
             PreparedStatement s = c.prepareStatement("SELECT state_value FROM sync_state WHERE state_key = ?")) {
            s.setString(1, key);
            try (ResultSet rs = s.executeQuery()) {
                return rs.next() ? Optional.of(rs.getString(1)) : Optional.empty();
            }
        }
    }

    void setState(String key, String value) throws SQLException {
        try (Connection c = connect()) {
            setState(c, key, value);
        }
    }

    void setBootstrap(String historyId, long afterSeconds) throws SQLException {
        try (Connection c = connect()) {
            c.setAutoCommit(false);
            try {
                setState(c, "bootstrap_history", historyId);
                setState(c, "bootstrap_after", Long.toString(afterSeconds));
                c.commit();
            } catch (SQLException e) {
                c.rollback();
                throw e;
            }
        }
    }

    private void setState(Connection c, String key, String value) throws SQLException {
        try (PreparedStatement query = c.prepareStatement("SELECT 1 FROM sync_state WHERE state_key = ?")) {
            query.setString(1, key);
            try (ResultSet rs = query.executeQuery()) {
                if (!rs.next()) {
                    try (PreparedStatement insert = c.prepareStatement(
                            "INSERT INTO sync_state (state_key, state_value) VALUES (?, ?)")) {
                        insert.setString(1, key);
                        insert.setString(2, value);
                        insert.executeUpdate();
                    }
                    return;
                }
            }
        }
        try (PreparedStatement update = c.prepareStatement(
                "UPDATE sync_state SET state_value = ? WHERE state_key = ?")) {
            update.setString(1, value);
            update.setString(2, key);
            update.executeUpdate();
        }
    }

    boolean contains(String id) throws SQLException {
        try (Connection c = connect();
             PreparedStatement s = c.prepareStatement("SELECT 1 FROM emails WHERE gmail_id = ?")) {
            s.setString(1, id);
            try (ResultSet rs = s.executeQuery()) {
                return rs.next();
            }
        }
    }

    void insert(Email email, Classification classification) throws SQLException {
        try (Connection c = connect(); PreparedStatement s = c.prepareStatement("""
                INSERT INTO emails (gmail_id, thread_id, received_at_ms, from_address, to_address,
                                    subject, body, category, intent, action_required)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """)) {
            s.setString(1, email.id());
            s.setString(2, email.threadId());
            s.setLong(3, email.receivedAtMillis());
            s.setString(4, email.fromAddress());
            s.setString(5, email.toAddress());
            s.setString(6, email.subject());
            s.setString(7, email.body());
            s.setString(8, classification.category());
            s.setString(9, classification.intent());
            s.setBoolean(10, classification.actionRequired());
            s.executeUpdate();
        }
    }
}
