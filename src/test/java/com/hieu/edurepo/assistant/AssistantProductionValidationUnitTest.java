package com.hieu.edurepo.assistant;

import com.hieu.edurepo.assistant.provider.OpenAiChatProvider;
import com.hieu.edurepo.assistant.provider.OpenAiEmbeddingProvider;
import com.hieu.edurepo.assistant.retrieval.AssistantIndexService;
import com.hieu.edurepo.assistant.retrieval.AssistantMonitoringService;
import com.hieu.edurepo.assistant.retrieval.AssistantStore;
import com.hieu.edurepo.assistant.retrieval.CitationValidationService;
import com.hieu.edurepo.assistant.retrieval.DocumentChunker;
import com.hieu.edurepo.assistant.retrieval.EmbeddingProvider;
import com.hieu.edurepo.assistant.retrieval.EmbeddingProviderException;
import com.hieu.edurepo.assistant.retrieval.EmbeddingService;
import com.hieu.edurepo.assistant.security.AssistantAccessPolicy;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.json.JsonMapper;
import static com.hieu.edurepo.assistant.dto.AssistantData.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@DisplayName("RAG Production Unit Tests: Embedding Validation, Stale Index, Citation Mismatch, Error Mapping, Monitoring")
class AssistantProductionValidationUnitTest {

    private HttpServer server;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
            server = null;
        }
    }

    // -------------------------------------------------------------------------
    // 1. Embedding & Chunk Validation
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("Embedding validation rejects empty, wrong dimension, NaN/Inf, and zero-norm vectors")
    void embeddingValidationRejectsInvalidVectors() {
        assertEquals("EMBEDDING_EMPTY_VECTOR",
                assertThrows(EmbeddingProviderException.class, () -> EmbeddingService.validateVector(null, 3)).code);
        assertEquals("EMBEDDING_EMPTY_VECTOR",
                assertThrows(EmbeddingProviderException.class, () -> EmbeddingService.validateVector(new float[0], 3)).code);
        assertEquals("EMBEDDING_DIMENSION_MISMATCH",
                assertThrows(EmbeddingProviderException.class, () -> EmbeddingService.validateVector(new float[]{1f, 0f}, 3)).code);
        assertEquals("EMBEDDING_INVALID_RESPONSE",
                assertThrows(EmbeddingProviderException.class, () -> EmbeddingService.validateVector(new float[]{1f, Float.NaN, 0f}, 3)).code);
        assertEquals("EMBEDDING_INVALID_RESPONSE",
                assertThrows(EmbeddingProviderException.class, () -> EmbeddingService.validateVector(new float[]{1f, Float.POSITIVE_INFINITY, 0f}, 3)).code);
        assertEquals("EMBEDDING_INVALID_RESPONSE",
                assertThrows(EmbeddingProviderException.class, () -> EmbeddingService.validateVector(new float[]{0f, 0f, 0f}, 3)).code);

        assertDoesNotThrow(() -> EmbeddingService.validateVector(new float[]{0.6f, 0.8f, 0f}, 3));
        byte[] encoded = EmbeddingService.encode(new float[]{0.6f, 0.8f, 0f});
        assertDoesNotThrow(() -> EmbeddingService.validateEncodedVector(encoded, 3));
        assertEquals("EMBEDDING_DIMENSION_MISMATCH",
                assertThrows(EmbeddingProviderException.class, () -> EmbeddingService.validateEncodedVector(encoded, 4)).code);
        assertEquals("EMBEDDING_EMPTY_VECTOR",
                assertThrows(EmbeddingProviderException.class, () -> EmbeddingService.validateEncodedVector(new byte[0], 3)).code);
    }

    @Test
    @DisplayName("EmbeddingService degrades to KEYWORD_FALLBACK and records valid/invalid vector counts on partial bad batch")
    void embeddingServiceRejectsPartialInvalidBatchAndRecordsMetrics() {
        var registry = new SimpleMeterRegistry();
        var monitoring = new AssistantMonitoringService(registry);
        var props = new AssistantProperties();
        props.setEmbeddingEnabled(true);
        props.setRetrievalMode("HYBRID");
        props.setEmbeddingModel("text-embedding-3-small");
        props.setEmbeddingDimensions(3);

        var provider = mock(EmbeddingProvider.class);
        when(provider.configured()).thenReturn(true);
        // Chunk 1 valid (3 dims), chunk 2 wrong dimension (2 dims)
        when(provider.embedDocuments(anyList())).thenReturn(List.of(new float[]{1f, 0f, 0f}, new float[]{1f, 0f}));

        var service = new EmbeddingService(provider, props, monitoring);
        String c1Text = "Spring Boot auto-configuration.";
        String c2Text = "Spring Security CSRF protection.";
        var chunks = List.of(
                new Chunk("c1", "idx1", 0, 1, "Trang 1", c1Text, 0L, (long) c1Text.length(), null, null, null, null, "PAGE", DocumentChunker.hash(c1Text)),
                new Chunk("c2", "idx1", 1, 2, "Trang 2", c2Text, 50L, 50L + c2Text.length(), null, null, null, null, "PAGE", DocumentChunker.hash(c2Text))
        );

        var outcome = service.documents(chunks);
        assertEquals("FALLBACK", outcome.status());
        assertEquals("EMBEDDING_DIMENSION_MISMATCH", outcome.errorCode());
        assertTrue(outcome.vectors().isEmpty());
        assertEquals("KEYWORD_FALLBACK", service.mode());
        assertEquals(1.0, registry.counter("edurepo.assistant.embedding.vectors", "model", "text-embedding-3-small", "result", "valid").count());
        assertEquals(1.0, registry.counter("edurepo.assistant.embedding.vectors", "model", "text-embedding-3-small", "result", "invalid").count());
        assertEquals(1.0, registry.counter("edurepo.assistant.embedding.fallback", "error_code", "EMBEDDING_DIMENSION_MISMATCH").count());
    }

    @Test
    @DisplayName("Index validation rejects empty chunks, bad order, bad hash, bad offset, invalid locationType, and invalid embeddings")
    void indexValidationEnforcesAllChunkAndEmbeddingInvariants() {
        var props = new AssistantProperties();
        props.setEmbeddingEnabled(true);
        props.setRetrievalMode("HYBRID");
        props.setEmbeddingModel("text-embedding-3-small");
        props.setEmbeddingDimensions(3);

        var service = new AssistantIndexService(
                mock(AssistantStore.class),
                mock(AssistantAccessPolicy.class),
                props,
                mock(PlatformTransactionManager.class),
                AssistantMonitoringService.noop());

        Index job = new Index("idx-1", 10L, 1L, "fp-1", "a.pdf", "a.pdf", 1, "PROCESSING",
                1, "tok", null, 0, false, "PENDING", null, null, AssistantIndexService.algorithm(props));

        String text = "Nội dung hợp lệ để lập chỉ mục.";
        Chunk valid = new Chunk("c1", "idx-1", 0, 1, "Trang 1", text,
                0L, (long) text.length(), null, null, null, null, "PAGE", DocumentChunker.hash(text));
        byte[] validVec = EmbeddingService.encode(new float[]{1f, 0f, 0f});
        var validEmbedding = new EmbeddingService.Outcome(Map.of("c1", validVec), "READY", "text-embedding-3-small", null);

        assertDoesNotThrow(() -> service.validateChunksAndEmbeddings(job, List.of(valid), validEmbedding));

        // Empty chunks -> NO_CHUNKS
        assertEquals("NO_CHUNKS", assertThrows(AssistantFailure.class,
                () -> service.validateChunksAndEmbeddings(job, List.of(), validEmbedding)).code);

        // Wrong ordinal order
        Chunk badOrder = new Chunk("c1", "idx-1", 2, 1, "Trang 1", text,
                0L, (long) text.length(), null, null, null, null, "PAGE", DocumentChunker.hash(text));
        assertEquals("INVALID_CHUNK_ORDER", assertThrows(AssistantFailure.class,
                () -> service.validateChunksAndEmbeddings(job, List.of(badOrder), validEmbedding)).code);

        // Wrong text_hash
        Chunk badHash = new Chunk("c1", "idx-1", 0, 1, "Trang 1", text,
                0L, (long) text.length(), null, null, null, null, "PAGE", "wrong-hash");
        assertEquals("INVALID_CHUNK_HASH", assertThrows(AssistantFailure.class,
                () -> service.validateChunksAndEmbeddings(job, List.of(badHash), validEmbedding)).code);

        // Invalid offset (mismatch length)
        Chunk badOffset = new Chunk("c1", "idx-1", 0, 1, "Trang 1", text,
                0L, 5L, null, null, null, null, "PAGE", DocumentChunker.hash(text));
        assertEquals("INVALID_CHUNK_OFFSET", assertThrows(AssistantFailure.class,
                () -> service.validateChunksAndEmbeddings(job, List.of(badOffset), validEmbedding)).code);

        // Invalid locationType
        Chunk badLoc = new Chunk("c1", "idx-1", 0, 1, "Trang 1", text,
                0L, (long) text.length(), null, null, null, null, "INVALID_LOC", DocumentChunker.hash(text));
        assertEquals("INVALID_LOCATION_TYPE", assertThrows(AssistantFailure.class,
                () -> service.validateChunksAndEmbeddings(job, List.of(badLoc), validEmbedding)).code);

        // Wrong embedding dimensions
        byte[] wrongDimVec = EmbeddingService.encode(new float[]{1f, 0f});
        var wrongDim = new EmbeddingService.Outcome(Map.of("c1", wrongDimVec), "READY", "text-embedding-3-small", null);
        assertEquals("EMBEDDING_DIMENSION_MISMATCH", assertThrows(AssistantFailure.class,
                () -> service.validateChunksAndEmbeddings(job, List.of(valid), wrongDim)).code);

        // Wrong embedding model
        var wrongModel = new EmbeddingService.Outcome(Map.of("c1", validVec), "READY", "text-embedding-3-large", null);
        assertEquals("EMBEDDING_MODEL_MISMATCH", assertThrows(AssistantFailure.class,
                () -> service.validateChunksAndEmbeddings(job, List.of(valid), wrongModel)).code);

        // Missing embedding when HYBRID + embeddingEnabled=true -> must fail (never READY)
        var fallbackOutcome = EmbeddingService.Outcome.fallback("EMBEDDING_TIMEOUT");
        assertEquals("EMBEDDING_TIMEOUT", assertThrows(AssistantFailure.class,
                () -> service.validateChunksAndEmbeddings(job, List.of(valid), fallbackOutcome)).code);
    }

    // -------------------------------------------------------------------------
    // 2. Stale Index Detection
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("isCurrentActive rejects wrong fingerprint, old algorithm, superseded status, and active PROCESSING job")
    void staleIndexChecksRejectOutdatedOrSupersededIndexes() {
        var store = mock(AssistantStore.class);
        var access = mock(AssistantAccessPolicy.class);
        var props = new AssistantProperties();
        props.setEmbeddingModel("text-embedding-3-small");
        props.setEmbeddingDimensions(768);
        String currentAlgo = AssistantIndexService.algorithm(props);

        var service = new AssistantIndexService(store, access, props, mock(PlatformTransactionManager.class));

        // 1. Old algorithm (e.g. hybrid-v1) -> false
        Index oldAlgo = new Index("idx-old", 1L, 1L, "fp1", "a.pdf", "a.pdf", 1, "READY",
                1, null, null, 2, false, "READY", "text-embedding-3-small", null, "hybrid-v1");
        assertFalse(service.isCurrentActive(oldAlgo));

        // 2. Superseded status -> false
        Index superseded = new Index("idx-sup", 1L, 1L, "fp1", "a.pdf", "a.pdf", 1, "SUPERSEDED",
                1, null, null, 2, false, "READY", "text-embedding-3-small", null, currentAlgo);
        assertFalse(service.isCurrentActive(superseded));

        // 3. Stale fingerprint -> false
        Index staleFp = new Index("idx-fp", 1L, 1L, "fp-old", "a.pdf", "a.pdf", 1, "READY",
                1, null, null, 2, false, "READY", "text-embedding-3-small", null, currentAlgo);
        when(access.current(staleFp)).thenReturn(false);
        assertFalse(service.isCurrentActive(staleFp));

        // 4. Current fingerprint & algorithm, but a newer job is PROCESSING -> false
        Index activeWhileReindexing = new Index("idx-1", 1L, 1L, "fp1", "a.pdf", "a.pdf", 1, "READY",
                1, null, null, 2, false, "READY", "text-embedding-3-small", null, currentAlgo);
        when(access.current(activeWhileReindexing)).thenReturn(true);
        when(store.count(contains("status='PROCESSING'"), eq(1L))).thenReturn(1L);
        assertFalse(service.isCurrentActive(activeWhileReindexing));

        // 5. Not PROCESSING, matches latest READY id -> true
        when(store.count(contains("status='PROCESSING'"), eq(1L))).thenReturn(0L);
        when(store.query(contains("select id from assistant_indexes"), any(), eq(1L), eq("fp1"), eq(currentAlgo)))
                .thenReturn(List.of("idx-1"));
        assertTrue(service.isCurrentActive(activeWhileReindexing));
    }

    // -------------------------------------------------------------------------
    // 3. Citation Mismatch & Forged Citations
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("Citation highlight status returns HIGHLIGHT_UNAVAILABLE on offset, length, hash, indexId, or locationType mismatch")
    void citationHighlightMismatchReturnsHighlightUnavailable() {
        String content = "Dependency Injection decouples components.";
        String hash = DocumentChunker.hash(content);
        Index idx = new Index("idx-1", 5L, 1L, "fp", "doc.pdf", "doc.pdf", 1, "READY",
                1, null, null, 1, false, "READY", "text-embedding-3-small", null, "hybrid-v3-location-openai-abc");

        String boxesJson = DocumentChunker.serializeBoxes(List.of(
                new HighlightBox(2, 40.0, 120.0, 320.0, 14.0, 595.0, 842.0, 0, 0)));
        Chunk valid = new Chunk("c1", "idx-1", 0, 2, "Trang 2", content,
                10L, 10L + content.length(), null, null, null, null, "PAGE", hash, 595.0, 842.0, boxesJson);
        assertEquals("AVAILABLE", CitationValidationService.resolveHighlightStatus(idx, valid));

        Chunk missingBoxes = new Chunk("c1", "idx-1", 0, 2, "Trang 2", content,
                10L, 10L + content.length(), null, null, null, null, "PAGE", hash, 595.0, 842.0, null);
        assertEquals("HIGHLIGHT_UNAVAILABLE", CitationValidationService.resolveHighlightStatus(idx, missingBoxes));
        assertEquals("HIGHLIGHT_UNAVAILABLE", CitationValidationService.resolveHighlightStatus(idx, valid, false));

        Chunk badHash = new Chunk("c1", "idx-1", 0, 2, "Trang 2", content,
                10L, 10L + content.length(), null, null, null, null, "PAGE", "tampered-hash");
        assertEquals("HIGHLIGHT_UNAVAILABLE", CitationValidationService.resolveHighlightStatus(idx, badHash));

        Chunk badOffset = new Chunk("c1", "idx-1", 0, 2, "Trang 2", content,
                10L, 15L, null, null, null, null, "PAGE", hash);
        assertEquals("HIGHLIGHT_UNAVAILABLE", CitationValidationService.resolveHighlightStatus(idx, badOffset));

        Chunk nullOffset = new Chunk("c1", "idx-1", 0, 2, "Trang 2", content,
                null, null, null, null, null, null, "PAGE", hash);
        assertEquals("HIGHLIGHT_UNAVAILABLE", CitationValidationService.resolveHighlightStatus(idx, nullOffset));

        Chunk wrongIndex = new Chunk("c1", "idx-other", 0, 2, "Trang 2", content,
                10L, 10L + content.length(), null, null, null, null, "PAGE", hash);
        assertEquals("HIGHLIGHT_UNAVAILABLE", CitationValidationService.resolveHighlightStatus(idx, wrongIndex));

        Chunk badLocation = new Chunk("c1", "idx-1", 0, 2, "Trang 2", content,
                10L, 10L + content.length(), null, null, null, null, "BOGUS", hash);
        assertEquals("HIGHLIGHT_UNAVAILABLE", CitationValidationService.resolveHighlightStatus(idx, badLocation));

        // Numeric and S-prefixed citations are both mapped only to retrieved chunks.
        var validator = new CitationValidationService();
        assertThrows(AssistantFailure.class, () -> validator.validate("Câu trả lời [S2].", List.of(valid)));
        assertThrows(AssistantFailure.class, () -> validator.validate("Câu trả lời [2].", List.of(valid)));
        assertThrows(AssistantFailure.class, () -> validator.validate("Xem https://evil.test [S1].", List.of(valid)));
        var ok = validator.validate("Câu trả lời hợp lệ [S1].", List.of(valid));
        assertEquals("Câu trả lời hợp lệ [1].", ok.answer());
        assertEquals(List.of(1), ok.sourceNumbers());
        var numeric = validator.validate("Câu trả lời hợp lệ [1].", List.of(valid));
        assertEquals("Câu trả lời hợp lệ [1].", numeric.answer());
        assertEquals(List.of(1), numeric.sourceNumbers());
        var grouped = validator.validate("Câu trả lời hợp lệ [1; S1].", List.of(valid));
        assertEquals("Câu trả lời hợp lệ [1] [1].", grouped.answer());
        assertEquals(List.of(1), grouped.sourceNumbers());
    }

    // -------------------------------------------------------------------------
    // 4. OpenAI Error Mapping (401, 429, 500, Timeout) via Local Mock Server
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("OpenAI Chat & Embedding map 401/429/500/timeout safely without leaking key or raw response body")
    void openAiChatAndEmbeddingErrorMappingAndSecretProtection() throws Exception {
        String fakeSecretKey = "sk-fake-unit-test-secret-do-not-leak-9999";
        var registry = new SimpleMeterRegistry();
        var monitoring = new AssistantMonitoringService(registry);

        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicInteger statusToReturn = new AtomicInteger(401);
        AtomicInteger delayMs = new AtomicInteger(0);
        AtomicInteger callCount = new AtomicInteger(0);

        server.createContext("/chat/completions", exchange -> {
            callCount.incrementAndGet();
            if (delayMs.get() > 0) {
                try { Thread.sleep(delayMs.get()); } catch (InterruptedException ignored) {}
            }
            String body = statusToReturn.get() == 429
                    ? "{\"error\":{\"code\":\"rate_limit_exceeded\",\"message\":\"sensitive raw provider trace\"}}"
                    : "{\"error\":{\"message\":\"sensitive raw provider trace " + fakeSecretKey + "\"}}";
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(statusToReturn.get(), bytes.length);
            try (var os = exchange.getResponseBody()) { os.write(bytes); }
        });

        server.createContext("/embeddings", exchange -> {
            callCount.incrementAndGet();
            if (delayMs.get() > 0) {
                try { Thread.sleep(delayMs.get()); } catch (InterruptedException ignored) {}
            }
            String body = "{\"error\":{\"message\":\"sensitive raw embedding body " + fakeSecretKey + "\"}}";
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(statusToReturn.get(), bytes.length);
            try (var os = exchange.getResponseBody()) { os.write(bytes); }
        });
        server.start();

        var props = new AssistantProperties();
        props.setOpenAiApiKey(fakeSecretKey);
        props.setOpenAiModel("gpt-5-nano");
        props.setOpenAiBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        props.setEmbeddingEnabled(true);
        props.setEmbeddingModel("text-embedding-3-small");
        props.setEmbeddingDimensions(3);
        props.setRetryBackoffMillis(10);
        props.setMaxProviderAttempts(2);

        var mapper = JsonMapper.builder().build();
        var chat = new OpenAiChatProvider(props, mapper, null, monitoring);
        var embed = new OpenAiEmbeddingProvider(props, mapper, monitoring);

        // 401 Unauthorized
        statusToReturn.set(401);
        var chat401 = assertThrows(AssistantFailure.class, () -> chat.generate("Q?", "", "[S1] C"));
        assertEquals("PROVIDER_AUTH", chat401.code);
        assertFalse(chat401.getMessage().contains(fakeSecretKey));
        assertFalse(chat401.getMessage().contains("sensitive raw"));

        var embed401 = assertThrows(EmbeddingProviderException.class, () -> embed.embedQuery("Q?"));
        assertEquals("EMBEDDING_AUTH", embed401.code);
        assertEquals(401, embed401.httpStatus);
        assertFalse(embed401.getMessage().contains(fakeSecretKey));

        // 429 Rate limit
        statusToReturn.set(429);
        assertEquals("PROVIDER_RATE_LIMIT", assertThrows(AssistantFailure.class, () -> chat.generate("Q?", "", "[S1] C")).code);
        var embed429 = assertThrows(EmbeddingProviderException.class, () -> embed.embedQuery("Q?"));
        assertEquals("EMBEDDING_RATE_LIMIT", embed429.code);
        assertEquals(429, embed429.httpStatus);

        // 500 Server Error (chat retries once when timeout budget allows)
        statusToReturn.set(500);
        callCount.set(0);
        props.setTimeoutSeconds(15);
        assertEquals("PROVIDER_SERVER_ERROR", assertThrows(AssistantFailure.class, () -> chat.generate("Q?", "", "[S1] C")).code);
        assertEquals(2, callCount.get());

        var embed500 = assertThrows(EmbeddingProviderException.class, () -> embed.embedQuery("Q?"));
        assertEquals("EMBEDDING_PROVIDER_ERROR", embed500.code);
        assertEquals(500, embed500.httpStatus);

        // Timeout
        statusToReturn.set(200);
        props.setTimeoutSeconds(1);
        props.setEmbeddingTimeoutSeconds(1);
        delayMs.set(1600);
        assertEquals("PROVIDER_TIMEOUT", assertThrows(AssistantFailure.class, () -> chat.generate("Q?", "", "[S1] C")).code);
        assertEquals("EMBEDDING_TIMEOUT", assertThrows(EmbeddingProviderException.class, () -> embed.embedQuery("Q?")).code);

        // Verify Micrometer recorded OpenAI telemetry for both operations
        assertTrue(registry.counter("edurepo.assistant.openai.requests",
                "provider", "openai", "operation", "chat", "model", "gpt-5-nano", "http_status", "401", "error_code", "PROVIDER_AUTH").count() >= 1.0);
        assertTrue(registry.counter("edurepo.assistant.openai.requests",
                "provider", "openai", "operation", "embedding", "model", "text-embedding-3-small", "http_status", "500", "error_code", "EMBEDDING_PROVIDER_ERROR").count() >= 1.0);
    }

    // -------------------------------------------------------------------------
    // 5. Structured Monitoring & Safe ID Hygiene
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("Monitoring records all operational metrics and hashes raw identifiers")
    void monitoringRecordsAllCategoriesAndHashesIdentifiers() {
        var registry = new SimpleMeterRegistry();
        var monitoring = new AssistantMonitoringService(registry);

        String rawToken = "99999999-aaaa-bbbb-cccc-1234567890ab";
        String hashed = AssistantMonitoringService.safeId(rawToken);
        assertEquals(12, hashed.length());
        assertNotEquals(rawToken, hashed);
        assertFalse(hashed.contains("99999999"));
        assertEquals(hashed, AssistantMonitoringService.safeId(rawToken));

        Instant start = Instant.now().minusSeconds(2);
        monitoring.recordIndex("PROCESSING", "idx-1", 10L, start, null, 0, 0, "NONE");
        monitoring.recordIndex("READY", "idx-1", 10L, start, Instant.now(), 5, 0, "NONE");
        monitoring.recordIndex("INDEX_FAILED", "idx-2", 11L, start, Instant.now(), 0, 3, "EMBEDDING_TIMEOUT");
        monitoring.recordIndex("NO_CHUNKS", "idx-3", 12L, start, Instant.now(), 0, 0, "NO_CHUNKS");
        monitoring.recordRetrieval("DOCUMENT", "HYBRID", 10, 0, 1, 2, true, 42);
        monitoring.recordCitation("HIGHLIGHT_AVAILABLE", "m1", 1, "PAGE");
        monitoring.recordCitation("HIGHLIGHT_UNAVAILABLE", "m1", 2, "LINE");
        monitoring.recordCitation("SOURCE_ACCESS_DENIED", "m1", 1, "UNKNOWN");
        monitoring.recordCitation("STALE_SOURCE_REJECTED", "m1", 1, "PAGE");
        monitoring.recordPrivateFile("UPLOAD_SUCCESS", rawToken, "NONE");
        monitoring.recordPrivateFile("ACCESS_DENIED", rawToken, "PRIVATE_FILE_ACCESS_DENIED");
        monitoring.recordPrivateFile("EXPIRED", rawToken, "PRIVATE_FILE_EXPIRED");
        monitoring.recordPrivateFile("CLEANUP_SUCCESS", rawToken, "NONE");
        monitoring.recordFeedback("SUBMITTED", "m1", "HELPFUL");
        monitoring.recordFeedback("DUPLICATE_409", "m1", "UNHELPFUL");
        monitoring.recordFeedback("UNAUTHORIZED", "m1", "HELPFUL");
        monitoring.recordFeedback("INVALID_STATUS", "m1", "HELPFUL");

        assertEquals(1.0, registry.counter("edurepo.assistant.index.jobs", "status", "READY", "error_code", "NONE").count());
        assertEquals(1.0, registry.counter("edurepo.assistant.index.jobs", "status", "INDEX_FAILED", "error_code", "EMBEDDING_TIMEOUT").count());
        assertEquals(1.0, registry.counter("edurepo.assistant.index.jobs", "status", "NO_CHUNKS", "error_code", "NO_CHUNKS").count());
        assertEquals(1.0, registry.counter("edurepo.assistant.retrieval.no_evidence", "scope", "DOCUMENT", "mode", "HYBRID").count());
        assertEquals(2.0, registry.counter("edurepo.assistant.retrieval.rejected", "scope", "DOCUMENT", "reason", "STALE_INDEX").count());
        assertEquals(1.0, registry.counter("edurepo.assistant.citation.events", "event", "HIGHLIGHT_UNAVAILABLE", "location_type", "LINE").count());
        assertEquals(1.0, registry.counter("edurepo.assistant.private_file.events", "event", "EXPIRED", "error_code", "PRIVATE_FILE_EXPIRED").count());
        assertEquals(1.0, registry.counter("edurepo.assistant.feedback.events", "event", "DUPLICATE_409").count());
    }

    @Test
    @DisplayName("Environment variables for OpenAI assistant, embeddings, and production session cookies bind cleanly")
    void environmentVariablesAndProductionCookiesBindCorrectly() {
        new org.springframework.boot.test.context.runner.ApplicationContextRunner()
                .withPropertyValues(
                        "ASSISTANT_ENABLED=true",
                        "OPENAI_API_KEY=sk-fake-bind-only",
                        "OPENAI_MODEL=gpt-5-nano",
                        "OPENAI_BASE_URL=https://api.openai.com/v1",
                        "ASSISTANT_RETRIEVAL_MODE=HYBRID",
                        "ASSISTANT_EMBEDDING_ENABLED=true",
                        "OPENAI_EMBEDDING_MODEL=text-embedding-3-small",
                        "ASSISTANT_EMBEDDING_DIMENSIONS=768"
                )
                .withInitializer(ctx -> org.springframework.test.context.support.TestPropertySourceUtils
                        .addPropertiesFilesToEnvironment(ctx,
                                "file:src/main/resources/application.properties",
                                "file:src/main/resources/application-prod.properties"))
                .run(ctx -> {
                    var binder = org.springframework.boot.context.properties.bind.Binder.get(ctx.getEnvironment());
                    assertEquals(Boolean.TRUE, binder.bind("app.assistant.enabled", Boolean.class).orElse(false));
                    assertEquals("sk-fake-bind-only", binder.bind("app.assistant.openai-api-key", String.class).orElse(""));
                    assertEquals("gpt-5-nano", binder.bind("app.assistant.openai-model", String.class).orElse(""));
                    assertEquals("https://api.openai.com/v1", binder.bind("app.assistant.openai-base-url", String.class).orElse(""));
                    assertEquals("HYBRID", binder.bind("app.assistant.retrieval-mode", String.class).orElse(""));
                    assertEquals(Boolean.TRUE, binder.bind("app.assistant.embedding-enabled", Boolean.class).orElse(false));
                    assertEquals("text-embedding-3-small", binder.bind("app.assistant.embedding-model", String.class).orElse(""));
                    assertEquals(768, binder.bind("app.assistant.embedding-dimensions", Integer.class).orElse(0));
                    assertEquals(Boolean.TRUE, binder.bind("server.servlet.session.cookie.http-only", Boolean.class).orElse(false));
                    assertEquals(Boolean.TRUE, binder.bind("server.servlet.session.cookie.secure", Boolean.class).orElse(false));
                    assertEquals("lax", binder.bind("server.servlet.session.cookie.same-site", String.class).orElse(""));
                });

        new org.springframework.boot.test.context.runner.ApplicationContextRunner()
                .withPropertyValues("OPENAI_EMBEDDING_DIMENSIONS=1536")
                .withInitializer(ctx -> org.springframework.test.context.support.TestPropertySourceUtils
                        .addPropertiesFilesToEnvironment(ctx, "file:src/main/resources/application.properties"))
                .run(ctx -> {
                    var binder = org.springframework.boot.context.properties.bind.Binder.get(ctx.getEnvironment());
                    assertEquals(1536, binder.bind("app.assistant.embedding-dimensions", Integer.class).orElse(0));
                });
    }
}
