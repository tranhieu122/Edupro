package com.hieu.edurepo.assistant.memory;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "ai_memory_index")
public class AiMemoryIndexEntity {

    public static final String STATUS_INDEXED = "INDEXED";
    public static final String STATUS_SKIPPED_SECURITY = "SKIPPED_SECURITY";
    public static final String STATUS_INCOMPLETE = "INCOMPLETE";
    public static final String STATUS_FAILED = "FAILED";

    public static final String TYPE_CONVERSATION_QA = "CONVERSATION_QA";
    public static final String TYPE_ROADMAP = "ROADMAP";
    public static final String TYPE_LEARNING_GOAL = "LEARNING_GOAL";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "conversation_id", nullable = false, length = 36)
    private String conversationId;

    @Column(name = "user_message_id", nullable = false, length = 36)
    private String userMessageId;

    @Column(name = "assistant_message_id", nullable = false, length = 36)
    private String assistantMessageId;

    @Column(name = "question_hash", nullable = false, length = 64)
    private String questionHash;

    @Column(name = "original_question", nullable = false, columnDefinition = "TEXT")
    private String originalQuestion;

    @Column(name = "normalized_question", nullable = false, columnDefinition = "TEXT")
    private String normalizedQuestion;

    @Column(name = "answer_preview", length = 600)
    private String answerPreview;

    @Column(name = "response_code", nullable = false, length = 64)
    private String responseCode = "ANSWER";

    @Column(name = "memory_type", nullable = false, length = 32)
    private String memoryType = TYPE_CONVERSATION_QA;

    @Column(name = "access_scope", nullable = false, length = 32)
    private String accessScope = "PERSONAL";

    @Column(name = "topic", length = 80)
    private String topic;

    @Column(name = "language", nullable = false, length = 16)
    private String language = "vi";

    @Column(name = "embedding_model", length = 64)
    private String embeddingModel;

    @Column(name = "embedding_dimension")
    private Integer embeddingDimension;

    @Column(name = "embedding_vector", columnDefinition = "LONGTEXT")
    private String embeddingVector;

    @Column(name = "shared_cache_id")
    private Long sharedCacheId;

    @Column(name = "indexing_status", nullable = false, length = 24)
    private String indexingStatus = STATUS_INDEXED;

    @Column(name = "quality_status", nullable = false, length = 24)
    private String qualityStatus = "VALID";

    @Column(name = "positive_feedback_count", nullable = false)
    private int positiveFeedbackCount = 0;

    @Column(name = "negative_feedback_count", nullable = false)
    private int negativeFeedbackCount = 0;

    @Column(name = "quality_score", nullable = false)
    private double qualityScore = 0.80d;

    @Column(name = "expires_at")
    private LocalDateTime expiresAt;

    @Column(name = "source_data_version", nullable = false, length = 32)
    private String sourceDataVersion = "v1";

    @Column(name = "retrieval_count", nullable = false)
    private long retrievalCount = 0L;

    @Column(name = "source_created_at", nullable = false)
    private LocalDateTime sourceCreatedAt;

    @Column(name = "indexed_at", nullable = false)
    private LocalDateTime indexedAt;

    @Column(name = "last_retrieved_at")
    private LocalDateTime lastRetrievedAt;

    @PrePersist
    void prePersist() {
        if (indexedAt == null) indexedAt = LocalDateTime.now();
        if (sourceCreatedAt == null) sourceCreatedAt = indexedAt;
        if (indexingStatus == null) indexingStatus = STATUS_INDEXED;
        if (qualityStatus == null) qualityStatus = "VALID";
        if (responseCode == null) responseCode = "ANSWER";
        if (memoryType == null) memoryType = TYPE_CONVERSATION_QA;
        if (accessScope == null) accessScope = "PERSONAL";
        if (language == null) language = "vi";
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }

    public String getConversationId() { return conversationId; }
    public void setConversationId(String conversationId) { this.conversationId = conversationId; }

    public String getUserMessageId() { return userMessageId; }
    public void setUserMessageId(String userMessageId) { this.userMessageId = userMessageId; }

    public String getAssistantMessageId() { return assistantMessageId; }
    public void setAssistantMessageId(String assistantMessageId) { this.assistantMessageId = assistantMessageId; }

    public String getQuestionHash() { return questionHash; }
    public void setQuestionHash(String questionHash) { this.questionHash = questionHash; }

    public String getOriginalQuestion() { return originalQuestion; }
    public void setOriginalQuestion(String originalQuestion) { this.originalQuestion = originalQuestion; }

    public String getNormalizedQuestion() { return normalizedQuestion; }
    public void setNormalizedQuestion(String normalizedQuestion) { this.normalizedQuestion = normalizedQuestion; }

    public String getAnswerPreview() { return answerPreview; }
    public void setAnswerPreview(String answerPreview) { this.answerPreview = answerPreview; }

    public String getResponseCode() { return responseCode; }
    public void setResponseCode(String responseCode) { this.responseCode = responseCode; }

    public String getMemoryType() { return memoryType; }
    public void setMemoryType(String memoryType) { this.memoryType = memoryType; }

    public String getAccessScope() { return accessScope; }
    public void setAccessScope(String accessScope) { this.accessScope = accessScope; }

    public String getTopic() { return topic; }
    public void setTopic(String topic) { this.topic = topic; }

    public String getLanguage() { return language; }
    public void setLanguage(String language) { this.language = language; }

    public String getEmbeddingModel() { return embeddingModel; }
    public void setEmbeddingModel(String embeddingModel) { this.embeddingModel = embeddingModel; }

    public Integer getEmbeddingDimension() { return embeddingDimension; }
    public void setEmbeddingDimension(Integer embeddingDimension) { this.embeddingDimension = embeddingDimension; }

    public String getEmbeddingVector() { return embeddingVector; }
    public void setEmbeddingVector(String embeddingVector) { this.embeddingVector = embeddingVector; }

    public Long getSharedCacheId() { return sharedCacheId; }
    public void setSharedCacheId(Long sharedCacheId) { this.sharedCacheId = sharedCacheId; }

    public String getIndexingStatus() { return indexingStatus; }
    public void setIndexingStatus(String indexingStatus) { this.indexingStatus = indexingStatus; }

    public String getQualityStatus() { return qualityStatus; }
    public void setQualityStatus(String qualityStatus) { this.qualityStatus = qualityStatus; }

    public long getRetrievalCount() { return retrievalCount; }
    public void setRetrievalCount(long retrievalCount) { this.retrievalCount = retrievalCount; }

    public LocalDateTime getSourceCreatedAt() { return sourceCreatedAt; }
    public void setSourceCreatedAt(LocalDateTime sourceCreatedAt) { this.sourceCreatedAt = sourceCreatedAt; }

    public LocalDateTime getIndexedAt() { return indexedAt; }
    public void setIndexedAt(LocalDateTime indexedAt) { this.indexedAt = indexedAt; }

    public LocalDateTime getLastRetrievedAt() { return lastRetrievedAt; }
    public void setLastRetrievedAt(LocalDateTime lastRetrievedAt) { this.lastRetrievedAt = lastRetrievedAt; }

    public int getPositiveFeedbackCount() { return positiveFeedbackCount; }
    public void setPositiveFeedbackCount(int positiveFeedbackCount) { this.positiveFeedbackCount = Math.max(0, positiveFeedbackCount); }

    public int getNegativeFeedbackCount() { return negativeFeedbackCount; }
    public void setNegativeFeedbackCount(int negativeFeedbackCount) { this.negativeFeedbackCount = Math.max(0, negativeFeedbackCount); }

    public double getQualityScore() { return qualityScore; }
    public void setQualityScore(double qualityScore) { this.qualityScore = Math.max(0.0d, Math.min(1.0d, qualityScore)); }

    public LocalDateTime getExpiresAt() { return expiresAt; }
    public void setExpiresAt(LocalDateTime expiresAt) { this.expiresAt = expiresAt; }

    public String getSourceDataVersion() { return sourceDataVersion; }
    public void setSourceDataVersion(String sourceDataVersion) { this.sourceDataVersion = sourceDataVersion == null ? "v1" : sourceDataVersion; }

    public boolean isValidAt(LocalDateTime now) {
        if ("INVALIDATED".equalsIgnoreCase(qualityStatus)) return false;
        return expiresAt == null || expiresAt.isAfter(now);
    }
}
