package com.hieu.edurepo.assistant.memory;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "assistant_user_memories")
public class UserMemoryItemEntity {

    public static final String STATUS_ACTIVE = "ACTIVE";
    public static final String STATUS_SUPERSEDED = "SUPERSEDED";
    public static final String STATUS_DELETED = "DELETED";

    public static final String CAT_LEARNING_GOAL = "LEARNING_GOAL";
    public static final String CAT_PROGRAMMING_LANGUAGE = "PROGRAMMING_LANGUAGE";
    public static final String CAT_SKILL_LEVEL = "SKILL_LEVEL";
    public static final String CAT_INTEREST_TOPIC = "INTEREST_TOPIC";
    public static final String CAT_ROADMAP_PROGRESS = "ROADMAP_PROGRESS";
    public static final String CAT_PREFERENCE = "PREFERENCE";
    public static final String CAT_PROJECT = "PROJECT";

    public static final String SRC_USER_CONFIRMED = "USER_CONFIRMED";
    public static final String SRC_INFERRED = "INFERRED";
    public static final String SRC_ASSESSMENT = "ASSESSMENT";
    public static final String SRC_PROJECT = "PROJECT";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "memory_key", nullable = false, length = 120)
    private String memoryKey;

    @Column(name = "category", nullable = false, length = 32)
    private String category = CAT_INTEREST_TOPIC;

    @Column(name = "content", nullable = false, columnDefinition = "TEXT")
    private String content;

    @Column(name = "source_session_id", length = 36)
    private String sourceSessionId;

    @Column(name = "confidence", nullable = false)
    private double confidence = 0.85d;

    @Column(name = "version", nullable = false)
    private int version = 1;

    @Column(name = "conflict_flag", nullable = false)
    private boolean conflictFlag = false;

    @Column(name = "status", nullable = false, length = 24)
    private String status = STATUS_ACTIVE;

    @Column(name = "source_type", nullable = false, length = 24)
    private String sourceType = SRC_INFERRED;

    @Column(name = "memory_layer", nullable = false, length = 32)
    private String memoryLayer = MemoryLayer.SEMANTIC.name();

    @Column(name = "importance_score", nullable = false)
    private double importanceScore = 0.70d;

    @Column(name = "last_accessed_at")
    private LocalDateTime lastAccessedAt;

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
        if (status == null) status = STATUS_ACTIVE;
        if (category == null) category = CAT_INTEREST_TOPIC;
        if (sourceType == null) sourceType = SRC_INFERRED;
        if (memoryLayer == null || memoryLayer.isBlank()) {
            memoryLayer = MemoryLayer.fromCategory(category).name();
        }
    }

    @PreUpdate
    void preUpdate() {
        updatedAt = LocalDateTime.now();
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }

    public String getMemoryKey() { return memoryKey; }
    public void setMemoryKey(String memoryKey) { this.memoryKey = memoryKey; }

    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }

    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }

    public String getSourceSessionId() { return sourceSessionId; }
    public void setSourceSessionId(String sourceSessionId) { this.sourceSessionId = sourceSessionId; }

    public double getConfidence() { return confidence; }
    public String getSourceType() { return sourceType; }
    public void setSourceType(String sourceType) { this.sourceType = sourceType; }
    public void setConfidence(double confidence) { this.confidence = confidence; }

    public int getVersion() { return version; }
    public void setVersion(int version) { this.version = version; }

    public boolean isConflictFlag() { return conflictFlag; }
    public void setConflictFlag(boolean conflictFlag) { this.conflictFlag = conflictFlag; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }

    public String getMemoryLayer() { return memoryLayer; }
    public void setMemoryLayer(String memoryLayer) { this.memoryLayer = memoryLayer; }

    public double getImportanceScore() { return importanceScore; }
    public void setImportanceScore(double importanceScore) { this.importanceScore = importanceScore; }

    public LocalDateTime getLastAccessedAt() { return lastAccessedAt; }
    public void setLastAccessedAt(LocalDateTime lastAccessedAt) { this.lastAccessedAt = lastAccessedAt; }

    public LocalDateTime getExpiresAt() { return expiresAt; }
    public void setExpiresAt(LocalDateTime expiresAt) { this.expiresAt = expiresAt; }
}
