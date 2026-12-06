package com.hieu.edurepo.assistant.memory;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "ai_memory_feedback")
public class AiMemoryFeedbackEntity {

    public static final String TARGET_CACHE = "CACHE";
    public static final String TARGET_MEMORY_INDEX = "MEMORY_INDEX";
    public static final String TARGET_SEMANTIC_KNOWLEDGE = "SEMANTIC_KNOWLEDGE";

    public static final String SIGNAL_UP = "UP";
    public static final String SIGNAL_DOWN = "DOWN";
    public static final String SIGNAL_USER_CORRECTION = "USER_CORRECTION";
    public static final String SIGNAL_RE_ASK = "RE_ASK";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "message_id", length = 36)
    private String messageId;

    @Column(name = "target_type", nullable = false, length = 32)
    private String targetType;

    @Column(name = "target_id", nullable = false)
    private Long targetId;

    @Column(name = "signal_type", nullable = false, length = 32)
    private String signalType;

    @Column(name = "notes", length = 400)
    private String notes;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @PrePersist
    void prePersist() {
        if (createdAt == null) createdAt = LocalDateTime.now();
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }

    public String getMessageId() { return messageId; }
    public void setMessageId(String messageId) { this.messageId = messageId; }

    public String getTargetType() { return targetType; }
    public void setTargetType(String targetType) { this.targetType = targetType; }

    public Long getTargetId() { return targetId; }
    public void setTargetId(Long targetId) { this.targetId = targetId; }

    public String getSignalType() { return signalType; }
    public void setSignalType(String signalType) { this.signalType = signalType; }

    public String getNotes() { return notes; }
    public void setNotes(String notes) { this.notes = notes; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
