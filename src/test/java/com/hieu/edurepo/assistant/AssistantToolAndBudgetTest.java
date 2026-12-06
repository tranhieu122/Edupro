package com.hieu.edurepo.assistant;

import com.hieu.edurepo.assistant.service.AssistantQueryRouter;
import com.hieu.edurepo.assistant.provider.AssistantWorkflowBudget;
import com.hieu.edurepo.assistant.provider.OpenAiChatProvider;
import com.hieu.edurepo.assistant.mcp.AssistantToolRegistry;
import com.hieu.edurepo.assistant.retrieval.AssistantStore;
import com.hieu.edurepo.assistant.retrieval.CatalogSearchService;
import com.hieu.edurepo.assistant.retrieval.CitationValidationService;
import com.hieu.edurepo.assistant.retrieval.DocumentChunker;
import com.hieu.edurepo.assistant.retrieval.DocumentRetrievalService;
import com.hieu.edurepo.assistant.retrieval.EmbeddingService;
import com.hieu.edurepo.assistant.security.AssistantAccessPolicy;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.assistant.model.ChatScope;
import com.hieu.edurepo.assistant.model.QueryIntent;
import com.hieu.edurepo.assistant.model.RoutingResult;
import com.hieu.edurepo.assistant.dto.DocumentCardDto;
import com.hieu.edurepo.assistant.dto.DocumentSearchRequest;
import com.hieu.edurepo.assistant.dto.DocumentSearchResponse;
import com.hieu.edurepo.entity.*;
import com.hieu.edurepo.enums.*;
import com.hieu.edurepo.repository.*;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;
import tools.jackson.databind.json.JsonMapper;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static com.hieu.edurepo.assistant.dto.AssistantData.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@DisplayName("Assistant Tool Calling, Context Budget, and Security Tests")
class AssistantToolAndBudgetTest {
    @Test
    void sharedBudgetRejectsTheNextCallAndOversizedInputBeforeDispatch() {
        var settings = new AssistantProperties();
        settings.setMaxOpenAiCallsPerWorkflow(1);
        settings.setMaxWorkflowInputTokens(1000);
        var budget = new AssistantWorkflowBudget.Budget(settings);
        var timeout = java.time.Duration.ofSeconds(5);
        assertEquals("RATE_LIMITED", assertThrows(AssistantFailure.class,
                () -> budget.reserve("x".repeat(5000), timeout)).code);
        assertEquals(0, budget.calls());
        budget.reserve("embedding input", timeout);
        assertEquals("RATE_LIMITED", assertThrows(AssistantFailure.class,
                () -> budget.reserve("completion input", timeout)).code);
        assertEquals(1, budget.calls());
    }

    private DocumentRepository documentRepository;
    private DocumentReviewRepository reviewRepository;
    private DocumentVersionRepository versionRepository;
    private ApprovalHistoryRepository approvalHistoryRepository;
    private SubmitterRequestRepository submitterRequestRepository;
    private UserRepository userRepository;
    private CatalogSearchService catalogSearchService;
    private AssistantStore assistantStore;
    private AssistantAccessPolicy accessPolicy;
    private EmbeddingService embeddingService;
    private AssistantProperties properties;
    private AssistantToolRegistry toolRegistry;
    private HttpServer server;

    @BeforeEach
    void setUp() throws Exception {
        documentRepository = mock(DocumentRepository.class);
        reviewRepository = mock(DocumentReviewRepository.class);
        versionRepository = mock(DocumentVersionRepository.class);
        approvalHistoryRepository = mock(ApprovalHistoryRepository.class);
        submitterRequestRepository = mock(SubmitterRequestRepository.class);
        userRepository = mock(UserRepository.class);
        catalogSearchService = mock(CatalogSearchService.class);
        assistantStore = mock(AssistantStore.class);
        accessPolicy = mock(AssistantAccessPolicy.class);
        embeddingService = mock(EmbeddingService.class);
        properties = new AssistantProperties();

        var mapper = JsonMapper.builder().build();
        toolRegistry = new AssistantToolRegistry(
                documentRepository, reviewRepository, versionRepository,
                approvalHistoryRepository, submitterRequestRepository, userRepository,
                catalogSearchService, assistantStore, properties, mapper
        );
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    private User activeUser(long id, String username, RoleName roleName) {
        User u = new User();
        u.setId(id);
        u.setUsername(username);
        u.setFullName("Người dùng " + id);
        u.setEmail(username + "@edurepo.local");
        u.setEnabled(true);
        Role role = new Role();
        role.setName(roleName);
        u.setRoles(Set.of(role));
        return u;
    }

    @Test
    @DisplayName("1. Ngữ cảnh RAG: giới hạn maxChunksPerAnswer, cắt maxChunkCharsSent, khử trùng lặp và giữ nguyên metadata citation")
    void ragContextEnforcesChunkCapTruncationDeduplicationAndTokenBudget() {
        properties.setTopK(8);
        properties.setMaxChunksPerAnswer(2);
        properties.setMaxChunkCharsSent(160);
        properties.setMaxContextTokensBudget(500);
        properties.setRetrievalMode("KEYWORD");

        Index idx = new Index("idx-1", 10L, 1L, "fp-1", "internal/secret/path.pdf", "java.pdf",
                1, "READY", 1, null, null, 4, false, "FALLBACK", null, null);
        when(accessPolicy.current(idx)).thenReturn(true);
        when(assistantStore.count(anyString(), eq("idx-1"), anyString())).thenReturn(1L);

        String longText1 = "Spring Boot hỗ trợ cấu hình tự động cho ứng dụng doanh nghiệp. " + "Chi tiết bổ sung rất dài ".repeat(15);
        String duplicateHash = DocumentChunker.hash(longText1.strip());

        Chunk c1 = new Chunk("c-1", "idx-1", 1, 4, "Trang 4", longText1, 10L, 500L, 1, null, 1, 20, "PAGE", duplicateHash);
        Chunk c1Dup = new Chunk("c-2", "idx-1", 2, 5, "Trang 5", longText1, 510L, 1000L, 2, null, 21, 40, "PAGE", duplicateHash);
        Chunk c3 = new Chunk("c-3", "idx-1", 3, 9, "Trang 9", "Spring Security kiểm soát xác thực và phân quyền RBAC.", 1010L, 1200L, 3, null, 41, 50, "PAGE", DocumentChunker.hash("Spring Security kiểm soát xác thực và phân quyền RBAC."));
        Chunk c4 = new Chunk("c-4", "idx-1", 4, 12, "Trang 12", "Đoạn thứ tư vượt quá maxChunksPerAnswer=2 nên không được gửi.", 1210L, 1400L, 4, null, 51, 60, "PAGE", DocumentChunker.hash("Đoạn thứ tư"));

        // Truy vấn tóm tắt lấy danh sách chunks theo ordinal để kiểm tra trực tiếp bước đóng gói context()
        when(assistantStore.query(anyString(), eq(AssistantStore.CHUNK), eq("idx-1"), anyInt()))
                .thenReturn(List.of(c1, c1Dup, c3, c4));

        DocumentRetrievalService service = new DocumentRetrievalService(assistantStore, accessPolicy, properties, embeddingService);
        DocumentRetrievalService.Context ctx = service.retrieve(idx, "Hãy tóm tắt nội dung", "");

        // c1Dup bị loại do trùng textHash, c4 bị chặn do maxChunksPerAnswer = 2 -> chỉ còn c1 và c3
        assertEquals(2, ctx.chunks().size());
        assertEquals("c-1", ctx.chunks().get(0).id());
        assertEquals("c-3", ctx.chunks().get(1).id());

        // Văn bản gửi cho OpenAI đã được cắt ngắn theo maxChunkCharsSent nhưng Chunk gốc vẫn giữ nguyên để citation mở đúng trang & highlight
        var sourceRows = ctx.text().lines().map(JsonMapper.builder().build()::readTree).toList();
        assertEquals(2, sourceRows.size());
        assertEquals("[S1]", sourceRows.getFirst().path("citation").asString());
        assertEquals("Trang 4", sourceRows.getFirst().path("section").asString());
        assertEquals("[S2]", sourceRows.getLast().path("citation").asString());
        assertEquals("Trang 9", sourceRows.getLast().path("section").asString());
        assertEquals(10L, sourceRows.getLast().path("documentId").asLong());
        assertEquals("c-3", sourceRows.getLast().path("chunkId").asString());
        assertFalse(ctx.text().contains("[S3]"));
        assertTrue(ctx.text().length() < longText1.length());
        assertEquals(4, ctx.chunks().get(0).pageNumber());
        assertEquals(longText1, ctx.chunks().get(0).content());
    }

    @Test
    @DisplayName("2. Phân luồng câu hỏi: câu hỏi trạng thái duyệt tài liệu & đơn Submitter đi thẳng DB, không gọi OpenAI")
    void workflowStatusQuestionsRouteDirectlyWithoutCallingOpenAi() {
        AssistantQueryRouter router = new AssistantQueryRouter();

        RoutingResult reviewRoute = router.route("Tài liệu của tôi đã được duyệt chưa?", ChatScope.GLOBAL, null);
        assertEquals(QueryIntent.USER_WORKFLOW_STATUS_QUERY, reviewRoute.intent());
        assertEquals(RoutingResult.WorkflowTopic.MY_DOCUMENT_REVIEWS, reviewRoute.params().workflowTopic());

        RoutingResult submitterRoute = router.route("Đơn đăng ký quyền đăng tải của tôi được duyệt chưa?", ChatScope.GLOBAL, null);
        assertEquals(QueryIntent.USER_WORKFLOW_STATUS_QUERY, submitterRoute.intent());
        assertEquals(RoutingResult.WorkflowTopic.MY_SUBMITTER_REQUEST, submitterRoute.params().workflowTopic());

        // Câu hỏi hướng dẫn cách đăng ký vẫn giữ nguyên ở nhánh FAQ
        RoutingResult faqRoute = router.route("Làm thế nào để đăng ký làm người nộp bài?", ChatScope.GLOBAL, null);
        assertEquals(QueryIntent.GENERAL_SYSTEM_QUERY, faqRoute.intent());

        User owner = activeUser(15L, "admin15", RoleName.ADMIN);
        when(userRepository.findById(15L)).thenReturn(Optional.of(owner));

        Document myDoc = new Document();
        myDoc.setId(202L);
        myDoc.setTitle("Giáo trình Kiến trúc Phần mềm");
        myDoc.setStatus(DocumentStatus.REVISION_REQUIRED);
        myDoc.setCreatedBy(owner);
        myDoc.setUpdatedAt(LocalDateTime.of(2026, 11, 20, 10, 0));
        when(documentRepository.findByCreatedByIdOrderByCreatedAtDesc(15L)).thenReturn(List.of(myDoc));

        ApprovalHistory history = new ApprovalHistory();
        history.setAction(ReviewAction.REVISION_REQUESTED);
        history.setNewStatus(DocumentStatus.REVISION_REQUIRED);
        history.setComment("Cần bổ sung sơ đồ kiến trúc ở Chương 2.");
        when(approvalHistoryRepository.findByDocumentIdOrderByCreatedAtAsc(202L)).thenReturn(List.of(history));

        String directAnswer = toolRegistry.formatDirectWorkflowAnswer(15L, reviewRoute.params());
        assertTrue(directAnswer.contains("Giáo trình Kiến trúc Phần mềm"));
        assertTrue(directAnswer.contains(DocumentStatus.REVISION_REQUIRED.getLabel()));
        assertTrue(directAnswer.contains("Cần bổ sung sơ đồ kiến trúc ở Chương 2."));
    }

    @Test
    @DisplayName("3. Bảo mật Tool: chặn tool lạ, chặn giả mạo userId, ẩn tài liệu chưa xuất bản của người khác và không lộ filePath")
    void toolSecurityEnforcesAllowlistIdentityAndDocumentVisibility() {
        User user10 = activeUser(10L, "user10", RoleName.USER);
        User user20 = activeUser(20L, "user20", RoleName.USER);
        when(userRepository.findById(10L)).thenReturn(Optional.of(user10));

        // 3.1. Công cụ không nằm trong allowlist
        var disallowed = toolRegistry.executeTool(10L, "run_raw_sql", "{\"query\":\"SELECT * FROM users\"}");
        assertFalse(disallowed.success());
        assertTrue(disallowed.jsonOutput().contains("TOOL_NOT_ALLOWED"));

        // 3.2. Model cố tình truyền userId/ownerId giả mạo trong arguments
        var forgedIdentity = toolRegistry.executeTool(10L, AssistantToolRegistry.TOOL_GET_MY_DOCUMENT_REVIEW_STATUS,
                "{\"userId\": 20}");
        assertFalse(forgedIdentity.success());
        assertTrue(forgedIdentity.jsonOutput().contains("FORBIDDEN_PARAMETER"));

        // 3.3. Tài liệu DRAFT của người dùng khác (user20) không bao giờ lộ ra cho user10
        Document otherDraft = new Document();
        otherDraft.setId(500L);
        otherDraft.setTitle("Tài liệu mật đang soạn");
        otherDraft.setStatus(DocumentStatus.DRAFT);
        otherDraft.setFilePath("/var/edurepo/uploads/secret-500.pdf");
        otherDraft.setCreatedBy(user20);
        when(documentRepository.findById(500L)).thenReturn(Optional.of(otherDraft));

        var foreignMeta = toolRegistry.executeTool(10L, AssistantToolRegistry.TOOL_GET_DOCUMENT_METADATA,
                "{\"documentId\": 500}");
        assertTrue(foreignMeta.success());
        assertTrue(foreignMeta.jsonOutput().contains("\"found\":false"));
        assertFalse(foreignMeta.jsonOutput().contains("Tài liệu mật đang soạn"));
        assertFalse(foreignMeta.jsonOutput().contains("/var/edurepo"));

        // 3.4. Tài liệu PUBLISHED trả metadata gọn và tuyệt đối không chứa filePath nội bộ
        Document published = new Document();
        published.setId(501L);
        published.setTitle("Lập trình Spring Boot 3");
        published.setStatus(DocumentStatus.PUBLISHED);
        published.setFilePath("/var/edurepo/uploads/internal-501.pdf");
        published.setFileName("spring-boot-3.pdf");
        published.setCreatedBy(user20);
        when(documentRepository.findById(501L)).thenReturn(Optional.of(published));
        when(assistantStore.query(anyString(), notNull(), eq(501L)))
                .thenReturn(List.of(Map.of("status", "READY", "chunkCount", 12)));

        var pubMeta = toolRegistry.executeTool(10L, AssistantToolRegistry.TOOL_GET_DOCUMENT_METADATA,
                "{\"documentId\": 501}");
        assertTrue(pubMeta.success());
        assertTrue(pubMeta.jsonOutput().contains("Lập trình Spring Boot 3"));
        assertTrue(pubMeta.jsonOutput().contains("\"indexStatus\":\"READY\""));
        assertFalse(pubMeta.jsonOutput().contains("/var/edurepo/uploads/internal-501.pdf"));
    }

    @Test
    @DisplayName("4. Giới hạn kích thước kết quả tool (maxToolOutputChars) và xử lý timeout an toàn (toolTimeoutSeconds)")
    void toolEnforcesOutputSizeLimitAndTimeout() {
        User user10 = activeUser(10L, "user10", RoleName.USER);
        when(userRepository.findById(10L)).thenReturn(Optional.of(user10));

        // 4.1. Giới hạn kích thước kết quả tool
        properties.setMaxToolOutputChars(260);
        List<DocumentCardDto> manyDocs = List.of(
                new DocumentCardDto(1L, "Tài liệu rất dài số 1 ".repeat(5), "Tóm tắt", "CNTT", "Tác giả A", 4.9, 10L, 100L, 50L, "2026-11-01", "/view/1", "/download/1"),
                new DocumentCardDto(2L, "Tài liệu rất dài số 2 ".repeat(5), "Tóm tắt", "CNTT", "Tác giả B", 4.8, 8L, 90L, 40L, "2026-11-02", "/view/2", "/download/2")
        );
        when(catalogSearchService.search(any(DocumentSearchRequest.class), anyString(), any()))
                .thenReturn(DocumentSearchResponse.success("TOOL_CATALOG_SEARCH", "OK", manyDocs));

        var searchRes = toolRegistry.executeTool(10L, AssistantToolRegistry.TOOL_SEARCH_PUBLISHED_DOCUMENTS,
                "{\"keyword\":\"Spring\"}");
        assertTrue(searchRes.success());
        assertTrue(searchRes.jsonOutput().length() <= 260);
        var parsedClamped = JsonMapper.builder().build().readTree(searchRes.jsonOutput());
        assertTrue(parsedClamped.path("truncated").asBoolean(false));

        // 4.2. Timeout khi service bị treo quá toolTimeoutSeconds
        properties.setToolTimeoutSeconds(1);
        when(submitterRequestRepository.findByRequesterIdOrderByCreatedAtDesc(eq(10L), any())).thenAnswer(inv -> {
            Thread.sleep(2500);
            return List.of();
        });

        var timeoutRes = toolRegistry.executeTool(10L, AssistantToolRegistry.TOOL_GET_MY_SUBMITTER_REQUEST_STATUS, "{}");
        assertFalse(timeoutRes.success());
        assertTrue(timeoutRes.jsonOutput().contains("TOOL_TIMEOUT"));
    }

    @Test
    @DisplayName("5. Vòng gọi OpenAI Tool Calling: thực thi tool được phép và dừng đúng giới hạn maxToolCallsPerTurn")
    void openAiProviderExecutesToolAndRespectsMaxToolCallsLimit() throws Exception {
        User user10 = activeUser(10L, "user10", RoleName.SUBMITTER);
        when(userRepository.findById(10L)).thenReturn(Optional.of(user10));

        SubmitterRequest req = mock(SubmitterRequest.class);
        when(req.getId()).thenReturn(88L);
        when(req.getStatus()).thenReturn(SubmitterRequestStatus.APPROVED);
        when(req.getReason()).thenReturn("Đóng góp giáo trình Java");
        when(submitterRequestRepository.findByRequesterIdOrderByCreatedAtDesc(eq(10L), any())).thenReturn(List.of(req));

        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        properties.setOpenAiApiKey("test-key");
        properties.setOpenAiModel("gpt-5-nano");
        properties.setOpenAiBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        properties.setMaxToolCallsPerTurn(1);

        AtomicInteger openAiCallCount = new AtomicInteger();
        List<String> receivedBodies = new CopyOnWriteArrayList<>();

        server.createContext("/chat/completions", exchange -> {
            int round = openAiCallCount.incrementAndGet();
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            receivedBodies.add(body);

            String responseJson;
            if (round == 1) {
                // Vòng 1: Model yêu cầu gọi 2 tools cùng lúc trong khi maxToolCallsPerTurn = 1
                responseJson = """
                    {
                      "id": "chatcmpl-round-1",
                      "choices": [
                        {
                          "message": {
                            "role": "assistant",
                            "content": null,
                            "tool_calls": [
                              {
                                "id": "call_1",
                                "type": "function",
                                "function": {
                                  "name": "get_my_submitter_request_status",
                                  "arguments": "{}"
                                }
                              },
                              {
                                "id": "call_2",
                                "type": "function",
                                "function": {
                                  "name": "get_my_document_review_status",
                                  "arguments": "{}"
                                }
                              }
                            ]
                          },
                          "finish_reason": "tool_calls"
                        }
                      ],
                      "usage": {"prompt_tokens": 120, "completion_tokens": 30, "total_tokens": 150}
                    }
                    """;
            } else {
                // Vòng 2: Model nhận kết quả tool và trả lời JSON cuối cùng
                responseJson = """
                    {
                      "id": "chatcmpl-round-2",
                      "choices": [
                        {
                          "message": {
                            "role": "assistant",
                            "content": "{\\"answer\\": \\"Đơn đăng ký quyền Submitter (#88) của bạn đã được duyệt và tài liệu nói về Spring Boot [S1].\\", \\"status\\": \\"ANSWER\\"}"
                          },
                          "finish_reason": "stop"
                        }
                      ],
                      "usage": {"prompt_tokens": 210, "completion_tokens": 45, "total_tokens": 255}
                    }
                    """;
            }
            byte[] bytes = responseJson.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            try (var os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });
        server.start();

        var provider = new OpenAiChatProvider(properties, JsonMapper.builder().build(), toolRegistry);
        AssistantFailure limit = assertThrows(AssistantFailure.class, () -> provider.generate(
                "Kiểm tra quyền Submitter của tôi và giải thích đoạn tài liệu",
                "",
                "[S1] Trang 1\nSpring Boot giúp tạo ứng dụng nhanh.",
                10L
        ));
        assertEquals("RATE_LIMITED", limit.code);
        assertEquals(1, openAiCallCount.get());

        // Kiểm tra CitationValidationService.validateToolOnlyAnswer chặn citation giả và URL tự bịa
        var citationValidator = new CitationValidationService();
        assertEquals("Đơn của bạn đã được duyệt.", citationValidator.validateToolOnlyAnswer("Đơn của bạn đã được duyệt."));
        assertThrows(AssistantFailure.class, () -> citationValidator.validateToolOnlyAnswer("Đơn đã duyệt [1]."));
        assertThrows(AssistantFailure.class, () -> citationValidator.validateToolOnlyAnswer("Xem tại https://evil.test"));

        // Reject an oversized tool batch before executing any calls from that batch.
        assertTrue(receivedBodies.get(0).contains("\"tool_choice\":\"auto\""));
        verify(submitterRequestRepository, never()).findByRequesterIdOrderByCreatedAtDesc(eq(10L), any());
        verify(documentRepository, never()).findByCreatedByIdOrderByCreatedAtDesc(anyLong());
    }
}
