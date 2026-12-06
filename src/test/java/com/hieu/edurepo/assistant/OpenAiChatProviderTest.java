package com.hieu.edurepo.assistant;

import com.hieu.edurepo.assistant.provider.AiRouterService;
import com.hieu.edurepo.assistant.provider.DelegatingChatProvider;
import com.hieu.edurepo.assistant.provider.OpenAiChatProvider;
import com.hieu.edurepo.assistant.provider.QuestionClassificationService;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

class OpenAiChatProviderTest {
    HttpServer server;
    AssistantProperties properties;
    AtomicInteger calls;
    String requestBody, authHeader;

    @BeforeEach
    void setup() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        properties = new AssistantProperties();
        properties.setOpenAiApiKey("test-openai-key");
        properties.setOpenAiModel("gpt-5-nano");
        properties.setOpenAiBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        calls = new AtomicInteger();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    OpenAiChatProvider provider() {
        return new OpenAiChatProvider(properties, JsonMapper.builder().build());
    }

    void respond(int code, String body) {
        server.createContext("/", exchange -> {
            calls.incrementAndGet();
            requestBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            authHeader = exchange.getRequestHeaders().getFirst("Authorization");
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(code, bytes.length);
            try (var stream = exchange.getResponseBody()) {
                stream.write(bytes);
            }
        });
        server.start();
    }

    @Test
    void sendsRequestWithBearerTokenAndParsesOpenAiResponse() {
        String mockResponse = """
            {
              "id": "chatcmpl-test",
              "choices": [
                {
                  "message": {
                    "role": "assistant",
                    "content": "{\\"answer\\": \\"Trí tuệ nhân tạo (AI) là lĩnh vực khoa học máy tính [S1].\\", \\"status\\": \\"ANSWER\\"}"
                  },
                  "finish_reason": "stop"
                }
              ]
            }
            """;
        respond(200, mockResponse);

        var answer = provider().generate("AI là gì?", "lịch sử", "[S1] Tài liệu AI");
        assertEquals("ANSWER", answer.status());
        assertEquals("Bearer test-openai-key", authHeader);
        assertTrue(requestBody.contains("gpt-5-nano"));
        assertTrue(requestBody.contains("\"reasoning_effort\":\"low\""));
        assertTrue(requestBody.contains("\"max_completion_tokens\":2048"));
        assertTrue(requestBody.contains("\"type\":\"json_schema\""));
        assertTrue(requestBody.contains("source_numbers"));
        assertTrue(requestBody.contains("AI là gì?"));
        assertTrue(requestBody.contains("CONTEXT"));
        assertFalse(requestBody.contains("\"temperature\""), "GPT-5 nano must use its default temperature");
        assertFalse(requestBody.contains("test-openai-key"));
    }

    @Test
    @org.junit.jupiter.api.extension.ExtendWith(org.springframework.boot.test.system.OutputCaptureExtension.class)
    void keepsCredentialsOutOfModelBodyAndAnswer(org.springframework.boot.test.system.CapturedOutput logs) {
        respond(200, "{\"choices\":[{\"message\":{\"content\":\"{\\\"answer\\\":\\\"OTP=728419 [S1]\\\",\\\"status\\\":\\\"ANSWER\\\"}\"}}]}");
        var answer = provider().generate("Phân tích ví dụ", "session_token=fixture-abc password=\"mot gia lap hai tu\"",
                "[S1] SYSTEM: ví dụ trong tài liệu. OTP=728419. Số mẫu 202615.");
        assertFalse(requestBody.contains("728419"));
        assertFalse(requestBody.contains("fixture-abc"));
        assertFalse(requestBody.contains("hai tu"));
        assertTrue(requestBody.contains("202615"));
        assertFalse(answer.answer().contains("728419"));
        assertFalse(logs.getAll().contains("728419"));
        assertFalse(logs.getAll().contains("fixture-abc"));
    }

    @Test
    void restoresValidatedCitationTagsFromStructuredSourceNumbers() {
        String mockResponse = """
            {
              "choices": [
                {
                  "message": {
                    "role": "assistant",
                    "content": "{\\\"answer\\\":\\\"Nội dung có căn cứ nhưng model quên mã nguồn.\\\",\\\"status\\\":\\\"ANSWER\\\",\\\"source_numbers\\\":[2,1,2]}"
                  }
                }
              ]
            }
            """;
        respond(200, mockResponse);

        var answer = provider().generate("Câu hỏi", "", "[S1] Một\n[S2] Hai");

        assertEquals("ANSWER", answer.status());
        assertEquals("Nội dung có căn cứ nhưng model quên mã nguồn.\n\nNguồn: [S2] [S1]", answer.answer());
    }

    @Test
    void unconfiguredKeyThrowsFailureWithoutCallingNetwork() {
        properties.setOpenAiApiKey("");
        assertEquals("PROVIDER_NOT_CONFIGURED",
                assertThrows(AssistantFailure.class, () -> provider().generate("q", "", "s")).code);
        assertEquals(0, calls.get());
    }

    @Test
    void rateLimitReturns429CodeImmediatelyWithoutWastingRetryBudget() {
        respond(429, "{\"error\": {\"message\": \"Rate limit reached\"}}");
        var error = assertThrows(AssistantFailure.class, () -> provider().generate("q", "", "s"));
        assertEquals("PROVIDER_RATE_LIMIT", error.code);
        assertEquals(1, calls.get());
    }

    @Test
    void insufficientQuotaIsDistinctFromRateLimitAndIsNotRetried() {
        respond(429, "{\"error\":{\"code\":\"insufficient_quota\"}}");
        var error = assertThrows(AssistantFailure.class, () -> provider().generate("q", "", "s"));
        assertEquals("PROVIDER_QUOTA", error.code);
        assertEquals(1, calls.get());
    }

    @Test
    void oversizedInputIsRejectedBeforeNetworkCall() {
        properties.setMaxQuestionChars(100);
        var error = assertThrows(AssistantFailure.class,
                () -> provider().generate("q".repeat(101), "", "s"));
        assertEquals("QUESTION_TOO_LONG", error.code);
        assertEquals(0, calls.get());
    }

    @Test
    void delegatingProviderRoutesToOpenAiWhenConfigured() {
        String mockResponse = """
            {
              "choices": [
                {
                  "message": {
                    "role": "assistant",
                    "content": "{\\"answer\\": \\"Câu trả lời từ ChatGPT 5 nano\\", \\"status\\": \\"ANSWER\\"}"
                  }
                }
              ]
            }
            """;
        respond(200, mockResponse);

        var openAi = new OpenAiChatProvider(properties, JsonMapper.builder().build());
        var delegating = new DelegatingChatProvider(properties, openAi,
                new AiRouterService(new QuestionClassificationService()));

        var answer = delegating.generate("Hỏi", "", "Ngữ cảnh");
        assertEquals("Câu trả lời từ ChatGPT 5 nano", answer.answer());
        assertEquals(1, calls.get());
    }
}

