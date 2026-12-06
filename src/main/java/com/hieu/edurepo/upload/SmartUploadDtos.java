package com.hieu.edurepo.upload;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Các DTO và enum dùng cho hệ thống EduRepo AI Smart Document Upload V3.
 */
public final class SmartUploadDtos {

    private SmartUploadDtos() {
    }

    public enum UploadMode {
        MANUAL,
        AI_ASSISTED,
        AUTONOMOUS;

        public static UploadMode parse(String raw) {
            if (raw == null || raw.isBlank()) return AI_ASSISTED;
            try {
                return UploadMode.valueOf(raw.trim().toUpperCase(java.util.Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                return AI_ASSISTED;
            }
        }
    }

    public enum AnalysisMode {
        FAST(10, 6_000, "Phân tích nhanh (tối đa 10 chunk)"),
        STANDARD(20, 12_000, "Phân tích tiêu chuẩn (tối đa 20 chunk)"),
        DEEP(40, 22_000, "Phân tích chuyên sâu (tối đa 40 chunk)"),
        SMART(20, 16_000, "Phân tích thông minh (tự động thích ứng)");

        private final int defaultMaxChunks;
        private final int defaultTokenBudget;
        private final String label;

        AnalysisMode(int defaultMaxChunks, int defaultTokenBudget, String label) {
            this.defaultMaxChunks = defaultMaxChunks;
            this.defaultTokenBudget = defaultTokenBudget;
            this.label = label;
        }

        public int defaultMaxChunks() { return defaultMaxChunks; }
        public int defaultTokenBudget() { return defaultTokenBudget; }
        public String label() { return label; }

        public static AnalysisMode parse(String raw) {
            if (raw == null || raw.isBlank()) return STANDARD;
            try {
                return AnalysisMode.valueOf(raw.trim().toUpperCase(java.util.Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                return STANDARD;
            }
        }
    }

    public enum JobStatus {
        QUEUED("Đang chờ trong hàng đợi"),
        VALIDATING("Đang kiểm tra định dạng tệp"),
        EXTRACTING("Đang đọc PDF và trích xuất văn bản"),
        ANALYZING("Đang lựa chọn chunk và phân tích kiến thức"),
        CLASSIFYING("Đang phân loại chuyên ngành"),
        VERIFYING("Đang kiểm chứng metadata và dẫn chứng"),
        GENERATING_COVER("Đang tạo ảnh bìa xem trước"),
        SAVING("Đang lưu hồ sơ tài liệu"),
        NEEDS_CONFIRMATION("Cần người dùng xác nhận thông tin"),
        PENDING_REVIEW("Đã gửi kiểm duyệt"),
        COMPLETED("Hoàn tất phân tích"),
        FAILED("Xử lý thất bại"),
        CANCELLED("Đã hủy");

        private final String label;

        JobStatus(String label) {
            this.label = label;
        }

        public String label() { return label; }

        public boolean isTerminal() {
            return this == COMPLETED || this == PENDING_REVIEW || this == NEEDS_CONFIRMATION
                    || this == FAILED || this == CANCELLED;
        }
    }

    public enum VerificationStatus {
        VERIFIED,
        INFERRED,
        NEEDS_REVIEW,
        UNKNOWN,
        CONFLICT
    }

    public record StageRecord(
            String stage,
            String label,
            String status, // PENDING, RUNNING, COMPLETED, FAILED, SKIPPED
            String startedAt,
            String finishedAt,
            long durationMs,
            String summary,
            String errorMessage
    ) {
    }

    public record VerifiedField(
            String fieldName,
            String value,
            VerificationStatus status,
            String sourceType, // DIRECT_EXTRACTION, AI_INFERRED, SYSTEM_RULE, MISSING
            Integer pageNumber,
            Integer chunkIndex,
            String sectionTitle,
            String evidenceQuote,
            String note
    ) {
    }

    public record DuplicateMatch(
            Long documentId,
            String title,
            String matchType, // EXACT_FILE_MATCH, RENAMED_EXACT_CONTENT, NEAR_DUPLICATE, NEW_VERSION_CANDIDATE, SAME_TOPIC
            String reason,
            boolean accessibleByUser,
            String viewUrl
    ) {
    }

    public record DuplicateReport(
            boolean hasDuplicate,
            String highestSeverity, // NONE, INFO, WARNING, BLOCKING
            String fileSha256,
            String normalizedTextHash,
            Long simhash64,
            List<DuplicateMatch> matches
    ) {
        public static DuplicateReport clean(String sha256, String textHash, Long simhash) {
            return new DuplicateReport(false, "NONE", sha256, textHash, simhash, List.of());
        }
    }

    public record EnrichedMetadata(
            String title,
            String authors,
            String description,
            String academicSummary,
            String keywords,
            Long categoryId,
            String categoryName,
            Long facultyId,
            String facultyName,
            Long departmentId,
            String departmentName,
            String materialType,
            String academicLevel,
            String language,
            String licenseType,
            Integer publicationYear,
            String publisher,
            String doi,
            String isbn,
            List<String> coreKnowledge,
            String prerequisites,
            String targetAudience,
            String learningOutcomes,
            List<String> tableOfContents,
            List<String> warnings,
            List<String> missingFields
    ) {
    }

    public record SmartUploadJobView(
            String jobId,
            String batchId,
            String uploadMode,
            String analysisMode,
            String status,
            String currentStage,
            String stageLabel,
            String fileName,
            String mimeType,
            long fileSizeBytes,
            String fileSha256,
            int totalPages,
            int extractedChunkCount,
            int analyzedChunkCount,
            boolean ocrUsed,
            Long documentId,
            String documentViewUrl,
            String documentCoverUrl,
            String proposedMajorName,
            Long proposedDepartmentId,
            int retryCount,
            int maxRetries,
            List<StageRecord> stages,
            EnrichedMetadata metadata,
            Map<String, VerifiedField> verification,
            DuplicateReport duplicateReport,
            String errorCode,
            String errorMessage,
            int openaiCalls,
            int inputTokens,
            int outputTokens,
            double estimatedCostUsd,
            boolean cacheHit,
            Instant createdAt,
            Instant updatedAt
    ) {
    }

    public record SmartUploadBatchView(
            String batchId,
            String uploadMode,
            String analysisMode,
            int totalFiles,
            int completedFiles,
            int failedFiles,
            int cancelledFiles,
            String status,
            List<SmartUploadJobView> jobs,
            Instant createdAt,
            Instant updatedAt
    ) {
    }

    public record ConfirmUploadRequest(
            String title,
            String authors,
            String description,
            String academicSummary,
            String keywords,
            Long categoryId,
            Long departmentId,
            String materialType,
            String academicLevel,
            String language,
            String licenseType,
            Boolean submitForReview,
            Boolean acknowledgeDuplicate
    ) {
    }
}
