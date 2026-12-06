package com.hieu.edurepo.assistant.cache;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "ai_response_cache_events")
public class AiResponseCacheEventEntity {

    public static final String EVENT_EXACT_HIT = "EXACT_HIT";
    public static final String EVENT_SEMANTIC_HIT = "SEMANTIC_HIT";
    public static final String EVENT_MISS = "MISS";
    public static final String EVENT_SINGLE_FLIGHT = "SINGLE_FLIGHT";
    public static final String EVENT_EXPIRED = "EXPIRED";
    public static final String EVENT_INVALIDATED = "INVALIDATED";
    public static final String EVENT_REJECTED = "REJECTED";
    public static final String EVENT_PERMISSION_DENIED = "PERMISSION_DENIED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "event_type", nullable = false, length = 32)
    private String eventType;

    @Column(name = "cache_id")
    private Long cacheId;

    @Column(name = "intent", length = 64)
    private String intent;

    @Column(name = "topic", length = 80)
    private String topic;

    @Column(name = "access_scope", length = 32)
    private String accessScope;

    @Column(name = "similarity_score")
    private Double similarityScore;

    @Column(name = "latency_ms", nullable = false)
    private long latencyMs;

    @Column(name = "saved_input_tokens", nullable = false)
    private int savedInputTokens;

    @Column(name = "saved_output_tokens", nullable = false)
    private int savedOutputTokens;

    @Column(name = "api_called", nullable = false)
    private boolean apiCalled;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @PrePersist
    void prePersist() {
        if (createdAt == null) createdAt = LocalDateTime.now();
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getEventType() { return eventType; }
    public void setEventType(String eventType) { this.eventType = eventType; }

    public Long getCacheId() { return cacheId; }
    public void setCacheId(Long cacheId) { this.cacheId = cacheId; }

    public String getIntent() { return intent; }
    public void setIntent(String intent) { this.intent = intent; }

    public String getTopic() { return topic; }
    public void setTopic(String topic) { this.topic = topic; }

    public String getAccessScope() { return accessScope; }
    public void setAccessScope(String accessScope) { this.accessScope = accessScope; }

    public Double getSimilarityScore() { return similarityScore; }
    public void setSimilarityScore(Double similarityScore) { this.similarityScore = similarityScore; }

    public long getLatencyMs() { return latencyMs; }
    public void setLatencyMs(long latencyMs) { this.latencyMs = latencyMs; }

    public int getSavedInputTokens() { return savedInputTokens; }
    public void setSavedInputTokens(int savedInputTokens) { this.savedInputTokens = savedInputTokens; }

    public int getSavedOutputTokens() { return savedOutputTokens; }
    public void setSavedOutputTokens(int savedOutputTokens) { this.savedOutputTokens = savedOutputTokens; }

    public boolean isApiCalled() { return apiCalled; }
    public void setApiCalled(boolean apiCalled) { this.apiCalled = apiCalled; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
