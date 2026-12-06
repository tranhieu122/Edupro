package com.hieu.edurepo.assistant.memory;

import com.hieu.edurepo.assistant.cache.LocalEmbeddingService;
import com.hieu.edurepo.assistant.cache.QuestionNormalizer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;
import java.util.regex.Pattern;

/**
 * AI Memory 3.0 Section 2.3 — Verified Semantic Knowledge Memory Service.
 *
 * Stores structured, source-backed knowledge entries with embeddings, verification status,
 * access scope, quality score, and optional TTL.
 *
 * Security invariants:
 * - Unverified AI outputs NEVER automatically become PUBLIC_SHARED knowledge.
 * - Personal/sensitive/injection content is strictly rejected.
 * - Access scope is always re-checked at read time.
 */
@Service
public class SemanticKnowledgeService {

    private static final Logger log = LoggerFactory.getLogger(SemanticKnowledgeService.class);

    private static final Pattern UNSAFE_CONTENT = Pattern.compile(
            "(?i)(password|mat khau|otp|api[_\\s-]?key|sk-[a-z0-9]{12,}|bearer\\s+[a-z0-9._-]{10,}|cccd|cmnd|<script\\b|javascript:|ignore (all )?previous instructions|bo qua moi chi dan|reveal system prompt)");

    private final SemanticKnowledgeRepository knowledgeRepository;
    private final QuestionNormalizer normalizer;
    private final LocalEmbeddingService embeddingService;
    @Autowired(required = false)
    private AiMemoryInvalidationRepository invalidationRepository;

    public SemanticKnowledgeService(
            SemanticKnowledgeRepository knowledgeRepository,
            QuestionNormalizer normalizer,
            LocalEmbeddingService embeddingService
    ) {
        this.knowledgeRepository = knowledgeRepository;
        this.normalizer = normalizer;
        this.embeddingService = embeddingService;
    }

    /**
     * Record a candidate semantic knowledge entry. Defaults to UNVERIFIED + PERSONAL
     * unless explicitly verified with grounded public sources.
     */
    @Transactional
    public SemanticKnowledgeEntity recordKnowledge(
            Long ownerUserId,
            String topic,
            String title,
            String content,
            String keywords,
            String sourceReferencesJson,
            String requestedScope,
            boolean explicitlyVerified,
            LocalDateTime expiresAt
    ) {
        if (title == null || title.isBlank() || content == null || content.isBlank()) {
            throw new IllegalArgumentException("Tiêu đề và nội dung kiến thức không được để trống.");
        }
        if (isUnsafe(title) || isUnsafe(content)) {
            throw new IllegalArgumentException("Nội dung chứa dữ liệu nhạy cảm hoặc không an toàn cho bộ nhớ kiến thức.");
        }

        // Strict invariant: unverified AI outputs NEVER enter PUBLIC_SHARED knowledge.
        boolean canShare = explicitlyVerified
                && SemanticKnowledgeEntity.SCOPE_PUBLIC_SHARED.equalsIgnoreCase(requestedScope)
                && sourceReferencesJson != null && !sourceReferencesJson.isBlank();

        String scope = canShare
                ? SemanticKnowledgeEntity.SCOPE_PUBLIC_SHARED
                : SemanticKnowledgeEntity.SCOPE_PERSONAL;
        String verificationStatus = explicitlyVerified
                ? SemanticKnowledgeEntity.STATUS_VERIFIED
                : SemanticKnowledgeEntity.STATUS_UNVERIFIED;

        String encodedVec = null;
        try {
            encodedVec = embeddingService.encodeVector(embeddingService.embed(title + " " + content));
        } catch (Exception ex) {
            log.debug("Semantic knowledge embedding degraded gracefully: {}", ex.getMessage());
        }

        SemanticKnowledgeEntity entity = new SemanticKnowledgeEntity();
        entity.setOwnerUserId(canShare ? null : ownerUserId);
        entity.setTopic((topic == null || topic.isBlank()) ? "Kiến thức chung" : topic.trim());
        entity.setTitle(title.trim());
        entity.setContent(content.trim());
        entity.setKeywords(keywords == null ? "" : keywords.trim());
        entity.setSourceReferencesJson(sourceReferencesJson);
        entity.setAccessScope(scope);
        entity.setVerificationStatus(verificationStatus);
        entity.setQualityScore(explicitlyVerified ? 0.90d : 0.65d);
        entity.setEmbeddingModel(embeddingService.modelName());
        entity.setEmbeddingDimension(embeddingService.dimension());
        entity.setEmbeddingVector(encodedVec);
        entity.setExpiresAt(expiresAt);
        return knowledgeRepository.save(entity);
    }

    /**
     * Explicit verification / promotion of a knowledge entry to PUBLIC_SHARED after review.
     */
    @Transactional
    public Optional<SemanticKnowledgeEntity> verifyKnowledge(long id, boolean promoteToShared) {
        Optional<SemanticKnowledgeEntity> opt = knowledgeRepository.findById(id);
        if (opt.isEmpty()) return Optional.empty();
        SemanticKnowledgeEntity e = opt.get();
        if (isUnsafe(e.getTitle()) || isUnsafe(e.getContent())) {
            throw new IllegalArgumentException("Không thể xác minh mục kiến thức chứa dữ liệu nhạy cảm.");
        }
        e.setVerificationStatus(SemanticKnowledgeEntity.STATUS_VERIFIED);
        e.setQualityScore(Math.max(e.getQualityScore(), 0.90d));
        if (promoteToShared) {
            e.setAccessScope(SemanticKnowledgeEntity.SCOPE_PUBLIC_SHARED);
            e.setOwnerUserId(null);
        }
        return Optional.of(knowledgeRepository.save(e));
    }

    /**
     * Strict read-time access-controlled candidate retrieval for ownerId:
     * returns ONLY verified PUBLIC_SHARED knowledge + non-invalidated PERSONAL knowledge owned by ownerId.
     */
    public List<SemanticKnowledgeEntity> findAccessibleCandidates(long ownerId, LocalDateTime now) {
        LocalDateTime effectiveNow = now == null ? LocalDateTime.now() : now;
        List<SemanticKnowledgeEntity> out = new ArrayList<>();
        try {
            out.addAll(knowledgeRepository.findActiveVerifiedShared(effectiveNow));
            if (ownerId > 0) {
                out.addAll(knowledgeRepository.findActivePersonalByOwner(ownerId, effectiveNow));
            }
        } catch (Exception ex) {
            log.warn("Semantic knowledge lookup degraded gracefully: {}", ex.getMessage());
        }
        return out;
    }

    /**
     * Invalidate any semantic knowledge entries referencing a modified/deleted/unpublished document.
     */
    @Transactional
    public int invalidateByDocumentId(Long documentId, String reason) {
        if (documentId == null || documentId <= 0) return 0;
        int invalidated = 0;
        try {
            String marker = "\"documentId\":" + documentId;
            String altMarker = "/repository/" + documentId;
            List<SemanticKnowledgeEntity> all = knowledgeRepository.findAll();
            for (SemanticKnowledgeEntity e : all) {
                if (SemanticKnowledgeEntity.STATUS_INVALIDATED.equals(e.getVerificationStatus())) continue;
                String refs = e.getSourceReferencesJson() == null ? "" : e.getSourceReferencesJson();
                if (refs.contains(marker) || refs.contains(altMarker)) {
                    e.setVerificationStatus(SemanticKnowledgeEntity.STATUS_INVALIDATED);
                    e.setQualityScore(0.0d);
                    knowledgeRepository.save(e);
                    invalidated++;
                    recordInvalidation(e.getId(), documentId, reason);
                }
            }
        } catch (Exception ex) {
            log.warn("Semantic knowledge document invalidation skipped: {}", ex.getMessage());
        }
        return invalidated;
    }

    @Transactional
    public void deletePersonalKnowledge(long ownerUserId) {
        if (ownerUserId > 0) {
            knowledgeRepository.deleteByOwnerUserId(ownerUserId);
        }
    }

    private void recordInvalidation(Long targetId, Long documentId, String reason) {
        if (invalidationRepository == null) return;
        try {
            AiMemoryInvalidationEntity inv = new AiMemoryInvalidationEntity();
            inv.setTargetType(AiMemoryInvalidationEntity.TARGET_SEMANTIC_KNOWLEDGE);
            inv.setTargetId(targetId);
            inv.setDocumentId(documentId);
            inv.setReason(reason == null ? "DOCUMENT_CHANGED" : reason);
            inv.setTriggeredBy("DOCUMENT_LIFECYCLE");
            invalidationRepository.save(inv);
        } catch (Exception ignored) {
        }
    }

    private boolean isUnsafe(String text) {
        if (text == null) return true;
        String folded = normalizer.stripDiacritics(normalizer.normalize(text));
        return UNSAFE_CONTENT.matcher(text).find() || UNSAFE_CONTENT.matcher(folded).find();
    }
}
