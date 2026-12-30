package com.forkthebill.service.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/** Stands in for Google Gemini: answers with whatever the test asked for, and remembers the photo it got. */
class FakeGemini {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final HttpServer server;
    private volatile String reply = "";
    private volatile byte[] lastPhoto;

    FakeGemini() {
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.createContext("/", this::answer);
        server.start();
    }

    String url() {
        return "http://localhost:" + server.getAddress().getPort();
    }

    void willReply(String text) {
        reply = text;
        lastPhoto = null;
    }

    byte[] lastPhoto() {
        return lastPhoto;
    }

    private void answer(HttpExchange exchange) throws IOException {
        try (exchange) {
            JsonNode photo = JSON.readTree(exchange.getRequestBody()).findValue("inlineData");
            // Gemini accepts both normal and url-safe base64
            lastPhoto = Base64.getDecoder().decode(
                    photo.get("data").asText().replace('-', '+').replace('_', '/'));

            byte[] body = JSON.writeValueAsBytes(Map.of("candidates", List.of(Map.of(
                    "content", Map.of("role", "model", "parts", List.of(Map.of("text", reply))),
                    "finishReason", "STOP"))));
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
        }
    }
}
