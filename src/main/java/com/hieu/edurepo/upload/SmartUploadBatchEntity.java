package com.hieu.edurepo.upload;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "smart_upload_batches")
public class SmartUploadBatchEntity {

    @Id
    @Column(name = "batch_id", length = 40)
    private String batchId;

    @Column(name = "owner_id", nullable = false)
    private Long ownerId;

    @Column(name = "upload_mode", nullable = false, length = 24)
    private String uploadMode = "AI_ASSISTED";

    @Column(name = "analysis_mode", nullable = false, length = 24)
    private String analysisMode = "STANDARD";

    @Column(name = "total_files", nullable = false)
    private int totalFiles;

    @Column(name = "completed_files", nullable = false)
    private int completedFiles;

    @Column(name = "failed_files", nullable = false)
    private int failedFiles;

    @Column(name = "cancelled_files", nullable = false)
    private int cancelledFiles;

    @Column(name = "status", nullable = false, length = 32)
    private String status = "QUEUED";

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        if (createdAt == null) createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = LocalDateTime.now();
    }

    public String getBatchId() { return batchId; }
    public void setBatchId(String batchId) { this.batchId = batchId; }
    public Long getOwnerId() { return ownerId; }
    public void setOwnerId(Long ownerId) { this.ownerId = ownerId; }
    public String getUploadMode() { return uploadMode; }
    public void setUploadMode(String uploadMode) { this.uploadMode = uploadMode; }
    public String getAnalysisMode() { return analysisMode; }
    public void setAnalysisMode(String analysisMode) { this.analysisMode = analysisMode; }
    public int getTotalFiles() { return totalFiles; }
    public void setTotalFiles(int totalFiles) { this.totalFiles = totalFiles; }
    public int getCompletedFiles() { return completedFiles; }
    public void setCompletedFiles(int completedFiles) { this.completedFiles = completedFiles; }
    public int getFailedFiles() { return failedFiles; }
    public void setFailedFiles(int failedFiles) { this.failedFiles = failedFiles; }
    public int getCancelledFiles() { return cancelledFiles; }
    public void setCancelledFiles(int cancelledFiles) { this.cancelledFiles = cancelledFiles; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
