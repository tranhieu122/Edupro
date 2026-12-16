package com.hieu.edurepo.assistant.service;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.config.WebSearchProperties;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.entity.Role;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.repository.UserRepository;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class WebSearchBenchmarkAndOptimizationTest {

    private static final ObjectMapper JSON = JsonMapper.builder().build();

    @Test
    void oneInitialQueryCanAddSupplementalEvidence() throws Exception {
        AtomicInteger searches = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/responses", exchange -> {
            JsonNode request = JSON.readTree(exchange.getRequestBody().readAllBytes());
            String format = request.path("text").path("format").path("name").asString("");
            if ("research_plan".equals(format)) {
                sendJson(exchange, 200, wrapOutputText("""
                        {"goal":"So sánh công nghệ","topics":["Java"],"queries":["Java official guide"],
                        "sourceTypes":["docs"],"languages":["en"],"answerOutline":"So sánh",
                        "learnerProfile":"Sinh viên","knowledgeMap":"Java","assumptions":[],"timeBudget":""}
                        """));
            } else if ("research_gap".equals(format)) {
                sendJson(exchange, 200, wrapOutputText(
                        "{\"needMore\":true,\"query\":\"Spring official guide\",\"reason\":\"Thiếu nguồn\"}"));
            } else if (!request.path("tools").isEmpty()) {
                int n = searches.incrementAndGet();
                String url = "https://docs.example.org/guide-" + n;
                String answer = "Tài liệu chính thức [1]";
                String payload = """
                        {"output":[{"type":"message","content":[{"type":"output_text","text":%s,
                        "annotations":[{"type":"url_citation","start_index":%d,"end_index":%d,
                        "title":"Official Guide %d","url":"%s"}]}]}]}
                        """.formatted(JSON.writeValueAsString(answer), answer.indexOf("[1]"),
                        answer.indexOf("[1]") + 3, n, url);
                sendJson(exchange, 200, payload);
            } else {
                sendJson(exchange, 200, wrapOutputText("{\"answer\":\"Đọc [W1] và [W2].\"}"));
            }
        });
        server.start();
        try {
            UserRepository users = mock(UserRepository.class);
            when(users.findById(1L)).thenReturn(Optional.of(adminUser(1L)));
            AssistantProperties assistant = new AssistantProperties();
            assistant.setOpenAiApiKey("test-key-local");
            assistant.setOpenAiBaseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1");
            WebSearchProperties web = new WebSearchProperties();
            web.setModel("test-model");
            var metrics = new WebSearchMetrics(new SimpleMeterRegistry(), web);
            var service = new AdminWebResearchService(users, assistant, web,
                    new WebSearchCacheService(web, metrics), new WebSearchResilience(web), metrics, JSON);

            var result = service.search(1L, "So sánh Java và Spring Boot cho học tập",
                    List.of(), ResearchIntent.Depth.STANDARD);

            assertEquals(2, searches.get());
            assertEquals(2, result.resources().size());
            assertTrue(result.answer().contains("guide-2"));
        } finally {
            server.stop(0);
        }
    }

    private static final List<String> SIMPLE_QUESTIONS = List.of(
            "Spring Boot là gì?",
            "Java có phiên bản LTS nào?",
            "Trang chủ chính thức của Python ở đâu?",
            "Maven Wrapper dùng để làm gì?",
            "Thymeleaf là gì?",
            "MySQL InnoDB là gì?",
            "Flyway migration là gì?",
            "Caffeine cache trong Java là gì?",
            "Micrometer Prometheus dùng để làm gì?",
            "Virtual Threads trong Java 21 là gì?",
            "REST API và SSE khác nhau ở điểm nào cơ bản?",
            "Git status dùng để làm gì?",
            "PostgreSQL và MySQL đều là gì?",
            "Docker Compose dùng để làm gì?",
            "OpenAI Responses API là gì?"
    );

    private static final List<String> BALANCED_QUESTIONS = List.of(
            "Gợi ý sách và khóa học Java Backend cho người đi làm",
            "So sánh Spring Boot và Django cho dự án web",
            "Lập lộ trình học Python từ cơ bản đến nâng cao",
            "Gợi ý tài liệu học cấu trúc dữ liệu và giải thuật bằng Java",
            "So sánh REST API và GraphQL khi xây dựng hệ thống học liệu",
            "Đề xuất khóa học Machine Learning với Python",
            "So sánh Caffeine Cache và Redis cho ứng dụng Spring Boot",
            "Gợi ý sách thiết kế hệ thống phân tán và microservices",
            "Lộ trình trở thành AI Engineer trong 9 tháng",
            "So sánh MySQL và PostgreSQL cho hệ thống quản lý tài liệu",
            "Gợi ý khóa học Spring Security và OAuth2",
            "So sánh PyTorch và TensorFlow cho người mới học AI",
            "Đề xuất tài liệu ôn tập SQL và tối ưu truy vấn",
            "So sánh Docker và Kubernetes ở mức nhập môn",
            "Lộ trình học Java Dev backend với Spring Boot"
    );

    private static final List<String> DEEP_QUESTIONS = List.of(
            "Nghiên cứu sâu các kiến trúc RAG hiện đại và đánh giá ưu nhược điểm",
            "Tổng hợp nghiên cứu chuyên sâu về Hybrid Search và Reranking",
            "Phân tích toàn diện kiến trúc LLM Agent với Tool Calling và MCP",
            "Nghiên cứu sâu về tối ưu độ trễ TTFT và Streaming trong hệ thống AI",
            "Phân tích chi tiết các kỹ thuật phòng chống Prompt Injection cho Web RAG",
            "Nghiên cứu sâu về Vector Database HNSW và Quantization",
            "Tổng hợp toàn diện các chiến lược Caching và Cache Stampede Protection",
            "Phân tích kiến trúc Fault Tolerance với Circuit Breaker và Bulkhead",
            "Nghiên cứu sâu về đánh giá chất lượng câu trả lời RAG với faithfulness",
            "Phân tích toàn diện kiến trúc hệ thống tìm kiếm học liệu đa ngôn ngữ"
    );

    @Test
    void benchmark40QuestionsBeforeAndAfterOptimization() throws Exception {
        assertEquals(40, SIMPLE_QUESTIONS.size() + BALANCED_QUESTIONS.size() + DEEP_QUESTIONS.size());

        AtomicInteger serverMode = new AtomicInteger(0); // 0 = baseline-like slow, 1 = optimized
        AtomicInteger upstreamCalls = new AtomicInteger(0);

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/responses", exchange -> {
            upstreamCalls.incrementAndGet();
            byte[] reqBytes = exchange.getRequestBody().readAllBytes();
            JsonNode req = JSON.readTree(reqBytes);
            boolean isStream = req.path("stream").asBoolean(false);
            String formatName = req.path("text").path("format").path("name").asString("");
            boolean hasWebTool = !req.path("tools").isEmpty();

            try {
                if ("research_plan".equals(formatName)) {
                    Thread.sleep(45);
                    String resp = wrapOutputText("""
                            {"goal":"Học tập hiệu quả","topics":["Nền tảng","Thực hành","Tối ưu"],
                             "queries":["Java Spring Boot official docs","Java backend roadmap course","Spring Boot best practices"],
                             "sourceTypes":["docs","course"],"languages":["vi","en"],
                             "answerOutline":"Tổng quan và nguồn chính thức","learnerProfile":"Người học CNTT",
                             "knowledgeMap":"Cơ bản -> Nâng cao","assumptions":[],"timeBudget":""}""");
                    sendJson(exchange, 200, resp);
                } else if ("research_gap".equals(formatName)) {
                    Thread.sleep(35);
                    sendJson(exchange, 200, wrapOutputText("{\"needMore\":false,\"query\":\"\",\"reason\":\"Đủ nguồn\"}"));
                } else if (hasWebTool) {
                    String ctxSize = req.path("tools").get(0).path("search_context_size").asString("medium");
                    Thread.sleep("low".equals(ctxSize) ? 45 : "high".equals(ctxSize) ? 90 : 65);
                    String query = req.path("input").asString("query");
                    String tag = Integer.toHexString(query.hashCode());
                    String url1 = "https://docs.oracle.com/en/java/" + tag;
                    String url2 = "https://spring.io/guides/" + tag;
                    String text = "Tài liệu chính thức hướng dẫn chi tiết [1] và thực hành [2].";
                    int s1 = text.indexOf("[1]");
                    int s2 = text.indexOf("[2]");
                    String payload = """
                            {"output":[{"type":"message","content":[{"type":"output_text","text":%s,
                              "annotations":[
                                {"type":"url_citation","start_index":%d,"end_index":%d,"title":"Official Docs %s","url":"%s"},
                                {"type":"url_citation","start_index":%d,"end_index":%d,"title":"Spring Guide %s","url":"%s"}
                              ]}]}],
                             "usage":{"input_tokens":320,"output_tokens":180},
                             "tool_usage":{"web_search":{"num_requests":1}}}
                            """.formatted(JSON.writeValueAsString(text), s1, s1 + 3, tag, url1, s2, s2 + 3, tag, url2);
                    sendJson(exchange, 200, payload);
                } else if (isStream) {
                    Thread.sleep(15); // Fast TTFT!
                    exchange.getResponseHeaders().add("Content-Type", "text/event-stream; charset=utf-8");
                    exchange.sendResponseHeaders(200, 0);
                    try (OutputStream os = exchange.getResponseBody()) {
                        String[] chunks = {
                                "Đây là phần tổng hợp ngắn gọn ",
                                "dựa trên tài liệu chính thức [W1]. ",
                                "Bạn có thể đối chiếu thêm tại [W2]."
                        };
                        for (String c : chunks) {
                            String ev = "event: response.output_text.delta\ndata: "
                                    + JSON.writeValueAsString(Map.of("type", "response.output_text.delta", "delta", c))
                                    + "\n\n";
                            os.write(ev.getBytes(StandardCharsets.UTF_8));
                            os.flush();
                            Thread.sleep(12);
                        }
                        String done = "event: response.completed\ndata: "
                                + JSON.writeValueAsString(Map.of("type", "response.completed",
                                "response", Map.of("usage", Map.of("input_tokens", 420, "output_tokens", 160))))
                                + "\n\n";
                        os.write(done.getBytes(StandardCharsets.UTF_8));
                        os.flush();
                    }
                } else {
                    Thread.sleep(75);
                    String ans = JSON.writeValueAsString(Map.of("answer", "Tổng hợp chi tiết từ [W1] và [W2]."));
                    sendJson(exchange, 200, wrapOutputText(ans));
                }
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
            }
        });
        server.start();

        try {
            UserRepository users = mock(UserRepository.class);
            User admin = adminUser(1L);
            when(users.findById(1L)).thenReturn(Optional.of(admin));

            AssistantProperties assistantProps = new AssistantProperties();
            assistantProps.setOpenAiApiKey("test-key-local");
            assistantProps.setOpenAiBaseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1");

            // 1. Baseline config (simulates legacy: planning allowed on all, non-streaming, no cache reuse)
            WebSearchProperties baselineProps = new WebSearchProperties();
            baselineProps.setModel("gpt-5-nano");
            baselineProps.getFast().setAllowPlanning(true);
            baselineProps.getFast().setSearchContextSize("medium");
            baselineProps.getFast().setMaxGapRounds(1);
            SimpleMeterRegistry baselineReg = new SimpleMeterRegistry();
            WebSearchMetrics baselineMetrics = new WebSearchMetrics(baselineReg, baselineProps);
            WebSearchCacheService baselineNoCache = new WebSearchCacheService(baselineProps, baselineMetrics) {
                @Override
                public AdminWebResearchService.Result getOrLoadSearch(String key, boolean cacheable,
                        AdaptiveWebSearchRouter.CacheTier tier, java.util.function.Supplier<AdminWebResearchService.Result> loader) {
                    return loader.get();
                }
                @Override
                public <T> T getOrLoadPlan(String key, java.util.function.Supplier<T> loader) {
                    return loader.get();
                }
            };
            var baselineService = new AdminWebResearchService(users, assistantProps, baselineProps,
                    baselineNoCache, new WebSearchResilience(baselineProps), baselineMetrics, JSON);

            List<Long> baseSimpleMs = new ArrayList<>();
            for (String q : SIMPLE_QUESTIONS) {
                long t0 = System.nanoTime();
                var res = baselineService.search(1L, q, List.of(), ResearchIntent.Depth.STANDARD); // legacy non-fast routing
                baseSimpleMs.add(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0));
                assertFalse(res.resources().isEmpty());
            }
            for (String q : BALANCED_QUESTIONS) {
                var res = baselineService.search(1L, q, List.of(), ResearchIntent.Depth.STANDARD);
                assertFalse(res.resources().isEmpty());
            }
            for (String q : DEEP_QUESTIONS) {
                var res = baselineService.search(1L, q, List.of(), ResearchIntent.Depth.DEEP);
                assertFalse(res.resources().isEmpty());
            }
            Map<String, Object> baselineSnap = baselineMetrics.snapshot();

            // 2. Optimized config (Adaptive FAST/BALANCED/DEEP + Caffeine Cache + Parallel + Streaming)
            serverMode.set(1);
            WebSearchProperties optProps = new WebSearchProperties();
            optProps.setModel("gpt-5-nano");
            SimpleMeterRegistry optReg = new SimpleMeterRegistry();
            WebSearchMetrics optMetrics = new WebSearchMetrics(optReg, optProps);
            WebSearchCacheService optCache = new WebSearchCacheService(optProps, optMetrics);
            var optService = new AdminWebResearchService(users, assistantProps, optProps,
                    optCache, new WebSearchResilience(optProps), optMetrics, JSON);

            // Cold cache pass (with streaming listener)
            List<Long> optColdSimpleMs = new ArrayList<>();
            for (String q : SIMPLE_QUESTIONS) {
                long t0 = System.nanoTime();
                var decision = ResearchIntent.classify(q, "WEB");
                var res = optService.searchStreaming(1L, q, null, decision.depth(), AdminWebResearchService.StreamListener.noop());
                optColdSimpleMs.add(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0));
                assertFalse(res.resources().isEmpty());
            }
            for (String q : BALANCED_QUESTIONS) {
                var decision = ResearchIntent.classify(q, "WEB");
                var res = optService.searchStreaming(1L, q, null, decision.depth(), new CollectingListener());
                assertFalse(res.resources().isEmpty());
            }
            for (String q : DEEP_QUESTIONS) {
                var decision = ResearchIntent.classify(q, "WEB");
                var res = optService.searchStreaming(1L, q, null, decision.depth(), new CollectingListener());
                assertFalse(res.resources().isEmpty());
            }
            Map<String, Object> optColdSnap = optMetrics.snapshot();

            // Warm cache pass (same 40 questions)
            List<Long> optWarmSimpleMs = new ArrayList<>();
            for (String q : SIMPLE_QUESTIONS) {
                long t0 = System.nanoTime();
                var decision = ResearchIntent.classify(q, "WEB");
                var res = optService.searchStreaming(1L, q, null, decision.depth(), new CollectingListener());
                optWarmSimpleMs.add(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0));
                assertFalse(res.resources().isEmpty());
            }
            for (String q : BALANCED_QUESTIONS) {
                var decision = ResearchIntent.classify(q, "WEB");
                optService.searchStreaming(1L, q, null, decision.depth(), new CollectingListener());
            }
            for (String q : DEEP_QUESTIONS) {
                var decision = ResearchIntent.classify(q, "WEB");
                optService.searchStreaming(1L, q, null, decision.depth(), new CollectingListener());
            }
            Map<String, Object> optWarmSnap = optMetrics.snapshot();

            double baseSimpleMean = baseSimpleMs.stream().mapToLong(Long::longValue).average().orElse(0);
            double optColdSimpleMean = optColdSimpleMs.stream().mapToLong(Long::longValue).average().orElse(0);
            double optWarmSimpleMean = optWarmSimpleMs.stream().mapToLong(Long::longValue).average().orElse(0);

            System.out.println("=== 40-QUESTION BENCHMARK SUMMARY ===");
            System.out.println("BASELINE_SNAP=" + baselineSnap);
            System.out.println("OPT_COLD_SNAP=" + optColdSnap);
            System.out.println("OPT_WARM_SNAP=" + optWarmSnap);
            System.out.printf("SIMPLE_MEAN_MS: baseline=%.1f cold=%.1f warm=%.1f%n",
                    baseSimpleMean, optColdSimpleMean, optWarmSimpleMean);

            assertTrue(optColdSimpleMean < baseSimpleMean * 0.80,
                    "Simple questions cold latency must drop >=20%: base=" + baseSimpleMean + " cold=" + optColdSimpleMean);
            assertTrue(optWarmSimpleMean < optColdSimpleMean,
                    "Warm cache must be faster than cold cache");
            assertTrue(((Number) optColdSnap.get("openAiCalls")).longValue()
                    < ((Number) baselineSnap.get("openAiCalls")).longValue(),
                    "Optimized must make fewer OpenAI calls than baseline");
            assertTrue(((Number) optWarmSnap.get("cacheHitRatePercent")).longValue() >= 40,
                    "Warm cache hit rate must be >= 40%");
            assertTrue(((Number) optWarmSnap.get("meanTtftMs")).longValue()
                    < ((Number) baselineSnap.get("meanLatencyMs")).longValue(),
                    "Streaming TTFT must be faster than baseline total latency");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void enforcesAdminOnlyRbacAndRejectsNonAdminRoles() {
        UserRepository users = mock(UserRepository.class);
        for (RoleName roleName : List.of(RoleName.USER, RoleName.SUBMITTER, RoleName.REVIEWER)) {
            User actor = new User();
            actor.setId(99L);
            actor.setEnabled(true);
            actor.setRoles(Set.of(new Role(roleName)));
            when(users.findById(99L)).thenReturn(Optional.of(actor));

            var service = new AdminWebResearchService(users, new AssistantProperties(), JSON);
            assertFalse(service.availableTo(99L), roleName + " must not have web search access");
            AssistantFailure err = assertThrows(AssistantFailure.class, () -> service.search(99L, "Java docs"));
            assertEquals(403, err.status);
            assertEquals("ACCESS_DENIED", err.code);
        }
    }

    @Test
    void tripsCircuitBreakerOnConsecutiveUpstreamErrors() throws Exception {
        AtomicInteger hits = new AtomicInteger(0);
        HttpServer failingServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        failingServer.createContext("/v1/responses", exchange -> {
            hits.incrementAndGet();
            exchange.sendResponseHeaders(500, -1);
            exchange.close();
        });
        failingServer.start();
        try {
            UserRepository users = mock(UserRepository.class);
            when(users.findById(1L)).thenReturn(Optional.of(adminUser(1L)));
            AssistantProperties props = new AssistantProperties();
            props.setOpenAiApiKey("test-key");
            props.setOpenAiBaseUrl("http://127.0.0.1:" + failingServer.getAddress().getPort() + "/v1");

            WebSearchProperties webProps = new WebSearchProperties();
            webProps.setCircuitBreakerFailureThreshold(2);
            webProps.setCircuitBreakerOpenSeconds(30);
            var resilience = new WebSearchResilience(webProps);
            var service = new AdminWebResearchService(users, props, webProps,
                    new WebSearchCacheService(webProps, WebSearchMetrics.noop()), resilience, WebSearchMetrics.noop(), JSON);

            assertThrows(AssistantFailure.class, () -> service.search(1L, "Spring Boot là gì?"));
            assertTrue(resilience.isCircuitOpen(), "Circuit breaker should open after repeated 500s");
            int hitsBeforeOpen = hits.get();
            AssistantFailure fastFail = assertThrows(AssistantFailure.class,
                    () -> service.search(1L, "Java LTS là gì?"));
            assertEquals("WEB_SEARCH_CIRCUIT_OPEN", fastFail.code);
            assertEquals(hitsBeforeOpen, hits.get(), "Open circuit must fail fast without calling upstream");
        } finally {
            failingServer.stop(0);
        }
    }

    @Test
    void cancelsWorkImmediatelyWhenListenerCancelled() {
        UserRepository users = mock(UserRepository.class);
        when(users.findById(1L)).thenReturn(Optional.of(adminUser(1L)));
        var service = new AdminWebResearchService(users, new AssistantProperties(), JSON);
        AtomicBoolean cancelled = new AtomicBoolean(true);
        AssistantFailure err = assertThrows(AssistantFailure.class, () -> service.searchStreaming(
                1L, "Spring Boot là gì?", null, ResearchIntent.Depth.QUICK,
                new AdminWebResearchService.StreamListener() {
                    @Override public void onStage(String stage, String message, int sourceCount) {}
                    @Override public void onDelta(String textChunk) {}
                    @Override public boolean isCancelled() { return cancelled.get(); }
                }));
        assertEquals(504, err.status);
    }

    private static User adminUser(long id) {
        User u = new User();
        u.setId(id);
        u.setEnabled(true);
        u.setRoles(Set.of(new Role(RoleName.ADMIN)));
        return u;
    }

    private static String wrapOutputText(String text) {
        return JSON.writeValueAsString(Map.of(
                "output", List.of(Map.of(
                        "type", "message",
                        "content", List.of(Map.of("type", "output_text", "text", text))
                )),
                "usage", Map.of("input_tokens", 180, "output_tokens", 110)
        ));
    }

    private static void sendJson(com.sun.net.httpserver.HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static final class CollectingListener implements AdminWebResearchService.StreamListener {
        final List<String> stages = new ArrayList<>();
        final StringBuilder deltas = new StringBuilder();
        @Override public void onStage(String stage, String message, int sourceCount) { stages.add(stage); }
        @Override public void onDelta(String textChunk) { deltas.append(textChunk); }
    }
}
