package com.hieu.edurepo.assistant.memory;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "ai_memory_invalidations")
public class AiMemoryInvalidationEntity {

    public static final String TARGET_CACHE = "CACHE";
    public static final String TARGET_MEMORY_INDEX = "MEMORY_INDEX";
    public static final String TARGET_SEMANTIC_KNOWLEDGE = "SEMANTIC_KNOWLEDGE";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "target_type", nullable = false, length = 32)
    private String targetType;

    @Column(name = "target_id")
    private Long targetId;

    @Column(name = "document_id")
    private Long documentId;

    @Column(name = "reason", nullable = false, length = 255)
    private String reason;

    @Column(name = "triggered_by", nullable = false, length = 64)
    private String triggeredBy = "SYSTEM";

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @PrePersist
    void prePersist() {
        if (createdAt == null) createdAt = LocalDateTime.now();
        if (triggeredBy == null || triggeredBy.isBlank()) triggeredBy = "SYSTEM";
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getTargetType() { return targetType; }
    public void setTargetType(String targetType) { this.targetType = targetType; }

    public Long getTargetId() { return targetId; }
    public void setTargetId(Long targetId) { this.targetId = targetId; }

    public Long getDocumentId() { return documentId; }
    public void setDocumentId(Long documentId) { this.documentId = documentId; }

    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }

    public String getTriggeredBy() { return triggeredBy; }
    public void setTriggeredBy(String triggeredBy) { this.triggeredBy = triggeredBy; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
