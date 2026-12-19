package com.hieu.edurepo.assistant.service;

import com.hieu.edurepo.assistant.cache.*;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.controller.AssistantApiController;
import com.hieu.edurepo.assistant.dto.AssistantData.*;
import com.hieu.edurepo.assistant.mcp.AssistantToolRegistry;
import com.hieu.edurepo.assistant.memory.SessionContextData;
import com.hieu.edurepo.assistant.provider.ChatGenerationProvider;
import com.hieu.edurepo.assistant.retrieval.*;
import com.hieu.edurepo.assistant.security.AssistantAccessPolicy;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Phase 2 Regression Tests:
 * 1. Cross-user Single-Flight isolation (pure-public leader context & unshareable rejection guard)
 * 2. Cache key & L3 SemanticVectorIndex embeddingVersion + intent + RBAC scope isolation
 * 3. External Web fallback privacy & selected-document boundary lock
 * 4. /api/assistant/status active embedding model/dimension accuracy & corpus diagnostics
 */
class AiIsolationAndQualityPhase2Test {

    private GlobalChatService buildChatForSingleFlight(
            ChatGenerationProvider provider,
            AiResponseCacheService cache,
            AiCacheSingleFlight singleFlight,
            ConversationService conversations
    ) {
        var retrieval = mock(DocumentRetrievalService.class);
        var citations = new CitationValidationService();
        var store = mock(AssistantStore.class);
        var access = mock(AssistantAccessPolicy.class);
        var router = new AssistantQueryRouter();

        var chunk = new Chunk("chunk-1", "idx-1", 0, 1, "Giới thiệu Spring Boot",
                "Spring Boot là framework giúp xây dựng ứng dụng Java nhanh chóng với auto-configuration.");
        var docInfo = new DocumentInfo(1L, 10L, 1, "Giáo trình Spring Boot", "spring.pdf", "spring.pdf", "fp1");
        var index = new Index("idx-1", 1L, 10L, "fp1", "spring.pdf", "spring.pdf", 1, "READY",
                1, null, null, 1, false, "READY", "edurepo-local-vi-en-semantic-v1", null, "v5-emb-abc");
        var ctx = new DocumentRetrievalService.Context(
                List.of(chunk),
                "[1] Spring Boot là framework giúp xây dựng ứng dụng Java nhanh chóng với auto-configuration.",
                false,
                "HYBRID"
        );
        when(retrieval.retrieveAny(anyString(), anyString())).thenReturn(ctx);
        when(store.index("idx-1")).thenReturn(index);
        when(access.document(1L)).thenReturn(docInfo);
        when(access.fileChecksumMatches(1L)).thenReturn(true);
        when(conversations.saveGlobalEvidence(anyLong(), any(), any(), anyString(), anyString(), anyList(), anyBoolean()))
                .thenAnswer(inv -> "sess-" + inv.getArgument(0));
        when(conversations.saveStandaloneGlobal(anyLong(), any(), any(), anyString(), anyString(), nullable(String.class)))
                .thenAnswer(inv -> "sess-" + inv.getArgument(0));
        when(conversations.recentGlobalTurns(eq(101L), anyString(), anyInt()))
                .thenReturn(List.of(new ConversationService.GlobalTurn(
                        "Bí mật riêng của User A: lương 99 triệu", "Đã ghi nhớ bí mật User A", "ANSWER")));

        var chat = new GlobalChatService(retrieval, provider, citations, store, access, conversations, router, null, null, null);
        chat.setAiResponseCache(cache);
        chat.setAiCacheSingleFlight(singleFlight);
        return chat;
    }

    @Test
    void singleFlightLeaderRunsInPurePublicModeAndSharesVerifiedAnswerWithConcurrentFollower() throws Exception {
        var provider = mock(ChatGenerationProvider.class);
        var cache = mock(AiResponseCacheService.class);
        var conversations = mock(ConversationService.class);
        var singleFlight = new AiCacheSingleFlight(new AiCacheProperties(), new AiCacheMetrics(new SimpleMeterRegistry()));
        var normalizer = new QuestionNormalizer();

        var elig = AiCacheEligibilityPolicy.EligibilityResult.allow("PUBLIC_SHARED", "BASIC_KNOWLEDGE");
        var miss = AiResponseCacheService.LookupOutcome.miss(
                elig, "key-spring-boot", "spring boot la gi", "hash-sb",
                normalizer.extractConstraints("Spring Boot là gì?"), 1L);
        when(cache.lookup(any())).thenReturn(miss);
        when(cache.store(any(), any(), any(), anyLong())).thenReturn(true);

        CountDownLatch leaderEntered = new CountDownLatch(1);
        CountDownLatch releaseLeader = new CountDownLatch(1);
        AtomicInteger providerCalls = new AtomicInteger(0);
        AtomicReference<Long> capturedToolOwner = new AtomicReference<>(-1L);
        ArgumentCaptor<String> historyCaptor = ArgumentCaptor.forClass(String.class);

        when(provider.generate(anyString(), historyCaptor.capture(), anyString())).thenAnswer(inv -> {
            providerCalls.incrementAndGet();
            capturedToolOwner.set(AssistantToolRegistry.currentOwnerId());
            leaderEntered.countDown();
            assertTrue(releaseLeader.await(5, TimeUnit.SECONDS));
            return new ProviderAnswer(
                    "Spring Boot là framework giúp xây dựng ứng dụng Java nhanh chóng với auto-configuration [1].",
                    "ANSWER", "mock-gemini", "STANDARD", "mock", true, 0.95d
            );
        });

        var chat = buildChatForSingleFlight(provider, cache, singleFlight, conversations);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Ask askA = new Ask("Spring Boot là gì?", "client-A-12345678", null, "sess-A", "REPOSITORY");
            Ask askB = new Ask("Spring Boot là gì?", "client-B-12345678", null, "sess-B", "REPOSITORY");

            Future<GlobalAnswer> futureA = pool.submit(() -> chat.ask(101L, askA));
            assertTrue(leaderEntered.await(5, TimeUnit.SECONDS), "Leader should enter provider generation");
            Future<GlobalAnswer> futureB = pool.submit(() -> chat.ask(202L, askB));

            Thread.sleep(80);
            releaseLeader.countDown();

            GlobalAnswer ansA = futureA.get(5, TimeUnit.SECONDS);
            GlobalAnswer ansB = futureB.get(5, TimeUnit.SECONDS);

            assertEquals(1, providerCalls.get(), "Concurrent identical public query should execute 1 leader call");
            assertEquals("", historyCaptor.getValue(), "Shared single-flight leader MUST NOT receive User A's private history");
            assertNull(capturedToolOwner.get(), "Shared single-flight leader MUST NOT bind leader's ownerId to AssistantToolRegistry/MCP");
            assertFalse(ansB.answer().contains("Bí mật riêng của User A"));
            assertEquals("sess-202", ansB.sessionId(), "Follower must persist to its own session, not leader's");
            assertEquals("sess-101", ansA.sessionId());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void singleFlightDoesNotShareLeaderAnswerWhenCacheStoreRejects() throws Exception {
        var provider = mock(ChatGenerationProvider.class);
        var cache = mock(AiResponseCacheService.class);
        var conversations = mock(ConversationService.class);
        var singleFlight = new AiCacheSingleFlight(new AiCacheProperties(), new AiCacheMetrics(new SimpleMeterRegistry()));
        var normalizer = new QuestionNormalizer();

        var elig = AiCacheEligibilityPolicy.EligibilityResult.allow("PUBLIC_SHARED", "BASIC_KNOWLEDGE");
        var miss = AiResponseCacheService.LookupOutcome.miss(
                elig, "key-dlp-blocked", "spring boot co gi moi", "hash-dlp",
                normalizer.extractConstraints("Spring Boot có gì mới?"), 1L);
        when(cache.lookup(any())).thenReturn(miss);
        // Simulate cache write rejection (e.g. DLP / non-cacheable code / NO_EVIDENCE)
        when(cache.store(any(), any(), any(), anyLong())).thenReturn(false);

        CountDownLatch leaderEntered = new CountDownLatch(1);
        CountDownLatch releaseLeader = new CountDownLatch(1);
        AtomicInteger providerCalls = new AtomicInteger(0);

        when(provider.generate(anyString(), anyString(), anyString())).thenAnswer(inv -> {
            int call = providerCalls.incrementAndGet();
            if (call == 1) {
                leaderEntered.countDown();
                assertTrue(releaseLeader.await(5, TimeUnit.SECONDS));
                return new ProviderAnswer(
                        "Spring Boot là framework giúp xây dựng ứng dụng Java nhanh chóng (leader bị từ chối cache) [1].",
                        "ANSWER", "mock-gemini", "STANDARD", "mock", true, 0.95d);
            }
            return new ProviderAnswer(
                    "Spring Boot là framework giúp xây dựng ứng dụng Java nhanh chóng (cô lập cho follower) [1].",
                    "ANSWER", "mock-gemini", "STANDARD", "mock", true, 0.95d);
        });

        var chat = buildChatForSingleFlight(provider, cache, singleFlight, conversations);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Ask askA = new Ask("Spring Boot có gì mới?", "client-A-87654321", null, "sess-A", "REPOSITORY");
            Ask askB = new Ask("Spring Boot có gì mới?", "client-B-87654321", null, "sess-B", "REPOSITORY");

            Future<GlobalAnswer> futureA = pool.submit(() -> chat.ask(101L, askA));
            assertTrue(leaderEntered.await(5, TimeUnit.SECONDS));
            Future<GlobalAnswer> futureB = pool.submit(() -> chat.ask(202L, askB));

            Thread.sleep(80);
            releaseLeader.countDown();

            GlobalAnswer ansA = futureA.get(5, TimeUnit.SECONDS);
            GlobalAnswer ansB = futureB.get(5, TimeUnit.SECONDS);

            assertEquals(2, providerCalls.get(), "When cache store rejects leader, follower MUST run its own isolated pipeline");
            assertTrue(ansA.answer().contains("leader bị từ chối cache"));
            assertTrue(ansB.answer().contains("cô lập cho follower"));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void cacheKeyAndSemanticIndexIsolateEmbeddingVersionIntentAndScope() {
        var normalizer = new QuestionNormalizer();
        String qHash = normalizer.buildQuestionHash(normalizer.normalize("Spring Boot là gì?"));

        String keyV1 = normalizer.buildCompositeCacheKey(qHash, "PUBLIC_SHARED", "GLOBAL_CHAT", "vi", "v1", "v1", "gemini-3.5", "local-v1:384");
        String keyV2 = normalizer.buildCompositeCacheKey(qHash, "PUBLIC_SHARED", "GLOBAL_CHAT", "vi", "v1", "v1", "gemini-3.5", "openai-small:768");
        assertNotEquals(keyV1, keyV2, "Changing embeddingVersion MUST produce a distinct composite cache key");

        var emb = mock(LocalEmbeddingService.class);
        when(emb.cosineSimilarity(any(), any())).thenReturn(0.95d);
        var index = new SemanticVectorIndex(new AiCacheProperties(), emb, new SemanticConstraintValidator());
        var constraints = normalizer.extractConstraints("Spring Boot là gì?");
        float[] vec = new float[]{0.5f, 0.5f, 0.5f};

        index.upsert(new SemanticVectorIndex.IndexedVector(
                1L, keyV1, "PUBLIC_SHARED", "vi", "GLOBAL_CHAT",
                "v1", "v1", "gemini-3.5", "local-v1:384",
                LocalDateTime.now().plusHours(1), vec, constraints
        ));

        String samePartition = index.partitionKey("PUBLIC_SHARED", "vi", "GLOBAL_CHAT", "v1", "v1", "gemini-3.5", "local-v1:384");
        String diffEmbedding = index.partitionKey("PUBLIC_SHARED", "vi", "GLOBAL_CHAT", "v1", "v1", "gemini-3.5", "openai-small:768");
        String diffIntent = index.partitionKey("PUBLIC_SHARED", "vi", "ROADMAP", "v1", "v1", "gemini-3.5", "local-v1:384");
        String diffScope = index.partitionKey("ADMIN_WEB", "vi", "GLOBAL_CHAT", "v1", "v1", "gemini-3.5", "local-v1:384");

        assertTrue(index.findBestMatch(samePartition, vec, constraints, 0.86, LocalDateTime.now()).isPresent());
        assertTrue(index.findBestMatch(diffEmbedding, vec, constraints, 0.86, LocalDateTime.now()).isEmpty(),
                "L3 semantic index MUST NOT hit across different embeddingVersion");
        assertTrue(index.findBestMatch(diffIntent, vec, constraints, 0.86, LocalDateTime.now()).isEmpty(),
                "L3 semantic index MUST NOT hit across different intent");
        assertTrue(index.findBestMatch(diffScope, vec, constraints, 0.86, LocalDateTime.now()).isEmpty(),
                "L3 semantic index MUST NOT hit across different RBAC scope");
    }

    @Test
    void webFallbackGateBlocksRepositoryOnlyReferencedDocsAndPrivateQueries() {
        var noRef = new ResolvedTaskContext("q", "q", ResolvedTaskContext.Type.NONE, "NONE", null, List.of(), List.of(), List.of());
        var withRef = new ResolvedTaskContext("tài liệu 1 nói gì?", "tài liệu 1 nói gì?",
                ResolvedTaskContext.Type.ORDINAL, "SESSION", null,
                List.of(new SessionContextData.Item(1, 42L, 1L)), List.of(), List.of());

        Ask repoAsk = new Ask("Spring Boot là gì?", "c12345678", null, "s1", "REPOSITORY");
        Ask defaultAsk = new Ask("Spring Boot là gì?", "c12345678", null, "s1", null);
        Ask hybridAsk = new Ask("Tìm trên mạng về Spring Boot", "c12345678", null, "s1", "HYBRID");

        assertFalse(GlobalChatService.allowExternalWebFallbackOnNoEvidence(
                hybridAsk, "tài liệu 1 nói gì?", withRef, true, true, true, true),
                "Selected/referenced document query MUST NEVER fall back to Internet");
        assertFalse(GlobalChatService.allowExternalWebFallbackOnNoEvidence(
                repoAsk, "Spring Boot là gì?", noRef, true, true, true, true),
                "Explicit REPOSITORY mode MUST NEVER fall back to Internet");
        assertFalse(GlobalChatService.allowExternalWebFallbackOnNoEvidence(
                defaultAsk, "Spring Boot là gì?", noRef, false, false, false, false),
                "Default question without explicit web request MUST NOT silently leak to Internet");
        assertFalse(GlobalChatService.allowExternalWebFallbackOnNoEvidence(
                hybridAsk, "Trong kho học liệu có sách Rust nào không?", noRef, true, true, true, true),
                "Repository-only phrasing MUST NOT fall back to Internet");
        assertFalse(GlobalChatService.allowExternalWebFallbackOnNoEvidence(
                hybridAsk, "Kiểm tra email của tôi user@example.com trên mạng", noRef, true, true, true, true),
                "Personal/PII query MUST NEVER be sent to external web fallback");
        assertTrue(GlobalChatService.allowExternalWebFallbackOnNoEvidence(
                hybridAsk, "Tìm trên mạng kiến trúc microservices mới nhất", noRef, false, true, false, true),
                "Explicit non-private web/hybrid request is allowed");
    }

    @Test
    void assistantStatusReportsActiveRuntimeEmbeddingModelAndDimensions() {
        var props = new AssistantProperties();
        props.setEnabled(true);
        props.setEmbeddingEnabled(true);
        props.setLocalEmbeddingEnabled(true);
        props.setEmbeddingModel("text-embedding-3-small");
        props.setEmbeddingDimensions(768);
        props.setGeminiApiKey("test-gemini-key");

        var indexes = mock(AssistantIndexService.class);
        var summary = new IndexCorpusSummary("DEGRADED", "v5-emb-abc", 322, 195, 0, 0, 1, 126, 195, 0);
        var diag = Map.<String, Object>of(
                "publishedTotal", 322, "fullReady", 195L, "partialContentReady", 126L, "failed", 1L);
        when(indexes.corpusSnapshot()).thenReturn(new AssistantIndexService.CorpusSnapshot(summary, diag));

        var retrieval = mock(DocumentRetrievalService.class);
        when(retrieval.runtimeMode()).thenReturn("HYBRID");

        var embeddingService = mock(EmbeddingService.class);
        when(embeddingService.activeModel()).thenReturn("edurepo-local-vi-en-semantic-v1");
        when(embeddingService.activeDimensions()).thenReturn(384);
        when(embeddingService.activeProviderType()).thenReturn(null); // Must fall back cleanly without NPE

        var controller = new AssistantApiController(
                null, indexes, props, null, null, null, null, retrieval, null, null, null, null);
        controller.setEmbeddingService(embeddingService);

        Map<String, Object> status = controller.status();
        assertEquals("edurepo-local-vi-en-semantic-v1", status.get("embeddingModel"));
        assertEquals(384, status.get("embeddingDimensions"));
        assertEquals("LOCAL", status.get("embeddingProvider"));
        assertEquals("text-embedding-3-small", status.get("configuredEmbeddingModel"));
        assertEquals(768, status.get("configuredEmbeddingDimensions"));
        assertEquals(true, status.get("embeddingConfigured"));
        assertEquals("READY", status.get("embeddingStatus"));
        assertEquals(diag, status.get("indexDiagnostics"));
        verify(indexes, times(1)).corpusSnapshot();
        verify(indexes, never()).corpusSummary();
        verify(indexes, never()).corpusDiagnostics();
    }

    @Test
    void cacheWritePolicyRejectsSecurityBlockedPersonalAndInternetAcademicIntoPublicScope() {
        var policy = new AiCacheEligibilityPolicy(new QuestionNormalizer(), new AiCacheProperties());
        var publicElig = AiCacheEligibilityPolicy.EligibilityResult.allow(AiResponseCacheEntity.SCOPE_PUBLIC_SHARED, "BASIC_KNOWLEDGE");
        String validBody = "Đây là một câu trả lời đủ dài hơn 40 ký tự để kiểm tra điều kiện ghi vào cache công khai của EduRepo.";

        var reflectionBlocked = new GlobalAnswer(validBody, "ANSWER", List.of(), "REFLECTION_SECURITY_BLOCK",
                true, "RAG", "RAG", validBody, List.of(), 0);
        assertFalse(policy.evaluateAnswerForWrite(reflectionBlocked, publicElig).eligible(),
                "Reflection security blocked output MUST NOT be written to shared cache");

        var savedLib = new GlobalAnswer(validBody, "ANSWER", List.of(), "SAVED_LIBRARY",
                true, "SAVED_LIBRARY", "RAG", validBody, List.of(), 0);
        assertFalse(policy.evaluateAnswerForWrite(savedLib, publicElig).eligible(),
                "Personal saved library output MUST NOT be written to shared cache");

        var mentor = new GlobalAnswer(validBody, "ANSWER", List.of(), "MENTOR_RESULT",
                true, "MENTOR", "MENTOR", validBody, List.of(), 0);
        assertFalse(policy.evaluateAnswerForWrite(mentor, publicElig).eligible(),
                "Personalized mentor output MUST NOT be written to shared cache");

        var internetAcademic = new GlobalAnswer(validBody, "ANSWER", List.of(), "LOCAL_ACADEMIC_WEB",
                true, "ACADEMIC_WEB_SEARCH", "INTERNET_ACADEMIC", validBody, List.of(), 0);
        assertFalse(policy.evaluateAnswerForWrite(internetAcademic, publicElig).eligible(),
                "Internet academic output MUST NOT pollute PUBLIC_SHARED repository cache");
    }

    @Test
    void corpusSnapshotDoesNotDoubleCountEmptyReadyOrStaleFailedRows() {
        var store = mock(AssistantStore.class);
        var access = mock(AssistantAccessPolicy.class);
        var props = new AssistantProperties();
        props.setEmbeddingEnabled(true);
        props.setLocalEmbeddingEnabled(true);
        props.setRetrievalMode("HYBRID");

        var indexService = new AssistantIndexService(store, access, props, mock(PlatformTransactionManager.class));
        String algo = AssistantIndexService.algorithm(props);

        // 3 published docs:
        // doc 1: READY with chunkCount=0 (must count ONCE under staleOrUnindexed, NOT double-counted in failed)
        // doc 2: no index for current fingerprint, previous index had FAILED with old fingerprint (staleOrUnindexed)
        // doc 3: READY with partialContent=true and chunkCount=50 (staleOrUnindexed + partialContentReady)
        when(store.query(eq("select id from documents where status='PUBLISHED' order by id"), any()))
                .thenReturn(List.of(1L, 2L, 3L));
        when(access.document(1L)).thenReturn(new DocumentInfo(1L, 1L, 1, "Doc 1", "d1.pdf", "d1.pdf", "fp-1"));
        when(access.document(2L)).thenReturn(new DocumentInfo(2L, 1L, 1, "Doc 2", "d2.pdf", "d2.pdf", "fp-2-new"));
        when(access.document(3L)).thenReturn(new DocumentInfo(3L, 1L, 1, "Doc 3", "d3.pdf", "d3.pdf", "fp-3"));
        when(store.count(contains("status='PROCESSING'"), anyLong())).thenReturn(0L);

        Index idx1 = new Index("i1", 1L, 1L, "fp-1", "d1.pdf", "d1.pdf", 1, "READY",
                1, null, null, 0, false, "READY", "edurepo-local-vi-en-semantic-v1", null, algo);
        Index idx2OldFailed = new Index("i2", 2L, 1L, "fp-2-old", "d2.pdf", "d2.pdf", 1, "FAILED",
                1, "old err", null, 0, false, "FAILED", null, null, "old-algo");
        Index idx3Partial = new Index("i3", 3L, 1L, "fp-3", "d3.pdf", "d3.pdf", 1, "READY",
                1, null, null, 50, true, "READY", "edurepo-local-vi-en-semantic-v1", null, algo);

        when(store.query(contains("and fingerprint=? and algorithm=?"), any(), eq(1L), eq("fp-1"), eq(algo)))
                .thenReturn(List.of(idx1));
        when(store.query(contains("and fingerprint=? and algorithm=?"), any(), eq(2L), eq("fp-2-new"), eq(algo)))
                .thenReturn(List.of());
        when(store.query(contains("and algorithm like ?"), any(), eq(2L), eq("fp-2-new"), anyString()))
                .thenReturn(List.of());
        when(store.query(eq("select * from assistant_indexes where document_id=? and scope_type='PUBLIC' order by created_at desc limit 1"), any(), eq(2L)))
                .thenReturn(List.of(idx2OldFailed));
        when(store.query(contains("and fingerprint=? and algorithm=?"), any(), eq(3L), eq("fp-3"), eq(algo)))
                .thenReturn(List.of(idx3Partial));

        var snapshot = indexService.corpusSnapshot();
        var s = snapshot.summary();
        assertEquals(3, s.publishedDocuments());
        assertEquals(3, s.ready() + s.processing() + s.queued() + s.failed() + s.staleOrUnindexed(),
                "Summary buckets MUST be mutually exclusive and sum exactly to publishedDocuments");
        assertEquals(0, s.failed());
        assertEquals(3, s.staleOrUnindexed());
        assertEquals(1L, snapshot.diagnostics().get("partialContentReady"));
        assertEquals(1L, snapshot.diagnostics().get("emptyChunkReady"));
        assertEquals(1L, snapshot.diagnostics().get("previousFailed"));
    }

    @Test
    void invalidatePublicSupersedesAndPrunesUnreferencedPayloadsWhilePreservingReferencedHistory() {
        var store = mock(AssistantStore.class);
        var access = mock(AssistantAccessPolicy.class);
        var props = new AssistantProperties();
        var indexService = new AssistantIndexService(store, access, props, mock(PlatformTransactionManager.class));

        when(store.query(contains("status in ('SUPERSEDED','FAILED','INDEX_FAILED')"), any(), eq(336L), eq("PUBLIC")))
                .thenReturn(List.of("idx-unreferenced", "idx-has-citations"));
        when(store.count(contains("from assistant_chunks"), eq("idx-unreferenced"))).thenReturn(0L);
        when(store.count(contains("from assistant_messages"), eq("idx-unreferenced"))).thenReturn(0L);
        when(store.count(contains("from assistant_rubric_drafts"), eq("idx-unreferenced"))).thenReturn(0L);
        when(store.count(contains("from assistant_chunks"), eq("idx-has-citations"))).thenReturn(2L);

        indexService.invalidatePublic(336L);

        verify(store).update(contains("set status='SUPERSEDED', claim_token=null"), eq(336L));
        verify(store).update("delete from assistant_terms where index_id=?", "idx-unreferenced");
        verify(store).update("delete from assistant_chunk_embeddings where index_id=?", "idx-unreferenced");
        verify(store).update(contains("delete from assistant_chunks where index_id=?"), eq("idx-unreferenced"));
        verify(store).update(contains("delete from assistant_indexes where id=?"), eq("idx-unreferenced"));

        // Referenced index has search terms/embeddings pruned, but header row is preserved to keep FK history intact
        verify(store).update("delete from assistant_terms where index_id=?", "idx-has-citations");
        verify(store).update("delete from assistant_chunk_embeddings where index_id=?", "idx-has-citations");
        verify(store, never()).update(contains("delete from assistant_indexes where id=?"), eq("idx-has-citations"));
    }
}
