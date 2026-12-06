package com.hieu.edurepo.assistant;

import com.hieu.edurepo.assistant.retrieval.AssistantIndexService;
import com.hieu.edurepo.assistant.retrieval.AssistantStore;
import com.hieu.edurepo.assistant.retrieval.DocumentChunker;
import com.hieu.edurepo.assistant.retrieval.DocumentRetrievalService;
import com.hieu.edurepo.assistant.retrieval.DocumentTextExtractor;
import com.hieu.edurepo.assistant.retrieval.EmbeddingProvider;
import com.hieu.edurepo.assistant.retrieval.EmbeddingService;
import com.hieu.edurepo.assistant.retrieval.ScopedRetrievalService;
import com.hieu.edurepo.assistant.security.AssistantAccessPolicy;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.entity.*;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.repository.*;
import com.hieu.edurepo.service.FileStorageService;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.context.support.TestPropertySourceUtils;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.*;

import static com.hieu.edurepo.assistant.dto.AssistantData.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:hybrid-compat-tests;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "app.assistant.enabled=true",
        "app.assistant.worker-enabled=false",
        "app.assistant.mcp.enabled=false",
        "app.assistant.openai-api-key=test-openai-key",
        "app.assistant.openai-model=gpt-5-nano",
        "app.assistant.retrieval-mode=HYBRID",
        "app.assistant.embedding-enabled=true",
        "app.assistant.embedding-model=text-embedding-3-small",
        "app.assistant.embedding-dimensions=3"
})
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
@DisplayName("Phase IV: Hybrid 70/30 Weights, Legacy Vector Compatibility & OpenAI Reindex")
class HybridCompatibilityAndWeightsTest {

    @Autowired AssistantStore store;
    @Autowired AssistantProperties properties;
    @Autowired AssistantAccessPolicy access;
    @Autowired AssistantIndexService indexes;
    @Autowired DocumentRetrievalService retrieval;
    @Autowired ScopedRetrievalService scopedRetrieval;
    @Autowired EmbeddingService embeddingService;
    @Autowired DocumentChunker chunker;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired DocumentRepository documents;
    @Autowired DocumentVersionRepository versions;

    @MockitoBean EmbeddingProvider embeddingProvider;
    @MockitoBean FileStorageService fileStorage;

    private User author;

    @BeforeEach
    void setUp() {
        store.update("delete from assistant_sources");
        store.update("delete from assistant_messages");
        store.update("delete from assistant_sessions");
        store.update("delete from assistant_chunk_embeddings");
        store.update("delete from assistant_terms");
        store.update("delete from assistant_chunks");
        store.update("delete from assistant_indexes");
        versions.deleteAll();
        documents.deleteAll();
        users.deleteAll();

        properties.setEnabled(true);
        properties.setOpenAiApiKey("test-openai-key");
        properties.setRetrievalMode("HYBRID");
        properties.setEmbeddingEnabled(true);
        properties.setEmbeddingModel("text-embedding-3-small");
        properties.setEmbeddingDimensions(3);
        properties.setSemanticWeight(0.70);
        properties.setKeywordWeight(0.30);

        when(fileStorage.checksum(anyString())).thenReturn("sha256-fixed");
        when(fileStorage.load(anyString())).thenReturn(new ByteArrayResource("content".getBytes(StandardCharsets.UTF_8)));

        Role userRole = roles.findByName(RoleName.USER).orElseGet(() -> {
            Role r = new Role();
            r.setName(RoleName.USER);
            return roles.saveAndFlush(r);
        });
        author = new User();
        author.setUsername("author-" + UUID.randomUUID());
        author.setEmail(author.getUsername() + "@edurepo.local");
        author.setFullName("Tác giả Hybrid");
        author.setPassword("unused");
        author.setEnabled(true);
        author.setRoles(Set.of(userRole));
        author = users.saveAndFlush(author);
    }

    private Document createPublishedDoc(String title) {
        Document d = new Document();
        d.setTitle(title);
        d.setDescription("Tài liệu học thuật về " + title);
        d.setStatus(DocumentStatus.PUBLISHED);
        d.setFileName("doc.pdf");
        d.setFilePath("uploads/" + UUID.randomUUID() + ".pdf");
        d.setFileType("pdf");
        d.setCreatedBy(author);
        d.setPublishedAt(LocalDateTime.now());
        d = documents.saveAndFlush(d);

        DocumentVersion v = new DocumentVersion();
        v.setDocument(d);
        v.setVersionNumber(1);
        v.setFilePath(d.getFilePath());
        v.setFileName(d.getFileName());
        v.setChecksum("sha256-fixed");
        v.setCurrentVersion(true);
        versions.saveAndFlush(v);
        return d;
    }

    private Index seedLegacyIndex(Document doc, String legacyAlgorithm, String legacyModel,
                                  int dims, float[] vector, String text) {
        DocumentInfo info = access.document(doc.getId());
        String indexId = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now().minusMinutes(5);
        store.update("""
                insert into assistant_indexes (id,document_id,version_id,fingerprint,file_path,file_name,version_number,
                algorithm,scope_type,status,attempts,next_attempt_at,chunk_count,partial_content,
                embedding_status,embedding_model,created_at,finished_at)
                values (?,?,?,?,?,?,?,?,'PUBLIC','READY',1,?,1,false,'READY',?,?,?)
                """, indexId, doc.getId(), info.versionId(), info.fingerprint(), info.filePath(), info.fileName(),
                info.versionNumber(), legacyAlgorithm, now, legacyModel, now, now);

        var extracted = new DocumentTextExtractor.Extracted(
                List.of(new DocumentTextExtractor.Block(1, "Trang 1", text)), false);
        Chunk chunk = chunker.chunks(indexId, extracted).getFirst();
        store.update("""
                insert into assistant_chunks (id,index_id,ordinal,page_number,section_label,content,language_code,
                start_offset,end_offset,paragraph_number,table_index,start_line,end_line,location_type,text_hash)
                values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                """, chunk.id(), indexId, chunk.ordinal(), chunk.pageNumber(), chunk.section(), chunk.content(),
                "vi", chunk.startOffset(), chunk.endOffset(), chunk.paragraphNumber(), chunk.tableIndex(),
                chunk.startLine(), chunk.endLine(), chunk.locationType(), chunk.textHash());
        for (String term : DocumentChunker.indexTerms(chunk.section() + " " + chunk.content())) {
            store.update("insert ignore into assistant_terms(index_id,term,chunk_id) values (?,?,?)",
                    indexId, term, chunk.id());
        }
        byte[] encoded = EmbeddingService.encode(vector);
        store.update("insert into assistant_chunk_embeddings(chunk_id,index_id,model,dimensions,vector_data) values (?,?,?,?,?)",
                chunk.id(), indexId, legacyModel, dims, encoded);
        return store.index(indexId);
    }

    @Test
    @DisplayName("Default hybrid weights in application.properties bind to 0.70 semantic / 0.30 keyword and support env overrides")
    void applicationPropertiesDefaultAndOverrideHybridWeights() {
        new ApplicationContextRunner()
                .withInitializer(ctx -> TestPropertySourceUtils.addPropertiesFilesToEnvironment(
                        ctx, "file:src/main/resources/application.properties"))
                .run(ctx -> {
                    var binder = org.springframework.boot.context.properties.bind.Binder.get(ctx.getEnvironment());
                    assertEquals(0.70, binder.bind("app.assistant.semantic-weight", Double.class).orElse(0.0), 1e-9);
                    assertEquals(0.30, binder.bind("app.assistant.keyword-weight", Double.class).orElse(0.0), 1e-9);
                });

        new ApplicationContextRunner()
                .withPropertyValues("ASSISTANT_SEMANTIC_WEIGHT=0.80", "ASSISTANT_KEYWORD_WEIGHT=0.20")
                .withInitializer(ctx -> TestPropertySourceUtils.addPropertiesFilesToEnvironment(
                        ctx, "file:src/main/resources/application.properties"))
                .run(ctx -> {
                    var binder = org.springframework.boot.context.properties.bind.Binder.get(ctx.getEnvironment());
                    assertEquals(0.80, binder.bind("app.assistant.semantic-weight", Double.class).orElse(0.0), 1e-9);
                    assertEquals(0.20, binder.bind("app.assistant.keyword-weight", Double.class).orElse(0.0), 1e-9);
                });
    }

    @Test
    @DisplayName("Legacy incompatible vector doc stays searchable via keyword fallback, is flagged for reindex, and uses semantic after OpenAI reindex")
    void legacyVectorFallsBackToKeywordUntilReindexedWithOpenAi() {
        Document doc = createPublishedDoc("Giáo trình Spring Boot");
        String content = "Spring Boot cung cấp cơ chế tự động cấu hình (auto-configuration) và nhúng máy chủ web giúp triển khai nhanh.";

        // 1. Seed legacy v4 index (same dimensions=3, different provider/model vector space!)
        Index legacyIndex = seedLegacyIndex(doc,
                "hybrid-v4-pdfbox-openai-legacy1234",
                "legacy-embed-model",
                3,
                new float[]{1f, 0f, 0f},
                content);

        // Even a legacy index with SAME model name & SAME dimensions but unverified legacy algorithm must NOT be trusted as compatible
        assertFalse(indexes.hasCompatibleEmbedding(legacyIndex));
        assertFalse(retrieval.hasCompatibleEmbedding(legacyIndex));
        assertTrue(indexes.isCurrentActive(legacyIndex));

        // Status distinguishes text index READY vs KEYWORD_FALLBACK + EMBEDDING_REINDEX_REQUIRED
        IndexStatus beforeStatus = indexes.status(doc.getId());
        assertEquals("READY", beforeStatus.status());
        assertEquals("KEYWORD_FALLBACK", beforeStatus.retrieval());
        assertEquals("EMBEDDING_REINDEX_REQUIRED", beforeStatus.code());

        IndexCorpusSummary beforeSummary = indexes.corpusSummary();
        assertEquals("DEGRADED", beforeSummary.status());
        assertEquals(0, beforeSummary.hybridReady());
        assertEquals(1, beforeSummary.staleOrUnindexed());
        assertEquals(1, beforeSummary.keywordFallback());

        // Global retrieval STILL finds the document via keyword, reports KEYWORD_FALLBACK (never HYBRID!), and does NOT call embedQuery!
        when(embeddingProvider.configured()).thenReturn(true);
        var globalBefore = retrieval.retrieveAny("Spring Boot tự động cấu hình", "");
        assertFalse(globalBefore.chunks().isEmpty());
        assertEquals("KEYWORD_FALLBACK", globalBefore.retrievalMode());
        verify(embeddingProvider, never()).embedQuery(anyString());

        // Document-scoped retrieval ALSO finds the document via keyword in KEYWORD_FALLBACK
        var scopedBefore = scopedRetrieval.retrieveForDocument(doc.getId(), "Spring Boot tự động cấu hình", "");
        assertTrue(scopedBefore.isUsable());
        assertEquals("KEYWORD_FALLBACK", scopedBefore.context().retrievalMode());

        // 2. Admin reindexes the single document with OpenAI embeddings
        when(embeddingProvider.embedDocuments(anyList())).thenReturn(List.of(new float[]{0f, 1f, 0f}));
        Index queued = indexes.enqueue(doc.getId(), true);
        store.update("update assistant_indexes set next_attempt_at=? where id=?",
                LocalDateTime.now().minusSeconds(1), queued.id());
        Index claimed = indexes.claim();
        assertNotNull(claimed);
        var extracted = new DocumentTextExtractor.Extracted(
                List.of(new DocumentTextExtractor.Block(1, "Trang 1", content)), false);
        var newChunks = chunker.chunks(claimed.id(), extracted);
        var embedOutcome = embeddingService.documents(newChunks);
        assertEquals("READY", embedOutcome.status());
        indexes.complete(claimed, newChunks, false, embedOutcome);

        // Old generation is superseded; new OpenAI generation is active & compatible
        assertEquals("SUPERSEDED", store.index(legacyIndex.id()).status());
        assertFalse(indexes.isCurrentActive(store.index(legacyIndex.id())));
        Index afterIndex = indexes.ready(doc.getId());
        assertTrue(indexes.hasCompatibleEmbedding(afterIndex));

        IndexStatus afterStatus = indexes.status(doc.getId());
        assertEquals("READY", afterStatus.status());
        assertEquals("HYBRID", afterStatus.retrieval());
        assertNull(afterStatus.code());

        IndexCorpusSummary afterSummary = indexes.corpusSummary();
        assertEquals("READY", afterSummary.status());
        assertEquals(1, afterSummary.hybridReady());
        assertEquals(0, afterSummary.staleOrUnindexed());

        // 3. Semantic-only query (no overlapping keywords) now uses OpenAI vector and reports HYBRID!
        when(embeddingProvider.embedQuery(anyString())).thenReturn(new float[]{0f, 1f, 0f});
        var globalAfter = retrieval.retrieveAny("Làm sao khởi chạy ứng dụng Java độc lập mà không cần XML rườm rà?", "");
        assertFalse(globalAfter.chunks().isEmpty());
        assertEquals("HYBRID", globalAfter.retrievalMode());
        verify(embeddingProvider, atLeastOnce()).embedQuery(anyString());
    }

    @Test
    @DisplayName("Same-dimensions vector with unverified legacy algorithm provenance is rejected for semantic search")
    void sameDimensionsUnverifiedOriginVectorRequiresReindex() {
        Document doc = createPublishedDoc("Tài liệu Vector Khác Nguồn");
        Index unverified = seedLegacyIndex(doc,
                "hybrid-v4-pdfbox-openai-unverified",
                "text-embedding-3-small",
                3,
                new float[]{1f, 0f, 0f},
                "Nội dung tài liệu có cùng 768 chiều nhưng không xác minh được nguồn gốc OpenAI.");

        assertFalse(indexes.hasCompatibleEmbedding(unverified));
        assertFalse(retrieval.hasCompatibleEmbedding(unverified));
        assertEquals("KEYWORD_FALLBACK", indexes.status(doc.getId()).retrieval());
        assertEquals("EMBEDDING_REINDEX_REQUIRED", indexes.status(doc.getId()).code());
    }
}
