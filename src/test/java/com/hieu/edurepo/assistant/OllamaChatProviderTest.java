package com.hieu.edurepo.assistant;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Assumptions;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.*;

class OllamaChatProviderTest {
    @Test
    void sendsGroundedPromptToLocalOllamaAndReadsJsonAnswer() throws Exception {
        HttpServer server;
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            Assumptions.assumeTrue(false, "Loopback sockets are blocked in this environment");
            return;
        }
        var mapper = new ObjectMapper();
        server.createContext("/api/chat", exchange -> {
            try {
                var request = mapper.readTree(exchange.getRequestBody().readAllBytes());
                assertEquals("qwen3.5:4b", request.path("model").asString());
                assertFalse(request.path("stream").asBoolean());
                assertTrue(request.path("messages").path(1).path("content").asString().contains("[S1]"));
                byte[] response = "{\"message\":{\"content\":\"{\\\"answer\\\":\\\"Spring Boot [S1]\\\",\\\"status\\\":\\\"ANSWER\\\"}\"}}"
                        .getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, response.length);
                exchange.getResponseBody().write(response);
            } finally {
                exchange.close();
            }
        });
        server.start();
        try {
            var properties = new AssistantProperties();
            properties.setProvider("ollama");
            properties.setOllamaBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
            var ollama = new OllamaChatProvider(properties, mapper, null);
            var answer = ollama.generate("Spring Boot là gì?", "", "[S1] Spring Boot giúp tạo ứng dụng.");
            assertEquals("ANSWER", answer.status());
            assertEquals("Spring Boot [S1]", answer.answer());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void refusesRemoteEndpoint() {
        var properties = new AssistantProperties();
        properties.setProvider("ollama");
        properties.setOllamaBaseUrl("http://example.org:11434");
        var ollama = new OllamaChatProvider(properties, new ObjectMapper(), null);
        var failure = assertThrows(AssistantFailure.class, () -> ollama.generate("q", "", ""));
        assertEquals("PROVIDER_CONFIG_INVALID", failure.code);
    }
}
