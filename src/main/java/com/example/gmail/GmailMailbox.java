package com.example.gmail;

import com.google.api.client.googleapis.auth.oauth2.GoogleAuthorizationCodeFlow;
import com.google.api.client.googleapis.auth.oauth2.GoogleClientSecrets;
import com.google.api.client.googleapis.javanet.GoogleNetHttpTransport;
import com.google.api.client.googleapis.json.GoogleJsonResponseException;
import com.google.api.client.http.HttpMediaType;
import com.google.api.client.http.javanet.NetHttpTransport;
import com.google.api.client.json.gson.GsonFactory;
import com.google.api.client.util.store.FileDataStoreFactory;
import com.google.api.services.gmail.Gmail;
import com.google.api.services.gmail.GmailScopes;
import com.google.api.services.gmail.model.History;
import com.google.api.services.gmail.model.ListHistoryResponse;
import com.google.api.services.gmail.model.ListMessagesResponse;
import com.google.api.services.gmail.model.Message;
import com.google.api.services.gmail.model.MessagePart;
import com.google.api.services.gmail.model.MessagePartHeader;
import com.google.api.client.extensions.java6.auth.oauth2.AuthorizationCodeInstalledApp;
import com.google.api.client.extensions.jetty.auth.oauth2.LocalServerReceiver;
import java.io.IOException;
import java.io.Reader;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.logging.Logger;
import org.jsoup.Jsoup;

final class GmailMailbox implements Mailbox {
    private static final Logger LOG = Logger.getLogger(GmailMailbox.class.getName());
    private final Gmail gmail;

    GmailMailbox(Gmail gmail) {
        this.gmail = gmail;
    }

    @Override public String accountEmail() throws IOException {
        return gmail.users().getProfile("me").execute().getEmailAddress();
    }

    static GmailMailbox authorize(Config config) throws Exception {
        NetHttpTransport transport = GoogleNetHttpTransport.newTrustedTransport();
        GsonFactory json = GsonFactory.getDefaultInstance();
        GoogleClientSecrets secrets;
        try (Reader reader = Files.newBufferedReader(config.clientSecrets())) {
            secrets = GoogleClientSecrets.load(json, reader);
        }
        var flow = new GoogleAuthorizationCodeFlow.Builder(
                transport, json, secrets, List.of(GmailScopes.GMAIL_READONLY))
                .setDataStoreFactory(new FileDataStoreFactory(config.tokensDirectory().toFile()))
                .setAccessType("offline")
                .build();
        var receiver = new LocalServerReceiver.Builder().setHost("localhost").setPort(8888).build();
        var credential = new AuthorizationCodeInstalledApp(flow, receiver).authorize("owner");
        return new GmailMailbox(new Gmail.Builder(transport, json, credential)
                .setApplicationName("Gmail Intent Classifier").build());
    }

    @Override public String currentHistoryId() throws IOException {
        return gmail.users().getProfile("me").execute().getHistoryId().toString();
    }

    @Override public Page inbox(long afterSeconds, String pageToken) throws IOException {
        ListMessagesResponse response = gmail.users().messages().list("me")
                .setLabelIds(List.of("INBOX")).setQ("after:" + afterSeconds)
                .setMaxResults(500L).setPageToken(pageToken).execute();
        List<String> ids = response.getMessages() == null ? List.of()
                : response.getMessages().stream().map(Message::getId).toList();
        return new Page(ids, response.getNextPageToken(), null);
    }

    @Override public Page changes(String historyId, String pageToken) throws IOException {
        ListHistoryResponse response;
        try {
            response = gmail.users().history().list("me").setStartHistoryId(new BigInteger(historyId))
                    .setMaxResults(500L).setPageToken(pageToken).execute();
        } catch (GoogleJsonResponseException e) {
            if (e.getStatusCode() == 404) {
                throw new HistoryExpiredException(e);
            }
            throw e;
        }
        Set<String> ids = new LinkedHashSet<>();
        if (response.getHistory() != null) {
            for (History history : response.getHistory()) {
                if (history.getMessagesAdded() != null) {
                    for (var added : history.getMessagesAdded()) {
                        Message message = added.getMessage();
                        List<String> labels = message.getLabelIds();
                        if (labels == null) {
                            try {
                                labels = gmail.users().messages().get("me", message.getId())
                                        .setFormat("metadata").setFields("labelIds").execute().getLabelIds();
                            } catch (GoogleJsonResponseException e) {
                                if (e.getStatusCode() != 404) throw e;
                                LOG.warning("A message was deleted before its inbox status could be checked: "
                                        + message.getId());
                                continue;
                            }
                            if (labels == null || !labels.contains("INBOX")) {
                                LOG.warning("Cannot determine whether a message without history labels was in the inbox: "
                                        + message.getId());
                            }
                        }
                        if (labels != null && labels.contains("INBOX")) ids.add(message.getId());
                    }
                }
                if (history.getLabelsAdded() != null) {
                    history.getLabelsAdded().stream()
                            .filter(added -> added.getLabelIds() != null && added.getLabelIds().contains("INBOX"))
                            .forEach(added -> ids.add(added.getMessage().getId()));
                }
            }
        }
        return new Page(List.copyOf(ids), response.getNextPageToken(),
                response.getHistoryId() == null ? null : response.getHistoryId().toString());
    }

    @Override public Optional<Email> read(String id) throws IOException {
        Message message;
        try {
            message = gmail.users().messages().get("me", id).setFormat("full").execute();
        } catch (GoogleJsonResponseException e) {
            if (e.getStatusCode() == 404) return Optional.empty();
            throw e;
        }
        MessagePart payload = message.getPayload();
        String body = extractBody(id, payload).text();
        return Optional.of(new Email(message.getId(), message.getThreadId(), message.getInternalDate(),
                header(payload, "From"), header(payload, "To"), header(payload, "Subject"), body));
    }

    record Body(String text, boolean plain) {}

    Body extractBody(String messageId, MessagePart part) throws IOException {
        if (part == null || (part.getFilename() != null && !part.getFilename().isBlank())
                || header(part, "Content-Disposition").toLowerCase(java.util.Locale.ROOT).startsWith("attachment")) {
            return new Body("", false);
        }
        if (part.getParts() != null) {
            List<Body> children = new ArrayList<>();
            for (MessagePart child : part.getParts()) {
                Body result = extractBody(messageId, child);
                if (!result.text().isBlank()) children.add(result);
            }
            if ("multipart/alternative".equalsIgnoreCase(part.getMimeType())) {
                return children.stream().filter(Body::plain).findFirst()
                        .orElseGet(() -> children.isEmpty() ? new Body("", false) : children.get(0));
            }
            return new Body(String.join("\n", children.stream().map(Body::text).toList()),
                    children.stream().anyMatch(Body::plain));
        }
        if (part.getBody() == null || (!"text/plain".equalsIgnoreCase(part.getMimeType())
                && !"text/html".equalsIgnoreCase(part.getMimeType()))) return new Body("", false);
        String data = part.getBody().getData();
        if (data == null && part.getBody().getAttachmentId() != null) {
            data = gmail.users().messages().attachments().get("me", messageId,
                    part.getBody().getAttachmentId()).execute().getData();
        }
        if (data == null) return new Body("", false);
        Charset charset = StandardCharsets.UTF_8;
        String contentType = header(part, "Content-Type");
        try {
            if (!contentType.isBlank()) {
                Charset specified = new HttpMediaType(contentType).getCharsetParameter();
                if (specified != null) charset = specified;
            }
            String text = new String(Base64.getUrlDecoder().decode(data), charset);
            boolean plain = "text/plain".equalsIgnoreCase(part.getMimeType());
            return new Body(plain ? text : Jsoup.parse(text).text(), plain);
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid email MIME encoding for message " + messageId, e);
        }
    }

    private static String header(MessagePart part, String name) {
        if (part == null || part.getHeaders() == null) return "";
        return part.getHeaders().stream().filter(h -> name.equalsIgnoreCase(h.getName()))
                .map(MessagePartHeader::getValue).findFirst().orElse("");
    }
}
