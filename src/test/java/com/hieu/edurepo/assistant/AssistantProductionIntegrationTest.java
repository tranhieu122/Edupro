package com.hieu.edurepo.assistant;

import com.hieu.edurepo.assistant.service.ConversationService;
import com.hieu.edurepo.assistant.retrieval.AssistantIndexService;
import com.hieu.edurepo.assistant.retrieval.AssistantStore;
import com.hieu.edurepo.assistant.retrieval.DocumentChunker;
import com.hieu.edurepo.assistant.retrieval.DocumentRetrievalService;
import com.hieu.edurepo.assistant.retrieval.DocumentTextExtractor;
import com.hieu.edurepo.assistant.retrieval.EmbeddingService;
import com.hieu.edurepo.assistant.security.AssistantAccessPolicy;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.entity.*;
import com.hieu.edurepo.enums.*;
import com.hieu.edurepo.repository.*;
import com.hieu.edurepo.security.CustomUserPrincipal;
import com.hieu.edurepo.service.FileStorageService;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.io.FileSystemResource;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

import static com.hieu.edurepo.assistant.dto.AssistantData.*;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Full end-to-end production integration tests across migration, reindex,
 * OpenAI HTTP error handling (local mock server only), CSRF/session/RBAC,
 * private file isolation, stale index rejection, KEYWORD_FALLBACK, and HIGHLIGHT_UNAVAILABLE.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:assistant-prod-it;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "app.assistant.enabled=true",
        "app.assistant.worker-enabled=false",
        "app.assistant.openai-api-key=sk-fake-it-secret-key-never-real",
        "app.assistant.openai-model=gpt-5-nano",
        "app.assistant.retrieval-mode=HYBRID",
        "app.assistant.embedding-enabled=true",
        "app.assistant.embedding-model=text-embedding-3-small",
        "app.assistant.embedding-dimensions=3",
        "app.assistant.embedding-query-cache-enabled=false",
        "app.assistant.retry-backoff-millis=10"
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
class AssistantProductionIntegrationTest {

    @TempDir Path tempDir;

    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired DocumentRepository documents;
    @Autowired DocumentVersionRepository versions;
    @Autowired AssistantStore store;
    @Autowired AssistantIndexService indexes;
    @Autowired AssistantAccessPolicy access;
    @Autowired DocumentRetrievalService retrieval;
    @Autowired DocumentChunker chunker;
    @Autowired EmbeddingService embeddingService;
    @Autowired ConversationService conversations;
    @Autowired AssistantProperties properties;
    @Autowired ObjectMapper json;

    @MockitoBean FileStorageService storage;

    private HttpServer mockOpenAi;
    private AtomicInteger chatStatus;
    private AtomicInteger chatDelayMs;
    private AtomicReference<String> chatAnswerContent;
    private AtomicInteger embedStatus;
    private AtomicInteger embedDims;
    private AtomicReference<String> lastEmbedModel;
    private User userA;
    private User userB;
    private User admin;

    @BeforeEach
    void setUp() throws Exception {
        chatStatus = new AtomicInteger(200);
        chatDelayMs = new AtomicInteger(0);
        chatAnswerContent = new AtomicReference<>("{\"answer\":\"Đa hình trong Java cho phép nhiều cài đặt [S1].\",\"status\":\"ANSWER\"}");
        embedStatus = new AtomicInteger(200);
        embedDims = new AtomicInteger(3);
        lastEmbedModel = new AtomicReference<>("");

        mockOpenAi = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockOpenAi.createContext("/chat/completions", exchange -> {
            if (chatDelayMs.get() > 0) {
                try { Thread.sleep(chatDelayMs.get()); } catch (InterruptedException ignored) {}
            }
            int code = chatStatus.get();
            String body;
            if (code == 200) {
                body = json.writeValueAsString(Map.of(
                        "id", "chatcmpl-local-mock",
                        "choices", List.of(Map.of("message", Map.of("role", "assistant", "content", chatAnswerContent.get()))),
                        "usage", Map.of("prompt_tokens", 20, "completion_tokens", 10, "total_tokens", 30)
                ));
            } else if (code == 429) {
                body = "{\"error\":{\"code\":\"rate_limit_exceeded\",\"message\":\"raw-secret-provider-body\"}}";
            } else {
                body = "{\"error\":{\"message\":\"raw-secret-provider-body sk-fake-it-secret-key-never-real\"}}";
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(code, bytes.length);
            try (var os = exchange.getResponseBody()) { os.write(bytes); }
        });

        mockOpenAi.createContext("/embeddings", exchange -> {
            String req = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            var reqNode = json.readTree(req);
            lastEmbedModel.set(reqNode.path("model").asString(""));
            int inputCount = reqNode.path("input").isArray() ? reqNode.path("input").size() : 1;
            int code = embedStatus.get();
            String body;
            if (code == 200) {
                int dims = embedDims.get();
                var data = new ArrayList<Map<String, Object>>();
                for (int i = 0; i < inputCount; i++) {
                    String inputText = reqNode.path("input").isArray()
                            ? reqNode.path("input").path(i).asString("")
                            : reqNode.path("input").asString("");
                    boolean privateQuery = inputText.contains("XQ9942");
                    var vec = new ArrayList<Double>(dims);
                    for (int d = 0; d < dims; d++) {
                        if (privateQuery) vec.add(d == 1 ? 1.0 : 0.0);
                        else vec.add(d == 0 ? 1.0 : 0.0);
                    }
                    data.add(Map.of("index", i, "embedding", vec));
                }
                body = json.writeValueAsString(Map.of(
                        "data", data,
                        "model", reqNode.path("model").asString("text-embedding-3-small"),
                        "usage", Map.of("prompt_tokens", 5, "total_tokens", 5)
                ));
            } else {
                body = "{\"error\":{\"message\":\"embedding error secret body\"}}";
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(code, bytes.length);
            try (var os = exchange.getResponseBody()) { os.write(bytes); }
        });
        mockOpenAi.start();

        properties.setEnabled(true);
        properties.setOpenAiApiKey("sk-fake-it-secret-key-never-real");
        properties.setOpenAiModel("gpt-5-nano");
        properties.setOpenAiBaseUrl("http://127.0.0.1:" + mockOpenAi.getAddress().getPort());
        properties.setRetrievalMode("HYBRID");
        properties.setEmbeddingEnabled(true);
        properties.setEmbeddingModel("text-embedding-3-small");
        properties.setEmbeddingDimensions(3);
        properties.setTimeoutSeconds(15);
        properties.setEmbeddingTimeoutSeconds(5);
        properties.setRequestsPerMinute(100);

        userA = createUser(RoleName.USER);
        userB = createUser(RoleName.USER);
        admin = createUser(RoleName.ADMIN);
    }

    @AfterEach
    void tearDown() {
        if (mockOpenAi != null) mockOpenAi.stop(0);
        store.update("update assistant_indexes set status='INDEX_FAILED' where status in ('QUEUED','PROCESSING')");
    }

    private User createUser(RoleName roleName) {
        var u = new User();
        String name = roleName.name().toLowerCase(Locale.ROOT) + "-" + UUID.randomUUID() + "@example.test";
        u.setUsername(name);
        u.setEmail(name);
        u.setPassword("hashed-unused");
        u.setEnabled(true);
        u.setRoles(Set.of(roles.findByName(roleName).orElseThrow()));
        return users.saveAndFlush(u);
    }

    private Document createPublishedDoc(String title) {
        var d = new Document();
        d.setTitle(title);
        d.setStatus(DocumentStatus.PUBLISHED);
        d.setFileName("guide.pdf");
        d.setFilePath(UUID.randomUUID() + ".pdf");
        d = documents.saveAndFlush(d);
        var v = new DocumentVersion();
        v.setDocument(d);
        v.setVersionNumber(1);
        v.setFileName(d.getFileName());
        v.setFilePath(d.getFilePath());
        v.setChecksum(UUID.randomUUID().toString());
        v.setCurrentVersion(true);
        versions.saveAndFlush(v);
        return d;
    }

    private Document createDraftDoc(String title) {
        var d = new Document();
        d.setTitle(title);
        d.setStatus(DocumentStatus.DRAFT);
        d.setFileName("draft.pdf");
        d.setFilePath(UUID.randomUUID() + ".pdf");
        return documents.saveAndFlush(d);
    }

    private Index indexDocumentWithHybridEmbeddings(Document doc, String text) {
        var queued = indexes.enqueue(doc.getId(), true);
        store.update("update assistant_indexes set next_attempt_at=? where id=?",
                LocalDateTime.now().minusSeconds(1), queued.id());
        var job = indexes.claim();
        assertNotNull(job);
        assertEquals(queued.id(), job.id());
        var extracted = new DocumentTextExtractor.Extracted(List.of(
                new DocumentTextExtractor.Block(4, "Trang 4", text, 0, text.length(), null, null, null, null, "PAGE",
                        595.0, 842.0, 0, List.of(new DocumentTextExtractor.TextSpan(0, text.length(), 48.0, 140.0, 400.0, 14.0, 0)))
        ), false);
        var chunks = chunker.chunks(job.id(), extracted);
        var embOutcome = embeddingService.documents(chunks);
        indexes.complete(job, chunks, false, embOutcome);
        return indexes.ready(doc.getId());
    }

    // -------------------------------------------------------------------------
    // 1. Migration V29 Verification
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("Migration V29 provides all 10 assistant_chunks location columns and private_chat_files table non-destructively")
    void migrationV29SchemaAndAlgorithmVersionAreValid() {
        List<String> columns = store.query(
                "select lower(column_name) as col from information_schema.columns where lower(table_name)='assistant_chunks'",
                (r, n) -> r.getString("col"));
        for (String expected : List.of("start_offset", "end_offset", "page_number", "section_label",
                "paragraph_number", "table_index", "start_line", "end_line", "location_type", "text_hash")) {
            assertTrue(columns.contains(expected), "Missing column in assistant_chunks: " + expected);
        }

        long privateTableCount = store.count(
                "select count(*) from information_schema.tables where lower(table_name)='private_chat_files'");
        assertEquals(1L, privateTableCount);

        String algo = AssistantIndexService.algorithm(properties);
        assertTrue(algo.startsWith("hybrid-v4-pdfbox-openai-"), "Algorithm version must be bumped to v4 pdfbox");
        assertNotEquals("hybrid-v1", algo);
    }

    // -------------------------------------------------------------------------
    // 2. Safe Single-Document Reindex (PROCESSING Isolation, No Chunk Mixing, INDEX_FAILED)
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("Single-document reindex blocks old index during PROCESSING, prevents chunk mixing, validates embeddings, and transitions to INDEX_FAILED on error")
    void singleDocumentReindexLifecycleIsAtomicAndSafe() throws Exception {
        Document doc = createPublishedDoc("Giáo trình OOP Java");
        Index gen1 = indexDocumentWithHybridEmbeddings(doc,
                "Đa hình trong Java cho phép một giao diện có nhiều cách triển khai khác nhau.");
        assertEquals("READY", gen1.status());
        assertEquals("READY", gen1.embeddingStatus());
        assertEquals("text-embedding-3-small", gen1.embeddingModel());
        assertEquals("text-embedding-3-small", lastEmbedModel.get());

        // Verify stored embedding dimensions & chunk location metadata
        Integer storedDims = store.jdbc().queryForObject(
                "select dimensions from assistant_chunk_embeddings where index_id=?", Integer.class, gen1.id());
        assertEquals(3, storedDims);

        // Admin triggers force reindex via REST API with valid CSRF
        mvc.perform(post("/api/admin/assistant/documents/{id}/reindex", doc.getId())
                        .with(user(CustomUserPrincipal.from(admin)))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("QUEUED"));

        store.update("update assistant_indexes set next_attempt_at=? where document_id=? and status='QUEUED'",
                LocalDateTime.now().minusSeconds(1), doc.getId());
        Index gen2Claimed = indexes.claim();
        assertNotNull(gen2Claimed);
        assertNotEquals(gen1.id(), gen2Claimed.id());
        assertEquals("PROCESSING", gen2Claimed.status());

        // CRITICAL: While gen2 is PROCESSING, gen1 MUST NOT be served!
        assertEquals("INDEX_PROCESSING",
                assertThrows(AssistantFailure.class, () -> indexes.ready(doc.getId())).code);
        assertThrows(AssistantFailure.class, () -> retrieval.retrieve(gen1, "Đa hình Java", ""));
        assertTrue(retrieval.candidateIndexes("Đa hình Java").stream().noneMatch(i -> i.documentId() == doc.getId()));

        // Complete gen2 with new content -> gen1 becomes SUPERSEDED (not deleted), chunks never mixed
        String gen2Text = "Phiên bản chỉ mục mới mô tả chi tiết về đa hình động và liên kết muộn trong Java.";
        var extracted2 = new DocumentTextExtractor.Extracted(List.of(
                new DocumentTextExtractor.Block(6, "Trang 6", gen2Text, 0, gen2Text.length(), null, null, null, null, "PAGE")
        ), false);
        var chunks2 = chunker.chunks(gen2Claimed.id(), extracted2);
        indexes.complete(gen2Claimed, chunks2, false, embeddingService.documents(chunks2));

        assertEquals("SUPERSEDED", store.index(gen1.id()).status());
        assertEquals(gen2Claimed.id(), indexes.ready(doc.getId()).id());
        assertEquals(1, store.count("select count(*) from assistant_chunks where index_id=?", gen1.id()));
        assertEquals(1, store.count("select count(*) from assistant_chunks where index_id=?", gen2Claimed.id()));

        // Trigger gen3 with bad embedding dimensions -> must fail to INDEX_FAILED, never READY
        var gen3Queued = indexes.enqueue(doc.getId(), true);
        store.update("update assistant_indexes set next_attempt_at=? where id=?",
                LocalDateTime.now().minusSeconds(1), gen3Queued.id());
        var gen3Claimed = indexes.claim();
        embedDims.set(5); // Mismatched dimensions (configured 3, provider returns 5)
        var chunks3 = chunker.chunks(gen3Claimed.id(), extracted2);
        var badOutcome = embeddingService.documents(chunks3);
        AssistantFailure failEx = assertThrows(AssistantFailure.class,
                () -> indexes.complete(gen3Claimed, chunks3, false, badOutcome));
        indexes.fail(gen3Claimed, failEx.code);

        Index gen3After = store.index(gen3Claimed.id());
        assertEquals("INDEX_FAILED", gen3After.status());
        assertEquals("EMBEDDING_DIMENSION_MISMATCH", gen3After.errorCode());
        assertEquals(0, store.count("select count(*) from assistant_chunks where index_id=?", gen3Claimed.id()));
        assertEquals(0, store.count("select count(*) from assistant_chunk_embeddings where index_id=?", gen3Claimed.id()));
    }

    // -------------------------------------------------------------------------
    // 3. Admin Reindex All / Stale Endpoints + RBAC + CSRF + Status Endpoint
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("Admin reindex/stale and reindex/all enforce ADMIN+CSRF, skip up-to-date/DRAFT docs, and /status reports index state")
    void adminBulkReindexEndpointsAndStatusWorkSafely() throws Exception {
        Document readyDoc = createPublishedDoc("Tài liệu đã sẵn sàng");
        indexDocumentWithHybridEmbeddings(readyDoc, "Nội dung tài liệu hoàn chỉnh cho bài kiểm thử.");

        Document failedDoc = createPublishedDoc("Tài liệu lỗi chỉ mục");
        var failJob = indexes.enqueue(failedDoc.getId(), false);
        store.update("update assistant_indexes set status='INDEX_FAILED', error_code='EXTRACTION_FAILED' where id=?", failJob.id());

        Document staleAlgoDoc = createPublishedDoc("Tài liệu thuật toán cũ");
        store.update("""
                insert into assistant_indexes(id,document_id,version_id,fingerprint,file_path,file_name,version_number,
                algorithm,status,next_attempt_at,created_at,chunk_count) values (?,?,?,?,?,?,?,?,?,?,?,?)
                """, UUID.randomUUID().toString(), staleAlgoDoc.getId(), null,
                access.document(staleAlgoDoc.getId()).fingerprint(), staleAlgoDoc.getFilePath(),
                staleAlgoDoc.getFileName(), 1, "hybrid-v1", "READY", LocalDateTime.now(), LocalDateTime.now(), 2);

        Document draftDoc = createDraftDoc("Tài liệu nháp bí mật");

        // Regular user rejected on all admin endpoints
        mvc.perform(post("/api/admin/assistant/reindex/all").with(user(CustomUserPrincipal.from(userA))).with(csrf()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mvc.perform(post("/api/admin/assistant/reindex/stale").with(user(CustomUserPrincipal.from(userA))).with(csrf()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        // Admin without CSRF or with invalid CSRF rejected
        mvc.perform(post("/api/admin/assistant/reindex/stale").with(user(CustomUserPrincipal.from(admin))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mvc.perform(post("/api/admin/assistant/reindex/all").with(user(CustomUserPrincipal.from(admin))).with(csrf().useInvalidToken()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        // /api/assistant/status displays provider, models, dimensions, retrieval mode, embedding status, index status
        mvc.perform(get("/api/assistant/status").with(user(CustomUserPrincipal.from(userA))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.provider").value("OpenAI"))
                .andExpect(jsonPath("$.chatModel").value("gpt-5-nano"))
                .andExpect(jsonPath("$.embeddingModel").value("text-embedding-3-small"))
                .andExpect(jsonPath("$.embeddingDimensions").value(3))
                .andExpect(jsonPath("$.retrievalMode").value("HYBRID"))
                .andExpect(jsonPath("$.embeddingStatus").value("READY"))
                .andExpect(jsonPath("$.indexStatus").value("DEGRADED"))
                .andExpect(jsonPath("$.indexSummary.failed").value(greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$.indexSummary.staleOrUnindexed").value(greaterThanOrEqualTo(1)));

        // Admin reindex/stale queues ONLY failed + old-algorithm docs, NOT readyDoc and NOT draftDoc
        String staleResponse = mvc.perform(post("/api/admin/assistant/reindex/stale")
                        .with(user(CustomUserPrincipal.from(admin)))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mode").value("STALE_OR_FAILED"))
                .andExpect(jsonPath("$.queuedDocumentIds", hasItems(failedDoc.getId().intValue(), staleAlgoDoc.getId().intValue())))
                .andExpect(jsonPath("$.queuedDocumentIds", not(hasItem(readyDoc.getId().intValue()))))
                .andExpect(jsonPath("$.queuedDocumentIds", not(hasItem(draftDoc.getId().intValue()))))
                .andReturn().getResponse().getContentAsString();
        assertFalse(staleResponse.contains("sk-fake-it-secret-key-never-real"));
        assertFalse(staleResponse.contains(".pdf"));

        // Admin reindex/all queues remaining eligible published docs (including readyDoc), skips draftDoc
        mvc.perform(post("/api/admin/assistant/reindex/all")
                        .with(user(CustomUserPrincipal.from(admin)))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mode").value("ALL"))
                .andExpect(jsonPath("$.queuedDocumentIds", hasItem(readyDoc.getId().intValue())))
                .andExpect(jsonPath("$.queuedDocumentIds", not(hasItem(draftDoc.getId().intValue()))));
    }

    // -------------------------------------------------------------------------
    // 4. CSRF, Session Cookie, Cross-User Authorization, Private File Isolation
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("Enforces CSRF on POST/PATCH/DELETE, strict cross-user isolation, and owner-scoped private uploads")
    void csrfAuthorizationAndPrivateFileIsolation() throws Exception {
        Document doc = createPublishedDoc("Tài liệu Spring Security");
        indexDocumentWithHybridEmbeddings(doc, "Đa hình và bảo mật CSRF là thành phần cốt lõi trong Spring Boot.");
        String sessionId = conversations.create(userA.getId(), doc.getId()).id();
        var answer = conversations.ask(userA.getId(), sessionId, new Ask("Đa hình là gì?", UUID.randomUUID().toString()));

        // Missing & invalid CSRF rejected on POST, PATCH, DELETE
        mvc.perform(patch("/api/assistant/sessions/{id}", sessionId)
                        .with(user(CustomUserPrincipal.from(userA)))
                        .contentType("application/json").content("{\"title\":\"Renamed\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(patch("/api/assistant/sessions/{id}", sessionId)
                        .with(user(CustomUserPrincipal.from(userA))).with(csrf().useInvalidToken())
                        .contentType("application/json").content("{\"title\":\"Renamed\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/api/assistant/sessions/{id}", sessionId)
                        .with(user(CustomUserPrincipal.from(userA))))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/assistant/sessions/{id}/messages", sessionId)
                        .with(user(CustomUserPrincipal.from(userA)))
                        .contentType("application/json")
                        .content(json.writeValueAsString(new Ask("Đa hình", UUID.randomUUID().toString()))))
                .andExpect(status().isForbidden());

        // Cross-user isolation: User B cannot read session, send message, view source, or submit feedback on User A's session
        mvc.perform(get("/api/assistant/sessions/{id}", sessionId).with(user(CustomUserPrincipal.from(userB))))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/assistant/sessions/{id}/messages", sessionId).with(user(CustomUserPrincipal.from(userB))))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/assistant/sessions/{id}/messages", sessionId)
                        .with(user(CustomUserPrincipal.from(userB))).with(csrf())
                        .contentType("application/json")
                        .content(json.writeValueAsString(new Ask("Đa hình", UUID.randomUUID().toString()))))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/assistant/messages/{id}/sources/1", answer.messageId())
                        .with(user(CustomUserPrincipal.from(userB))))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/assistant/messages/{id}/feedback", answer.messageId())
                        .with(user(CustomUserPrincipal.from(userB))).with(csrf())
                        .contentType("application/json").content("{\"rating\":\"HELPFUL\"}"))
                .andExpect(status().isNotFound());

        // Private file upload, ownership, not found, expiry, and isolation from global corpus
        Path privatePath = tempDir.resolve("secret-notes.txt");
        Files.writeString(privatePath, "Mã dự án bí mật riêng tư XQ9942 chỉ có trong tệp cá nhân.");
        when(storage.store(any())).thenReturn("priv-stored-1.txt");
        when(storage.load("priv-stored-1.txt")).thenReturn(new FileSystemResource(privatePath));
        when(storage.checksum("priv-stored-1.txt")).thenReturn("sha256-priv-1");

        MockMultipartFile multipart = new MockMultipartFile("file", "secret-notes.txt", "text/plain",
                Files.readAllBytes(privatePath));
        String uploadResp = mvc.perform(multipart("/api/assistant/private-files").file(multipart)
                        .with(user(CustomUserPrincipal.from(userA))).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andReturn().getResponse().getContentAsString();
        String token = json.readTree(uploadResp).path("token").asString();

        // User B tries User A's private token -> 403 PRIVATE_FILE_ACCESS_DENIED
        mvc.perform(post("/api/assistant/private-files/{token}/messages", token)
                        .with(user(CustomUserPrincipal.from(userB))).with(csrf())
                        .contentType("application/json")
                        .content(json.writeValueAsString(new Ask("Mã dự án là gì?", UUID.randomUUID().toString()))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PRIVATE_FILE_ACCESS_DENIED"));

        // Non-existent token -> 404 PRIVATE_FILE_NOT_FOUND
        mvc.perform(post("/api/assistant/private-files/{token}/messages", UUID.randomUUID().toString())
                        .with(user(CustomUserPrincipal.from(userA))).with(csrf())
                        .contentType("application/json")
                        .content(json.writeValueAsString(new Ask("Nội dung?", UUID.randomUUID().toString()))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PRIVATE_FILE_NOT_FOUND"));

        // Private file NEVER enters global corpus or assistant_chunks
        assertEquals(0L, store.count("select count(*) from assistant_chunks where content like '%XQ9942%'"));
        assertTrue(retrieval.retrieveAny("Mã dự án bí mật riêng tư XQ9942", "").chunks().isEmpty());

        // Expired token -> 410 PRIVATE_FILE_EXPIRED
        store.update("update private_chat_files set expires_at=? where id=?", LocalDateTime.now().minusMinutes(5), token);
        mvc.perform(post("/api/assistant/private-files/{token}/messages", token)
                        .with(user(CustomUserPrincipal.from(userA))).with(csrf())
                        .contentType("application/json")
                        .content(json.writeValueAsString(new Ask("Mã dự án?", UUID.randomUUID().toString()))))
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.code").value("PRIVATE_FILE_EXPIRED"));

        // Verify frontend assistant scripts never persist private tokens or document contents to localStorage
        String assistantJs = Files.readString(Path.of("src/main/resources/static/js/assistant.js"));
        String widgetJs = Files.readString(Path.of("src/main/resources/static/js/assistant-widget.js"));
        assertFalse(assistantJs.contains("localStorage"));
        assertFalse(widgetJs.contains("localStorage"));
    }

    // -------------------------------------------------------------------------
    // 5. Stale Index, Citation HIGHLIGHT_UNAVAILABLE, Feedback Status
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("Rejects stale sources after version change or reindex, returns HIGHLIGHT_UNAVAILABLE on offset/hash mismatch, and validates feedback lifecycle")
    void staleIndexHighlightUnavailableAndFeedbackLifecycle() throws Exception {
        Document doc = createPublishedDoc("Tài liệu Citation");
        Index idx1 = indexDocumentWithHybridEmbeddings(doc, "Đa hình giúp gọi phương thức lớp con thông qua kiểu lớp cha.");
        String sessionId = conversations.create(userA.getId(), doc.getId()).id();
        var answer = conversations.ask(userA.getId(), sessionId, new Ask("Đa hình là gì?", UUID.randomUUID().toString()));

        // Valid citation metadata check
        mvc.perform(get("/api/assistant/messages/{id}/sources/1", answer.messageId())
                        .with(user(CustomUserPrincipal.from(userA))))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.number").value(1))
                .andExpect(jsonPath("$.documentId").value(doc.getId()))
                .andExpect(jsonPath("$.indexId").value(idx1.id()))
                .andExpect(jsonPath("$.chunkId").isNotEmpty())
                .andExpect(jsonPath("$.page").value(4))
                .andExpect(jsonPath("$.section").value("Trang 4"))
                .andExpect(jsonPath("$.locationType").value("PAGE"))
                .andExpect(jsonPath("$.highlightStatus").value("AVAILABLE"));

        // Client-invented source number rejected
        mvc.perform(get("/api/assistant/messages/{id}/sources/9", answer.messageId())
                        .with(user(CustomUserPrincipal.from(userA))))
                .andExpect(status().isNotFound());

        // Offset mismatch -> HIGHLIGHT_UNAVAILABLE
        String chunkId = answer.sources().getFirst().chunkId();
        Long originalEndOffset = store.jdbc().queryForObject("select end_offset from assistant_chunks where id=?", Long.class, chunkId);
        store.update("update assistant_chunks set end_offset=? where id=?", originalEndOffset + 10, chunkId);
        mvc.perform(get("/api/assistant/messages/{id}/sources/1", answer.messageId())
                        .with(user(CustomUserPrincipal.from(userA))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.highlightStatus").value("HIGHLIGHT_UNAVAILABLE"));

        // Restore offset, corrupt text_hash -> HIGHLIGHT_UNAVAILABLE
        store.update("update assistant_chunks set end_offset=?, text_hash='corrupted-hash' where id=?", originalEndOffset, chunkId);
        mvc.perform(get("/api/assistant/messages/{id}/sources/1", answer.messageId())
                        .with(user(CustomUserPrincipal.from(userA))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.highlightStatus").value("HIGHLIGHT_UNAVAILABLE"));

        // Feedback lifecycle: submitted -> 200, duplicate -> 409, USER message (invalid status) -> 409
        mvc.perform(post("/api/assistant/messages/{id}/feedback", answer.messageId())
                        .with(user(CustomUserPrincipal.from(userA))).with(csrf())
                        .contentType("application/json").content("{\"rating\":\"HELPFUL\"}"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/assistant/messages/{id}/feedback", answer.messageId())
                        .with(user(CustomUserPrincipal.from(userA))).with(csrf())
                        .contentType("application/json").content("{\"rating\":\"UNHELPFUL\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FEEDBACK_ALREADY_SUBMITTED"));

        String userMsgId = store.jdbc().queryForObject(
                "select id from assistant_messages where session_id=? and role='USER' limit 1", String.class, sessionId);
        mvc.perform(post("/api/assistant/messages/{id}/feedback", userMsgId)
                        .with(user(CustomUserPrincipal.from(userA))).with(csrf())
                        .contentType("application/json").content("{\"rating\":\"HELPFUL\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FEEDBACK_INVALID_STATUS"));

        // Reindex creates gen2 -> gen1 becomes SUPERSEDED -> old source rejected with STALE_SOURCE (409)
        indexDocumentWithHybridEmbeddings(doc, "Đa hình phiên bản mới sau khi reindex.");
        mvc.perform(get("/api/assistant/messages/{id}/sources/1", answer.messageId())
                        .with(user(CustomUserPrincipal.from(userA))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STALE_SOURCE"));

        // New document version (checksum change) requires reindex
        var v = versions.findByDocumentIdAndCurrentVersionTrue(doc.getId()).orElseThrow();
        v.setChecksum("new-version-checksum-" + UUID.randomUUID());
        versions.saveAndFlush(v);
        assertEquals("NOT_INDEXED", indexes.status(doc.getId()).status());
        assertThrows(AssistantFailure.class, () -> indexes.ready(doc.getId()));
    }

    // -------------------------------------------------------------------------
    // 6. OpenAI 401 / 429 / 500 / Timeout & KEYWORD_FALLBACK End-to-End
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("Handles OpenAI 401/429/500/timeout safely via MVC and degrades to KEYWORD_FALLBACK when query embedding fails")
    void openAiFailureModesAndKeywordFallbackWorkEndToEnd() throws Exception {
        Document doc = createPublishedDoc("Tài liệu Đa hình OpenAI");
        indexDocumentWithHybridEmbeddings(doc, "Đa hình là tính chất cốt lõi của lập trình hướng đối tượng trong Java.");
        String sessionId = conversations.create(userA.getId(), doc.getId()).id();

        // 401 -> 502 PROVIDER_AUTH (never leaks API key or raw body)
        chatStatus.set(401);
        String resp401 = mvc.perform(post("/api/assistant/sessions/{id}/messages", sessionId)
                        .with(user(CustomUserPrincipal.from(userA))).with(csrf())
                        .contentType("application/json")
                        .content(json.writeValueAsString(new Ask("Đa hình là gì?", UUID.randomUUID().toString()))))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("PROVIDER_AUTH"))
                .andReturn().getResponse().getContentAsString();
        assertFalse(resp401.contains("sk-fake-it-secret-key-never-real"));
        assertFalse(resp401.contains("raw-secret-provider-body"));

        // 429 -> 429 PROVIDER_RATE_LIMIT
        chatStatus.set(429);
        mvc.perform(post("/api/assistant/sessions/{id}/messages", sessionId)
                        .with(user(CustomUserPrincipal.from(userA))).with(csrf())
                        .contentType("application/json")
                        .content(json.writeValueAsString(new Ask("Đa hình là gì?", UUID.randomUUID().toString()))))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("PROVIDER_RATE_LIMIT"));

        // 500 -> 502 PROVIDER_SERVER_ERROR
        chatStatus.set(500);
        mvc.perform(post("/api/assistant/sessions/{id}/messages", sessionId)
                        .with(user(CustomUserPrincipal.from(userA))).with(csrf())
                        .contentType("application/json")
                        .content(json.writeValueAsString(new Ask("Đa hình là gì?", UUID.randomUUID().toString()))))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("PROVIDER_SERVER_ERROR"));

        // Timeout -> 504 PROVIDER_TIMEOUT
        chatStatus.set(200);
        properties.setTimeoutSeconds(1);
        chatDelayMs.set(1600);
        mvc.perform(post("/api/assistant/sessions/{id}/messages", sessionId)
                        .with(user(CustomUserPrincipal.from(userA))).with(csrf())
                        .contentType("application/json")
                        .content(json.writeValueAsString(new Ask("Đa hình là gì?", UUID.randomUUID().toString()))))
                .andExpect(status().isGatewayTimeout())
                .andExpect(jsonPath("$.code").value("PROVIDER_TIMEOUT"));

        // KEYWORD_FALLBACK: query embedding returns 500 while chat returns 200 -> still answers via lexical index!
        properties.setTimeoutSeconds(15);
        chatDelayMs.set(0);
        chatStatus.set(200);
        embedStatus.set(500);
        mvc.perform(post("/api/assistant/sessions/{id}/messages", sessionId)
                        .with(user(CustomUserPrincipal.from(userA))).with(csrf())
                        .contentType("application/json")
                        .content(json.writeValueAsString(new Ask("Đa hình là gì?", UUID.randomUUID().toString()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.answer", containsString("[1]")));

        mvc.perform(get("/api/assistant/status").with(user(CustomUserPrincipal.from(userA))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.retrievalMode").value("KEYWORD_FALLBACK"))
                .andExpect(jsonPath("$.embeddingStatus").value("KEYWORD_FALLBACK"));
    }
}
