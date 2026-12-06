package com.hieu.edurepo.assistant.mentor.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "mentor_memory_events")
public class MemoryEventEntity {

    public static final String EVENT_LEARNED = "LEARNED";
    public static final String EVENT_COMPLETED_EXERCISE = "COMPLETED_EXERCISE";
    public static final String EVENT_STRUGGLED = "STRUGGLED";
    public static final String EVENT_PASSED_QUIZ = "PASSED_QUIZ";
    public static final String EVENT_FAILED_QUIZ = "FAILED_QUIZ";
    public static final String EVENT_PROJECT_PROGRESS = "PROJECT_PROGRESS";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "topic", nullable = false, length = 160)
    private String topic;

    @Column(name = "event_type", nullable = false, length = 32)
    private String eventType;

    @Column(name = "summary", nullable = false, length = 500)
    private String summary;

    @Column(name = "source_type", nullable = false, length = 24)
    private String sourceType = "INFERRED";

    @Column(name = "status", nullable = false, length = 24)
    private String status = "RECORDED";

    @Column(name = "session_id", length = 36)
    private String sessionId;

    @Column(name = "occurred_at", nullable = false)
    private LocalDateTime occurredAt;

    @PrePersist
    void prePersist() {
        if (occurredAt == null) occurredAt = LocalDateTime.now();
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public String getTopic() { return topic; }
    public void setTopic(String topic) { this.topic = topic; }
    public String getEventType() { return eventType; }
    public void setEventType(String eventType) { this.eventType = eventType; }
    public String getSummary() { return summary; }
    public void setSummary(String summary) { this.summary = summary; }
    public String getSourceType() { return sourceType; }
    public void setSourceType(String sourceType) { this.sourceType = sourceType; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getSessionId() { return sessionId; }
    public void setSessionId(String sessionId) { this.sessionId = sessionId; }
    public LocalDateTime getOccurredAt() { return occurredAt; }
    public void setOccurredAt(LocalDateTime occurredAt) { this.occurredAt = occurredAt; }
}
