package com.hieu.edurepo.assistant.memory;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "ai_memory_retrieval_metrics")
public class AiMemoryRetrievalMetricEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "intent", nullable = false, length = 32)
    private String intent;

    @Column(name = "hit", nullable = false)
    private boolean hit;

    @Column(name = "cross_session", nullable = false)
    private boolean crossSession;

    @Column(name = "matched_memory_id")
    private Long matchedMemoryId;

    @Column(name = "similarity_score")
    private Double similarityScore;

    @Column(name = "latency_ms", nullable = false)
    private long latencyMs;

    @Column(name = "api_called", nullable = false)
    private boolean apiCalled;

    @Column(name = "retrieval_type", nullable = false, length = 32)
    private String retrievalType = "DIRECT_RECALL";

    @Column(name = "tokens_used", nullable = false)
    private int tokensUsed = 0;

    @Column(name = "tokens_saved", nullable = false)
    private int tokensSaved = 0;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @PrePersist
    void prePersist() {
        if (createdAt == null) createdAt = LocalDateTime.now();
        if (retrievalType == null || retrievalType.isBlank()) retrievalType = "DIRECT_RECALL";
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }

    public String getIntent() { return intent; }
    public void setIntent(String intent) { this.intent = intent; }

    public boolean isHit() { return hit; }
    public void setHit(boolean hit) { this.hit = hit; }

    public boolean isCrossSession() { return crossSession; }
    public void setCrossSession(boolean crossSession) { this.crossSession = crossSession; }

    public Long getMatchedMemoryId() { return matchedMemoryId; }
    public void setMatchedMemoryId(Long matchedMemoryId) { this.matchedMemoryId = matchedMemoryId; }

    public Double getSimilarityScore() { return similarityScore; }
    public void setSimilarityScore(Double similarityScore) { this.similarityScore = similarityScore; }

    public long getLatencyMs() { return latencyMs; }
    public void setLatencyMs(long latencyMs) { this.latencyMs = latencyMs; }

    public boolean isApiCalled() { return apiCalled; }
    public void setApiCalled(boolean apiCalled) { this.apiCalled = apiCalled; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public String getRetrievalType() { return retrievalType; }
    public void setRetrievalType(String retrievalType) { this.retrievalType = retrievalType; }

    public int getTokensUsed() { return tokensUsed; }
    public void setTokensUsed(int tokensUsed) { this.tokensUsed = Math.max(0, tokensUsed); }

    public int getTokensSaved() { return tokensSaved; }
    public void setTokensSaved(int tokensSaved) { this.tokensSaved = Math.max(0, tokensSaved); }
}
