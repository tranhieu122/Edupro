package com.hieu.edurepo.assistant.cache;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "ai_response_cache")
public class AiResponseCacheEntity {

    public static final String STATUS_ACTIVE = "ACTIVE";
    public static final String STATUS_INVALIDATED = "INVALIDATED";
    public static final String STATUS_EXPIRED = "EXPIRED";

    public static final String SCOPE_PUBLIC_SHARED = "PUBLIC_SHARED";
    public static final String SCOPE_ADMIN_WEB = "ADMIN_WEB";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "cache_key", nullable = false, unique = true, length = 64)
    private String cacheKey;

    @Column(name = "question_hash", nullable = false, length = 64)
    private String questionHash;

    @Column(name = "original_question", nullable = false, columnDefinition = "TEXT")
    private String originalQuestion;

    @Column(name = "normalized_question", nullable = false, columnDefinition = "TEXT")
    private String normalizedQuestion;

    @Column(name = "answer_markdown", nullable = false, columnDefinition = "LONGTEXT")
    private String answerMarkdown;

    @Column(name = "sources_json", columnDefinition = "LONGTEXT")
    private String sourcesJson;

    @Column(name = "documents_json", columnDefinition = "LONGTEXT")
    private String documentsJson;

    @Column(name = "schema_version", nullable = false)
    private int schemaVersion = CachedResponsePayload.CURRENT_SCHEMA_VERSION;

    @Column(name = "response_code", nullable = false, length = 64)
    private String responseCode = "ANSWER";

    @Column(name = "response_payload", columnDefinition = "LONGTEXT")
    private String responsePayload;

    @Column(name = "intent", nullable = false, length = 64)
    private String intent;

    @Column(name = "topic", length = 80)
    private String topic;

    @Column(name = "language", nullable = false, length = 16)
    private String language = "vi";

    @Column(name = "access_scope", nullable = false, length = 32)
    private String accessScope = SCOPE_PUBLIC_SHARED;

    @Column(name = "response_source", nullable = false, length = 32)
    private String responseSource = "RAG";

    @Column(name = "knowledge_version", nullable = false, length = 32)
    private String knowledgeVersion = "v1";

    @Column(name = "prompt_version", nullable = false, length = 32)
    private String promptVersion = "v1";

    @Column(name = "model_version", nullable = false, length = 64)
    private String modelVersion = "gpt-6-luna";

    @Column(name = "embedding_model", length = 64)
    private String embeddingModel;

    @Column(name = "embedding_dimension")
    private Integer embeddingDimension;

    @Column(name = "embedding_vector", columnDefinition = "LONGTEXT")
    private String embeddingVector;

    @Column(name = "constraints_json", columnDefinition = "TEXT")
    private String constraintsJson;

    @Column(name = "hit_count", nullable = false)
    private long hitCount = 0L;

    @Column(name = "estimated_input_tokens", nullable = false)
    private int estimatedInputTokens = 0;

    @Column(name = "estimated_output_tokens", nullable = false)
    private int estimatedOutputTokens = 0;

    @Column(name = "status", nullable = false, length = 24)
    private String status = STATUS_ACTIVE;

    @Column(name = "invalidation_reason", length = 255)
    private String invalidationReason;

    @Column(name = "admin_approved", nullable = false)
    private boolean adminApproved = false;

    @Column(name = "positive_feedback_count", nullable = false)
    private int positiveFeedbackCount = 0;

    @Column(name = "negative_feedback_count", nullable = false)
    private int negativeFeedbackCount = 0;

    @Column(name = "quality_score", nullable = false)
    private double qualityScore = 0.85d;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @Column(name = "last_hit_at")
    private LocalDateTime lastHitAt;

    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    @PrePersist
    void prePersist() {
        LocalDateTime now = LocalDateTime.now();
        if (createdAt == null) createdAt = now;
        if (updatedAt == null) updatedAt = now;
        if (expiresAt == null) expiresAt = now.plusDays(14);
        if (status == null) status = STATUS_ACTIVE;
        if (accessScope == null) accessScope = SCOPE_PUBLIC_SHARED;
        if (language == null) language = "vi";
    }

    @PreUpdate
    void preUpdate() {
        updatedAt = LocalDateTime.now();
    }

    public boolean isActiveAt(LocalDateTime now) {
        return STATUS_ACTIVE.equals(status) && expiresAt != null && expiresAt.isAfter(now);
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getCacheKey() { return cacheKey; }
    public void setCacheKey(String cacheKey) { this.cacheKey = cacheKey; }

    public String getQuestionHash() { return questionHash; }
    public void setQuestionHash(String questionHash) { this.questionHash = questionHash; }

    public String getOriginalQuestion() { return originalQuestion; }
    public void setOriginalQuestion(String originalQuestion) { this.originalQuestion = originalQuestion; }

    public String getNormalizedQuestion() { return normalizedQuestion; }
    public void setNormalizedQuestion(String normalizedQuestion) { this.normalizedQuestion = normalizedQuestion; }

    public String getAnswerMarkdown() { return answerMarkdown; }
    public void setAnswerMarkdown(String answerMarkdown) { this.answerMarkdown = answerMarkdown; }

    public String getSourcesJson() { return sourcesJson; }
    public void setSourcesJson(String sourcesJson) { this.sourcesJson = sourcesJson; }

    public String getDocumentsJson() { return documentsJson; }
    public void setDocumentsJson(String documentsJson) { this.documentsJson = documentsJson; }

    public int getSchemaVersion() { return schemaVersion; }
    public void setSchemaVersion(int schemaVersion) { this.schemaVersion = schemaVersion; }

    public String getResponseCode() { return responseCode; }
    public void setResponseCode(String responseCode) { this.responseCode = responseCode; }

    public String getResponsePayload() { return responsePayload; }
    public void setResponsePayload(String responsePayload) { this.responsePayload = responsePayload; }

    public String getIntent() { return intent; }
    public void setIntent(String intent) { this.intent = intent; }

    public String getTopic() { return topic; }
    public void setTopic(String topic) { this.topic = topic; }

    public String getLanguage() { return language; }
    public void setLanguage(String language) { this.language = language; }

    public String getAccessScope() { return accessScope; }
    public void setAccessScope(String accessScope) { this.accessScope = accessScope; }

    public String getResponseSource() { return responseSource; }
    public void setResponseSource(String responseSource) { this.responseSource = responseSource; }

    public String getKnowledgeVersion() { return knowledgeVersion; }
    public void setKnowledgeVersion(String knowledgeVersion) { this.knowledgeVersion = knowledgeVersion; }

    public String getPromptVersion() { return promptVersion; }
    public void setPromptVersion(String promptVersion) { this.promptVersion = promptVersion; }

    public String getModelVersion() { return modelVersion; }
    public void setModelVersion(String modelVersion) { this.modelVersion = modelVersion; }

    public String getEmbeddingModel() { return embeddingModel; }
    public void setEmbeddingModel(String embeddingModel) { this.embeddingModel = embeddingModel; }

    public Integer getEmbeddingDimension() { return embeddingDimension; }
    public void setEmbeddingDimension(Integer embeddingDimension) { this.embeddingDimension = embeddingDimension; }

    public String getEmbeddingVector() { return embeddingVector; }
    public void setEmbeddingVector(String embeddingVector) { this.embeddingVector = embeddingVector; }

    public String getConstraintsJson() { return constraintsJson; }
    public void setConstraintsJson(String constraintsJson) { this.constraintsJson = constraintsJson; }

    public long getHitCount() { return hitCount; }
    public void setHitCount(long hitCount) { this.hitCount = hitCount; }

    public int getEstimatedInputTokens() { return estimatedInputTokens; }
    public void setEstimatedInputTokens(int estimatedInputTokens) { this.estimatedInputTokens = estimatedInputTokens; }

    public int getEstimatedOutputTokens() { return estimatedOutputTokens; }
    public void setEstimatedOutputTokens(int estimatedOutputTokens) { this.estimatedOutputTokens = estimatedOutputTokens; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public String getInvalidationReason() { return invalidationReason; }
    public void setInvalidationReason(String invalidationReason) { this.invalidationReason = invalidationReason; }

    public boolean isAdminApproved() { return adminApproved; }
    public void setAdminApproved(boolean adminApproved) { this.adminApproved = adminApproved; }

    public int getPositiveFeedbackCount() { return positiveFeedbackCount; }
    public void setPositiveFeedbackCount(int positiveFeedbackCount) { this.positiveFeedbackCount = Math.max(0, positiveFeedbackCount); }

    public int getNegativeFeedbackCount() { return negativeFeedbackCount; }
    public void setNegativeFeedbackCount(int negativeFeedbackCount) { this.negativeFeedbackCount = Math.max(0, negativeFeedbackCount); }

    public double getQualityScore() { return qualityScore; }
    public void setQualityScore(double qualityScore) { this.qualityScore = Math.max(0.0d, Math.min(1.0d, qualityScore)); }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }

    public LocalDateTime getLastHitAt() { return lastHitAt; }
    public void setLastHitAt(LocalDateTime lastHitAt) { this.lastHitAt = lastHitAt; }

    public LocalDateTime getExpiresAt() { return expiresAt; }
    public void setExpiresAt(LocalDateTime expiresAt) { this.expiresAt = expiresAt; }
}
