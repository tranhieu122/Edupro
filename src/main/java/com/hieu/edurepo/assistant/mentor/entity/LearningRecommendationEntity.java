package com.hieu.edurepo.assistant.mentor.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "mentor_recommendations")
public class LearningRecommendationEntity {

    public static final String STATUS_SHOWN = "SHOWN";
    public static final String STATUS_ACCEPTED = "ACCEPTED";
    public static final String STATUS_DISMISSED = "DISMISSED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "rec_key", nullable = false, length = 120)
    private String recKey;

    @Column(name = "rec_type", nullable = false, length = 32)
    private String recType;

    @Column(name = "topic", nullable = false, length = 160)
    private String topic;

    @Column(name = "message", nullable = false, length = 600)
    private String message;

    @Column(name = "status", nullable = false, length = 24)
    private String status = STATUS_SHOWN;

    @Column(name = "shown_at", nullable = false)
    private LocalDateTime shownAt;

    @Column(name = "responded_at")
    private LocalDateTime respondedAt;

    @PrePersist
    void prePersist() {
        if (shownAt == null) shownAt = LocalDateTime.now();
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public String getRecKey() { return recKey; }
    public void setRecKey(String recKey) { this.recKey = recKey; }
    public String getRecType() { return recType; }
    public void setRecType(String recType) { this.recType = recType; }
    public String getTopic() { return topic; }
    public void setTopic(String topic) { this.topic = topic; }
    public String getMessage() { return message; }
    public void setMessage(String message) { this.message = message; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public LocalDateTime getShownAt() { return shownAt; }
    public void setShownAt(LocalDateTime shownAt) { this.shownAt = shownAt; }
    public LocalDateTime getRespondedAt() { return respondedAt; }
    public void setRespondedAt(LocalDateTime respondedAt) { this.respondedAt = respondedAt; }
}
