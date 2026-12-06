package com.hieu.edurepo.upload;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "smart_upload_jobs")
public class SmartUploadJobEntity {

    @Id
    @Column(name = "job_id", length = 40)
    private String jobId;

    @Column(name = "batch_id", length = 40)
    private String batchId;

    @Column(name = "owner_id", nullable = false)
    private Long ownerId;

    @Column(name = "idempotency_key", length = 128)
    private String idempotencyKey;

    @Column(name = "upload_mode", nullable = false, length = 24)
    private String uploadMode = "AI_ASSISTED";

    @Column(name = "analysis_mode", nullable = false, length = 24)
    private String analysisMode = "STANDARD";

    @Column(name = "status", nullable = false, length = 32)
    private String status = "QUEUED";

    @Column(name = "current_stage", nullable = false, length = 40)
    private String currentStage = "QUEUED";

    @Column(name = "stage_label", length = 160)
    private String stageLabel;

    @Column(name = "file_name", nullable = false, length = 255)
    private String fileName;

    @Column(name = "mime_type", length = 120)
    private String mimeType;

    @Column(name = "file_size_bytes", nullable = false)
    private long fileSizeBytes;

    @Column(name = "file_sha256", length = 64)
    private String fileSha256;

    @Column(name = "normalized_text_hash", length = 64)
    private String normalizedTextHash;

    @Column(name = "simhash64")
    private Long simhash64;

    @Column(name = "total_pages", nullable = false)
    private int totalPages;

    @Column(name = "extracted_chunk_count", nullable = false)
    private int extractedChunkCount;

    @Column(name = "analyzed_chunk_count", nullable = false)
    private int analyzedChunkCount;

    @Column(name = "ocr_used", nullable = false)
    private boolean ocrUsed;

    @Column(name = "staged_file_path", length = 512)
    private String stagedFilePath;

    @Column(name = "document_id")
    private Long documentId;

    @Column(name = "proposed_major_name", length = 120)
    private String proposedMajorName;

    @Column(name = "proposed_department_id")
    private Long proposedDepartmentId;

    @Column(name = "retry_count", nullable = false)
    private int retryCount;

    @Column(name = "max_retries", nullable = false)
    private int maxRetries = 2;

    @Column(name = "stages_json", columnDefinition = "MEDIUMTEXT")
    private String stagesJson;

    @Column(name = "metadata_json", columnDefinition = "MEDIUMTEXT")
    private String metadataJson;

    @Column(name = "verification_json", columnDefinition = "MEDIUMTEXT")
    private String verificationJson;

    @Column(name = "duplicate_report_json", columnDefinition = "MEDIUMTEXT")
    private String duplicateReportJson;

    @Column(name = "ai_report_json", columnDefinition = "MEDIUMTEXT")
    private String aiReportJson;

    @Column(name = "error_code", length = 64)
    private String errorCode;

    @Column(name = "error_message", length = 600)
    private String errorMessage;

    @Column(name = "openai_calls", nullable = false)
    private int openaiCalls;

    @Column(name = "input_tokens", nullable = false)
    private int inputTokens;

    @Column(name = "output_tokens", nullable = false)
    private int outputTokens;

    @Column(name = "estimated_cost_usd", nullable = false)
    private double estimatedCostUsd;

    @Column(name = "cache_hit", nullable = false)
    private boolean cacheHit;

    @Column(name = "started_at")
    private LocalDateTime startedAt;

    @Column(name = "completed_at")
    private LocalDateTime completedAt;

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

    public String getJobId() { return jobId; }
    public void setJobId(String jobId) { this.jobId = jobId; }
    public String getBatchId() { return batchId; }
    public void setBatchId(String batchId) { this.batchId = batchId; }
    public Long getOwnerId() { return ownerId; }
    public void setOwnerId(Long ownerId) { this.ownerId = ownerId; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public void setIdempotencyKey(String idempotencyKey) { this.idempotencyKey = idempotencyKey; }
    public String getUploadMode() { return uploadMode; }
    public void setUploadMode(String uploadMode) { this.uploadMode = uploadMode; }
    public String getAnalysisMode() { return analysisMode; }
    public void setAnalysisMode(String analysisMode) { this.analysisMode = analysisMode; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getCurrentStage() { return currentStage; }
    public void setCurrentStage(String currentStage) { this.currentStage = currentStage; }
    public String getStageLabel() { return stageLabel; }
    public void setStageLabel(String stageLabel) { this.stageLabel = stageLabel; }
    public String getFileName() { return fileName; }
    public void setFileName(String fileName) { this.fileName = fileName; }
    public String getMimeType() { return mimeType; }
    public void setMimeType(String mimeType) { this.mimeType = mimeType; }
    public long getFileSizeBytes() { return fileSizeBytes; }
    public void setFileSizeBytes(long fileSizeBytes) { this.fileSizeBytes = fileSizeBytes; }
    public String getFileSha256() { return fileSha256; }
    public void setFileSha256(String fileSha256) { this.fileSha256 = fileSha256; }
    public String getNormalizedTextHash() { return normalizedTextHash; }
    public void setNormalizedTextHash(String normalizedTextHash) { this.normalizedTextHash = normalizedTextHash; }
    public Long getSimhash64() { return simhash64; }
    public void setSimhash64(Long simhash64) { this.simhash64 = simhash64; }
    public int getTotalPages() { return totalPages; }
    public void setTotalPages(int totalPages) { this.totalPages = totalPages; }
    public int getExtractedChunkCount() { return extractedChunkCount; }
    public void setExtractedChunkCount(int extractedChunkCount) { this.extractedChunkCount = extractedChunkCount; }
    public int getAnalyzedChunkCount() { return analyzedChunkCount; }
    public void setAnalyzedChunkCount(int analyzedChunkCount) { this.analyzedChunkCount = analyzedChunkCount; }
    public boolean isOcrUsed() { return ocrUsed; }
    public void setOcrUsed(boolean ocrUsed) { this.ocrUsed = ocrUsed; }
    public String getStagedFilePath() { return stagedFilePath; }
    public void setStagedFilePath(String stagedFilePath) { this.stagedFilePath = stagedFilePath; }
    public Long getDocumentId() { return documentId; }
    public void setDocumentId(Long documentId) { this.documentId = documentId; }
    public String getProposedMajorName() { return proposedMajorName; }
    public void setProposedMajorName(String proposedMajorName) { this.proposedMajorName = proposedMajorName; }
    public Long getProposedDepartmentId() { return proposedDepartmentId; }
    public void setProposedDepartmentId(Long proposedDepartmentId) { this.proposedDepartmentId = proposedDepartmentId; }
    public int getRetryCount() { return retryCount; }
    public void setRetryCount(int retryCount) { this.retryCount = retryCount; }
    public int getMaxRetries() { return maxRetries; }
    public void setMaxRetries(int maxRetries) { this.maxRetries = maxRetries; }
    public String getStagesJson() { return stagesJson; }
    public void setStagesJson(String stagesJson) { this.stagesJson = stagesJson; }
    public String getMetadataJson() { return metadataJson; }
    public void setMetadataJson(String metadataJson) { this.metadataJson = metadataJson; }
    public String getVerificationJson() { return verificationJson; }
    public void setVerificationJson(String verificationJson) { this.verificationJson = verificationJson; }
    public String getDuplicateReportJson() { return duplicateReportJson; }
    public void setDuplicateReportJson(String duplicateReportJson) { this.duplicateReportJson = duplicateReportJson; }
    public String getAiReportJson() { return aiReportJson; }
    public void setAiReportJson(String aiReportJson) { this.aiReportJson = aiReportJson; }
    public String getErrorCode() { return errorCode; }
    public void setErrorCode(String errorCode) { this.errorCode = errorCode; }
    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }
    public int getOpenaiCalls() { return openaiCalls; }
    public void setOpenaiCalls(int openaiCalls) { this.openaiCalls = openaiCalls; }
    public int getInputTokens() { return inputTokens; }
    public void setInputTokens(int inputTokens) { this.inputTokens = inputTokens; }
    public int getOutputTokens() { return outputTokens; }
    public void setOutputTokens(int outputTokens) { this.outputTokens = outputTokens; }
    public double getEstimatedCostUsd() { return estimatedCostUsd; }
    public void setEstimatedCostUsd(double estimatedCostUsd) { this.estimatedCostUsd = estimatedCostUsd; }
    public boolean isCacheHit() { return cacheHit; }
    public void setCacheHit(boolean cacheHit) { this.cacheHit = cacheHit; }
    public LocalDateTime getStartedAt() { return startedAt; }
    public void setStartedAt(LocalDateTime startedAt) { this.startedAt = startedAt; }
    public LocalDateTime getCompletedAt() { return completedAt; }
    public void setCompletedAt(LocalDateTime completedAt) { this.completedAt = completedAt; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
