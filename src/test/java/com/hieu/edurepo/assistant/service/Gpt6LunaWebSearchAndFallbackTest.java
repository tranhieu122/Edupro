package com.hieu.edurepo.assistant.service;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.config.WebSearchProperties;
import com.hieu.edurepo.assistant.dto.AssistantData;
import com.hieu.edurepo.assistant.dto.DocumentCardDto;
import com.hieu.edurepo.assistant.dto.DocumentSearchRequest;
import com.hieu.edurepo.assistant.dto.DocumentSearchResponse;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.assistant.model.ChatScope;
import com.hieu.edurepo.assistant.model.QueryIntent;
import com.hieu.edurepo.assistant.provider.ChatGenerationProvider;
import com.hieu.edurepo.assistant.retrieval.AssistantStore;
import com.hieu.edurepo.assistant.retrieval.CatalogSearchService;
import com.hieu.edurepo.assistant.retrieval.CitationValidationService;
import com.hieu.edurepo.assistant.retrieval.DocumentRetrievalService;
import com.hieu.edurepo.assistant.security.AssistantAccessPolicy;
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
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Bộ kiểm thử hồi quy cho nâng cấp Web Search sang GPT-6 Luna,
 * cơ chế fallback sang adviseFromRepository(), phân quyền RBAC, xử lý lỗi và RAG trích dẫn nghiêm ngặt.
 */
class Gpt6LunaWebSearchAndFallbackTest {

    private static final ObjectMapper JSON = JsonMapper.builder().build();

    private static User userWithRole(long id, RoleName roleName) {
        Role role = new Role();
        role.setName(roleName);
        User user = new User();
        user.setId(id);
        user.setEmail(roleName.name().toLowerCase() + id + "@edurepo.local");
        user.setEnabled(true);
        user.setRoles(Set.of(role));
        return user;
    }

    private static DocumentCardDto springDoc(long id, String title) {
        return new DocumentCardDto(id, title, "Tài liệu kỹ thuật Spring Boot và Java Enterprise trong EduRepo.",
                "Công Nghệ Thông Tin", "EduRepo Author", 4.8, 25L, 1200L, 450L, "2026-10-01",
                "/view/" + id, "/download/" + id);
    }

    @Test
    void defaultConfigurationUsesGpt6LunaAndSeparatesFromInternalOpenAiModel() {
        WebSearchProperties webProps = new WebSearchProperties();
        AssistantProperties assistantProps = new AssistantProperties();

        assertEquals("gpt-6-luna", webProps.getModel());
        assertEquals(0.10, webProps.getInputPricePerMillionUsd(), 1e-6);
        assertEquals(0.01, webProps.getCachedInputPricePerMillionUsd(), 1e-6);
        assertEquals(0.50, webProps.getOutputPricePerMillionUsd(), 1e-6);
        assertEquals("gpt-5-nano", assistantProps.getOpenAiModel());
        assertEquals("text-embedding-3-small", assistantProps.getEmbeddingModel());
        assertNotEquals(webProps.getModel(), assistantProps.getOpenAiModel());

        assertEquals(1, webProps.getFast().getMaxQueries());
        assertEquals("low", webProps.getFast().getSearchContextSize());
        assertEquals(2, webProps.getBookCourseMaxQueries());
        assertEquals(3, webProps.getRoadmapMaxQueries());
        assertEquals(3, webProps.getComparisonMaxQueries());
        assertEquals(5, webProps.getDeep().getMaxQueries());
        assertEquals("medium", webProps.getDeep().getSearchContextSize());
    }

    @Test
    void allTenRegressionQuestionsRouteToExpectedIntentScopeDepthAndQueryBudget() {
        WebSearchProperties props = new WebSearchProperties();
        AssistantQueryRouter router = new AssistantQueryRouter();
        ConversationalQueryResolver followUpResolver = new ConversationalQueryResolver();

        // 1. Học Spring Boot để thành Java Developer -> HYBRID / STANDARD (roadmap 1-3)
        String q1 = "Tôi muốn học Spring Boot thì nên học như thế nào để trở thành Java Developer?";
        var d1 = ResearchIntent.classify(q1, "REPOSITORY");
        assertEquals(ResearchIntent.Scope.HYBRID, d1.scope());
        assertEquals(ResearchIntent.Depth.STANDARD, d1.depth());
        var p1 = AdaptiveWebSearchRouter.route(q1, d1.depth(), false, props);
        assertEquals(SearchStrategy.BALANCED_SEARCH, p1.strategy());
        assertTrue(p1.recommendedMaxQueries() >= 1 && p1.recommendedMaxQueries() <= 3);
        assertEquals("Spring Boot", GlobalChatService.publicStudyKeyword(q1, null));

        // 2. Học lập trình từ mất gốc -> HYBRID / STANDARD (roadmap 1-3)
        String q2 = "Tôi muốn học lập trình từ mất gốc.";
        var d2 = ResearchIntent.classify(q2, "REPOSITORY");
        assertEquals(ResearchIntent.Scope.HYBRID, d2.scope());
        assertEquals(ResearchIntent.Depth.STANDARD, d2.depth());
        var p2 = AdaptiveWebSearchRouter.route(q2, d2.depth(), false, props);
        assertTrue(p2.recommendedMaxQueries() >= 1 && p2.recommendedMaxQueries() <= 3);
        assertEquals("lập trình", GlobalChatService.publicStudyKeyword(q2, null));

        // 3. Giới thiệu sách Java tốt -> HYBRID / STANDARD (book/course 1-2)
        String q3 = "Giới thiệu cho tôi một số cuốn sách Java tốt.";
        var d3 = ResearchIntent.classify(q3, "REPOSITORY");
        assertEquals(ResearchIntent.Scope.HYBRID, d3.scope());
        assertEquals(ResearchIntent.Depth.STANDARD, d3.depth());
        var p3 = AdaptiveWebSearchRouter.route(q3, d3.depth(), false, props);
        assertEquals("BOOK_COURSE_ADVISORY", p3.reason());
        assertTrue(p3.recommendedMaxQueries() >= 1 && p3.recommendedMaxQueries() <= 2);

        // 4. Giới thiệu khóa học Spring Security -> HYBRID / STANDARD (book/course 1-2)
        String q4 = "Giới thiệu các khóa học Spring Security.";
        var d4 = ResearchIntent.classify(q4, "REPOSITORY");
        assertEquals(ResearchIntent.Scope.HYBRID, d4.scope());
        assertEquals(ResearchIntent.Depth.STANDARD, d4.depth());
        var p4 = AdaptiveWebSearchRouter.route(q4, d4.depth(), false, props);
        assertEquals("BOOK_COURSE_ADVISORY", p4.reason());
        assertTrue(p4.recommendedMaxQueries() >= 1 && p4.recommendedMaxQueries() <= 2);

        // 5. So sánh Spring Boot và Quarkus -> HYBRID / STANDARD (comparison 2-3)
        String q5 = "So sánh Spring Boot và Quarkus.";
        var d5 = ResearchIntent.classify(q5, "REPOSITORY");
        assertEquals(ResearchIntent.Scope.HYBRID, d5.scope());
        assertEquals(ResearchIntent.Depth.STANDARD, d5.depth());
        var p5 = AdaptiveWebSearchRouter.route(q5, d5.depth(), false, props);
        assertEquals("TECHNOLOGY_COMPARISON", p5.reason());
        assertTrue(p5.recommendedMaxQueries() >= 2 && p5.recommendedMaxQueries() <= 3);

        // 6. Lộ trình Java Backend Developer trong 8 tháng -> HYBRID / STANDARD (roadmap 1-3)
        String q6 = "Hãy xây dựng cho tôi lộ trình Java Backend Developer trong 8 tháng.";
        var d6 = ResearchIntent.classify(q6, "REPOSITORY");
        assertEquals(ResearchIntent.Scope.HYBRID, d6.scope());
        assertEquals(ResearchIntent.Depth.STANDARD, d6.depth());
        var p6 = AdaptiveWebSearchRouter.route(q6, d6.depth(), false, props);
        assertEquals("LEARNING_ROADMAP", p6.reason());
        assertTrue(p6.recommendedMaxQueries() >= 1 && p6.recommendedMaxQueries() <= 3);

        // 7 & 8. Follow-up questions reuse conversation history
        String q7 = "Tôi nên học gì tiếp theo?";
        assertTrue(followUpResolver.isFollowUp(q7));
        var r7 = followUpResolver.resolve(q7, List.of(q1));
        assertTrue(r7.followUp());
        assertEquals(q7, r7.question());

        String q8 = "Giới thiệu thêm những tài liệu vừa đề cập.";
        assertTrue(followUpResolver.isFollowUp(q8));
        var r8 = followUpResolver.resolve(q8, List.of(q3));
        assertTrue(r8.followUp());
        assertEquals(q8, r8.question());

        // 9. Câu hỏi kỹ thuật -> Scope.NONE (Strict RAG, KHÔNG gọi Web Search)
        String q9 = "Spring Boot giúp chạy ứng dụng Java độc lập như thế nào?";
        var d9 = ResearchIntent.classify(q9, "REPOSITORY");
        assertEquals(ResearchIntent.Scope.NONE, d9.scope());
        assertEquals(QueryIntent.RAG_CONTENT_QUERY, router.route(q9, ChatScope.GLOBAL, null).intent());

        // 10. Tìm tài liệu Spring Boot trong kho EduRepo -> INTERNAL / QUICK -> CATALOG_SEARCH
        String q10 = "Tìm tài liệu Spring Boot trong kho EduRepo.";
        var d10 = ResearchIntent.classify(q10, "REPOSITORY");
        assertEquals(ResearchIntent.Scope.INTERNAL, d10.scope());
        assertEquals(ResearchIntent.Depth.QUICK, d10.depth());
        assertTrue(router.route(q10, ChatScope.GLOBAL, null).intent().isCatalog());

        // 11. Các câu hỏi tư vấn học tập bổ sung (Section 4 & 12)
        String q11 = "Tôi muốn học về Spring Boot thì nên học như thế nào để trở thành DEV JAVA?";
        var d11 = ResearchIntent.classify(q11, "REPOSITORY");
        assertEquals(ResearchIntent.Scope.HYBRID, d11.scope());
        assertEquals(ResearchIntent.Depth.STANDARD, d11.depth());

        String q12 = "Giới thiệu 5 cuốn sách Java.";
        var d12 = ResearchIntent.classify(q12, "REPOSITORY");
        assertEquals(ResearchIntent.Scope.HYBRID, d12.scope());
        assertEquals(ResearchIntent.Depth.STANDARD, d12.depth());

        String q13 = "Giới thiệu các khóa học Spring Boot miễn phí.";
        var d13 = ResearchIntent.classify(q13, "REPOSITORY");
        assertEquals(ResearchIntent.Scope.HYBRID, d13.scope());
        assertEquals(ResearchIntent.Depth.STANDARD, d13.depth());

        String q14 = "Có khóa học miễn phí nào không?";
        var d14 = ResearchIntent.classify(q14, "REPOSITORY");
        assertEquals(ResearchIntent.Scope.HYBRID, d14.scope());
        assertEquals(ResearchIntent.Depth.STANDARD, d14.depth());

        String q15 = "Tìm tài liệu học tập tốt nhất.";
        var d15 = ResearchIntent.classify(q15, "REPOSITORY");
        assertEquals(ResearchIntent.Scope.HYBRID, d15.scope());
        assertEquals(ResearchIntent.Depth.STANDARD, d15.depth());

        String q16 = "Giới thiệu thêm những khóa học vừa đề cập.";
        assertTrue(followUpResolver.isFollowUp(q16));
        assertTrue(followUpResolver.resolve(q16, List.of(q13)).followUp());

        String q17 = "Giới thiệu thêm tài liệu liên quan.";
        assertTrue(followUpResolver.isFollowUp(q17));
        assertTrue(followUpResolver.resolve(q17, List.of(q11)).followUp());

        // Deep research -> 3-5 queries
        var pDeep = AdaptiveWebSearchRouter.route("Nghiên cứu sâu kiến trúc Microservices Spring Boot", ResearchIntent.Depth.DEEP, false, props);
        assertEquals(SearchStrategy.DEEP_SEARCH, pDeep.strategy());
        assertTrue(pDeep.recommendedMaxQueries() >= 3 && pDeep.recommendedMaxQueries() <= 5);
    }

    @Test
    void nonAdminRolesCannotUseWebSearchEvenViaDirectApiCalls() {
        UserRepository users = mock(UserRepository.class);
        when(users.findById(10L)).thenReturn(Optional.of(userWithRole(10L, RoleName.USER)));
        when(users.findById(11L)).thenReturn(Optional.of(userWithRole(11L, RoleName.REVIEWER)));
        when(users.findById(12L)).thenReturn(Optional.of(userWithRole(12L, RoleName.SUBMITTER)));

        AssistantProperties assistantProps = new AssistantProperties();
        assistantProps.setOpenAiApiKey("local-test-key");
        WebSearchProperties webProps = new WebSearchProperties();
        var webService = new AdminWebResearchService(users, assistantProps, webProps,
                new WebSearchCacheService(webProps, WebSearchMetrics.noop()),
                new WebSearchResilience(webProps), WebSearchMetrics.noop(), JSON);

        GlobalChatService globalChat = buildGlobalChatService(webService, List.of(), null, null, null);

        for (long uid : List.of(10L, 11L, 12L)) {
            assertFalse(webService.availableTo(uid));
            assertTrue(webService.availableInternalTo(uid));

            AssistantFailure direct = assertThrows(AssistantFailure.class,
                    () -> webService.search(uid, "Spring Boot documentation"));
            assertEquals(403, direct.status);
            assertEquals("ACCESS_DENIED", direct.code);

            AssistantFailure viaGlobalWeb = assertThrows(AssistantFailure.class,
                    () -> globalChat.ask(uid, new AssistantData.Ask("Tìm tài liệu Spring Boot", "c-web-" + uid, null, null, "WEB")));
            assertEquals(403, viaGlobalWeb.status);
            assertEquals("ACCESS_DENIED", viaGlobalWeb.code);

            AssistantFailure viaGlobalHybrid = assertThrows(AssistantFailure.class,
                    () -> globalChat.ask(uid, new AssistantData.Ask("Tìm tài liệu Spring Boot", "c-hyb-" + uid, null, null, "HYBRID")));
            assertEquals(403, viaGlobalHybrid.status);
            assertEquals("ACCESS_DENIED", viaGlobalHybrid.code);
        }
    }

    @Test
    void adminWebSearchWithGpt6LunaSucceedsWithCitationsCoversStreamingAndMetrics() throws Exception {
        List<String> requestedModels = Collections.synchronizedList(new ArrayList<>());
        AtomicInteger webToolCalls = new AtomicInteger(0);

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/responses", exchange -> {
            JsonNode req = JSON.readTree(exchange.getRequestBody().readAllBytes());
            requestedModels.add(req.path("model").asString(""));
            String formatName = req.path("text").path("format").path("name").asString("");
            boolean hasWebTool = !req.path("tools").isEmpty();
            boolean stream = req.path("stream").asBoolean(false);

            if ("research_plan".equals(formatName)) {
                sendJson(exchange, 200, wrapOutputText("""
                        {"goal":"Học Spring Boot thành Java Developer","topics":["Java Core","Spring Boot"],
                         "queries":["Spring Boot official documentation roadmap","Java Spring Boot books courses"],
                         "sourceTypes":["docs","book","course"],"languages":["en","vi"],
                         "answerOutline":"Lộ trình học","learnerProfile":"Người học Java",
                         "knowledgeMap":"Java Core -> Spring Boot -> Spring Security","assumptions":[],"timeBudget":""}""",
                        120, 0, 95, 18));
            } else if ("research_gap".equals(formatName)) {
                sendJson(exchange, 200, wrapOutputText("{\"needMore\":false,\"query\":\"\",\"reason\":\"Đủ nguồn\"}",
                        80, 0, 30, 5));
            } else if (hasWebTool) {
                webToolCalls.incrementAndGet();
                String text = "Tài liệu chính thức Spring Boot [1] và sách Spring in Action [2].";
                int s1 = text.indexOf("[1]");
                int s2 = text.indexOf("[2]");
                String body = """
                        {"output":[
                          {"type":"web_search_call","action":{"sources":[
                            {"url":"https://docs.spring.io/spring-boot/","image_url":"https://docs.spring.io/covers/sb.jpg","resource_type":"DOCUMENTATION"},
                            {"url":"https://www.manning.com/books/spring-in-action-sixth-edition","image_url":"https://www.manning.com/covers/sia6.jpg","resource_type":"BOOK"}
                          ]}},
                          {"type":"message","content":[{"type":"output_text","text":%s,"annotations":[
                            {"type":"url_citation","start_index":%d,"end_index":%d,"title":"Spring Boot Official Documentation","url":"https://docs.spring.io/spring-boot/?utm_source=openai"},
                            {"type":"url_citation","start_index":%d,"end_index":%d,"title":"Spring in Action (Craig Walls)","url":"https://www.manning.com/books/spring-in-action-sixth-edition"}
                          ]}]}
                        ],
                        "usage":{"input_tokens":1000,"input_tokens_details":{"cached_tokens":400},"output_tokens":300,"output_tokens_details":{"reasoning_tokens":45}},
                        "tool_usage":{"web_search":{"num_requests":1}}}
                        """.formatted(JSON.writeValueAsString(text), s1, s1 + 3, s2, s2 + 3);
                sendJson(exchange, 200, body);
            } else if (stream) {
                exchange.getResponseHeaders().add("Content-Type", "text/event-stream; charset=utf-8");
                exchange.sendResponseHeaders(200, 0);
                try (OutputStream os = exchange.getResponseBody()) {
                    for (String chunk : List.of(
                            "### Lộ trình học Spring Boot\n",
                            "1. Nắm chắc Java Core và học theo tài liệu nội bộ [D1].\n",
                            "2. Đọc tài liệu chính thức [W1] và sách [W2].")) {
                        String ev = "event: response.output_text.delta\ndata: "
                                + JSON.writeValueAsString(Map.of("type", "response.output_text.delta", "delta", chunk)) + "\n\n";
                        os.write(ev.getBytes(StandardCharsets.UTF_8));
                        os.flush();
                    }
                    String done = "event: response.completed\ndata: "
                            + JSON.writeValueAsString(Map.of("type", "response.completed",
                            "response", Map.of("usage", Map.of(
                                    "input_tokens", 800,
                                    "input_tokens_details", Map.of("cached_tokens", 200),
                                    "output_tokens", 250,
                                    "output_tokens_details", Map.of("reasoning_tokens", 30))))) + "\n\n";
                    os.write(done.getBytes(StandardCharsets.UTF_8));
                    os.flush();
                }
            }
        });
        server.start();
        try {
            UserRepository users = mock(UserRepository.class);
            when(users.findById(7L)).thenReturn(Optional.of(userWithRole(7L, RoleName.ADMIN)));
            AssistantProperties assistantProps = new AssistantProperties();
            assistantProps.setOpenAiApiKey("local-test-key");
            assistantProps.setOpenAiBaseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1");

            WebSearchProperties webProps = new WebSearchProperties();
            SimpleMeterRegistry registry = new SimpleMeterRegistry();
            WebSearchMetrics metrics = new WebSearchMetrics(registry, webProps);
            var webService = new AdminWebResearchService(users, assistantProps, webProps,
                    new WebSearchCacheService(webProps, metrics), new WebSearchResilience(webProps), metrics, JSON);

            GlobalChatService globalChat = buildGlobalChatService(webService,
                    List.of(springDoc(88L, "Giáo trình Lập trình Web Spring Boot 3 và Java 21 Enterprise")),
                    null, null, null);

            StringBuilder streamed = new StringBuilder();
            var listener = new AdminWebResearchService.StreamListener() {
                @Override public void onStage(String stage, String message, int sourceCount) {}
                @Override public void onDelta(String textChunk) { streamed.append(textChunk); }
            };

            var answer = globalChat.askStreaming(7L,
                    new AssistantData.Ask("Tôi muốn học Spring Boot thì nên học như thế nào để trở thành Java Developer?", "m-1", null, null, "REPOSITORY"),
                    listener);

            assertEquals("ANSWER", answer.status());
            assertEquals("HYBRID_RESEARCH", answer.code());
            assertTrue(answer.answer().contains("https://docs.spring.io/spring-boot/"));
            assertTrue(answer.answer().contains("https://www.manning.com/books/spring-in-action-sixth-edition"));
            assertTrue(answer.answer().contains("/view/88"));
            assertTrue(answer.answer().contains("https://docs.spring.io/covers/sb.jpg"));
            assertFalse(answer.answer().contains("utm_source"));
            assertFalse(streamed.isEmpty());
            assertTrue(requestedModels.stream().allMatch("gpt-6-luna"::equals), "Expected all calls to use gpt-6-luna: " + requestedModels);
            assertTrue(webToolCalls.get() >= 1 && webToolCalls.get() <= 3);

            Map<String, Object> snap = metrics.snapshot();
            assertEquals("gpt-6-luna", snap.get("model"));
            assertTrue(((Number) snap.get("reasoningTokens")).longValue() > 0);
            assertTrue(((Number) snap.get("cachedInputTokens")).longValue() > 0);
            assertTrue(((Number) snap.get("estimatedCostUsd")).doubleValue() > 0.0);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void whenWebSearchToolFailsFallbackStaysOnGpt6LunaAndShowsTransparentNotice() throws Exception {
        List<String> requestedModels = Collections.synchronizedList(new ArrayList<>());
        AtomicInteger webToolFailures = new AtomicInteger(0);
        AtomicInteger fallbackAdviceCalls = new AtomicInteger(0);

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/responses", exchange -> {
            JsonNode req = JSON.readTree(exchange.getRequestBody().readAllBytes());
            String model = req.path("model").asString("");
            requestedModels.add(model);
            assertEquals("gpt-6-luna", model, "Must NEVER switch to another model in Web Search & advisory flow");
            String formatName = req.path("text").path("format").path("name").asString("");
            boolean hasWebTool = !req.path("tools").isEmpty();

            if (hasWebTool) {
                webToolFailures.incrementAndGet();
                // Simulate web_search tool temporarily unavailable (400 unsupported -> no retry)
                sendJson(exchange, 400, """
                        {"error":{"message":"Tool web_search is temporarily unsupported","type":"invalid_request_error","code":"web_search_unavailable"}}""");
            } else if ("research_plan".equals(formatName)) {
                sendJson(exchange, 200, wrapOutputText("""
                        {"goal":"Học Spring Boot","topics":["Spring Boot","Java"],
                         "queries":["Spring Boot"],"sourceTypes":["textbook"],"languages":["vi"],
                         "answerOutline":"Lộ trình","learnerProfile":"Người học Java",
                         "knowledgeMap":"Java -> Spring Boot","assumptions":[],"timeBudget":""}""", 60, 0, 50, 0));
            } else if ("general_advice".equals(formatName)) {
                fallbackAdviceCalls.incrementAndGet();
                String ans = JSON.writeValueAsString(Map.of("answer",
                        "### Lộ trình học Spring Boot (Kiến thức tổng quát của AI)\nBắt đầu từ Java Core, OOP, SQL rồi sang Spring Boot và REST API."));
                sendJson(exchange, 200, wrapOutputText(ans, 90, 0, 75, 0));
            } else {
                fallbackAdviceCalls.incrementAndGet();
                String ans = JSON.writeValueAsString(Map.of("answer",
                        "Để trở thành Java Developer với Spring Boot, bạn nên bắt đầu với tài liệu [D1] trong kho EduRepo."));
                sendJson(exchange, 200, wrapOutputText(ans, 100, 0, 80, 0));
            }
        });
        server.start();
        try {
            UserRepository users = mock(UserRepository.class);
            when(users.findById(7L)).thenReturn(Optional.of(userWithRole(7L, RoleName.ADMIN)));
            AssistantProperties assistantProps = new AssistantProperties();
            assistantProps.setOpenAiApiKey("local-test-key");
            assistantProps.setOpenAiModel("gpt-5-nano");
            assistantProps.setOpenAiBaseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1");

            WebSearchProperties webProps = new WebSearchProperties();
            SimpleMeterRegistry registry = new SimpleMeterRegistry();
            WebSearchMetrics metrics = new WebSearchMetrics(registry, webProps);
            WebSearchResilience resilience = new WebSearchResilience(webProps);
            var webService = new AdminWebResearchService(users, assistantProps, webProps,
                    new WebSearchCacheService(webProps, metrics), resilience, metrics, JSON);

            // Case A: Fallback với học liệu nội bộ EduRepo
            GlobalChatService globalChatWithDocs = buildGlobalChatService(webService,
                    List.of(springDoc(88L, "Giáo trình Lập trình Web Spring Boot 3 và Java 21 Enterprise")),
                    null, null, null);

            var answerInternal = globalChatWithDocs.ask(7L, new AssistantData.Ask(
                    "tôi muốn học về spring boot thì nên học như nào ra làm sao để thành DEV JAVA",
                    "m-fallback-1", null, null, "REPOSITORY"));

            assertEquals("ANSWER", answerInternal.status());
            assertEquals("INTERNAL_ADVICE_FALLBACK", answerInternal.code());
            assertTrue(answerInternal.answer().contains("Tìm kiếm Internet hiện không khả dụng. Nội dung dưới đây được tổng hợp từ học liệu nội bộ hoặc kiến thức tổng quát."));
            assertTrue(answerInternal.answer().contains("/view/88"));
            assertTrue(fallbackAdviceCalls.get() >= 1);
            assertFalse(resilience.isCircuitOpen(), "Non-transient 400 must not trip circuit breaker");
            assertEquals(1L, ((Number) metrics.snapshot().get("fallbackCount")).longValue());

            // Case B: Fallback với kiến thức tổng quát khi kho EduRepo chưa có tài liệu khớp
            GlobalChatService globalChatNoDocs = buildGlobalChatService(webService, List.of(), null, null, null);
            var answerGeneral = globalChatNoDocs.ask(7L, new AssistantData.Ask(
                    "Xây dựng lộ trình học Rust Backend từ đầu",
                    "m-fallback-2", null, null, "REPOSITORY"));

            assertEquals("ANSWER", answerGeneral.status());
            assertEquals("GENERAL_ADVICE_FALLBACK", answerGeneral.code());
            assertTrue(answerGeneral.answer().contains("Tìm kiếm Internet hiện không khả dụng. Nội dung dưới đây được tổng hợp từ học liệu nội bộ hoặc kiến thức tổng quát."));
            assertFalse(answerGeneral.answer().contains("https://"), "General-knowledge fallback must not invent URLs");

            // Toàn bộ request trong luồng tư vấn & fallback CHỈ dùng gpt-6-luna
            assertTrue(requestedModels.stream().allMatch("gpt-6-luna"::equals),
                    "Expected ONLY gpt-6-luna, got: " + requestedModels);
            assertTrue(webToolFailures.get() >= 2);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void cacheHitReusesVerifiedSourcesWithoutExtraWebSearchCalls() throws Exception {
        AtomicInteger webToolCalls = new AtomicInteger(0);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/responses", exchange -> {
            JsonNode req = JSON.readTree(exchange.getRequestBody().readAllBytes());
            boolean hasWebTool = !req.path("tools").isEmpty();
            if (hasWebTool) {
                webToolCalls.incrementAndGet();
                String text = "Spring Boot docs [1].";
                int s1 = text.indexOf("[1]");
                String payload = """
                        {"output":[{"type":"web_search_call","action":{"sources":[{"url":"https://docs.spring.io/spring-boot/"}]}},
                          {"type":"message","content":[{"type":"output_text","text":%s,
                            "annotations":[{"type":"url_citation","start_index":%d,"end_index":%d,"title":"Spring Boot Reference","url":"https://docs.spring.io/spring-boot/"}]}]}],
                         "usage":{"input_tokens":150,"output_tokens":60},"tool_usage":{"web_search":{"num_requests":1}}}
                        """.formatted(JSON.writeValueAsString(text), s1, s1 + 3);
                sendJson(exchange, 200, payload);
            } else {
                String ans = JSON.writeValueAsString(Map.of("answer", "Tài liệu Spring Boot chính thức [W1]."));
                sendJson(exchange, 200, wrapOutputText(ans, 100, 0, 60, 0));
            }
        });
        server.start();
        try {
            UserRepository users = mock(UserRepository.class);
            when(users.findById(7L)).thenReturn(Optional.of(userWithRole(7L, RoleName.ADMIN)));
            AssistantProperties assistantProps = new AssistantProperties();
            assistantProps.setOpenAiApiKey("local-test-key");
            assistantProps.setOpenAiBaseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1");

            WebSearchProperties webProps = new WebSearchProperties();
            SimpleMeterRegistry registry = new SimpleMeterRegistry();
            WebSearchMetrics metrics = new WebSearchMetrics(registry, webProps);
            var webService = new AdminWebResearchService(users, assistantProps, webProps,
                    new WebSearchCacheService(webProps, metrics), new WebSearchResilience(webProps), metrics, JSON);

            var r1 = webService.search(7L, "Spring Boot documentation", List.of(), ResearchIntent.Depth.QUICK);
            var r2 = webService.search(7L, "Spring Boot documentation", List.of(), ResearchIntent.Depth.QUICK);
            assertEquals(1, r1.resources().size());
            assertEquals(1, r2.resources().size());
            assertEquals(1, webToolCalls.get(), "Second identical query must hit cache without calling web_search again");
            assertTrue(((Number) metrics.snapshot().get("cacheHits")).longValue() >= 1L);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void whenWebSearchFailsAndNoInternalDocumentsExistReturnsServiceErrorNotMisleadingNoEvidence() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/responses", exchange -> {
            // Simulate 429 insufficient_quota -> non-retryable PROVIDER_QUOTA
            sendJson(exchange, 429, """
                    {"error":{"message":"You exceeded your current quota","type":"insufficient_quota","code":"insufficient_quota"}}""");
        });
        server.start();
        try {
            UserRepository users = mock(UserRepository.class);
            when(users.findById(7L)).thenReturn(Optional.of(userWithRole(7L, RoleName.ADMIN)));
            AssistantProperties assistantProps = new AssistantProperties();
            assistantProps.setOpenAiApiKey("local-test-key");
            assistantProps.setOpenAiBaseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1");

            WebSearchProperties webProps = new WebSearchProperties();
            var webService = new AdminWebResearchService(users, assistantProps, webProps,
                    new WebSearchCacheService(webProps, WebSearchMetrics.noop()),
                    new WebSearchResilience(webProps), WebSearchMetrics.noop(), JSON);

            // Empty internal catalog!
            GlobalChatService globalChat = buildGlobalChatService(webService, List.of(), null, null, null);

            var answer = globalChat.ask(7L, new AssistantData.Ask(
                    "Giới thiệu các khóa học Rust Embedded nâng cao",
                    "m-fallback-empty", null, null, "REPOSITORY"));

            assertEquals("ERROR", answer.status());
            assertEquals("PROVIDER_QUOTA", answer.code());
            assertFalse(answer.success());
            assertTrue(answer.answer().contains("hết hạn mức"));
            assertTrue(answer.answer().contains("chưa có tài liệu"));
            assertFalse(answer.answer().contains("Mình chưa tìm được phần thông tin đủ rõ để trả lời chính xác từ kho học liệu"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void classifiesNonRetryableVsTransientErrorsCorrectlyAndHandlesTimeout() throws Exception {
        AtomicInteger attempts401 = new AtomicInteger(0);
        AtomicInteger attempts400 = new AtomicInteger(0);
        AtomicInteger attempts503 = new AtomicInteger(0);
        AtomicReference<String> mode = new AtomicReference<>("401");

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/responses", exchange -> {
            switch (mode.get()) {
                case "401" -> {
                    attempts401.incrementAndGet();
                    sendJson(exchange, 401, "{\"error\":{\"message\":\"Invalid API key\",\"code\":\"invalid_api_key\"}}");
                }
                case "400_UNSUPPORTED" -> {
                    attempts400.incrementAndGet();
                    sendJson(exchange, 400, "{\"error\":{\"message\":\"Tool web_search is not supported on this model\",\"type\":\"invalid_request_error\"}}");
                }
                case "503_RECOVER" -> {
                    JsonNode req = JSON.readTree(exchange.getRequestBody().readAllBytes());
                    boolean isWebSearch = !req.path("tools").isEmpty();
                    if (isWebSearch) {
                        int n = attempts503.incrementAndGet();
                        if (n < 3) {
                            sendJson(exchange, 503, "{\"error\":{\"message\":\"Service unavailable\"}}");
                        } else {
                            String text = "Spring Boot docs [1].";
                            int s1 = text.indexOf("[1]");
                            String payload = """
                                    {"output":[{"type":"message","content":[{"type":"output_text","text":%s,
                                      "annotations":[{"type":"url_citation","start_index":%d,"end_index":%d,"title":"Spring Docs","url":"https://docs.spring.io/spring-boot/"}]}]}],
                                     "usage":{"input_tokens":100,"output_tokens":40},"tool_usage":{"web_search":{"num_requests":1}}}
                                    """.formatted(JSON.writeValueAsString(text), s1, s1 + 3);
                            sendJson(exchange, 200, payload);
                        }
                    } else {
                        String ans = JSON.writeValueAsString(Map.of("answer", "Tài liệu Hibernate chính thức [W1]."));
                        sendJson(exchange, 200, wrapOutputText(ans, 80, 0, 40, 0));
                    }
                }
                case "TIMEOUT" -> {
                    try { Thread.sleep(6500); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
                    sendJson(exchange, 200, "{}");
                }
            }
        });
        server.start();
        try {
            UserRepository users = mock(UserRepository.class);
            when(users.findById(7L)).thenReturn(Optional.of(userWithRole(7L, RoleName.ADMIN)));
            AssistantProperties assistantProps = new AssistantProperties();
            assistantProps.setOpenAiApiKey("local-test-key");
            assistantProps.setOpenAiBaseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1");

            WebSearchProperties webProps = new WebSearchProperties();
            webProps.getFast().setDeadlineSeconds(5);
            var webService = new AdminWebResearchService(users, assistantProps, webProps,
                    new WebSearchCacheService(webProps, WebSearchMetrics.noop()),
                    new WebSearchResilience(webProps), WebSearchMetrics.noop(), JSON);

            // 401 -> no retry
            mode.set("401");
            AssistantFailure e401 = assertThrows(AssistantFailure.class,
                    () -> webService.search(7L, "Spring Boot docs", List.of(), ResearchIntent.Depth.QUICK));
            assertEquals("PROVIDER_AUTH", e401.code);
            assertEquals(1, attempts401.get());

            // 400 unsupported web_search -> no retry
            mode.set("400_UNSUPPORTED");
            AssistantFailure e400 = assertThrows(AssistantFailure.class,
                    () -> webService.search(7L, "Java docs", List.of(), ResearchIntent.Depth.QUICK));
            assertEquals("WEB_SEARCH_UNSUPPORTED", e400.code);
            assertEquals(1, attempts400.get());

            // 503 transient -> retries with backoff and recovers on 3rd attempt
            mode.set("503_RECOVER");
            var recovered = webService.search(7L, "Hibernate docs", List.of(), ResearchIntent.Depth.QUICK);
            assertEquals(3, attempts503.get());
            assertFalse(recovered.resources().isEmpty());

            // Timeout -> PROVIDER_TIMEOUT (504)
            mode.set("TIMEOUT");
            AssistantFailure eTimeout = assertThrows(AssistantFailure.class,
                    () -> webService.search(7L, "Kotlin docs", List.of(), ResearchIntent.Depth.QUICK));
            assertEquals("PROVIDER_TIMEOUT", eTimeout.code);
            assertEquals(504, eTimeout.status);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void followUpQuestionsReuseSessionHistoryWithoutNewWebSearch() {
        AdminWebResearchService webResearch = mock(AdminWebResearchService.class);
        when(webResearch.availableInternalTo(7L)).thenReturn(true);
        when(webResearch.availableTo(7L)).thenReturn(true);
        when(webResearch.followUp(eq(7L), eq("Tôi nên học gì tiếp theo?"), anyString()))
                .thenReturn(new AdminWebResearchService.Result(
                        "Tiếp theo bạn nên học Spring Data JPA theo [W1](https://docs.spring.io/spring-boot/).",
                        List.of(new AdminWebResearchService.Resource("Spring Docs", "https://docs.spring.io/spring-boot/"))));

        ConversationService conversations = mock(ConversationService.class);
        when(conversations.globalQuestions(7L, "sess-1", "m-follow"))
                .thenReturn(List.of("Tôi muốn học Spring Boot thì nên học như thế nào để trở thành Java Developer?"));
        when(conversations.latestGlobalResearchAnswer(7L, "sess-1"))
                .thenReturn("Lộ trình học Spring Boot...\n\n### Nguồn tham khảo\n- [Spring Docs](https://docs.spring.io/spring-boot/)\n");
        when(conversations.saveStandaloneGlobal(eq(7L), eq("sess-1"), any(), any(), any(), any())).thenReturn("sess-1");

        GlobalChatService globalChat = buildGlobalChatService(webResearch, List.of(), conversations, null, null);
        var answer = globalChat.ask(7L, new AssistantData.Ask("Tôi nên học gì tiếp theo?", "m-follow", null, "sess-1", "REPOSITORY"));

        assertEquals("ANSWER", answer.status());
        assertEquals("RESEARCH_FOLLOW_UP", answer.intent());
        assertEquals("HISTORY", answer.source());
        verify(webResearch, never()).searchStreaming(anyLong(), anyString(), any(), any(), any());
        verify(webResearch).followUp(eq(7L), eq("Tôi nên học gì tiếp theo?"), anyString());
    }

    @Test
    void strictRagStillWorksWithVerifiedCitationsForTechnicalDocumentQuestion() {
        AdminWebResearchService webResearch = mock(AdminWebResearchService.class);
        when(webResearch.availableTo(7L)).thenReturn(true);
        when(webResearch.availableInternalTo(7L)).thenReturn(true);

        AssistantData.Chunk chunk = new AssistantData.Chunk(
                "c1", "idx1", 1, 12, "Embedded Servers",
                "Spring Boot nhúng sẵn Tomcat/Jetty để chạy ứng dụng Java độc lập qua java -jar.",
                0L, 80L, 1, null, 1, 2, "PDF_PAGE", "hash1");
        AssistantData.Index index = new AssistantData.Index(
                "idx1", 7L, 1L, "fp1", "stored.pdf", "spring-boot-reference.pdf", 1, "READY",
                1, null, null, 1, false, "READY", "text-embedding-3-small", null, "HYBRID");

        DocumentRetrievalService retrieval = mock(DocumentRetrievalService.class);
        when(retrieval.retrieveAny(anyString(), eq("")))
                .thenReturn(new DocumentRetrievalService.Context(List.of(chunk), "[S1] " + chunk.content(), false, "HYBRID"));

        ChatGenerationProvider provider = mock(ChatGenerationProvider.class);
        when(provider.generate(anyString(), eq(""), anyString()))
                .thenReturn(new AssistantData.ProviderAnswer(
                        "Spring Boot tích hợp máy chủ web nhúng như Tomcat để chạy trực tiếp bằng lệnh `java -jar` [S1].",
                        "ANSWER", "openai", "SIMPLE", "RAG", true, 0.92));

        AssistantStore store = mock(AssistantStore.class);
        when(store.index("idx1")).thenReturn(index);

        AssistantAccessPolicy access = mock(AssistantAccessPolicy.class);
        when(access.document(7L)).thenReturn(new AssistantData.DocumentInfo(
                7L, 1L, 1, "spring-boot-reference", "stored.pdf", "spring-boot-reference.pdf", "fp1"));
        when(access.fileChecksumMatches(7L)).thenReturn(true);

        ConversationService conversations = mock(ConversationService.class);
        when(conversations.saveGlobalEvidence(eq(7L), any(), any(), any(), any(), anyList(), eq(true))).thenReturn("sess-rag");
        when(conversations.standaloneSources(eq(7L), any())).thenReturn(List.of());

        GlobalChatService ragService = new GlobalChatService(
                retrieval, provider, new CitationValidationService(), store, access,
                conversations, new AssistantQueryRouter(), mock(CatalogQueryService.class),
                mock(CatalogSearchService.class), mock(SystemFaqService.class));
        ragService.setWebResearch(webResearch);

        var answer = ragService.ask(7L, new AssistantData.Ask(
                "Spring Boot giúp chạy ứng dụng Java độc lập như thế nào?", "m-rag-1", null, null, "REPOSITORY"));

        assertEquals("ANSWER", answer.status());
        assertEquals(1, answer.sources().size());
        assertTrue(answer.answer().contains("[1]"));
        verify(webResearch, never()).searchStreaming(anyLong(), anyString(), any(), any(), any());
    }

    private static GlobalChatService buildGlobalChatService(
            AdminWebResearchService webResearch,
            List<DocumentCardDto> catalogDocs,
            ConversationService conversations,
            DocumentRetrievalService retrieval,
            ChatGenerationProvider provider) {
        CatalogSearchService catalogSearch = mock(CatalogSearchService.class);
        when(catalogSearch.search(any(DocumentSearchRequest.class), anyString(), any()))
                .thenReturn(new DocumentSearchResponse(true, "CATALOG_SEARCH", "GLOBAL", "DATABASE", false, "",
                        catalogDocs.isEmpty() ? "Không tìm thấy tài liệu" : "Tìm thấy tài liệu",
                        catalogDocs, catalogDocs.size()));
        ConversationService conv = conversations != null ? conversations : mock(ConversationService.class);
        if (conversations == null) {
            when(conv.saveStandaloneGlobal(anyLong(), any(), any(), any(), any(), any())).thenReturn("sess-auto");
        }
        GlobalChatService service = new GlobalChatService(
                retrieval != null ? retrieval : mock(DocumentRetrievalService.class),
                provider != null ? provider : mock(ChatGenerationProvider.class),
                new CitationValidationService(),
                mock(AssistantStore.class),
                mock(AssistantAccessPolicy.class),
                conv,
                new AssistantQueryRouter(),
                mock(CatalogQueryService.class),
                catalogSearch,
                mock(SystemFaqService.class));
        service.setWebResearch(webResearch);
        return service;
    }

    private static String wrapOutputText(String text, int inTok, int cachedTok, int outTok, int reasonTok) throws IOException {
        return """
                {"output":[{"type":"message","content":[{"type":"output_text","text":%s}]}],
                 "usage":{"input_tokens":%d,"input_tokens_details":{"cached_tokens":%d},
                          "output_tokens":%d,"output_tokens_details":{"reasoning_tokens":%d}}}
                """.formatted(JSON.writeValueAsString(text), inTok, cachedTok, outTok, reasonTok);
    }

    private static void sendJson(com.sun.net.httpserver.HttpExchange exchange, int status, String jsonBody) throws IOException {
        byte[] bytes = jsonBody.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }
}
