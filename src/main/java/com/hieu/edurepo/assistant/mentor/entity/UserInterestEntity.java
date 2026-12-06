package com.hieu.edurepo.assistant.mentor.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "mentor_user_interests")
public class UserInterestEntity {

    public static final String TYPE_INFERRED = "INFERRED";
    public static final String TYPE_CONFIRMED = "CONFIRMED";
    public static final String TYPE_CAREER_GOAL = "CAREER_GOAL";
    public static final String TYPE_TEMPORARY = "TEMPORARY";
    public static final String TYPE_DISMISSED = "DISMISSED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "topic_key", nullable = false, length = 120)
    private String topicKey;

    @Column(name = "topic_label", nullable = false, length = 160)
    private String topicLabel;

    @Column(name = "domain_category", nullable = false, length = 100)
    private String domainCategory = "GENERAL";

    @Column(name = "interest_type", nullable = false, length = 24)
    private String interestType = TYPE_INFERRED;

    @Column(name = "mention_count", nullable = false)
    private int mentionCount = 1;

    @Column(name = "depth_score", nullable = false)
    private double depthScore = 0.30d;

    @Column(name = "confidence_score", nullable = false)
    private double confidenceScore = 0.35d;

    @Column(name = "decay_weight", nullable = false)
    private double decayWeight = 1.0d;

    @Column(name = "source_type", nullable = false, length = 24)
    private String sourceType = "INFERRED";

    @Column(name = "last_seen_at", nullable = false)
    private LocalDateTime lastSeenAt;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    void prePersist() {
        LocalDateTime now = LocalDateTime.now();
        if (lastSeenAt == null) lastSeenAt = now;
        if (createdAt == null) createdAt = now;
        if (updatedAt == null) updatedAt = now;
    }

    @PreUpdate
    void preUpdate() {
        updatedAt = LocalDateTime.now();
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public String getTopicKey() { return topicKey; }
    public void setTopicKey(String topicKey) { this.topicKey = topicKey; }
    public String getTopicLabel() { return topicLabel; }
    public void setTopicLabel(String topicLabel) { this.topicLabel = topicLabel; }
    public String getDomainCategory() { return domainCategory; }
    public void setDomainCategory(String domainCategory) { this.domainCategory = domainCategory; }
    public String getInterestType() { return interestType; }
    public void setInterestType(String interestType) { this.interestType = interestType; }
    public int getMentionCount() { return mentionCount; }
    public void setMentionCount(int mentionCount) { this.mentionCount = mentionCount; }
    public double getDepthScore() { return depthScore; }
    public void setDepthScore(double depthScore) { this.depthScore = depthScore; }
    public double getConfidenceScore() { return confidenceScore; }
    public void setConfidenceScore(double confidenceScore) { this.confidenceScore = confidenceScore; }
    public double getDecayWeight() { return decayWeight; }
    public void setDecayWeight(double decayWeight) { this.decayWeight = decayWeight; }
    public String getSourceType() { return sourceType; }
    public void setSourceType(String sourceType) { this.sourceType = sourceType; }
    public LocalDateTime getLastSeenAt() { return lastSeenAt; }
    public void setLastSeenAt(LocalDateTime lastSeenAt) { this.lastSeenAt = lastSeenAt; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
