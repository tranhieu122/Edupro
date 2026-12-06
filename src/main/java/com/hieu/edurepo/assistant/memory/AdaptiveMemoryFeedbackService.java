package com.hieu.edurepo.assistant.memory;

import com.hieu.edurepo.assistant.cache.AiResponseCacheEntity;
import com.hieu.edurepo.assistant.cache.AiResponseCacheRepository;
import com.hieu.edurepo.assistant.cache.AiResponseCacheService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * AI Memory 3.0 Section 11 — Adaptive Memory Feedback Loop.
 *
 * Adjusts retrieval quality scores and flags/invalidates inaccurate cache or memory entries
 * based on explicit user signals (UP / DOWN / USER_CORRECTION / RE_ASK).
 *
 * Security & Quality invariants:
 * - Positive feedback NEVER automatically proves accuracy or promotes private data to shared cache.
 * - Negative feedback immediately lowers priority, flags for review, and auto-invalidates when threshold is reached.
 * - Never alters RBAC or access scopes.
 */
@Service
public class AdaptiveMemoryFeedbackService {

    private static final Logger log = LoggerFactory.getLogger(AdaptiveMemoryFeedbackService.class);

    public record FeedbackActionResult(
            boolean processed,
            boolean flagged,
            boolean invalidated,
            double updatedQualityScore
    ) {}

    private final AiMemoryFeedbackRepository feedbackRepository;
    private final AiMemoryIndexRepository memoryIndexRepository;
    private final AiResponseCacheRepository cacheRepository;
    private final SemanticKnowledgeRepository knowledgeRepository;
    private final AiMemoryInvalidationRepository invalidationRepository;
    private final AiMemoryProperties memoryProperties;

    @Autowired(required = false)
    private AiResponseCacheService cacheService;

    public AdaptiveMemoryFeedbackService(
            AiMemoryFeedbackRepository feedbackRepository,
            AiMemoryIndexRepository memoryIndexRepository,
            AiResponseCacheRepository cacheRepository,
            SemanticKnowledgeRepository knowledgeRepository,
            AiMemoryInvalidationRepository invalidationRepository,
            AiMemoryProperties memoryProperties
    ) {
        this.feedbackRepository = feedbackRepository;
        this.memoryIndexRepository = memoryIndexRepository;
        this.cacheRepository = cacheRepository;
        this.knowledgeRepository = knowledgeRepository;
        this.invalidationRepository = invalidationRepository;
        this.memoryProperties = memoryProperties;
    }

    /**
     * Propagate a user's assistant message feedback (UP / DOWN) to matching personal memory
     * and shared cache entries without throwing to the caller.
     */
    @Transactional
    public void onAssistantMessageFeedback(long userId, String messageId, String rawRating) {
        if (userId <= 0 || messageId == null || messageId.isBlank() || rawRating == null) return;
        String signal = normalizeSignal(rawRating);
        try {
            List<AiMemoryIndexEntity> userMemories = memoryIndexRepository
                    .findByUserIdAndIndexingStatusOrderBySourceCreatedAtDesc(userId, AiMemoryIndexEntity.STATUS_INDEXED);
            Optional<AiMemoryIndexEntity> matched = userMemories.stream()
                    .filter(m -> messageId.equals(m.getAssistantMessageId()))
                    .findFirst();

            if (matched.isPresent()) {
                AiMemoryIndexEntity mem = matched.get();
                applyMemoryFeedback(userId, messageId, mem, signal, null);

                // Propagate feedback to any shared cache entry matching this exact questionHash
                List<AiResponseCacheEntity> caches = cacheRepository.findByQuestionHashAndStatus(
                        mem.getQuestionHash(), AiResponseCacheEntity.STATUS_ACTIVE);
                for (AiResponseCacheEntity cache : caches) {
                    applyCacheFeedback(userId, messageId, cache, signal, "PROPAGATED_FROM_MESSAGE_FEEDBACK");
                }
            }
        } catch (Exception ex) {
            log.warn("Adaptive memory feedback propagation degraded gracefully for messageId={}: {}", messageId, ex.getMessage());
        }
    }

    @Transactional
    public FeedbackActionResult recordCacheFeedback(long userId, long cacheId, String rawSignal, String notes) {
        Optional<AiResponseCacheEntity> opt = cacheRepository.findById(cacheId);
        if (opt.isEmpty()) {
            return new FeedbackActionResult(false, false, false, 0.0d);
        }
        return applyCacheFeedback(userId, null, opt.get(), normalizeSignal(rawSignal), notes);
    }

    @Transactional
    public FeedbackActionResult recordMemoryFeedback(long userId, long memoryId, String rawSignal, String notes) {
        Optional<AiMemoryIndexEntity> opt = memoryIndexRepository.findById(memoryId);
        if (opt.isEmpty() || opt.get().getUserId() == null || opt.get().getUserId().longValue() != userId) {
            return new FeedbackActionResult(false, false, false, 0.0d);
        }
        return applyMemoryFeedback(userId, null, opt.get(), normalizeSignal(rawSignal), notes);
    }

    @Transactional
    public FeedbackActionResult recordSemanticKnowledgeFeedback(long userId, long knowledgeId, String rawSignal, String notes) {
        Optional<SemanticKnowledgeEntity> opt = knowledgeRepository.findById(knowledgeId);
        if (opt.isEmpty()) {
            return new FeedbackActionResult(false, false, false, 0.0d);
        }
        SemanticKnowledgeEntity k = opt.get();
        // Ownership check if personal
        if (SemanticKnowledgeEntity.SCOPE_PERSONAL.equals(k.getAccessScope())
                && (k.getOwnerUserId() == null || k.getOwnerUserId().longValue() != userId)) {
            return new FeedbackActionResult(false, false, false, 0.0d);
        }
        String signal = normalizeSignal(rawSignal);
        saveFeedbackRecord(userId, null, AiMemoryFeedbackEntity.TARGET_SEMANTIC_KNOWLEDGE, k.getId(), signal, notes);

        boolean flagged = false;
        boolean invalidated = false;
        if (AiMemoryFeedbackEntity.SIGNAL_UP.equals(signal)) {
            k.setPositiveFeedbackCount(k.getPositiveFeedbackCount() + 1);
            // Positive feedback improves priority modestly, NEVER auto-verifies unverified content!
            k.setQualityScore(Math.min(0.95d, k.getQualityScore() + 0.03d));
        } else {
            k.setNegativeFeedbackCount(k.getNegativeFeedbackCount() + 1);
            k.setQualityScore(Math.max(0.0d, k.getQualityScore() - 0.35d));
            if (k.getNegativeFeedbackCount() >= memoryProperties.getNegativeFeedbackInvalidateThreshold()) {
                k.setVerificationStatus(SemanticKnowledgeEntity.STATUS_INVALIDATED);
                invalidated = true;
                recordInvalidation(AiMemoryInvalidationEntity.TARGET_SEMANTIC_KNOWLEDGE, k.getId(), "ADAPTIVE_NEGATIVE_FEEDBACK");
            } else if (k.getNegativeFeedbackCount() >= memoryProperties.getNegativeFeedbackFlagThreshold()) {
                k.setVerificationStatus(SemanticKnowledgeEntity.STATUS_FLAGGED);
                flagged = true;
            }
        }
        knowledgeRepository.save(k);
        return new FeedbackActionResult(true, flagged, invalidated, k.getQualityScore());
    }

    private FeedbackActionResult applyCacheFeedback(
            long userId, String messageId, AiResponseCacheEntity cache, String signal, String notes
    ) {
        saveFeedbackRecord(userId, messageId, AiMemoryFeedbackEntity.TARGET_CACHE, cache.getId(), signal, notes);
        boolean flagged = false;
        boolean invalidated = false;

        if (AiMemoryFeedbackEntity.SIGNAL_UP.equals(signal)) {
            cache.setPositiveFeedbackCount(cache.getPositiveFeedbackCount() + 1);
            cache.setQualityScore(Math.min(0.98d, cache.getQualityScore() + 0.02d));
            cacheRepository.save(cache);
        } else {
            cache.setNegativeFeedbackCount(cache.getNegativeFeedbackCount() + 1);
            cache.setQualityScore(Math.max(0.0d, cache.getQualityScore() - 0.35d));
            cacheRepository.save(cache);

            if (cache.getNegativeFeedbackCount() >= memoryProperties.getNegativeFeedbackInvalidateThreshold()
                    || cache.getQualityScore() < 0.35d) {
                invalidated = true;
                if (cacheService != null) {
                    cacheService.invalidateById(cache.getId(), "ADAPTIVE_NEGATIVE_FEEDBACK");
                } else {
                    cache.setStatus(AiResponseCacheEntity.STATUS_INVALIDATED);
                    cache.setInvalidationReason("ADAPTIVE_NEGATIVE_FEEDBACK");
                    cacheRepository.save(cache);
                    recordInvalidation(AiMemoryInvalidationEntity.TARGET_CACHE, cache.getId(), "ADAPTIVE_NEGATIVE_FEEDBACK");
                }
            } else if (cache.getNegativeFeedbackCount() >= memoryProperties.getNegativeFeedbackFlagThreshold()) {
                flagged = true;
            }
        }
        return new FeedbackActionResult(true, flagged, invalidated, cache.getQualityScore());
    }

    private FeedbackActionResult applyMemoryFeedback(
            long userId, String messageId, AiMemoryIndexEntity mem, String signal, String notes
    ) {
        saveFeedbackRecord(userId, messageId, AiMemoryFeedbackEntity.TARGET_MEMORY_INDEX, mem.getId(), signal, notes);
        boolean flagged = false;
        boolean invalidated = false;

        if (AiMemoryFeedbackEntity.SIGNAL_UP.equals(signal)) {
            mem.setPositiveFeedbackCount(mem.getPositiveFeedbackCount() + 1);
            mem.setQualityScore(Math.min(0.96d, mem.getQualityScore() + 0.03d));
        } else {
            mem.setNegativeFeedbackCount(mem.getNegativeFeedbackCount() + 1);
            mem.setQualityScore(Math.max(0.0d, mem.getQualityScore() - 0.35d));
            if (mem.getNegativeFeedbackCount() >= memoryProperties.getNegativeFeedbackInvalidateThreshold()
                    || mem.getQualityScore() < 0.25d) {
                mem.setQualityStatus("INVALIDATED");
                invalidated = true;
                recordInvalidation(AiMemoryInvalidationEntity.TARGET_MEMORY_INDEX, mem.getId(), "ADAPTIVE_NEGATIVE_FEEDBACK");
            } else if (mem.getNegativeFeedbackCount() >= memoryProperties.getNegativeFeedbackFlagThreshold()) {
                mem.setQualityStatus("FLAGGED");
                flagged = true;
            }
        }
        memoryIndexRepository.save(mem);
        return new FeedbackActionResult(true, flagged, invalidated, mem.getQualityScore());
    }

    /**
     * AI Memory 3.0 Section 11 — Soft RE_ASK signal when the same user repeats an identical normalized
     * question inside the same session within 10 minutes (signals prior answer may have been incomplete).
     */
    @Transactional
    public boolean detectAndRecordReAsk(long userId, String conversationId, String questionHash) {
        if (userId <= 0 || conversationId == null || questionHash == null || questionHash.isBlank()) return false;
        try {
            java.time.LocalDateTime cutoff = java.time.LocalDateTime.now().minusMinutes(10);
            List<AiMemoryIndexEntity> recent = memoryIndexRepository
                    .findByUserIdAndIndexingStatusOrderBySourceCreatedAtDesc(userId, AiMemoryIndexEntity.STATUS_INDEXED);
            Optional<AiMemoryIndexEntity> prior = recent.stream()
                    .filter(m -> conversationId.equals(m.getConversationId())
                            && questionHash.equals(m.getQuestionHash())
                            && m.getSourceCreatedAt() != null
                            && m.getSourceCreatedAt().isAfter(cutoff))
                    .findFirst();
            if (prior.isEmpty()) return false;

            AiMemoryIndexEntity mem = prior.get();
            mem.setQualityScore(Math.max(0.30d, mem.getQualityScore() - 0.08d));
            memoryIndexRepository.save(mem);
            saveFeedbackRecord(userId, mem.getAssistantMessageId(),
                    AiMemoryFeedbackEntity.TARGET_MEMORY_INDEX, mem.getId(),
                    AiMemoryFeedbackEntity.SIGNAL_RE_ASK, "USER_REASKED_WITHIN_10M");
            return true;
        } catch (Exception ex) {
            log.debug("RE_ASK adaptive signal detection skipped: {}", ex.getMessage());
            return false;
        }
    }

    private void saveFeedbackRecord(long userId, String messageId, String targetType, long targetId, String signal, String notes) {
        AiMemoryFeedbackEntity fb = new AiMemoryFeedbackEntity();
        fb.setUserId(userId);
        fb.setMessageId(messageId);
        fb.setTargetType(targetType);
        fb.setTargetId(targetId);
        fb.setSignalType(signal);
        fb.setNotes(notes);
        feedbackRepository.save(fb);
    }

    private void recordInvalidation(String targetType, Long targetId, String reason) {
        try {
            AiMemoryInvalidationEntity inv = new AiMemoryInvalidationEntity();
            inv.setTargetType(targetType);
            inv.setTargetId(targetId);
            inv.setReason(reason);
            inv.setTriggeredBy("ADAPTIVE_FEEDBACK");
            invalidationRepository.save(inv);
        } catch (Exception ignored) {
        }
    }

    private String normalizeSignal(String raw) {
        String s = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
        if ("UP".equals(s) || "LIKE".equals(s) || "POSITIVE".equals(s) || "HELPFUL".equals(s)) {
            return AiMemoryFeedbackEntity.SIGNAL_UP;
        }
        if ("USER_CORRECTION".equals(s)) return AiMemoryFeedbackEntity.SIGNAL_USER_CORRECTION;
        if ("RE_ASK".equals(s)) return AiMemoryFeedbackEntity.SIGNAL_RE_ASK;
        return AiMemoryFeedbackEntity.SIGNAL_DOWN;
    }
}
