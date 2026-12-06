package com.hieu.edurepo.assistant.memory;

import jakarta.persistence.*;
import java.time.LocalDateTime;

/**
 * Verified Semantic Knowledge Memory (Section 2.3 of AI Memory 3.0).
 * Stores distilled topic knowledge with source references, verification status,
 * embedding vector, access scope, quality score, and optional expiration.
 * Unverified AI answers are NEVER automatically promoted to PUBLIC_SHARED.
 */
@Entity
@Table(name = "ai_semantic_knowledge")
public class SemanticKnowledgeEntity {

    public static final String SCOPE_PERSONAL = "PERSONAL";
    public static final String SCOPE_PUBLIC_SHARED = "PUBLIC_SHARED";

    public static final String STATUS_UNVERIFIED = "UNVERIFIED";
    public static final String STATUS_VERIFIED = "VERIFIED";
    public static final String STATUS_FLAGGED = "FLAGGED";
    public static final String STATUS_INVALIDATED = "INVALIDATED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "topic", nullable = false, length = 100)
    private String topic;

    @Column(name = "title", nullable = false, length = 255)
    private String title;

    @Column(name = "content", nullable = false, columnDefinition = "LONGTEXT")
    private String content;

    @Column(name = "structured_payload", columnDefinition = "LONGTEXT")
    private String structuredPayload;

    @Column(name = "keywords", columnDefinition = "TEXT")
    private String keywords;

    @Column(name = "embedding_model", length = 64)
    private String embeddingModel;

    @Column(name = "embedding_dimension")
    private Integer embeddingDimension;

    @Column(name = "embedding_vector", columnDefinition = "LONGTEXT")
    private String embeddingVector;

    @Column(name = "source_references_json", columnDefinition = "LONGTEXT")
    private String sourceReferencesJson;

    @Column(name = "access_scope", nullable = false, length = 32)
    private String accessScope = SCOPE_PERSONAL;

    @Column(name = "owner_user_id")
    private Long ownerUserId;

    @Column(name = "verification_status", nullable = false, length = 24)
    private String verificationStatus = STATUS_UNVERIFIED;

    @Column(name = "quality_score", nullable = false)
    private double qualityScore = 0.70d;

    @Column(name = "positive_feedback_count", nullable = false)
    private int positiveFeedbackCount = 0;

    @Column(name = "negative_feedback_count", nullable = false)
    private int negativeFeedbackCount = 0;

    @Column(name = "access_count", nullable = false)
    private long accessCount = 0L;

    @Column(name = "last_accessed_at")
    private LocalDateTime lastAccessedAt;

    @Column(name = "source_data_version", nullable = false, length = 32)
    private String sourceDataVersion = "v1";

    @Column(name = "expires_at")
    private LocalDateTime expiresAt;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    void prePersist() {
        LocalDateTime now = LocalDateTime.now();
        if (createdAt == null) createdAt = now;
        if (updatedAt == null) updatedAt = now;
        if (accessScope == null) accessScope = SCOPE_PERSONAL;
        if (verificationStatus == null) verificationStatus = STATUS_UNVERIFIED;
        if (sourceDataVersion == null) sourceDataVersion = "v1";
    }

    @PreUpdate
    void preUpdate() {
        updatedAt = LocalDateTime.now();
    }

    public boolean isUsableAt(LocalDateTime now) {
        if (STATUS_INVALIDATED.equals(verificationStatus)) return false;
        return expiresAt == null || expiresAt.isAfter(now);
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getTopic() { return topic; }
    public void setTopic(String topic) { this.topic = topic; }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }

    public String getStructuredPayload() { return structuredPayload; }
    public void setStructuredPayload(String structuredPayload) { this.structuredPayload = structuredPayload; }

    public String getKeywords() { return keywords; }
    public void setKeywords(String keywords) { this.keywords = keywords; }

    public String getEmbeddingModel() { return embeddingModel; }
    public void setEmbeddingModel(String embeddingModel) { this.embeddingModel = embeddingModel; }

    public Integer getEmbeddingDimension() { return embeddingDimension; }
    public void setEmbeddingDimension(Integer embeddingDimension) { this.embeddingDimension = embeddingDimension; }

    public String getEmbeddingVector() { return embeddingVector; }
    public void setEmbeddingVector(String embeddingVector) { this.embeddingVector = embeddingVector; }

    public String getSourceReferencesJson() { return sourceReferencesJson; }
    public void setSourceReferencesJson(String sourceReferencesJson) { this.sourceReferencesJson = sourceReferencesJson; }

    public String getAccessScope() { return accessScope; }
    public void setAccessScope(String accessScope) { this.accessScope = accessScope; }

    public Long getOwnerUserId() { return ownerUserId; }
    public void setOwnerUserId(Long ownerUserId) { this.ownerUserId = ownerUserId; }

    public String getVerificationStatus() { return verificationStatus; }
    public void setVerificationStatus(String verificationStatus) { this.verificationStatus = verificationStatus; }

    public double getQualityScore() { return qualityScore; }
    public void setQualityScore(double qualityScore) { this.qualityScore = qualityScore; }

    public int getPositiveFeedbackCount() { return positiveFeedbackCount; }
    public void setPositiveFeedbackCount(int positiveFeedbackCount) { this.positiveFeedbackCount = positiveFeedbackCount; }

    public int getNegativeFeedbackCount() { return negativeFeedbackCount; }
    public void setNegativeFeedbackCount(int negativeFeedbackCount) { this.negativeFeedbackCount = negativeFeedbackCount; }

    public long getAccessCount() { return accessCount; }
    public void setAccessCount(long accessCount) { this.accessCount = accessCount; }

    public LocalDateTime getLastAccessedAt() { return lastAccessedAt; }
    public void setLastAccessedAt(LocalDateTime lastAccessedAt) { this.lastAccessedAt = lastAccessedAt; }

    public String getSourceDataVersion() { return sourceDataVersion; }
    public void setSourceDataVersion(String sourceDataVersion) { this.sourceDataVersion = sourceDataVersion; }

    public LocalDateTime getExpiresAt() { return expiresAt; }
    public void setExpiresAt(LocalDateTime expiresAt) { this.expiresAt = expiresAt; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
