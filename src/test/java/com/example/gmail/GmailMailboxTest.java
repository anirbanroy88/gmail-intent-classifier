package com.example.gmail;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.google.api.client.extensions.jetty.auth.oauth2.LocalServerReceiver;
import com.google.api.client.http.javanet.NetHttpTransport;
import com.google.api.client.json.gson.GsonFactory;
import com.google.api.services.gmail.Gmail;
import com.google.api.services.gmail.model.MessagePart;
import com.google.api.services.gmail.model.MessagePartBody;
import com.google.api.services.gmail.model.MessagePartHeader;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class GmailMailboxTest {
    @Test void parsesHistoryEventsAndReportsExpiredCursor() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicInteger status = new AtomicInteger(200);
        server.createContext("/", exchange -> {
            String json = exchange.getRequestURI().getPath().endsWith("/messages/z")
                    ? "{\"labelIds\":[\"INBOX\"]}"
                    : status.get() == 200
                    ? """
                      {"historyId":"200","history":[{"messagesAdded":[{"message":{"id":"a","labelIds":["INBOX"]}},
                      {"message":{"id":"sent","labelIds":["SENT"]}},{"message":{"id":"z"}}],
                      "labelsAdded":[{"message":{"id":"b"},"labelIds":["INBOX"]},
                      {"message":{"id":"c"},"labelIds":["STARRED"]}]}]}
                      """
                    : "{\"error\":{\"code\":404,\"message\":\"expired\"}}";
            byte[] data = json.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status.get(), data.length);
            exchange.getResponseBody().write(data);
            exchange.close();
        });
        server.start();
        try {
            Gmail api = new Gmail.Builder(new NetHttpTransport(), GsonFactory.getDefaultInstance(), null)
                    .setRootUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/")
                    .setServicePath("").setApplicationName("test").build();
            GmailMailbox mailbox = new GmailMailbox(api);
            Mailbox.Page page = mailbox.changes("100", null);
            assertEquals(List.of("a", "z", "b"), page.ids());
            assertEquals("200", page.historyId());
            status.set(404);
            assertThrows(HistoryExpiredException.class, () -> mailbox.changes("100", null));
        } finally {
            server.stop(0);
        }
    }

    @Test void oauthCallbackServerCanStart() throws Exception {
        LocalServerReceiver receiver = new LocalServerReceiver.Builder().setHost("localhost").setPort(-1).build();
        try {
            org.junit.jupiter.api.Assertions.assertTrue(receiver.getRedirectUri().startsWith("http://localhost:"));
        } finally {
            receiver.stop();
        }
    }

    @Test void selectsPlainAlternativeAndKeepsOtherHtmlPartsWithoutAttachments() throws Exception {
        MessagePart alternative = new MessagePart().setMimeType("multipart/alternative").setParts(List.of(
                part("text/html", "<p>Alternative HTML</p>"), part("text/plain", "Plain text")));
        MessagePart attachment = part("text/plain", "secret attachment").setFilename("notes.txt");
        MessagePart mixed = new MessagePart().setMimeType("multipart/mixed").setParts(List.of(
                alternative, part("text/html", "<p>Other HTML</p>"), attachment));

        assertEquals("Plain text\nOther HTML", new GmailMailbox(null).extractBody("id", mixed).text());
    }

    @Test void decodesDeclaredCharset() throws Exception {
        String data = Base64.getUrlEncoder().encodeToString("café".getBytes(StandardCharsets.ISO_8859_1));
        MessagePart part = new MessagePart().setMimeType("text/plain")
                .setBody(new MessagePartBody().setData(data))
                .setHeaders(List.of(new MessagePartHeader().setName("Content-Type")
                        .setValue("text/plain; charset=ISO-8859-1")));
        assertEquals("café", new GmailMailbox(null).extractBody("id", part).text());
    }

    private MessagePart part(String type, String body) {
        return new MessagePart().setMimeType(type).setBody(new MessagePartBody()
                .setData(Base64.getUrlEncoder().encodeToString(body.getBytes(StandardCharsets.UTF_8))));
    }
}
