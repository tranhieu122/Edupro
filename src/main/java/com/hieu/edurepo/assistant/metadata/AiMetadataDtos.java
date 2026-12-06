package com.hieu.edurepo.assistant.metadata;

import java.util.List;
import java.util.Map;

/**
 * Các DTO và enum dùng cho pipeline AI tự động phân tích và đề xuất metadata học liệu.
 */
public final class AiMetadataDtos {

    private AiMetadataDtos() {
    }

    public enum AnalysisStage {
        VALIDATING_FILE(1, "Đang kiểm tra tài liệu"),
        EXTRACTING_TEXT(2, "Đang trích xuất văn bản"),
        SELECTING_CHUNKS(3, "Đang lựa chọn các đoạn kiến thức"),
        ANALYZING_AI(4, "Đang phân tích nội dung bằng AI"),
        SYNTHESIZING(5, "Đang tổng hợp thông tin học liệu"),
        VALIDATING_RESULT(6, "Đang kiểm tra kết quả"),
        COMPLETED(7, "Hoàn thành phân tích"),
        FAILED(0, "Không thể hoàn tất phân tích"),
        CANCELLED(0, "Đã hủy phân tích");

        public static final int TOTAL_STEPS = 7;

        private final int stepOrder;
        private final String label;

        AnalysisStage(int stepOrder, String label) {
            this.stepOrder = stepOrder;
            this.label = label;
        }

        public int stepOrder() { return stepOrder; }
        public String label() { return label; }
        public boolean isTerminal() { return this == COMPLETED || this == FAILED || this == CANCELLED; }
    }

    public record SampledChunk(
            int chunkIndex,
            Integer pageNumber,
            String sectionTitle,
            String group,
            String content,
            double densityScore
    ) {
    }

    public record ExtractionResult(
            String fileName,
            String fileSha256,
            long fileSizeBytes,
            int totalPages,
            boolean partialExtraction,
            List<com.hieu.edurepo.assistant.dto.AssistantData.Chunk> chunks
    ) {
    }

    public record ChunkSelectionResult(
            int totalPages,
            int extractedChunkCount,
            int selectedChunkCount,
            boolean partialExtraction,
            int estimatedInputTokens,
            List<SampledChunk> chunks
    ) {
    }

    public record FieldEvidence(
            Integer pageNumber,
            Integer chunkIndex,
            String sectionTitle,
            String quote
    ) {
    }

    public record UsageMetrics(
            String model,
            Integer inputTokens,
            Integer outputTokens,
            Integer totalTokens,
            long latencyMs,
            double estimatedCostUsd,
            boolean cacheHit
    ) {
    }

    public record AiMetadataResponse(
            String title,
            String authors,
            String description,
            String academicSummary,
            String keywords,
            Long categoryId,
            String categoryName,
            String materialType,
            String licenseType,
            String academicLevel,
            String language,
            Long facultyId,
            String facultyName,
            Long departmentId,
            String departmentName,
            String fileName,
            int totalPages,
            int extractedChunkCount,
            int analyzedChunkCount,
            List<String> warnings,
            List<String> reviewRequiredFields,
            Map<String, FieldEvidence> fieldEvidence,
            UsageMetrics usage,
            String privacyNotice
    ) {
    }

    public record JobStatusResponse(
            String jobId,
            String status,
            String stageCode,
            String stageLabel,
            int completedSteps,
            int totalSteps,
            long elapsedMs,
            String fileName,
            Integer totalPages,
            Integer extractedChunkCount,
            Integer analyzedChunkCount,
            boolean cacheHit,
            String errorCode,
            String errorMessage,
            AiMetadataResponse result
    ) {
    }
}
