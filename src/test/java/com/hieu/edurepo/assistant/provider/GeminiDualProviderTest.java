package com.hieu.edurepo.assistant.provider;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.dto.AssistantData.ProviderAnswer;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class GeminiDualProviderTest {

    private final ObjectMapper json = new ObjectMapper();

    @Test
    void propertiesSelectGeminiInAutoModeAndAllowSwitchingBackToOpenAi() {
        AssistantProperties props = new AssistantProperties();
        props.setOpenAiApiKey("test-openai-key");
        props.setOpenAiModel("gpt-5-nano");
        props.setOpenAiBaseUrl("http://127.0.0.1:9001/v1");

        // Without Gemini key -> OpenAI active
        assertFalse(props.useGeminiForChat());
        assertEquals("OpenAI", props.getActiveChatProviderName());
        assertEquals("gpt-5-nano", props.getActiveChatModel());
        assertTrue(props.ready());

        // With Gemini key in auto mode -> Gemini primary + OpenAI fallback enabled
        props.setGeminiApiKey("test-gemini-key");
        props.setGeminiModel("gemini-3.5-flash-lite");
        props.setGeminiBaseUrl("http://127.0.0.1:9002/v1beta/openai");
        assertTrue(props.useGeminiForChat());
        assertTrue(props.canFallbackFromGeminiToOpenAi());
        assertEquals("Gemini", props.getActiveChatProviderName());
        assertEquals("gemini-3.5-flash-lite", props.getActiveChatModel());

        // Explicit openai override -> uses OpenAI without restriction
        props.setChatProvider("openai");
        assertFalse(props.useGeminiForChat());
        assertEquals("OpenAI", props.getActiveChatProviderName());
        assertEquals("gpt-5-nano", props.getActiveChatModel());
    }

    @Test
    void chatProviderCallsGeminiFirstAndFallsBackToOpenAiOn429RateLimit() throws Exception {
        AtomicInteger geminiCalls = new AtomicInteger();
        AtomicInteger openAiCalls = new AtomicInteger();

        HttpServer geminiServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        geminiServer.createContext("/v1beta/openai/chat/completions", exchange -> {
            geminiCalls.incrementAndGet();
            byte[] err = "{\"error\":{\"message\":\"rate limited\"}}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(429, err.length);
            exchange.getResponseBody().write(err);
            exchange.close();
        });
        geminiServer.start();

        HttpServer openAiServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        openAiServer.createContext("/v1/chat/completions", exchange -> {
            openAiCalls.incrementAndGet();
            String body = """
                    {
                      "choices": [{
                        "finish_reason": "stop",
                        "message": {
                          "content": "{\\"answer\\":\\"Fallback OpenAI OK [S1]\\",\\"status\\":\\"ANSWER\\",\\"source_numbers\\":[1]}"
                        }
                      }],
                      "usage": {"prompt_tokens": 10, "completion_tokens": 5, "total_tokens": 15}
                    }
                    """;
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        openAiServer.start();

        try {
            AssistantProperties props = new AssistantProperties();
            props.setChatProvider("auto");
            props.setGeminiApiKey("test-gemini-key");
            props.setGeminiModel("gemini-3.5-flash-lite");
            props.setGeminiBaseUrl("http://127.0.0.1:" + geminiServer.getAddress().getPort() + "/v1beta/openai");
            props.setOpenAiApiKey("test-openai-key");
            props.setOpenAiModel("gpt-5-nano");
            props.setOpenAiBaseUrl("http://127.0.0.1:" + openAiServer.getAddress().getPort() + "/v1");

            OpenAiChatProvider provider = new OpenAiChatProvider(props, json);
            ProviderAnswer answer = provider.generate("Hỏi thử", "", "[S1] Nội dung tài liệu");
            assertEquals("ANSWER", answer.status());
            assertTrue(answer.answer().contains("Fallback OpenAI OK"));
            assertEquals(1, geminiCalls.get(), "Should try free Gemini first");
            assertEquals(1, openAiCalls.get(), "Should seamlessly fall back to OpenAI on Gemini 429");
        } finally {
            geminiServer.stop(0);
            openAiServer.stop(0);
        }
    }

    @Test
    void secondGeminiKeyTakesOverOn429BeforeFallingBackToOpenAi() throws Exception {
        AtomicInteger key1Calls = new AtomicInteger();
        AtomicInteger key2Calls = new AtomicInteger();
        AtomicInteger openAiCalls = new AtomicInteger();

        HttpServer gemini = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        gemini.createContext("/v1beta/openai/chat/completions", exchange -> {
            String auth = exchange.getRequestHeaders().getFirst("Authorization");
            boolean first = "Bearer test-gemini-key-1".equals(auth);
            (first ? key1Calls : key2Calls).incrementAndGet();
            String body = first
                    ? "{\"error\":{\"message\":\"rate limited\"}}"
                    : "{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"content\":\"{\\\"answer\\\":\\\"Key2 OK [S1]\\\",\\\"status\\\":\\\"ANSWER\\\",\\\"source_numbers\\\":[1]}\"}}],\"usage\":{\"prompt_tokens\":5,\"completion_tokens\":3,\"total_tokens\":8}}";
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(first ? 429 : 200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        gemini.start();

        HttpServer openAi = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        openAi.createContext("/v1/chat/completions", exchange -> {
            openAiCalls.incrementAndGet();
            exchange.sendResponseHeaders(500, -1);
            exchange.close();
        });
        openAi.start();

        try {
            AssistantProperties props = new AssistantProperties();
            props.setChatProvider("auto");
            props.setGeminiApiKey("test-gemini-key-1");
            props.setGeminiApiKeys("test-gemini-key-2, test-gemini-key-1");
            props.setGeminiModel("gemini-3.5-flash-lite");
            props.setGeminiBaseUrl("http://127.0.0.1:" + gemini.getAddress().getPort() + "/v1beta/openai");
            props.setOpenAiApiKey("test-openai-key");
            props.setOpenAiBaseUrl("http://127.0.0.1:" + openAi.getAddress().getPort() + "/v1");

            assertEquals(List.of("test-gemini-key-1", "test-gemini-key-2"), props.getGeminiKeyPool());

            OpenAiChatProvider provider = new OpenAiChatProvider(props, json);
            ProviderAnswer answer = provider.generate("Hỏi thử", "", "[S1] Nội dung");
            assertTrue(answer.answer().contains("Key2 OK"));
            assertEquals(1, key1Calls.get());
            assertEquals(1, key2Calls.get());
            assertEquals(0, openAiCalls.get(), "OpenAI must not be touched while another Gemini key is available");

            // key1 is cooling down: the next request goes straight to key2
            provider.generate("Hỏi tiếp", "", "[S1] Nội dung");
            assertEquals(1, key1Calls.get());
            assertEquals(2, key2Calls.get());
        } finally {
            gemini.stop(0);
            openAi.stop(0);
        }
    }

    @Test
    void streamingCallsGeminiDirectlyAndEmitsDeltas() throws Exception {
        HttpServer geminiServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        geminiServer.createContext("/v1beta/openai/chat/completions", exchange -> {
            String sse = "data: {\"choices\":[{\"delta\":{\"content\":\"Xin chào từ Gemini\"}}]}\n\n"
                    + "data: {\"choices\":[{\"delta\":{\"content\":\" [S1]\"}}],\"usage\":{\"prompt_tokens\":8,\"completion_tokens\":6}}\n\n"
                    + "data: [DONE]\n\n";
            byte[] bytes = sse.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        geminiServer.start();

        try {
            AssistantProperties props = new AssistantProperties();
            props.setChatProvider("auto");
            props.setGeminiApiKey("test-gemini-key");
            props.setGeminiModel("gemini-3.5-flash-lite");
            props.setGeminiBaseUrl("http://127.0.0.1:" + geminiServer.getAddress().getPort() + "/v1beta/openai");

            OpenAiChatProvider provider = new OpenAiChatProvider(props, json);
            List<String> chunks = new ArrayList<>();
            ProviderAnswer ans = provider.generateStreaming("Chào", "", "[S1] EduRepo", null, chunks::add, () -> false);
            assertEquals("ANSWER", ans.status());
            assertTrue(ans.answer().contains("Xin chào từ Gemini"));
            assertFalse(chunks.isEmpty());
        } finally {
            geminiServer.stop(0);
        }
    }
}
