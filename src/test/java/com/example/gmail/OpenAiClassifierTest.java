package com.example.gmail;

import static org.junit.jupiter.api.Assertions.*;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class OpenAiClassifierTest {
    @Test void acceptsStructuredResponseAndRejectsInvalidClassification() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicReference<String> result = new AtomicReference<>(
                "{\"category\":\"FINANCE\",\"intent\":\"Pay invoice\",\"action_required\":true}");
        AtomicReference<String> request = new AtomicReference<>();
        server.createContext("/classify", exchange -> {
            request.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            String escaped = new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(result.get());
            byte[] response = ("{\"choices\":[{\"message\":{\"content\":" + escaped + "}}]}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.start();
        try {
            URI uri = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/classify");
            OpenAiClassifier classifier = new OpenAiClassifier(HttpClient.newHttpClient(), uri, "test", "model");
            Email email = new Email("id", "thread", 1, "from", "to", "Invoice", "Pay now");
            assertEquals(new Classification("FINANCE", "Pay invoice", true), classifier.classify(email));
            assertTrue(request.get().contains("json_schema"));
            result.set("{\"category\":\"INVALID\",\"intent\":\"x\",\"action_required\":true}");
            assertThrows(IOException.class, () -> classifier.classify(email));
        } finally {
            server.stop(0);
        }
    }
}
