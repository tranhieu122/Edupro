package com.hieu.edurepo.assistant.cache;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.hieu.edurepo.assistant.dto.AssistantData;
import com.hieu.edurepo.assistant.dto.DocumentCardDto;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.repository.DocumentRepository;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Multi-Layer Shared AI Response Cache Service:
 *  - L1: Bounded Caffeine In-Memory Cache (sub-millisecond)
 *  - L2: Persistent MySQL Cache (survives restarts, indexed, atomic hit_count)
 *  - L3: Local Multilingual Semantic Cache (zero OpenAI Embedding API cost, strict constraint guardrails)
 *
 * Guarantees RBAC isolation (ADMIN_WEB never readable by non-ADMIN),
 * document freshness verification on read, and full graceful degradation on any cache failure.
 */
@Service
public class AiResponseCacheService {

    private static final Logger log = LoggerFactory.getLogger(AiResponseCacheService.class);

    public record LookupRequest(
            String rawQuestion,
            String effectiveSearchMode,
            boolean isAdmin,
            boolean hasConversationHistory,
            Long scopedDocumentId,
            boolean hasPrivateAttachment,
            String intentHint
    ) {}

    public record LookupOutcome(
            boolean hit,
            String hitType,
            String layer,
            Long cacheId,
            Double similarity,
            long lookupLatencyMs,
            AssistantData.GlobalAnswer answer,
            AiCacheEligibilityPolicy.EligibilityResult eligibility,
            String compositeCacheKey,
            String normalizedQuestion,
            String questionHash,
            QuestionNormalizer.SemanticConstraints constraints
    ) {
        public static LookupOutcome miss(
                AiCacheEligibilityPolicy.EligibilityResult eligibility,
                String compositeCacheKey,
                String normalizedQuestion,
                String questionHash,
                QuestionNormalizer.SemanticConstraints constraints,
                long latencyMs
        ) {
            return new LookupOutcome(false, "MISS", "NONE", null, null, latencyMs, null,
                    eligibility, compositeCacheKey, normalizedQuestion, questionHash, constraints);
        }
    }

    public record CachedPayload(
            Long cacheId,
            String cacheKey,
            String questionHash,
            String originalQuestion,
            String normalizedQuestion,
            String answerMarkdown,
            List<AssistantData.Source> sources,
            List<DocumentCardDto> documents,
            CachedResponsePayload responsePayload,
            String intent,
            String topic,
            String language,
            String accessScope,
            String responseSource,
            String knowledgeVersion,
            String promptVersion,
            String modelVersion,
            String embeddingModel,
            int embeddingDimension,
            int estimatedInputTokens,
            int estimatedOutputTokens,
            LocalDateTime expiresAt,
            List<Long> referencedDocumentIds
    ) {}

    private final AiCacheProperties properties;
    private final AiResponseCacheRepository cacheRepository;
    private final AiResponseCacheSourceRepository sourceRepository;
    private final AiResponseCacheEventRepository eventRepository;
    private final DocumentRepository documentRepository;
    private final QuestionNormalizer normalizer;
    private final AiCacheEligibilityPolicy eligibilityPolicy;
    private final LocalEmbeddingService embeddingService;
    private final SemanticVectorIndex vectorIndex;
    private final AiCacheMetrics metrics;
    private final ObjectMapper objectMapper;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.hieu.edurepo.assistant.memory.AiMemoryInvalidationRepository invalidationRepository;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.hieu.edurepo.assistant.memory.AiMemoryProperties memoryProperties;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.hieu.edurepo.assistant.security.agent.SecurityAgentService securityAgent;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.hieu.edurepo.assistant.retrieval.EmbeddingService retrievalEmbeddingService;

    private String activeEmbeddingVersion() {
        String cacheEmb = (embeddingService.modelName() == null ? "local" : embeddingService.modelName().trim())
                + ":" + embeddingService.dimension();
        if (retrievalEmbeddingService != null) {
            String retModel = retrievalEmbeddingService.activeModel();
            int retDims = retrievalEmbeddingService.activeDimensions();
            return cacheEmb + "|rag:" + (retModel == null ? "" : retModel.trim()) + ":" + retDims;
        }
        return cacheEmb;
    }

    private volatile Cache<String, CachedPayload> l1Cache;
    private final AtomicBoolean semanticIndexHydrated = new AtomicBoolean(false);

    public AiResponseCacheService(
            AiCacheProperties properties,
            AiResponseCacheRepository cacheRepository,
            AiResponseCacheSourceRepository sourceRepository,
            AiResponseCacheEventRepository eventRepository,
            DocumentRepository documentRepository,
            QuestionNormalizer normalizer,
            AiCacheEligibilityPolicy eligibilityPolicy,
            LocalEmbeddingService embeddingService,
            SemanticVectorIndex vectorIndex,
            AiCacheMetrics metrics,
            ObjectMapper objectMapper
    ) {
        this.properties = properties;
        this.cacheRepository = cacheRepository;
        this.sourceRepository = sourceRepository;
        this.eventRepository = eventRepository;
        this.documentRepository = documentRepository;
        this.normalizer = normalizer;
        this.eligibilityPolicy = eligibilityPolicy;
        this.embeddingService = embeddingService;
        this.vectorIndex = vectorIndex;
        this.metrics = metrics;
        this.objectMapper = objectMapper;
        this.l1Cache = buildL1Cache();
    }

    @PostConstruct
    void init() {
        hydrateSemanticIndexSafely();
    }

    private Cache<String, CachedPayload> buildL1Cache() {
        return Caffeine.newBuilder()
                .maximumSize(properties.getMaxL1Entries())
                .expireAfterWrite(properties.getL1TtlMinutes(), TimeUnit.MINUTES)
                .recordStats()
                .build();
    }

    public void rebuildL1Cache() {
        Cache<String, CachedPayload> old = this.l1Cache;
        this.l1Cache = buildL1Cache();
        if (old != null) {
            old.invalidateAll();
        }
    }

    public long getL1EstimatedSize() {
        Cache<String, CachedPayload> c = this.l1Cache;
        return c == null ? 0L : c.estimatedSize();
    }

    /**
     * Execute full L1 -> L2 -> L3 lookup pipeline with zero OpenAI API calls.
     * Any internal cache error degrades gracefully to MISS so chatbot never fails.
     */
    public LookupOutcome lookup(LookupRequest req) {
        long startNs = System.nanoTime();
        String norm = normalizer.normalize(req.rawQuestion());
        String qHash = normalizer.buildQuestionHash(norm);
        QuestionNormalizer.SemanticConstraints constraints = normalizer.extractConstraints(req.rawQuestion());
        String intent = (req.intentHint() == null || req.intentHint().isBlank()) ? "GLOBAL_CHAT" : req.intentHint().trim();

        AiCacheEligibilityPolicy.EligibilityResult eligibility = eligibilityPolicy.evaluateQuestion(
                req.rawQuestion(),
                req.effectiveSearchMode(),
                req.isAdmin(),
                req.hasConversationHistory(),
                req.scopedDocumentId(),
                req.hasPrivateAttachment()
        );

        if (!eligibility.eligible()) {
            metrics.recordRejected("LOOKUP", eligibility.reason());
            long ms = elapsedMs(startNs);
            recordEventSafely(AiResponseCacheEventEntity.EVENT_REJECTED, null, intent, constraints.topic(),
                    eligibility.accessScope(), null, ms, 0, 0, false);
            return LookupOutcome.miss(eligibility, null, norm, qHash, constraints, ms);
        }

        String accessScope = eligibility.accessScope();
        String embeddingVersion = activeEmbeddingVersion();
        String compositeKey = normalizer.buildCompositeCacheKey(
                qHash, accessScope, intent, constraints.language(),
                properties.getKnowledgeVersion(), properties.getPromptVersion(), properties.getModelVersion(),
                embeddingVersion
        );

        LocalDateTime now = LocalDateTime.now();

        // 1. L1 Caffeine Exact Match
        if (properties.isExactEnabled()) {
            try {
                CachedPayload l1 = l1Cache.getIfPresent(compositeKey);
                if (l1 != null) {
                    if (!verifyAccessAndFreshness(l1, req.isAdmin(), accessScope, now)) {
                        l1Cache.invalidate(compositeKey);
                    } else {
                        long ms = elapsedMs(startNs);
                        onCacheHit(l1, "EXACT", "L1_CAFFEINE", 1.0d, ms);
                        return new LookupOutcome(true, "EXACT", "L1_CAFFEINE", l1.cacheId(), 1.0d, ms,
                                toGlobalAnswer(l1, req.isAdmin(), "Exact Cache (L1)", ms, 1.0d),
                                eligibility, compositeKey, norm, qHash, constraints);
                    }
                }
            } catch (Exception ex) {
                log.warn("L1 Caffeine lookup degraded: {}", ex.getClass().getSimpleName());
            }

            // 2. L2 MySQL Exact Match
            try {
                Optional<AiResponseCacheEntity> opt = cacheRepository.findByCacheKey(compositeKey);
                if (opt.isPresent()) {
                    AiResponseCacheEntity entity = opt.get();
                    if (!entity.isActiveAt(now)) {
                        if (AiResponseCacheEntity.STATUS_ACTIVE.equals(entity.getStatus())) {
                            metrics.recordExpired(entity.getId());
                            recordEventSafely(AiResponseCacheEventEntity.EVENT_EXPIRED, entity.getId(),
                                    entity.getIntent(), entity.getTopic(), entity.getAccessScope(), null, elapsedMs(startNs), 0, 0, false);
                        }
                    } else if (!isQualityAcceptable(entity)) {
                        evictFromMemory(entity.getId(), entity.getCacheKey());
                    } else {
                        CachedPayload payload = toPayload(entity);
                        if (verifyAccessAndFreshness(payload, req.isAdmin(), accessScope, now)) {
                            promoteToL1Safely(payload);
                            indexVectorSafely(entity);
                            long ms = elapsedMs(startNs);
                            onCacheHit(payload, "EXACT", "L2_MYSQL", 1.0d, ms);
                            return new LookupOutcome(true, "EXACT", "L2_MYSQL", payload.cacheId(), 1.0d, ms,
                                    toGlobalAnswer(payload, req.isAdmin(), "Exact Cache (L2)", ms, 1.0d),
                                    eligibility, compositeKey, norm, qHash, constraints);
                        }
                    }
                }
            } catch (Exception ex) {
                log.warn("L2 MySQL exact lookup degraded: {}", ex.getClass().getSimpleName());
            }
        }

        // 3. L3 Local Semantic Match (Zero OpenAI Embedding API)
        if (properties.isSemanticEnabled()) {
            try {
                if (!semanticIndexHydrated.get()) {
                    hydrateSemanticIndexSafely();
                }

                long embStart = System.nanoTime();
                float[] queryVec;
                try {
                    queryVec = embeddingService.embed(req.rawQuestion());
                    metrics.recordEmbeddingDuration(System.nanoTime() - embStart);
                } catch (Exception embEx) {
                    metrics.recordEmbeddingFailed(embEx.getClass().getSimpleName());
                    queryVec = null;
                }

                if (queryVec != null) {
                    String pKey = vectorIndex.partitionKey(
                            accessScope, constraints.language(), intent,
                            properties.getKnowledgeVersion(), properties.getPromptVersion(), properties.getModelVersion(),
                            embeddingVersion
                    );
                    long vecStart = System.nanoTime();
                    Optional<SemanticVectorIndex.SearchCandidate> bestOpt = vectorIndex.findBestMatch(
                            pKey, queryVec, constraints, properties.getSimilarityThreshold(), now);
                    metrics.recordVectorSearchDuration(System.nanoTime() - vecStart);

                    if (bestOpt.isPresent()) {
                        SemanticVectorIndex.SearchCandidate best = bestOpt.get();
                        Optional<AiResponseCacheEntity> entityOpt = cacheRepository.findById(best.cacheId());
                        if (entityOpt.isPresent() && entityOpt.get().isActiveAt(now) && isQualityAcceptable(entityOpt.get())) {
                            CachedPayload payload = toPayload(entityOpt.get());
                            if (verifyAccessAndFreshness(payload, req.isAdmin(), accessScope, now)) {
                                promoteToL1Safely(payload);
                                long ms = elapsedMs(startNs);
                                onCacheHit(payload, "SEMANTIC", "L3_SEMANTIC", best.similarity(), ms);
                                return new LookupOutcome(true, "SEMANTIC", "L3_SEMANTIC", payload.cacheId(),
                                        best.similarity(), ms,
                                        toGlobalAnswer(payload, req.isAdmin(), "Semantic Cache (L3)", ms, best.similarity()),
                                        eligibility, compositeKey, norm, qHash, constraints);
                            } else {
                                vectorIndex.remove(best.cacheId());
                            }
                        } else {
                            vectorIndex.remove(best.cacheId());
                        }
                    }
                }
            } catch (Exception ex) {
                log.warn("L3 Semantic lookup degraded: {}", ex.getClass().getSimpleName());
            }
        }

        long missMs = elapsedMs(startNs);
        return LookupOutcome.miss(eligibility, compositeKey, norm, qHash, constraints, missMs);
    }

    /**
     * Store a verified AI answer into L2 MySQL, L1 Caffeine, and L3 Semantic Index.
     * Never throws to caller — cache write failures are logged and metered only.
     */
    public boolean store(
            LookupRequest req,
            LookupOutcome priorLookup,
            AssistantData.GlobalAnswer answer,
            long generationLatencyMs
    ) {
        if (!properties.isEnabled() || priorLookup == null || priorLookup.eligibility() == null) {
            return false;
        }
        try {
            var writeCheck = eligibilityPolicy.evaluateAnswerForWrite(answer, priorLookup.eligibility());
            if (!writeCheck.eligible()) {
                metrics.recordRejected("WRITE", writeCheck.reason());
                recordEventSafely(AiResponseCacheEventEntity.EVENT_REJECTED, null,
                        answer != null ? answer.intent() : "UNKNOWN",
                        priorLookup.constraints() != null ? priorLookup.constraints().topic() : null,
                        priorLookup.eligibility().accessScope(), null, generationLatencyMs, 0, 0, true);
                return false;
            }
            if (securityAgent != null && answer != null
                    && !securityAgent.validateCacheWrite("cache-write", writeCheck.accessScope(),
                    answer.answer(), req.hasPrivateAttachment())) {
                metrics.recordRejected("WRITE", "SECURITY_AGENT_DLP_BLOCK");
                return false;
            }

            String accessScope = writeCheck.accessScope();
            String intent = (req.intentHint() == null || req.intentHint().isBlank()) ? "GLOBAL_CHAT" : req.intentHint().trim();
            QuestionNormalizer.SemanticConstraints constraints = priorLookup.constraints() != null
                    ? priorLookup.constraints()
                    : normalizer.extractConstraints(req.rawQuestion());
            String norm = priorLookup.normalizedQuestion() != null
                    ? priorLookup.normalizedQuestion()
                    : normalizer.normalize(req.rawQuestion());
            String qHash = priorLookup.questionHash() != null
                    ? priorLookup.questionHash()
                    : normalizer.buildQuestionHash(norm);
            String embeddingVersion = activeEmbeddingVersion();

            String compositeKey = normalizer.buildCompositeCacheKey(
                    qHash, accessScope, intent, constraints.language(),
                    properties.getKnowledgeVersion(), properties.getPromptVersion(), properties.getModelVersion(),
                    embeddingVersion
            );

            float[] vec = null;
            String encodedVec = null;
            try {
                vec = embeddingService.embed(req.rawQuestion());
                encodedVec = embeddingService.encodeVector(vec);
            } catch (Exception embEx) {
                metrics.recordEmbeddingFailed(embEx.getClass().getSimpleName());
            }

            Duration ttl = eligibilityPolicy.resolveTtl(writeCheck.category(), accessScope);
            LocalDateTime now = LocalDateTime.now();

            CachedResponsePayload fullPayload = CachedResponsePayload.fromGlobalAnswer(answer);

            AiResponseCacheEntity entity = cacheRepository.findByCacheKey(compositeKey)
                    .orElseGet(AiResponseCacheEntity::new);
            entity.setCacheKey(compositeKey);
            entity.setQuestionHash(qHash);
            entity.setOriginalQuestion(req.rawQuestion().trim());
            entity.setNormalizedQuestion(norm);
            entity.setAnswerMarkdown(fullPayload.answer());
            entity.setSourcesJson(serializeSafely(fullPayload.sources()));
            entity.setDocumentsJson(serializeSafely(fullPayload.documents()));
            entity.setSchemaVersion(CachedResponsePayload.CURRENT_SCHEMA_VERSION);
            entity.setResponseCode(fullPayload.code());
            entity.setResponsePayload(serializeSafely(fullPayload));
            entity.setIntent(intent);
            entity.setTopic(constraints.topic());
            entity.setLanguage(constraints.language());
            entity.setAccessScope(accessScope);
            entity.setResponseSource(fullPayload.source());
            entity.setKnowledgeVersion(properties.getKnowledgeVersion());
            entity.setPromptVersion(properties.getPromptVersion());
            entity.setModelVersion(properties.getModelVersion());
            entity.setEmbeddingModel(embeddingService.modelName());
            entity.setEmbeddingDimension(embeddingService.dimension());
            entity.setEmbeddingVector(encodedVec);
            entity.setConstraintsJson(serializeSafely(constraints));
            entity.setEstimatedInputTokens(estimateTokens(req.rawQuestion()) + 450);
            entity.setEstimatedOutputTokens(estimateTokens(answer.answer()));
            entity.setStatus(AiResponseCacheEntity.STATUS_ACTIVE);
            entity.setInvalidationReason(null);
            entity.setExpiresAt(now.plus(ttl));

            AiResponseCacheEntity saved = cacheRepository.save(entity);

            // Sync document source links for automatic invalidation when source docs change
            sourceRepository.deleteByCacheId(saved.getId());
            List<Long> docIds = extractReferencedDocumentIds(answer, fullPayload);
            for (Long docId : docIds) {
                AiResponseCacheSourceEntity src = new AiResponseCacheSourceEntity();
                src.setCacheId(saved.getId());
                src.setDocumentId(docId);
                src.setSourceType("DOCUMENT");
                sourceRepository.save(src);
            }

            CachedPayload payload = toPayload(saved, docIds);
            promoteToL1Safely(payload);

            if (vec != null) {
                vectorIndex.upsert(new SemanticVectorIndex.IndexedVector(
                        saved.getId(), saved.getCacheKey(), saved.getAccessScope(), saved.getLanguage(),
                        saved.getIntent(), saved.getKnowledgeVersion(), saved.getPromptVersion(),
                        saved.getModelVersion(), embeddingVersion, saved.getExpiresAt(), vec, constraints
                ));
            }
            return true;
        } catch (Exception ex) {
            metrics.recordWriteFailed(ex.getClass().getSimpleName());
            log.warn("AI cache write failed gracefully: {}", ex.getClass().getSimpleName());
            return false;
        }
    }

    public void recordMissEvent(LookupOutcome outcome, long totalLatencyMs, boolean apiCalled) {
        String scope = outcome != null && outcome.eligibility() != null ? outcome.eligibility().accessScope() : "PUBLIC_SHARED";
        String topic = outcome != null && outcome.constraints() != null ? outcome.constraints().topic() : "Kiến thức chung";
        metrics.recordMiss(scope, totalLatencyMs);
        recordEventSafely(AiResponseCacheEventEntity.EVENT_MISS, null, "GLOBAL_CHAT", topic,
                scope, null, totalLatencyMs, 0, 0, apiCalled);
    }

    public void recordSingleFlightEvent(LookupOutcome outcome, long waitMs) {
        String scope = outcome != null && outcome.eligibility() != null ? outcome.eligibility().accessScope() : "PUBLIC_SHARED";
        String topic = outcome != null && outcome.constraints() != null ? outcome.constraints().topic() : "Kiến thức chung";
        recordEventSafely(AiResponseCacheEventEntity.EVENT_SINGLE_FLIGHT, null, "GLOBAL_CHAT", topic,
                scope, null, waitMs, 550, 450, false);
    }

    public record SemanticReferenceMatch(
            Long cacheId,
            double similarity,
            String originalQuestion,
            String answerExcerpt,
            String accessScope,
            String topic
    ) {}

    /**
     * AI Memory 3.0 Section 4 — Semantic Reference Band (candidateThreshold <= sim < directThreshold):
     * Returns a verified, access-checked semantic neighbor as reference context for synthesis
     * without blindly returning it verbatim.
     */
    public Optional<SemanticReferenceMatch> lookupSemanticReference(LookupRequest req) {
        if (req == null || !properties.isEnabled() || !properties.isSemanticEnabled()) {
            return Optional.empty();
        }
        try {
            AiCacheEligibilityPolicy.EligibilityResult eligibility = eligibilityPolicy.evaluateQuestion(
                    req.rawQuestion(), req.effectiveSearchMode(), req.isAdmin(),
                    req.hasConversationHistory(), req.scopedDocumentId(), req.hasPrivateAttachment());
            if (!eligibility.eligible()) {
                return Optional.empty();
            }
            if (!semanticIndexHydrated.get()) {
                hydrateSemanticIndexSafely();
            }
            float[] queryVec = embeddingService.embed(req.rawQuestion());
            if (queryVec == null) return Optional.empty();

            QuestionNormalizer.SemanticConstraints constraints = normalizer.extractConstraints(req.rawQuestion());
            String accessScope = eligibility.accessScope();
            String intent = (req.intentHint() == null || req.intentHint().isBlank()) ? "GLOBAL_CHAT" : req.intentHint().trim();
            String pKey = vectorIndex.partitionKey(
                    accessScope, constraints.language(), intent,
                    properties.getKnowledgeVersion(), properties.getPromptVersion(), properties.getModelVersion(),
                    activeEmbeddingVersion());
            double refMin = memoryProperties != null
                    ? Math.min(properties.getCandidateThreshold(), memoryProperties.getSemanticReferenceThreshold())
                    : properties.getCandidateThreshold();
            LocalDateTime now = LocalDateTime.now();
            Optional<SemanticVectorIndex.SearchCandidate> candOpt = vectorIndex.findBestMatch(
                    pKey, queryVec, constraints, refMin, now);
            if (candOpt.isEmpty()) return Optional.empty();
            SemanticVectorIndex.SearchCandidate cand = candOpt.get();
            Optional<AiResponseCacheEntity> entityOpt = cacheRepository.findById(cand.cacheId());
            if (entityOpt.isEmpty() || !entityOpt.get().isActiveAt(now)) return Optional.empty();
            AiResponseCacheEntity e = entityOpt.get();
            if (!isQualityAcceptable(e)) return Optional.empty();
            CachedPayload payload = toPayload(e);
            if (!verifyAccessAndFreshness(payload, req.isAdmin(), accessScope, now)) return Optional.empty();

            String md = payload.answerMarkdown() == null ? "" : payload.answerMarkdown().trim();
            String excerpt = md.length() > 900 ? md.substring(0, 900) + "…" : md;
            return Optional.of(new SemanticReferenceMatch(
                    e.getId(), cand.similarity(), e.getOriginalQuestion(), excerpt, e.getAccessScope(), e.getTopic()));
        } catch (Exception ex) {
            log.debug("Semantic reference lookup degraded gracefully: {}", ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    private boolean isQualityAcceptable(AiResponseCacheEntity e) {
        if (e == null) return false;
        int invThresh = memoryProperties != null ? memoryProperties.getNegativeFeedbackInvalidateThreshold() : 2;
        if (e.getNegativeFeedbackCount() >= invThresh) return false;
        return e.getQualityScore() >= 0.35d;
    }

    private void recordInvalidationAuditSafely(Long cacheId, Long documentId, String reason, String triggeredBy) {
        if (invalidationRepository == null) return;
        try {
            var rec = new com.hieu.edurepo.assistant.memory.AiMemoryInvalidationEntity();
            rec.setTargetType(com.hieu.edurepo.assistant.memory.AiMemoryInvalidationEntity.TARGET_CACHE);
            rec.setTargetId(cacheId);
            rec.setDocumentId(documentId);
            rec.setReason(reason == null ? "INVALIDATED" : reason);
            rec.setTriggeredBy(triggeredBy == null ? "SYSTEM" : triggeredBy);
            invalidationRepository.save(rec);
        } catch (Exception ex) {
            log.debug("Invalidation audit write skipped: {}", ex.getClass().getSimpleName());
        }
    }

    /**
     * Automatically invalidate all cached answers referencing a modified/deleted/unpublished/reindexed document.
     */
    @Transactional
    public int invalidateByDocumentId(Long documentId, String reason) {
        if (documentId == null) return 0;
        try {
            List<Long> cacheIds = sourceRepository.findCacheIdsByDocumentId(documentId);
            if (cacheIds == null || cacheIds.isEmpty()) return 0;
            int updated = cacheRepository.invalidateByIds(cacheIds, reason, LocalDateTime.now());
            evictFromMemoryByIds(cacheIds);
            if (updated > 0) {
                metrics.recordInvalidated(updated, reason);
                recordEventSafely(AiResponseCacheEventEntity.EVENT_INVALIDATED, null, "INVALIDATION",
                        "Document#" + documentId, "ALL", null, 0L, 0, 0, false);
                recordInvalidationAuditSafely(null, documentId, reason, "DOCUMENT_LIFECYCLE");
            }
            return updated;
        } catch (Exception ex) {
            log.warn("Failed to invalidate AI cache for documentId={}: {}", documentId, ex.getClass().getSimpleName());
            return 0;
        }
    }

    @Transactional
    public boolean invalidateById(Long cacheId, String reason) {
        Optional<AiResponseCacheEntity> opt = cacheRepository.findById(cacheId);
        if (opt.isEmpty()) return false;
        AiResponseCacheEntity e = opt.get();
        e.setStatus(AiResponseCacheEntity.STATUS_INVALIDATED);
        e.setInvalidationReason(reason == null ? "ADMIN_INVALIDATED" : reason);
        cacheRepository.save(e);
        evictFromMemory(e.getId(), e.getCacheKey());
        metrics.recordInvalidated(1, e.getInvalidationReason());
        recordEventSafely(AiResponseCacheEventEntity.EVENT_INVALIDATED, e.getId(), e.getIntent(), e.getTopic(),
                e.getAccessScope(), null, 0L, 0, 0, false);
        recordInvalidationAuditSafely(e.getId(), null, e.getInvalidationReason(), "SYSTEM_OR_ADMIN");
        return true;
    }

    @Transactional
    public boolean deleteById(Long cacheId) {
        Optional<AiResponseCacheEntity> opt = cacheRepository.findById(cacheId);
        if (opt.isEmpty()) return false;
        AiResponseCacheEntity e = opt.get();
        evictFromMemory(e.getId(), e.getCacheKey());
        sourceRepository.deleteByCacheId(cacheId);
        cacheRepository.delete(e);
        return true;
    }

    @Transactional
    public int purgeExpiredAndInvalidated() {
        LocalDateTime now = LocalDateTime.now();
        cacheRepository.markExpiredEntries(now);
        int deleted = cacheRepository.purgeExpiredAndInvalidated(now);
        rebuildL1Cache();
        vectorIndex.clear();
        semanticIndexHydrated.set(false);
        hydrateSemanticIndexSafely();
        return deleted;
    }

    @Transactional
    public Optional<AiResponseCacheEntity> updateAndApprove(Long cacheId, String newAnswerMarkdown, boolean approve, Integer extendDays) {
        Optional<AiResponseCacheEntity> opt = cacheRepository.findById(cacheId);
        if (opt.isEmpty()) return Optional.empty();
        AiResponseCacheEntity e = opt.get();
        if (newAnswerMarkdown != null && !newAnswerMarkdown.isBlank()) {
            e.setAnswerMarkdown(newAnswerMarkdown);
            e.setEstimatedOutputTokens(estimateTokens(newAnswerMarkdown));
            CachedResponsePayload existingPayload = resolveOrUpgradePayload(e);
            CachedResponsePayload updatedPayload = new CachedResponsePayload(
                    CachedResponsePayload.CURRENT_SCHEMA_VERSION,
                    existingPayload.code(),
                    existingPayload.status(),
                    newAnswerMarkdown,
                    newAnswerMarkdown,
                    existingPayload.intent(),
                    existingPayload.source(),
                    existingPayload.sources(),
                    existingPayload.documents(),
                    CachedResponsePayload.extractWebResources(newAnswerMarkdown),
                    existingPayload.total(),
                    existingPayload.provider(),
                    existingPayload.difficulty(),
                    existingPayload.routeReason(),
                    existingPayload.grounded(),
                    existingPayload.confidence(),
                    existingPayload.scope()
            );
            e.setSchemaVersion(CachedResponsePayload.CURRENT_SCHEMA_VERSION);
            e.setResponseCode(updatedPayload.code());
            e.setResponsePayload(serializeSafely(updatedPayload));
        }
        e.setAdminApproved(approve);
        if (approve) {
            e.setStatus(AiResponseCacheEntity.STATUS_ACTIVE);
            e.setInvalidationReason(null);
        }
        if (extendDays != null && extendDays > 0) {
            e.setExpiresAt(LocalDateTime.now().plusDays(extendDays));
        }
        AiResponseCacheEntity saved = cacheRepository.save(e);
        evictFromMemory(saved.getId(), saved.getCacheKey());
        if (saved.isActiveAt(LocalDateTime.now())) {
            promoteToL1Safely(toPayload(saved));
            indexVectorSafely(saved);
        }
        return Optional.of(saved);
    }

    public void clearAllMemoryCaches() {
        rebuildL1Cache();
        vectorIndex.clear();
        semanticIndexHydrated.set(false);
    }

    public void hydrateSemanticIndexSafely() {
        try {
            LocalDateTime now = LocalDateTime.now();
            List<AiResponseCacheEntity> active = cacheRepository.findByStatusAndExpiresAtAfter(
                    AiResponseCacheEntity.STATUS_ACTIVE, now);
            int limit = properties.getMaxSemanticIndexEntries();
            int count = 0;
            for (AiResponseCacheEntity e : active) {
                if (count >= limit) break;
                if (indexVectorSafely(e)) {
                    count++;
                }
            }
            semanticIndexHydrated.set(true);
            log.info("Hydrated L3 SemanticVectorIndex with {} active entries from MySQL", count);
        } catch (Exception ex) {
            log.warn("Semantic index hydration skipped gracefully: {}", ex.getClass().getSimpleName());
        }
    }

    // ---- Internal helpers ----

    private boolean verifyAccessAndFreshness(CachedPayload payload, boolean isAdmin, String expectedScope, LocalDateTime now) {
        if (payload == null) return false;
        if (expectedScope != null && !expectedScope.isBlank() && !Objects.equals(expectedScope, payload.accessScope())) {
            metrics.recordPermissionDenied(payload.cacheId(), "SCOPE_MISMATCH");
            return false;
        }
        if ("ADVICE_INCOMPLETE".equals(com.hieu.edurepo.assistant.service.AdminWebResearchService.adviceCode(payload.answerMarkdown(), "OK"))) {
            invalidateByIdSafely(payload.cacheId(), "INCOMPLETE_ADVICE");
            return false;
        }
        if (payload.expiresAt() != null && !payload.expiresAt().isAfter(now)) {
            metrics.recordExpired(payload.cacheId());
            return false;
        }
        // Strict RBAC check on read: normal user MUST NEVER read ADMIN_WEB cache
        if (AiResponseCacheEntity.SCOPE_ADMIN_WEB.equals(payload.accessScope()) && !isAdmin) {
            metrics.recordPermissionDenied(payload.cacheId(), payload.accessScope());
            recordEventSafely(AiResponseCacheEventEntity.EVENT_PERMISSION_DENIED, payload.cacheId(),
                    payload.intent(), payload.topic(), payload.accessScope(), null, 0L, 0, 0, false);
            return false;
        }
        // Check version stamps (fail-closed on embeddingModel, embeddingDimension, AND full composite key incl. RAG embedding version)
        if (!Objects.equals(properties.getKnowledgeVersion(), payload.knowledgeVersion())
                || !Objects.equals(properties.getPromptVersion(), payload.promptVersion())
                || !Objects.equals(properties.getModelVersion(), payload.modelVersion())
                || !Objects.equals(embeddingService.modelName(), payload.embeddingModel())
                || payload.embeddingDimension() != embeddingService.dimension()) {
            return false;
        }
        String effectiveIntent = (payload.intent() == null || payload.intent().isBlank()) ? "GLOBAL_CHAT" : payload.intent().trim();
        String expectedCompositeKey = normalizer.buildCompositeCacheKey(
                payload.questionHash(),
                payload.accessScope(),
                effectiveIntent,
                payload.language(),
                properties.getKnowledgeVersion(),
                properties.getPromptVersion(),
                properties.getModelVersion(),
                activeEmbeddingVersion()
        );
        if (!Objects.equals(expectedCompositeKey, payload.cacheKey())) {
            return false;
        }
        // Verify all referenced documents are still PUBLISHED
        List<Long> docIds = payload.referencedDocumentIds();
        if (docIds != null && !docIds.isEmpty()) {
            try {
                List<Document> docs = documentRepository.findAllById(docIds);
                if (docs.size() < docIds.size()) {
                    invalidateByIdSafely(payload.cacheId(), "SOURCE_DOCUMENT_DELETED");
                    return false;
                }
                for (Document d : docs) {
                    if (d.getStatus() != DocumentStatus.PUBLISHED) {
                        invalidateByIdSafely(payload.cacheId(), "SOURCE_DOCUMENT_UNPUBLISHED:" + d.getStatus());
                        return false;
                    }
                }
            } catch (Exception ex) {
                log.warn("Document freshness check failed gracefully: {}", ex.getClass().getSimpleName());
                return false;
            }
        }
        // Revoked source documents must also invalidate L1/L2 and leave an audit record.
        if (securityAgent != null && !securityAgent.validateCacheRead(
                "cache-read-" + payload.cacheId(), payload.accessScope(), null, 0L,
                isAdmin, payload.referencedDocumentIds(), payload.answerMarkdown())) {
            metrics.recordPermissionDenied(payload.cacheId(), "SECURITY_AGENT_CACHE_REVOKED");
            return false;
        }
        return true;
    }

    private void onCacheHit(CachedPayload payload, String hitType, String layer, double similarity, long latencyMs) {
        try {
            cacheRepository.incrementHitCount(payload.cacheId(), LocalDateTime.now());
        } catch (Exception ex) {
            log.warn("Failed to increment hit_count for cacheId={}: {}", payload.cacheId(), ex.getClass().getSimpleName());
        }
        if ("SEMANTIC".equals(hitType)) {
            metrics.recordSemanticHit(payload.cacheId(), payload.accessScope(), similarity, latencyMs);
            recordEventSafely(AiResponseCacheEventEntity.EVENT_SEMANTIC_HIT, payload.cacheId(),
                    payload.intent(), payload.topic(), payload.accessScope(), similarity, latencyMs,
                    payload.estimatedInputTokens(), payload.estimatedOutputTokens(), false);
        } else {
            metrics.recordExactHit(layer, payload.cacheId(), payload.accessScope(), latencyMs);
            recordEventSafely(AiResponseCacheEventEntity.EVENT_EXACT_HIT, payload.cacheId(),
                    payload.intent(), payload.topic(), payload.accessScope(), 1.0d, latencyMs,
                    payload.estimatedInputTokens(), payload.estimatedOutputTokens(), false);
        }
    }

    private AssistantData.GlobalAnswer toGlobalAnswer(
            CachedPayload payload,
            boolean isAdmin,
            String cacheSourceLabel,
            long latencyMs,
            Double similarity
    ) {
        AssistantData.CacheMetadata meta = isAdmin
                ? new AssistantData.CacheMetadata(cacheSourceLabel, latencyMs, false, similarity, payload.cacheId())
                : null;
        if (payload.responsePayload() != null) {
            return payload.responsePayload().toGlobalAnswer(meta);
        }
        String inferredCode = CachedResponsePayload.inferCodeForLegacyEntry(
                payload.responseSource(), payload.intent(), payload.answerMarkdown());
        return new AssistantData.GlobalAnswer(
                payload.answerMarkdown(),
                "ANSWER",
                payload.sources() != null ? payload.sources() : List.of(),
                inferredCode,
                true,
                payload.intent(),
                payload.responseSource() != null ? payload.responseSource() : "RAG",
                payload.answerMarkdown(),
                payload.documents() != null ? payload.documents() : List.of(),
                payload.documents() != null ? payload.documents().size() : 0,
                payload.modelVersion() != null ? payload.modelVersion() : "gpt-6-luna",
                "STANDARD",
                cacheSourceLabel,
                true,
                similarity != null ? similarity : 1.0d,
                "GLOBAL",
                null,
                null,
                meta
        );
    }

    private CachedPayload toPayload(AiResponseCacheEntity e) {
        List<Long> docIds = sourceRepository.findByCacheId(e.getId()).stream()
                .map(AiResponseCacheSourceEntity::getDocumentId)
                .distinct()
                .toList();
        return toPayload(e, docIds);
    }

    private CachedPayload toPayload(AiResponseCacheEntity e, List<Long> docIds) {
        CachedResponsePayload fullPayload = resolveOrUpgradePayload(e);
        return new CachedPayload(
                e.getId(),
                e.getCacheKey(),
                e.getQuestionHash(),
                e.getOriginalQuestion(),
                e.getNormalizedQuestion(),
                fullPayload.answer(),
                fullPayload.sources(),
                fullPayload.documents(),
                fullPayload,
                (e.getIntent() != null && !e.getIntent().isBlank()) ? e.getIntent().trim() : "GLOBAL_CHAT",
                e.getTopic(),
                e.getLanguage(),
                e.getAccessScope(),
                fullPayload.source(),
                e.getKnowledgeVersion(),
                e.getPromptVersion(),
                e.getModelVersion(),
                e.getEmbeddingModel(),
                e.getEmbeddingDimension(),
                e.getEstimatedInputTokens(),
                e.getEstimatedOutputTokens(),
                e.getExpiresAt(),
                docIds
        );
    }

    /**
     * Deserializes v2 full response payload, or seamlessly reconstructs legacy v1 cache entries
     * (without calling any external API or fabricating URLs/images).
     */
    private CachedResponsePayload resolveOrUpgradePayload(AiResponseCacheEntity e) {
        if (e.getResponsePayload() != null && !e.getResponsePayload().isBlank()) {
            try {
                CachedResponsePayload parsed = objectMapper.readValue(e.getResponsePayload(), CachedResponsePayload.class);
                if (parsed != null && parsed.answer() != null) {
                    return parsed;
                }
            } catch (Exception ex) {
                log.warn("Failed to deserialize response_payload for cacheId={}, falling back to column reconstruction: {}",
                        e.getId(), ex.getClass().getSimpleName());
            }
        }
        String answerMd = e.getAnswerMarkdown() != null ? e.getAnswerMarkdown() : "";
        List<AssistantData.Source> sources = deserializeSources(e.getSourcesJson());
        List<DocumentCardDto> docs = deserializeDocuments(e.getDocumentsJson());
        List<CachedResponsePayload.WebResourceCard> webCards = CachedResponsePayload.extractWebResources(answerMd);
        String code = (e.getResponseCode() != null && !e.getResponseCode().isBlank() && !"CACHE_HIT".equals(e.getResponseCode()) && !"ANSWER".equals(e.getResponseCode()))
                ? e.getResponseCode()
                : CachedResponsePayload.inferCodeForLegacyEntry(e.getResponseSource(), e.getIntent(), answerMd);
        return new CachedResponsePayload(
                Math.max(1, e.getSchemaVersion()),
                code,
                "ANSWER",
                answerMd,
                answerMd,
                e.getIntent() != null ? e.getIntent() : "GLOBAL_CHAT",
                e.getResponseSource() != null ? e.getResponseSource() : "RAG",
                sources,
                docs,
                webCards,
                Math.max(docs.size(), webCards.size()),
                e.getModelVersion() != null ? e.getModelVersion() : "gpt-6-luna",
                "STANDARD",
                "legacy_backfill",
                true,
                1.0d,
                "GLOBAL"
        );
    }

    private boolean indexVectorSafely(AiResponseCacheEntity e) {
        if (e == null || e.getId() == null) return false;
        try {
            // Fail closed: never hydrate entries from a different L3 or RAG embedding version, prompt, model, or knowledge version
            if (!Objects.equals(embeddingService.modelName(), e.getEmbeddingModel())
                    || e.getEmbeddingDimension() != embeddingService.dimension()) {
                return false;
            }
            String effectiveIntent = (e.getIntent() != null && !e.getIntent().isBlank()) ? e.getIntent().trim() : "GLOBAL_CHAT";
            String embVersion = activeEmbeddingVersion();
            String expectedKey = normalizer.buildCompositeCacheKey(
                    e.getQuestionHash(),
                    e.getAccessScope(),
                    effectiveIntent,
                    e.getLanguage(),
                    properties.getKnowledgeVersion(),
                    properties.getPromptVersion(),
                    properties.getModelVersion(),
                    embVersion
            );
            if (!Objects.equals(expectedKey, e.getCacheKey())) {
                return false;
            }
            float[] vec = embeddingService.decodeVector(e.getEmbeddingVector());
            if (vec == null || vec.length != embeddingService.dimension()) {
                vec = embeddingService.embed(e.getOriginalQuestion());
            }
            QuestionNormalizer.SemanticConstraints constraints = normalizer.extractConstraints(e.getOriginalQuestion());
            vectorIndex.upsert(new SemanticVectorIndex.IndexedVector(
                    e.getId(), e.getCacheKey(), e.getAccessScope(), e.getLanguage(),
                    effectiveIntent, e.getKnowledgeVersion(), e.getPromptVersion(),
                    e.getModelVersion(), embVersion, e.getExpiresAt(), vec, constraints
            ));
            return true;
        } catch (Exception ex) {
            return false;
        }
    }

    private void promoteToL1Safely(CachedPayload payload) {
        try {
            if (payload != null && payload.cacheKey() != null) {
                l1Cache.put(payload.cacheKey(), payload);
            }
        } catch (Exception ex) {
            log.warn("L1 promotion skipped: {}", ex.getClass().getSimpleName());
        }
    }

    private void evictFromMemory(Long cacheId, String cacheKey) {
        try {
            if (cacheKey != null) l1Cache.invalidate(cacheKey);
            if (cacheId != null) vectorIndex.remove(cacheId);
        } catch (Exception ignored) {
        }
    }

    private void evictFromMemoryByIds(List<Long> ids) {
        if (ids == null || ids.isEmpty()) return;
        vectorIndex.removeAll(ids);
        // Evict matching keys from L1
        try {
            Set<Long> idSet = new HashSet<>(ids);
            l1Cache.asMap().entrySet().removeIf(entry -> entry.getValue() != null && idSet.contains(entry.getValue().cacheId()));
        } catch (Exception ignored) {
        }
    }

    private void invalidateByIdSafely(Long cacheId, String reason) {
        try {
            invalidateById(cacheId, reason);
        } catch (Exception ex) {
            log.warn("Auto-invalidation failed for cacheId={}: {}", cacheId, ex.getClass().getSimpleName());
        }
    }

    private void recordEventSafely(
            String eventType, Long cacheId, String intent, String topic, String accessScope,
            Double similarity, long latencyMs, int savedIn, int savedOut, boolean apiCalled
    ) {
        try {
            AiResponseCacheEventEntity ev = new AiResponseCacheEventEntity();
            ev.setEventType(eventType);
            ev.setCacheId(cacheId);
            ev.setIntent(intent);
            ev.setTopic(topic);
            ev.setAccessScope(accessScope);
            ev.setSimilarityScore(similarity);
            ev.setLatencyMs(Math.max(0L, latencyMs));
            ev.setSavedInputTokens(Math.max(0, savedIn));
            ev.setSavedOutputTokens(Math.max(0, savedOut));
            ev.setApiCalled(apiCalled);
            eventRepository.save(ev);
        } catch (Exception ex) {
            log.debug("Cache event telemetry skipped: {}", ex.getClass().getSimpleName());
        }
    }

    private List<Long> extractReferencedDocumentIds(AssistantData.GlobalAnswer answer, CachedResponsePayload payload) {
        Set<Long> ids = new LinkedHashSet<>();
        if (answer.sources() != null) {
            for (AssistantData.Source s : answer.sources()) {
                if (s != null && s.documentId() != null && s.documentId() > 0) {
                    ids.add(s.documentId());
                }
            }
        }
        if (answer.documents() != null) {
            for (DocumentCardDto d : answer.documents()) {
                if (d != null && d.id() != null && d.id() > 0) {
                    ids.add(d.id());
                }
            }
        }
        if (payload != null && payload.webResources() != null) {
            for (CachedResponsePayload.WebResourceCard card : payload.webResources()) {
                if (card != null && card.internal() && card.documentId() != null && card.documentId() > 0) {
                    ids.add(card.documentId());
                }
            }
        }
        return new ArrayList<>(ids);
    }

    private String serializeSafely(Object obj) {
        if (obj == null) return null;
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception e) {
            return null;
        }
    }

    private List<AssistantData.Source> deserializeSources(String json) {
        if (json == null || json.isBlank()) return List.of();
        try {
            return objectMapper.readValue(json, new TypeReference<List<AssistantData.Source>>() {});
        } catch (Exception e) {
            return List.of();
        }
    }

    private List<DocumentCardDto> deserializeDocuments(String json) {
        if (json == null || json.isBlank()) return List.of();
        try {
            return objectMapper.readValue(json, new TypeReference<List<DocumentCardDto>>() {});
        } catch (Exception e) {
            return List.of();
        }
    }

    private int estimateTokens(String text) {
        if (text == null || text.isBlank()) return 0;
        return Math.max(1, (int) Math.ceil(text.length() / 3.5d));
    }

    private long elapsedMs(long startNs) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs);
    }
}
