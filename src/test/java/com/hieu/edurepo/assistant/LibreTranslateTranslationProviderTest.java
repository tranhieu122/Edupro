package com.hieu.edurepo.assistant;

import com.hieu.edurepo.assistant.provider.LibreTranslateTranslationProvider;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

class LibreTranslateTranslationProviderTest {
    HttpServer server;
    AssistantProperties properties;
    AtomicInteger calls;
    String requestBody;
    String authorization;

    @BeforeEach
    void setup() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        properties = new AssistantProperties();
        properties.setEnabled(true);
        properties.setTranslateEnabled(true);
        properties.setTranslateBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        properties.setTranslateTimeoutSeconds(2);
        properties.setTranslateMaxChars(5000);
        calls = new AtomicInteger();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    LibreTranslateTranslationProvider provider() {
        return new LibreTranslateTranslationProvider(properties, JsonMapper.builder().build());
    }

    void respond(int status, String body) {
        server.createContext("/translate", exchange -> {
            calls.incrementAndGet();
            requestBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            authorization = exchange.getRequestHeaders().getFirst("Authorization");
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            try (var output = exchange.getResponseBody()) {
                output.write(bytes);
            }
        });
        server.start();
    }

    @Test
    void translatesOnlyTheExcerptWithoutAnyApiKey() {
        respond(200, """
                {"translatedText":"Spring Boot là một framework.",
                 "detectedLanguage":{"confidence":100,"language":"en"}}
                """);

        var result = provider().translate("Spring Boot is a framework.", "en-US", "vi-VN");

        assertEquals("Spring Boot là một framework.", result.translatedText());
        assertEquals("en", result.detectedSourceLanguage());
        assertEquals("vi", result.targetLanguage());
        assertNull(authorization);
        assertFalse(requestBody.toLowerCase().contains("api_key"));
        assertTrue(requestBody.contains("\"q\":\"Spring Boot is a framework.\""));
        assertTrue(requestBody.contains("\"source\":\"en\""));
        assertEquals(1, calls.get());
    }

    @Test
    void refusesAnyRemoteTranslationHost() {
        properties.setTranslateBaseUrl("https://libretranslate.com");

        assertFalse(provider().configured());
        var failure = assertThrows(AssistantFailure.class,
                () -> provider().translate("Private excerpt", "en", "vi"));
        assertEquals("TRANSLATION_NOT_CONFIGURED", failure.code);
        assertEquals(0, calls.get());
    }

    @Test
    void localServiceFailureReturnsSafeMessage() {
        respond(500, "{\"error\":\"raw local failure\"}");

        var failure = assertThrows(AssistantFailure.class,
                () -> provider().translate("Excerpt", "en", "vi"));

        assertEquals("TRANSLATION_UNAVAILABLE", failure.code);
        assertFalse(failure.getMessage().contains("raw local failure"));
        assertEquals(1, calls.get());
    }

    @Test
    void concurrentExcerptsWaitForTheLocalWorkerInsteadOfFailingBusy() throws Exception {
        properties.setTranslateMaxConcurrent(1);
        CountDownLatch firstEntered = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        server.createContext("/translate", exchange -> {
            int call = calls.incrementAndGet();
            if (call == 1) {
                firstEntered.countDown();
                try {
                    releaseFirst.await(2, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            byte[] bytes = "{\"translatedText\":\"Bản dịch cục bộ\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            try (var output = exchange.getResponseBody()) { output.write(bytes); }
        });
        server.start();
        var provider = provider();

        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> provider.translate("First excerpt", "en", "vi"));
            assertTrue(firstEntered.await(1, TimeUnit.SECONDS));
            var second = executor.submit(() -> provider.translate("Second excerpt", "en", "vi"));
            Thread.sleep(100);
            assertFalse(second.isDone(), "Second excerpt should wait for the local translation slot");
            releaseFirst.countDown();
            assertEquals("Bản dịch cục bộ", first.get(2, TimeUnit.SECONDS).translatedText());
            assertEquals("Bản dịch cục bộ", second.get(2, TimeUnit.SECONDS).translatedText());
            assertEquals(2, calls.get());
        }
    }
}
