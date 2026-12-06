package com.hieu.edurepo.assistant.memory;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "ai_memory_indexing_jobs")
public class AiMemoryIndexingJobEntity {

    public static final String STATUS_RUNNING = "RUNNING";
    public static final String STATUS_PAUSED = "PAUSED";
    public static final String STATUS_COMPLETED = "COMPLETED";
    public static final String STATUS_FAILED = "FAILED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "job_type", nullable = false, length = 32)
    private String jobType = "HISTORICAL_BACKFILL";

    @Column(name = "status", nullable = false, length = 24)
    private String status = STATUS_RUNNING;

    @Column(name = "last_processed_created_at")
    private LocalDateTime lastProcessedCreatedAt;

    @Column(name = "last_processed_message_id", length = 36)
    private String lastProcessedMessageId;

    @Column(name = "total_scanned", nullable = false)
    private long totalScanned = 0L;

    @Column(name = "indexed_count", nullable = false)
    private long indexedCount = 0L;

    @Column(name = "shared_promoted_count", nullable = false)
    private long sharedPromotedCount = 0L;

    @Column(name = "skipped_security_count", nullable = false)
    private long skippedSecurityCount = 0L;

    @Column(name = "error_count", nullable = false)
    private long errorCount = 0L;

    @Column(name = "attempts", nullable = false)
    private int attempts = 1;

    @Column(name = "started_at")
    private LocalDateTime startedAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @Column(name = "finished_at")
    private LocalDateTime finishedAt;

    @Column(name = "error_message", length = 500)
    private String errorMessage;

    @PrePersist
    void prePersist() {
        LocalDateTime now = LocalDateTime.now();
        if (startedAt == null) startedAt = now;
        if (updatedAt == null) updatedAt = now;
    }

    @PreUpdate
    void preUpdate() {
        updatedAt = LocalDateTime.now();
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getJobType() { return jobType; }
    public void setJobType(String jobType) { this.jobType = jobType; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public LocalDateTime getLastProcessedCreatedAt() { return lastProcessedCreatedAt; }
    public void setLastProcessedCreatedAt(LocalDateTime lastProcessedCreatedAt) { this.lastProcessedCreatedAt = lastProcessedCreatedAt; }

    public String getLastProcessedMessageId() { return lastProcessedMessageId; }
    public void setLastProcessedMessageId(String lastProcessedMessageId) { this.lastProcessedMessageId = lastProcessedMessageId; }

    public long getTotalScanned() { return totalScanned; }
    public void setTotalScanned(long totalScanned) { this.totalScanned = totalScanned; }

    public long getIndexedCount() { return indexedCount; }
    public void setIndexedCount(long indexedCount) { this.indexedCount = indexedCount; }

    public long getSharedPromotedCount() { return sharedPromotedCount; }
    public void setSharedPromotedCount(long sharedPromotedCount) { this.sharedPromotedCount = sharedPromotedCount; }

    public long getSkippedSecurityCount() { return skippedSecurityCount; }
    public void setSkippedSecurityCount(long skippedSecurityCount) { this.skippedSecurityCount = skippedSecurityCount; }

    public long getErrorCount() { return errorCount; }
    public void setErrorCount(long errorCount) { this.errorCount = errorCount; }

    public int getAttempts() { return attempts; }
    public void setAttempts(int attempts) { this.attempts = attempts; }

    public LocalDateTime getStartedAt() { return startedAt; }
    public void setStartedAt(LocalDateTime startedAt) { this.startedAt = startedAt; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }

    public LocalDateTime getFinishedAt() { return finishedAt; }
    public void setFinishedAt(LocalDateTime finishedAt) { this.finishedAt = finishedAt; }

    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }
}
