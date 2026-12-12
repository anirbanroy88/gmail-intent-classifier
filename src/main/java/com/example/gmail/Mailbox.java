package com.example.gmail;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

interface Mailbox {
    record Page(List<String> ids, String nextPage, String historyId) {}

    String accountEmail() throws IOException;
    String currentHistoryId() throws IOException;
    Page inbox(long afterSeconds, String pageToken) throws IOException;
    Page changes(String historyId, String pageToken) throws IOException;
    Optional<Email> read(String id) throws IOException;
}
