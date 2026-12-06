package com.hieu.edurepo.assistant.provider;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.assistant.retrieval.AssistantMonitoringService;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

class OpenAiChatStreamingTest {

    @Test
    @DisplayName("OpenAiChatProvider.generateStreaming truyền phát token SSE thực tế và ghi nhận TTFT metrics")
    void streamsRealTokenDeltasAndRecordsTtftMetrics() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream; charset=utf-8");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                String[] chunks = {
                        "data: {\"choices\":[{\"delta\":{\"content\":\"Spring Boot \"}}]}\n\n",
                        "data: {\"choices\":[{\"delta\":{\"content\":\"hỗ trợ streaming [S1].\"}}]}\n\n",
                        "data: {\"choices\":[],\"usage\":{\"prompt_tokens\":120,\"completion_tokens\":25,\"total_tokens\":145}}\n\n",
                        "data: [DONE]\n\n"
                };
                for (String chunk : chunks) {
                    out.write(chunk.getBytes(StandardCharsets.UTF_8));
                    out.flush();
                }
            }
        });
        server.start();
        try {
            AssistantProperties props = new AssistantProperties();
            props.setEnabled(true);
            props.setOpenAiApiKey("sk-test-local-only");
            props.setOpenAiModel("gpt-5-nano");
            props.setOpenAiBaseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1");

            SimpleMeterRegistry registry = new SimpleMeterRegistry();
            AssistantMonitoringService monitoring = new AssistantMonitoringService(registry);
            OpenAiChatProvider provider = new OpenAiChatProvider(props, new ObjectMapper(), null, monitoring, null);

            List<String> receivedDeltas = new ArrayList<>();
            var result = provider.generateStreaming(
                    "Spring Boot là gì?", "", "[S1] Spring Boot là framework Java.", 1L,
                    receivedDeltas::add, () -> false);

            assertEquals("ANSWER", result.status());
            assertEquals("Spring Boot hỗ trợ streaming [S1].", result.answer());
            assertTrue(receivedDeltas.size() >= 2, "Expected multiple real-time delta chunks, got " + receivedDeltas);
            assertEquals("Spring Boot hỗ trợ streaming [S1].", String.join("", receivedDeltas));

            var ttftTimer = registry.find("edurepo.assistant.stream.ttft").timer();
            assertNotNull(ttftTimer, "TTFT Micrometer timer must be recorded");
            assertEquals(1L, ttftTimer.count());
            var completedCounter = registry.find("edurepo.assistant.stream.requests")
                    .tag("outcome", "COMPLETED").counter();
            assertNotNull(completedCounter);
            assertEquals(1.0, completedCounter.count());
        } finally {
            server.stop(0);
        }
    }

    @Test
    @DisplayName("Hủy giữa luồng streaming dừng ngay với mã CANCELLED và không retry")
    void cancellingMidStreamAbortsCleanlyWithoutRetry() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream; charset=utf-8");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write("data: {\"choices\":[{\"delta\":{\"content\":\"Đoạn 1 đang trả lời \"}}]}\n\n".getBytes(StandardCharsets.UTF_8));
                out.flush();
                out.write("data: {\"choices\":[{\"delta\":{\"content\":\"Đoạn 2 phải bị hủy\"}}]}\n\n".getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
        });
        server.start();
        try {
            AssistantProperties props = new AssistantProperties();
            props.setEnabled(true);
            props.setOpenAiApiKey("sk-test-local-only");
            props.setOpenAiModel("gpt-5-nano");
            props.setOpenAiBaseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1");

            SimpleMeterRegistry registry = new SimpleMeterRegistry();
            OpenAiChatProvider provider = new OpenAiChatProvider(props, new ObjectMapper(), null,
                    new AssistantMonitoringService(registry), null);

            AtomicBoolean cancelled = new AtomicBoolean(false);
            AssistantFailure ex = assertThrows(AssistantFailure.class, () ->
                    provider.generateStreaming("Test cancel", "", "[S1] Context", 1L,
                            delta -> cancelled.set(true), cancelled::get));
            assertEquals("CANCELLED", ex.code);
            assertEquals(499, ex.status);
        } finally {
            server.stop(0);
        }
    }
}
