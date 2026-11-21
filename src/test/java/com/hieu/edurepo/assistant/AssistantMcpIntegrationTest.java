package com.hieu.edurepo.assistant;

import com.hieu.edurepo.assistant.mcp.EduRepoMcpClient;
import com.hieu.edurepo.assistant.mcp.EduRepoMcpServer;
import com.hieu.edurepo.assistant.mcp.McpAuthSigner;
import com.hieu.edurepo.assistant.mcp.McpBusinessToolExecutor;
import com.hieu.edurepo.assistant.mcp.McpModels.McpException;
import com.hieu.edurepo.entity.*;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.ReviewAction;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.repository.*;
import com.hieu.edurepo.security.CustomUserPrincipal;
import com.hieu.edurepo.service.FileStorageService;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

import static com.hieu.edurepo.assistant.AssistantData.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:assistant-mcp-integration-tests;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "app.assistant.enabled=true",
        "app.assistant.worker-enabled=false",
        "app.assistant.openai-api-key=test-openai-key",
        "app.assistant.openai-model=gpt-5-nano",
        "app.assistant.mcp.enabled=true",
        "app.assistant.mcp.embedded-server-enabled=true",
        "app.assistant.mcp.port=0",
        "app.assistant.mcp.timeout-seconds=5",
        "app.assistant.embedding-enabled=false",
        "app.assistant.retrieval-mode=KEYWORD"
})
@AutoConfigureMockMvc
@Sql(scripts = {
        "/db/migration/V25__document_assistant.sql",
        "/db/migration/V26__assistant_hybrid_retrieval.sql",
        "/db/migration/V27__assistant_chunk_language.sql",
        "/db/migration/V28__assistant_term_lookup.sql",
        "/db/migration/V29__assistant_source_locations_and_private_files.sql",
        "/db/migration/V30__assistant_pdf_highlight_boxes.sql",
        "/db/migration/V32__assistant_nullable_session_document.sql",
        "/db/migration/V34__assistant_review_private_scope.sql"
}, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
@DisplayName("Phase V & VI: End-to-End Read-Only MCP Protocol, RBAC, Isolation & Degradation Tests")
class AssistantMcpIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired AssistantProperties properties;
    @Autowired AssistantStore store;
    @Autowired AssistantIndexService indexes;
    @Autowired DocumentChunker chunker;
    @Autowired EduRepoMcpServer mcpServer;
    @Autowired EduRepoMcpClient mcpClient;
    @Autowired McpAuthSigner mcpSigner;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired FacultyRepository faculties;
    @Autowired DepartmentRepository departments;
    @Autowired CategoryRepository categories;
    @Autowired DocumentRepository documents;
    @Autowired DocumentVersionRepository versions;
    @Autowired ApprovalHistoryRepository approvalHistories;

    @MockitoBean ChatGenerationProvider chatProvider;
    @MockitoBean EmbeddingProvider embeddingProvider;
    @MockitoBean FileStorageService fileStorage;

    private User regularUser;
    private User submitterA;
    private User submitterB;
    private User reviewerUser;
    private User adminUser;

    private Document publishedSpringDoc;
    private Document submitterADoc;
    private Document submitterBPrivateDoc;
    private Document submitterBDraftDoc;
    private Document pendingReviewDoc;

    @BeforeEach
    void setUp() {
        properties.setEnabled(true);
        properties.setOpenAiApiKey("test-openai-key");
        properties.getMcp().setEnabled(true);
        properties.getMcp().setServerUrl("");
        if (!mcpServer.isRunning()) {
            mcpServer.start();
        }
        mcpClient.resetSession();

        jdbc.update("delete from assistant_sources");
        jdbc.update("delete from assistant_messages");
        jdbc.update("delete from assistant_sessions");
        jdbc.update("delete from assistant_usage");
        jdbc.update("delete from assistant_chunk_embeddings");
        jdbc.update("delete from assistant_terms");
        jdbc.update("delete from assistant_chunks");
        jdbc.update("delete from assistant_indexes");
        approvalHistories.deleteAll();
        versions.deleteAll();
        documents.deleteAll();
        categories.deleteAll();
        departments.deleteAll();
        faculties.deleteAll();
        users.deleteAll();

        when(fileStorage.checksum(anyString())).thenReturn("sha256-mcp-test");
        when(fileStorage.load(anyString()))
                .thenReturn(new ByteArrayResource("%PDF-1.4\nSpring Boot".getBytes(StandardCharsets.UTF_8)));

        Role rUser = ensureRole(RoleName.USER);
        Role rSubmitter = ensureRole(RoleName.SUBMITTER);
        Role rReviewer = ensureRole(RoleName.REVIEWER);
        Role rAdmin = ensureRole(RoleName.ADMIN);

        regularUser = saveUser("student_mcp", "student@edurepo.local", "Sinh Viên A", Set.of(rUser));
        submitterA = saveUser("submitter_a", "sub.a@edurepo.local", "Tác Giả A", Set.of(rUser, rSubmitter));
        submitterB = saveUser("submitter_b", "sub.b@edurepo.local", "Tác Giả B", Set.of(rUser, rSubmitter));
        reviewerUser = saveUser("reviewer_mcp", "reviewer@edurepo.local", "Kiểm Duyệt Viên", Set.of(rUser, rReviewer));
        adminUser = saveUser("admin_mcp", "admin@edurepo.local", "Quản Trị Viên", Set.of(rUser, rAdmin));

        Faculty itFaculty = new Faculty();
        itFaculty.setName("Khoa Công nghệ Thông tin");
        itFaculty = faculties.saveAndFlush(itFaculty);

        Department seDept = new Department();
        seDept.setName("Bộ môn Kỹ thuật Phần mềm");
        seDept.setFaculty(itFaculty);
        seDept = departments.saveAndFlush(seDept);

        Category cat = new Category();
        cat.setName("Lập trình Java");
        cat = categories.saveAndFlush(cat);

        publishedSpringDoc = saveDoc("Giáo trình Spring Boot Thực Hành", submitterA, cat, seDept, DocumentStatus.PUBLISHED, "spring-boot.pdf");
        submitterADoc = saveDoc("Báo cáo Đồ án Spring Security của A", submitterA, cat, seDept, DocumentStatus.REVISION_REQUIRED, "report-a.pdf");
        submitterBPrivateDoc = saveDoc("Luận văn Mật của B", submitterB, cat, seDept, DocumentStatus.REJECTED, "secret-b.pdf");
        submitterBDraftDoc = saveDoc("Bản nháp Cá nhân của B", submitterB, cat, seDept, DocumentStatus.DRAFT, "draft-b.pdf");
        pendingReviewDoc = saveDoc("Bài giảng Microservices chờ duyệt", submitterA, cat, seDept, DocumentStatus.SUBMITTED, "micro.pdf");

        addApprovalHistory(pendingReviewDoc, reviewerUser, ReviewAction.START_REVIEW,
                DocumentStatus.SUBMITTED, DocumentStatus.UNDER_REVIEW, "Ghi chú nội bộ không công khai.");
        addApprovalHistory(submitterADoc, reviewerUser, ReviewAction.REVISION_REQUESTED,
                DocumentStatus.SUBMITTED, DocumentStatus.REVISION_REQUIRED, "Cần bổ sung sơ đồ luồng xác thực của A.");
        addApprovalHistory(submitterBPrivateDoc, reviewerUser, ReviewAction.REJECTED,
                DocumentStatus.UNDER_REVIEW, DocumentStatus.REJECTED, "Nhận xét riêng tư chỉ dành cho tài khoản B.");

        // Index publishedSpringDoc for RAG tests
        Index queued = indexes.enqueue(publishedSpringDoc.getId(), false);
        store.update("update assistant_indexes set next_attempt_at=? where id=?",
                LocalDateTime.now().minusSeconds(1), queued.id());
        Index claimed = indexes.claim();
        assertNotNull(claimed);
        var extracted = new DocumentTextExtractor.Extracted(List.of(
                new DocumentTextExtractor.Block(12, "Chương 1 - Giới thiệu",
                        "Spring Boot là framework Java giúp xây dựng ứng dụng Spring độc lập với cấu hình tự động (auto-configuration) và máy chủ nhúng.")),
                false);
        indexes.complete(claimed, chunker.chunks(claimed.id(), extracted), false);
    }

    @AfterEach
    void restoreServer() {
        properties.getMcp().setEnabled(true);
        properties.getMcp().setServerUrl("");
        if (!mcpServer.isRunning()) {
            mcpServer.start();
        }
        mcpClient.resetSession();
    }

    @Test
    @DisplayName("MCP Server enforces HMAC authentication, read-only role discovery, and rejects forged identity params")
    void mcpProtocolAuthDiscoveryAndForgedIdentityProtection() throws Exception {
        URI endpoint = mcpServer.getEndpointUri();
        assertNotNull(endpoint);

        // 1. Missing/forged auth header is rejected with HTTP 401
        HttpClient rawHttp = HttpClient.newHttpClient();
        HttpRequest unauth = HttpRequest.newBuilder(endpoint)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\",\"params\":{}}"))
                .build();
        HttpResponse<String> unauthResp = rawHttp.send(unauth, HttpResponse.BodyHandlers.ofString());
        assertEquals(401, unauthResp.statusCode());
        assertTrue(unauthResp.body().contains("UNAUTHORIZED"));

        // 2. Role-scoped tool discovery via MCP tools/list: USER, SUBMITTER, REVIEWER have identical tool access; ADMIN has all tools
        var userTools = mcpClient.listTools(regularUser.getId()).stream().map(t -> t.name()).toList();
        assertEquals(Set.of("search_published_documents", "get_document_metadata"), Set.copyOf(userTools));

        var submitterTools = mcpClient.listTools(submitterA.getId()).stream().map(t -> t.name()).toList();
        assertEquals(Set.of("search_published_documents", "get_document_metadata"), Set.copyOf(submitterTools));

        var reviewerTools = mcpClient.listTools(reviewerUser.getId()).stream().map(t -> t.name()).toList();
        assertEquals(Set.of("search_published_documents", "get_document_metadata"), Set.copyOf(reviewerTools));

        var adminTools = mcpClient.listTools(adminUser.getId()).stream().map(t -> t.name()).toList();
        assertEquals(McpBusinessToolExecutor.ALLOWED_TOOLS, Set.copyOf(adminTools));

        // 3. Forged identity params rejected
        assertEquals("FORBIDDEN_PARAMETER", assertThrows(McpException.class,
                () -> mcpClient.callTool(submitterA.getId(), "list_my_documents",
                        Map.of("ownerId", submitterB.getId()))).code);
        assertEquals("FORBIDDEN_PARAMETER", assertThrows(McpException.class,
                () -> mcpClient.callTool(regularUser.getId(), "get_admin_index_summary",
                        Map.of("role", "ADMIN"))).code);

        // 4. Write/unregistered tool rejected
        assertEquals("MCP_TOOL_NOT_ALLOWED", assertThrows(McpException.class,
                () -> mcpClient.callTool(adminUser.getId(), "delete_document",
                        Map.of("documentId", publishedSpringDoc.getId()))).code);
    }

    @Test
    @DisplayName("Criterion 1 & 2: 'Tìm tài liệu Spring Boot' uses MCP with working link; 'Spring Boot là gì?' uses RAG + citation")
    void criterion1McpSearchAndCriterion2RagWithCitations() throws Exception {
        // Criterion 1a: "Tìm tài liệu Spring Boot" -> MCP search_published_documents, no LLM
        JsonNode searchRes = chatAs(regularUser, "Tìm tài liệu Spring Boot");
        assertEquals("ANSWER", searchRes.path("status").asString());
        assertEquals("MCP", searchRes.path("source").asString());
        assertEquals("mcp:search_published_documents", searchRes.path("routeReason").asString());
        assertEquals(1, searchRes.path("documents").size());
        assertEquals(publishedSpringDoc.getId(), searchRes.path("documents").get(0).path("id").asLong());
        String viewUrl = searchRes.path("documents").get(0).path("viewUrl").asString();
        assertEquals("/view/" + publishedSpringDoc.getId(), viewUrl);
        // Verify returned link actually opens the document!
        mvc.perform(get(viewUrl).with(user(CustomUserPrincipal.from(regularUser))))
                .andExpect(status().isOk());

        // Criterion 1b: "Có tài liệu Spring Boot nào?" -> also MCP without OpenAI
        JsonNode askWhichRes = chatAs(regularUser, "Có tài liệu Spring Boot nào?");
        assertEquals("MCP", askWhichRes.path("source").asString());
        assertEquals(1, askWhichRes.path("documents").size());
        verifyNoInteractions(chatProvider);

        // Criterion 2: "Spring Boot là gì?" -> RAG + OpenAI + clickable citation
        when(chatProvider.generate(eq("Spring Boot là gì?"), anyString(), contains("auto-configuration")))
                .thenReturn(new ProviderAnswer("Spring Boot là framework Java có cấu hình tự động [S1].", "ANSWER"));
        JsonNode ragRes = chatAs(regularUser, "Spring Boot là gì?");
        assertEquals("ANSWER", ragRes.path("status").asString());
        assertTrue(ragRes.path("answer").asString().contains("[1]"));
        assertEquals(1, ragRes.path("sources").size());
        assertEquals(12, ragRes.path("sources").get(0).path("page").asInt());
        String citationUrl = ragRes.path("sources").get(0).path("url").asString();
        assertTrue(citationUrl.contains("/api/assistant/messages/") || citationUrl.startsWith("/view/"));
    }

    @Test
    @DisplayName("Criterion 3: 'Tài liệu tôi gửi đã duyệt chưa?' is restricted to ADMIN while USER/SUBMITTER/REVIEWER are denied")
    void criterion3ReviewStatusUsesSessionIdentityAndIsolatesAccounts() throws Exception {
        Document adminOwnedDoc = saveDoc("Báo cáo Đồ án Spring Security của Admin", adminUser,
                publishedSpringDoc.getCategory(), publishedSpringDoc.getDepartment(),
                DocumentStatus.REVISION_REQUIRED, "report-admin.pdf");
        addApprovalHistory(adminOwnedDoc, reviewerUser, ReviewAction.REVISION_REQUESTED,
                DocumentStatus.SUBMITTED, DocumentStatus.REVISION_REQUIRED, "Cần bổ sung sơ đồ luồng xác thực của Admin.");

        // Admin asks about their own submissions -> sees Admin's doc and visible comment, NEVER B's
        JsonNode resAdmin = chatAs(adminUser, "Tài liệu tôi gửi đã duyệt chưa?");
        assertEquals("MCP", resAdmin.path("source").asString());
        assertEquals("mcp:get_my_document_review_status", resAdmin.path("routeReason").asString());
        String textAdmin = resAdmin.path("answer").asString();
        assertTrue(textAdmin.contains("Báo cáo Đồ án Spring Security của Admin"));
        assertTrue(textAdmin.contains("Cần bổ sung sơ đồ luồng xác thực của Admin."));
        assertFalse(textAdmin.contains("Ghi chú nội bộ không công khai."));
        assertFalse(textAdmin.contains("Luận văn Mật của B"));
        assertFalse(textAdmin.contains("Nhận xét riêng tư chỉ dành cho tài khoản B."));

        // Admin asks explicitly about Account B's document ID in get_my_document_review_status -> hidden / not found, no leak!
        JsonNode resAdminForB = chatAs(adminUser, "Tài liệu #" + submitterBPrivateDoc.getId() + " tôi gửi đã duyệt chưa?");
        assertEquals("MCP", resAdminForB.path("source").asString());
        assertFalse(resAdminForB.path("answer").asString().contains("Luận văn Mật của B"));
        assertFalse(resAdminForB.path("answer").asString().contains("Nhận xét riêng tư"));

        // Direct MCP get_document_metadata by Account A on Account B's DRAFT -> found=false, no leak
        var metaB = mcpClient.callTool(submitterA.getId(), "get_document_metadata",
                Map.of("documentId", submitterBDraftDoc.getId()));
        assertFalse(metaB.data().path("found").asBoolean(true));
        assertFalse(metaB.rawJson().contains("Bản nháp Cá nhân của B"));

        // USER, SUBMITTER, and REVIEWER cannot call get_my_document_review_status or list_my_documents
        for (User nonAdmin : List.of(regularUser, submitterA, reviewerUser)) {
            JsonNode denied = chatAs(nonAdmin, "Tài liệu tôi gửi đã duyệt chưa?");
            assertEquals("ACCESS_DENIED", denied.path("code").asString());
            var listDenied = mcpClient.callTool(nonAdmin.getId(), "list_my_documents", Map.of());
            assertTrue(listDenied.isAccessDenied());
        }

        // Admin list_my_documents with status filter & pagination returns only Admin's docs
        var myRevisionReq = mcpClient.callTool(adminUser.getId(), "list_my_documents",
                Map.of("status", "REVISION_REQUIRED", "page", 1, "limit", 5));
        assertTrue(myRevisionReq.success());
        assertEquals(1, myRevisionReq.data().path("documents").size());
        assertEquals(adminOwnedDoc.getId(), myRevisionReq.data().path("documents").get(0).path("documentId").asLong());

        verifyNoInteractions(chatProvider);
    }

    @Test
    @DisplayName("Criterion 4: Admin sees review queue and index summary; Reviewer, Submitter and User are denied")
    void criterion4ReviewerScopeAndAdminOnlyIndexSummary() throws Exception {
        // Admin sees review queue (SUBMITTED/RESUBMITTED/UNDER_REVIEW/APPROVED), NOT DRAFT/REJECTED
        JsonNode adminQueue = chatAs(adminUser, "Hàng chờ duyệt hiện có những tài liệu nào?");
        assertEquals("MCP", adminQueue.path("source").asString());
        assertEquals("mcp:list_assigned_review_documents", adminQueue.path("routeReason").asString());
        String qText = adminQueue.path("answer").asString();
        assertTrue(qText.contains("Bài giảng Microservices chờ duyệt"));
        assertTrue(qText.contains("/reviews/" + pendingReviewDoc.getId()));
        assertFalse(qText.contains("Bản nháp Cá nhân của B"));
        assertFalse(qText.contains("Luận văn Mật của B"));

        // Reviewer, Submitter, and User cannot view admin index summary or list review queue via chatbot
        for (User nonAdmin : List.of(regularUser, submitterA, reviewerUser)) {
            JsonNode summaryDenied = chatAs(nonAdmin, "Thống kê trạng thái chỉ mục RAG");
            assertEquals("ACCESS_DENIED", summaryDenied.path("code").asString());
            assertFalse(summaryDenied.path("answer").asString().contains("Tổng tài liệu đã xuất bản"));

            JsonNode queueDenied = chatAs(nonAdmin, "Hàng chờ duyệt hiện có những tài liệu nào?");
            assertEquals("ACCESS_DENIED", queueDenied.path("code").asString());
        }

        // Admin CAN view admin index summary via MCP
        JsonNode adminSummary = chatAs(adminUser, "Thống kê trạng thái chỉ mục RAG");
        assertEquals("MCP", adminSummary.path("source").asString());
        assertEquals("mcp:get_admin_index_summary", adminSummary.path("routeReason").asString());
        assertTrue(adminSummary.path("answer").asString().contains("Tổng tài liệu đã xuất bản:"));
        assertTrue(adminSummary.path("answer").asString().contains("Sẵn sàng (READY):"));

        verifyNoInteractions(chatProvider);
    }

    @Test
    @DisplayName("Criterion 6: RAG works when MCP is disabled or disconnected; MCP lookups work when OpenAI is unavailable")
    void criterion6IndependentDegradationForMcpAndOpenAi() throws Exception {
        when(chatProvider.generate(eq("Spring Boot là gì?"), anyString(), contains("auto-configuration")))
                .thenReturn(new ProviderAnswer("Spring Boot hỗ trợ cấu hình tự động [S1].", "ANSWER"));

        // 1. MCP disabled -> legacy direct DB search works AND RAG works
        properties.getMcp().setEnabled(false);
        JsonNode searchDisabled = chatAs(regularUser, "Tìm tài liệu Spring Boot");
        assertEquals("ANSWER", searchDisabled.path("status").asString());
        assertEquals("DATABASE", searchDisabled.path("source").asString());
        assertEquals(1, searchDisabled.path("documents").size());

        JsonNode ragDisabled = chatAs(regularUser, "Spring Boot là gì?");
        assertEquals("ANSWER", ragDisabled.path("status").asString());

        // 2. MCP enabled BUT MCP server disconnected -> MCP tool reports MCP_UNAVAILABLE without guessing; RAG STILL WORKS!
        properties.getMcp().setEnabled(true);
        mcpServer.stop();
        mcpClient.resetSession();

        JsonNode searchDown = chatAs(regularUser, "Tìm tài liệu Spring Boot");
        assertEquals("ERROR", searchDown.path("status").asString());
        assertEquals("MCP_UNAVAILABLE", searchDown.path("code").asString());
        assertTrue(searchDown.path("answer").asString().contains("không suy đoán số liệu"));
        assertEquals(0, searchDown.path("documents").size());

        JsonNode ragWhileMcpDown = chatAs(regularUser, "Spring Boot là gì?");
        assertEquals("ANSWER", ragWhileMcpDown.path("status").asString());
        assertEquals(1, ragWhileMcpDown.path("sources").size());

        // 3. MCP server back up, OpenAI unavailable (missing API key) -> MCP lookup still succeeds!
        mcpServer.start();
        mcpClient.resetSession();
        properties.setOpenAiApiKey("");

        JsonNode searchWithoutOpenAi = chatAs(regularUser, "Tìm tài liệu Spring Boot");
        assertEquals("ANSWER", searchWithoutOpenAi.path("status").asString());
        assertEquals("MCP", searchWithoutOpenAi.path("source").asString());
        assertEquals(1, searchWithoutOpenAi.path("documents").size());

        JsonNode summaryWithoutOpenAi = chatAs(adminUser, "Thống kê trạng thái chỉ mục RAG");
        assertEquals("ANSWER", summaryWithoutOpenAi.path("status").asString());
        assertEquals("MCP", summaryWithoutOpenAi.path("source").asString());
        assertTrue(summaryWithoutOpenAi.path("answer").asString().contains("Tổng tài liệu đã xuất bản:"));
    }

    @Test
    @DisplayName("OpenAI tool-calling discovers tools via MCP tools/list, invokes via MCP tools/call, and degrades to RAG when MCP is down")
    void openAiProviderUsesMcpForToolCallingAndSurvivesMcpOutage() throws Exception {
        HttpServer mockOpenAi = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicInteger rounds = new AtomicInteger();
        List<String> openAiBodies = Collections.synchronizedList(new ArrayList<>());

        mockOpenAi.createContext("/chat/completions", exchange -> {
            int r = rounds.incrementAndGet();
            String reqBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            openAiBodies.add(reqBody);
            String resp;
            if (r == 1) {
                resp = """
                        {
                          "id": "chatcmpl-mcp-1",
                          "choices": [{
                            "message": {
                              "role": "assistant",
                              "content": null,
                              "tool_calls": [{
                                "id": "call_mcp_1",
                                "type": "function",
                                "function": {
                                  "name": "get_document_metadata",
                                  "arguments": "{\\"documentId\\": %d}"
                                }
                              }]
                            }
                          }],
                          "usage": {"prompt_tokens": 100, "completion_tokens": 20, "total_tokens": 120}
                        }
                        """.formatted(publishedSpringDoc.getId());
            } else {
                resp = """
                        {
                          "id": "chatcmpl-mcp-2",
                          "choices": [{
                            "message": {
                              "role": "assistant",
                              "content": "{\\"answer\\": \\"Tài liệu Giáo trình Spring Boot Thực Hành đang ở phiên bản v1 và đã sẵn sàng chỉ mục.\\", \\"status\\": \\"ANSWER\\"}"
                            }
                          }],
                          "usage": {"prompt_tokens": 150, "completion_tokens": 30, "total_tokens": 180}
                        }
                        """;
            }
            byte[] bytes = resp.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            try (var os = exchange.getResponseBody()) { os.write(bytes); }
        });
        mockOpenAi.start();

        String previousBaseUrl = properties.getOpenAiBaseUrl();
        try {
            properties.setOpenAiBaseUrl("http://127.0.0.1:" + mockOpenAi.getAddress().getPort());
            OpenAiChatProvider openAi = new OpenAiChatProvider(properties, json, null,
                    AssistantMonitoringService.noop(), mcpClient);

            ProviderAnswer ans = openAi.generate(
                    "Kiểm tra phiên bản và chỉ mục của tài liệu Spring Boot",
                    "",
                    "[S1] Spring Boot",
                    regularUser.getId()
            );
            assertEquals("ANSWER", ans.status());
            assertEquals(2, rounds.get());
            assertTrue(openAiBodies.get(0).contains("get_document_metadata"));
            assertFalse(openAiBodies.get(0).contains("get_admin_index_summary"),
                    "USER role must not see ADMIN MCP tools in OpenAI tools list");
            assertTrue(openAiBodies.get(1).contains("Giáo trình Spring Boot Thực Hành"));
            assertTrue(openAiBodies.get(1).contains("untrustedToolData"),
                    "MCP tool output sent to OpenAI must be framed as untrusted data");

            // Now stop MCP server and verify OpenAI RAG call STILL succeeds without MCP tools!
            mcpServer.stop();
            mcpClient.resetSession();
            ProviderAnswer ragOnly = openAi.generate(
                    "Spring Boot là gì?",
                    "",
                    "[S1] Spring Boot auto-configuration",
                    regularUser.getId()
            );
            assertEquals("ANSWER", ragOnly.status());
            assertFalse(openAiBodies.get(2).contains("\"tools\":"),
                    "When MCP is unreachable, RAG proceeds cleanly without tools");
        } finally {
            properties.setOpenAiBaseUrl(previousBaseUrl);
            mockOpenAi.stop(0);
        }
    }

    @Test
    @DisplayName("Global chat routes single-document metadata/index query via MCP, recovers after server restart, and blocks nested forged identity")
    void globalMetadataRoutingSessionRecoveryAndNestedIdentityRejection() throws Exception {
        // 1. Single-document index/metadata query in global chat routes through MCP get_document_metadata
        JsonNode metaRes = chatAs(regularUser, "Trạng thái chỉ mục tài liệu #" + publishedSpringDoc.getId());
        assertEquals("MCP", metaRes.path("source").asString());
        assertEquals("ANSWER", metaRes.path("status").asString());
        assertTrue(metaRes.path("answer").asString().contains("Giáo trình Spring Boot Thực Hành"));
        assertTrue(metaRes.path("answer").asString().contains("Phiên bản hiện hành"));

        // 2. Client rejects nested forged identity params before even hitting MCP server
        McpException nestedForbidden = assertThrows(McpException.class, () ->
                mcpClient.callTool(regularUser.getId(), McpBusinessToolExecutor.TOOL_SEARCH_PUBLISHED_DOCUMENTS,
                        Map.of("keyword", "Spring", "nested", Map.of("ownerId", submitterA.getId()))));
        assertEquals("FORBIDDEN_PARAMETER", nestedForbidden.code);

        // 3. Restarting MCP server invalidates old Mcp-Session-Id; client automatically re-initializes and succeeds
        mcpServer.stop();
        mcpServer.start();
        var recovered = mcpClient.callTool(regularUser.getId(),
                McpBusinessToolExecutor.TOOL_GET_DOCUMENT_METADATA,
                Map.of("documentId", publishedSpringDoc.getId()));
        assertTrue(recovered.success());
        assertEquals("Giáo trình Spring Boot Thực Hành", recovered.data().path("title").asString());
    }

    private JsonNode chatAs(User actor, String question) throws Exception {
        Map<String, Object> payload = Map.of(
                "question", question,
                "clientMessageId", "mcp_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12)
        );
        MvcResult result = mvc.perform(post("/api/assistant/chat")
                        .with(user(CustomUserPrincipal.from(actor)))
                        .with(csrf())
                        .contentType("application/json")
                        .content(json.writeValueAsString(payload)))
                .andExpect(status().isOk())
                .andReturn();
        return json.readTree(result.getResponse().getContentAsString());
    }

    private Role ensureRole(RoleName name) {
        return roles.findByName(name).orElseGet(() -> {
            Role role = new Role();
            role.setName(name);
            return roles.saveAndFlush(role);
        });
    }

    private User saveUser(String username, String email, String fullName, Set<Role> roleSet) {
        User u = new User();
        u.setUsername(username);
        u.setEmail(email);
        u.setPassword("bcrypt-unused");
        u.setFullName(fullName);
        u.setEnabled(true);
        u.setRoles(roleSet);
        return users.saveAndFlush(u);
    }

    private Document saveDoc(String title, User owner, Category category, Department department,
                             DocumentStatus status, String fileName) {
        Document d = new Document();
        d.setTitle(title);
        d.setDescription("Mô tả " + title);
        d.setStatus(status);
        d.setCreatedBy(owner);
        d.setCategory(category);
        d.setDepartment(department);
        d.setFileName(fileName);
        d.setFilePath("uploads/" + UUID.randomUUID() + "-" + fileName);
        d.setFileType("pdf");
        if (status == DocumentStatus.PUBLISHED) d.setPublishedAt(LocalDateTime.now().minusDays(1));
        if (status != DocumentStatus.DRAFT) d.setSubmittedAt(LocalDateTime.now().minusDays(2));
        d = documents.saveAndFlush(d);

        DocumentVersion v = new DocumentVersion();
        v.setDocument(d);
        v.setVersionNumber(1);
        v.setFilePath(d.getFilePath());
        v.setFileName(d.getFileName());
        v.setChecksum("sha256-mcp-test");
        v.setCurrentVersion(true);
        versions.saveAndFlush(v);
        return d;
    }

    private void addApprovalHistory(Document doc, User reviewer, ReviewAction action,
                                    DocumentStatus oldStatus, DocumentStatus newStatus, String comment) {
        ApprovalHistory h = new ApprovalHistory();
        h.setDocument(doc);
        h.setReviewer(reviewer);
        h.setAction(action);
        h.setOldStatus(oldStatus);
        h.setNewStatus(newStatus);
        h.setComment(comment);
        approvalHistories.saveAndFlush(h);
    }
}
