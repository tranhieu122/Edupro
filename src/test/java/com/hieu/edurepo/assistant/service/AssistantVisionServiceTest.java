package com.hieu.edurepo.assistant.service;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

class AssistantVisionServiceTest {

    @Test
    void detectsValidImageFormatsAndRejectsUnsupportedPayloads() {
        byte[] pngHeader = new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
        byte[] jpegHeader = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0};
        byte[] gifHeader = new byte[]{'G', 'I', 'F', '8', '9', 'a'};
        byte[] webpHeader = new byte[]{'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'E', 'B', 'P'};
        byte[] plainText = "not an image".getBytes();

        assertEquals("image/png", AssistantVisionService.detectImageMime(pngHeader, "application/octet-stream"));
        assertEquals("image/jpeg", AssistantVisionService.detectImageMime(jpegHeader, null));
        assertEquals("image/gif", AssistantVisionService.detectImageMime(gifHeader, null));
        assertEquals("image/webp", AssistantVisionService.detectImageMime(webpHeader, null));
        assertNull(AssistantVisionService.detectImageMime(plainText, "text/plain"));
    }

    @Test
    void validatesMissingOrUnsupportedImageBeforeCallingProvider() {
        AssistantProperties props = new AssistantProperties();
        props.setEnabled(true);
        props.setOpenAiApiKey("sk-test-key");
        props.setOpenAiModel("gpt-5-nano");
        var service = new AssistantVisionService(props, null, JsonMapper.builder().build());

        var empty = new MockMultipartFile("image", "empty.png", "image/png", new byte[0]);
        AssistantFailure emptyFailure = assertThrows(AssistantFailure.class,
                () -> service.askWithImage(0, empty, "", null, null));
        assertEquals("IMAGE_REQUIRED", emptyFailure.code);

        var bad = new MockMultipartFile("image", "bad.txt", "text/plain", "hello world".getBytes());
        AssistantFailure badFailure = assertThrows(AssistantFailure.class,
                () -> service.askWithImage(0, bad, "Giải thích", null, null));
        assertEquals("IMAGE_TYPE_UNSUPPORTED", badFailure.code);
    }

    @Test
    void sendsImageWithLowReasoningBudgetAndReturnsVisibleAnswer() throws Exception {
        AtomicReference<String> requestBody = new AtomicReference<>();
        HttpServer server = mockServer(requestBody, """
                {"choices":[{"finish_reason":"stop","message":{"content":"Nội dung ảnh là bài tập Java."}}]}
                """);
        try {
            AssistantProperties props = configured(server, "gpt-5-nano");
            var service = new AssistantVisionService(props, null, JsonMapper.builder().build());
            var answer = service.askWithImage(0, png(), "", null, null);
            assertEquals("Nội dung ảnh là bài tập Java.", answer.answer());
            assertTrue(requestBody.get().contains("\"reasoning_effort\":\"low\""));
            assertTrue(requestBody.get().contains("\"max_completion_tokens\":4096"));
            assertTrue(requestBody.get().contains("\"type\":\"image_url\""));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void distinguishesExhaustedCompletionBudgetFromEmptyProviderContent() throws Exception {
        HttpServer server = mockServer(new AtomicReference<>(), """
                {"choices":[{"finish_reason":"length","message":{"content":null}}]}
                """);
        try {
            var service = new AssistantVisionService(configured(server, "gpt-5-nano"),
                    null, JsonMapper.builder().build());
            AssistantFailure failure = assertThrows(AssistantFailure.class,
                    () -> service.askWithImage(0, png(), "Giải thích", null, null));
            assertEquals("PROVIDER_TRUNCATED", failure.code);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void usesCompatibleTokenParameterForNonReasoningVisionModels() throws Exception {
        AtomicReference<String> requestBody = new AtomicReference<>();
        HttpServer server = mockServer(requestBody, """
                {"choices":[{"finish_reason":"stop","message":{"content":"Đã đọc ảnh."}}]}
                """);
        try {
            var service = new AssistantVisionService(configured(server, "gpt-4o"),
                    null, JsonMapper.builder().build());
            assertEquals("Đã đọc ảnh.", service.askWithImage(0, png(), "", null, null).answer());
            assertTrue(requestBody.get().contains("\"max_tokens\":2048"));
            assertFalse(requestBody.get().contains("max_completion_tokens"));
            assertFalse(requestBody.get().contains("reasoning_effort"));
        } finally {
            server.stop(0);
        }
    }

    private static AssistantProperties configured(HttpServer server, String model) {
        AssistantProperties props = new AssistantProperties();
        props.setEnabled(true);
        props.setOpenAiApiKey("test-key");
        props.setOpenAiModel(model);
        props.setOpenAiBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        return props;
    }

    private static MockMultipartFile png() {
        return new MockMultipartFile("image", "image.png", "image/png",
                new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A});
    }

    private static HttpServer mockServer(AtomicReference<String> requestBody, String response) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/chat/completions", exchange -> {
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (var output = exchange.getResponseBody()) {
                output.write(bytes);
            }
        });
        server.start();
        return server;
    }
}
