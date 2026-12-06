package com.hieu.edurepo.assistant;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.mcp.AssistantToolRegistry;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.assistant.provider.*;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class OpenAiQueryRewriteProviderTest {
    HttpServer server;
    final AssistantProperties properties = new AssistantProperties();
    final AtomicInteger calls = new AtomicInteger();
    final AssistantToolRegistry tools = mock(AssistantToolRegistry.class);
    String body;
    @BeforeEach void setup() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        properties.setOpenAiBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        properties.setOpenAiApiKey("test-openai-key");
        properties.setRetryBackoffMillis(0);
    }
    @AfterEach void close() { server.stop(0); }
    OpenAiChatProvider provider() { return new OpenAiChatProvider(properties, JsonMapper.builder().build(), tools); }
    void respond(int status, String response) {
        server.createContext("/chat/completions", exchange -> {
            calls.incrementAndGet(); body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            var bytes = response.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            try (var stream = exchange.getResponseBody()) { stream.write(bytes); }
        });
        server.start();
    }
    String envelope(String content) {
        return JsonMapper.builder().build().writeValueAsString(Map.of("choices", List.of(Map.of("finish_reason", "stop",
                "message", Map.of("role", "assistant", "content", content))),
                "usage", Map.of("prompt_tokens", 80, "completion_tokens", 20)));
    }
    @Test void usesExistingModelStrictSchemaAndNoTools() {
        String result = QueryRewriteServiceTest.json("Spring Boot là gì?");
        respond(200, envelope(result));
        try (var _ = AssistantWorkflowBudget.open(properties)) {
            assertEquals(result, provider().rewriteQuery("sring bôt dung lam gi vay?"));
            assertEquals(1, AssistantWorkflowBudget.currentOrNew(properties).calls());
        }
        var json = JsonMapper.builder().build().readTree(body);
        assertEquals(properties.getOpenAiModel(), json.get("model").asString());
        assertEquals("json_schema", json.path("response_format").path("type").asString());
        assertTrue(json.path("response_format").path("json_schema").path("strict").asBoolean());
        assertFalse(json.has("tools")); assertFalse(json.has("tool_choice"));
        assertFalse(body.contains("test-openai-key"));
        assertTrue(json.path("messages").path(1).path("content").asString().contains("original_question"));
        verifyNoInteractions(tools);
    }
    @Test void retriesAreBoundedAndShareInputAndCallBudget() {
        respond(503, "{}");
        try (var _ = AssistantWorkflowBudget.open(properties)) {
            assertThrows(AssistantFailure.class, () -> provider().rewriteQuery("framework hoạt động thế nào?"));
            assertEquals(2, calls.get());
            assertEquals(2, AssistantWorkflowBudget.currentOrNew(properties).calls());
        }
    }
    @Test void reservedGenerationPreventsRetryFromSpendingItsLastCall() {
        respond(503, "{}");
        try (var _ = AssistantWorkflowBudget.open(properties)) {
            var budget = AssistantWorkflowBudget.currentOrNew(properties);
            budget.reserve("initial embedding", Duration.ofSeconds(1));
            try (var _ = budget.hold(2, 1000, Duration.ofSeconds(10))) {
                assertThrows(AssistantFailure.class, () -> provider().rewriteQuery("framework hoạt động thế nào?"));
            }
            assertEquals(1, calls.get());
            budget.reserve("generation", Duration.ofSeconds(1));
            budget.reserve("citation repair", Duration.ofSeconds(1));
            assertEquals(4, budget.calls());
        }
    }
    @ParameterizedTest @ValueSource(ints = {401, 403, 429})
    void authAndRateLimitDoNotRetry(int status) {
        respond(status, "{}");
        assertThrows(AssistantFailure.class, () -> provider().rewriteQuery("framework hoạt động thế nào?"));
        assertEquals(1, calls.get());
    }
    @Test void truncatedOrOversizedModelOutputIsRejected() {
        respond(200, envelope("x".repeat(5001)));
        assertEquals("PROVIDER_INVALID_RESPONSE", assertThrows(AssistantFailure.class,
                () -> provider().rewriteQuery("framework hoạt động thế nào?")).code);
        assertEquals(1, calls.get());
    }
    @Test void interruptedRequestNeverSendsHttp() {
        respond(200, envelope(QueryRewriteServiceTest.json("Spring Boot là gì?")));
        Thread.currentThread().interrupt();
        try { assertThrows(AssistantFailure.class, () -> provider().rewriteQuery("framework hoạt động thế nào?")); }
        finally { Thread.interrupted(); }
        assertEquals(0, calls.get());
    }
}
