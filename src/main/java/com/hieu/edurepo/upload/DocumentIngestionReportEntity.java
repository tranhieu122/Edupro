package com.hieu.edurepo.upload;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "document_ingestion_reports")
public class DocumentIngestionReportEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "document_id", nullable = false, unique = true)
    private Long documentId;

    @Column(name = "job_id", length = 40)
    private String jobId;

    @Column(name = "owner_id", nullable = false)
    private Long ownerId;

    @Column(name = "file_sha256", length = 64)
    private String fileSha256;

    @Column(name = "normalized_text_hash", length = 64)
    private String normalizedTextHash;

    @Column(name = "simhash64")
    private Long simhash64;

    @Column(name = "analysis_mode", nullable = false, length = 24)
    private String analysisMode = "STANDARD";

    @Column(name = "total_pages", nullable = false)
    private int totalPages;

    @Column(name = "extracted_chunk_count", nullable = false)
    private int extractedChunkCount;

    @Column(name = "analyzed_chunk_count", nullable = false)
    private int analyzedChunkCount;

    @Column(name = "ocr_used", nullable = false)
    private boolean ocrUsed;

    @Column(name = "extraction_quality", nullable = false, length = 32)
    private String extractionQuality = "GOOD";

    @Column(name = "proposed_major_name", length = 120)
    private String proposedMajorName;

    @Column(name = "proposed_department_id")
    private Long proposedDepartmentId;

    @Column(name = "summary_text", columnDefinition = "TEXT")
    private String summaryText;

    @Column(name = "core_knowledge_json", columnDefinition = "TEXT")
    private String coreKnowledgeJson;

    @Column(name = "prerequisites_text", columnDefinition = "TEXT")
    private String prerequisitesText;

    @Column(name = "target_audience_text", columnDefinition = "TEXT")
    private String targetAudienceText;

    @Column(name = "learning_outcomes_text", columnDefinition = "TEXT")
    private String learningOutcomesText;

    @Column(name = "toc_json", columnDefinition = "TEXT")
    private String tocJson;

    @Column(name = "verification_json", columnDefinition = "MEDIUMTEXT")
    private String verificationJson;

    @Column(name = "duplicate_report_json", columnDefinition = "MEDIUMTEXT")
    private String duplicateReportJson;

    @Column(name = "warnings_json", columnDefinition = "TEXT")
    private String warningsJson;

    @Column(name = "missing_fields_json", columnDefinition = "TEXT")
    private String missingFieldsJson;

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

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getDocumentId() { return documentId; }
    public void setDocumentId(Long documentId) { this.documentId = documentId; }
    public String getJobId() { return jobId; }
    public void setJobId(String jobId) { this.jobId = jobId; }
    public Long getOwnerId() { return ownerId; }
    public void setOwnerId(Long ownerId) { this.ownerId = ownerId; }
    public String getFileSha256() { return fileSha256; }
    public void setFileSha256(String fileSha256) { this.fileSha256 = fileSha256; }
    public String getNormalizedTextHash() { return normalizedTextHash; }
    public void setNormalizedTextHash(String normalizedTextHash) { this.normalizedTextHash = normalizedTextHash; }
    public Long getSimhash64() { return simhash64; }
    public void setSimhash64(Long simhash64) { this.simhash64 = simhash64; }
    public String getAnalysisMode() { return analysisMode; }
    public void setAnalysisMode(String analysisMode) { this.analysisMode = analysisMode; }
    public int getTotalPages() { return totalPages; }
    public void setTotalPages(int totalPages) { this.totalPages = totalPages; }
    public int getExtractedChunkCount() { return extractedChunkCount; }
    public void setExtractedChunkCount(int extractedChunkCount) { this.extractedChunkCount = extractedChunkCount; }
    public int getAnalyzedChunkCount() { return analyzedChunkCount; }
    public void setAnalyzedChunkCount(int analyzedChunkCount) { this.analyzedChunkCount = analyzedChunkCount; }
    public boolean isOcrUsed() { return ocrUsed; }
    public void setOcrUsed(boolean ocrUsed) { this.ocrUsed = ocrUsed; }
    public String getExtractionQuality() { return extractionQuality; }
    public void setExtractionQuality(String extractionQuality) { this.extractionQuality = extractionQuality; }
    public String getProposedMajorName() { return proposedMajorName; }
    public void setProposedMajorName(String proposedMajorName) { this.proposedMajorName = proposedMajorName; }
    public Long getProposedDepartmentId() { return proposedDepartmentId; }
    public void setProposedDepartmentId(Long proposedDepartmentId) { this.proposedDepartmentId = proposedDepartmentId; }
    public String getSummaryText() { return summaryText; }
    public void setSummaryText(String summaryText) { this.summaryText = summaryText; }
    public String getCoreKnowledgeJson() { return coreKnowledgeJson; }
    public void setCoreKnowledgeJson(String coreKnowledgeJson) { this.coreKnowledgeJson = coreKnowledgeJson; }
    public String getPrerequisitesText() { return prerequisitesText; }
    public void setPrerequisitesText(String prerequisitesText) { this.prerequisitesText = prerequisitesText; }
    public String getTargetAudienceText() { return targetAudienceText; }
    public void setTargetAudienceText(String targetAudienceText) { this.targetAudienceText = targetAudienceText; }
    public String getLearningOutcomesText() { return learningOutcomesText; }
    public void setLearningOutcomesText(String learningOutcomesText) { this.learningOutcomesText = learningOutcomesText; }
    public String getTocJson() { return tocJson; }
    public void setTocJson(String tocJson) { this.tocJson = tocJson; }
    public String getVerificationJson() { return verificationJson; }
    public void setVerificationJson(String verificationJson) { this.verificationJson = verificationJson; }
    public String getDuplicateReportJson() { return duplicateReportJson; }
    public void setDuplicateReportJson(String duplicateReportJson) { this.duplicateReportJson = duplicateReportJson; }
    public String getWarningsJson() { return warningsJson; }
    public void setWarningsJson(String warningsJson) { this.warningsJson = warningsJson; }
    public String getMissingFieldsJson() { return missingFieldsJson; }
    public void setMissingFieldsJson(String missingFieldsJson) { this.missingFieldsJson = missingFieldsJson; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
