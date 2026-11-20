package com.hieu.edurepo.assistant.dto;

import java.math.BigDecimal;
import java.util.List;

/**
 * Các DTO cho chức năng "AI nhận xét sơ bộ tài liệu theo rubric" (dành riêng cho ADMIN).
 * Tách biệt hoàn toàn với ApprovalHistory và ReviewForm chính thức.
 */
public final class RubricReviewDtos {

    private RubricReviewDtos() {}

    public enum PreflightStatus {
        READY,
        NO_INDEX_AVAILABLE,
        INDEX_NOT_READY,
        INDEX_FAILED,
        INDEX_STALE_VERSION,
        INDEX_EMPTY,
        CHECKSUM_MISMATCH,
        NO_USABLE_CHUNKS
    }

    /**
     * Request gọi phân tích rubric sơ bộ.
     */
    public record EvaluateRubricRequest(boolean forceRefresh) {}

    /**
     * Một đoạn chunk đại diện được chọn để gửi cho model phân tích.
     */
    public record SampledChunk(
            String chunkId,
            String indexId,
            long documentId,
            Long versionId,
            int ordinal,
            Integer pageNumber,
            String section,
            String roleTag,
            String contentSent
    ) {}

    /**
     * Dẫn nguồn bằng chứng đã được backend xác minh thuộc tập chunk thực tế đã gửi.
     */
    public record RubricEvidence(
            String chunkId,
            String indexId,
            long documentId,
            Long versionId,
            int ordinal,
            Integer page,
            String section,
            String quote,
            String viewerUrl
    ) {}

    /**
     * Kết quả nhận xét sơ bộ cho một tiêu chí rubric (1..5 hoặc null nếu chưa đủ căn cứ).
     */
    public record RubricCriterionAssessment(
            String key,
            String label,
            Integer suggestedScore,
            boolean sufficientEvidence,
            String statusLabel,
            String assessment,
            List<String> strengths,
            List<String> areasToVerify,
            List<RubricEvidence> evidence
    ) {}

    /**
     * Thông tin độ bao phủ của mẫu chunk được chọn.
     */
    public record SamplingCoverage(
            int totalChunksInIndex,
            int usableChunksAfterFilter,
            int sampledChunkCount,
            int sampledChars,
            double coveragePercent,
            String pageRange,
            List<String> coveredRoles,
            String summary
    ) {}

    /**
     * Thông tin tiêu thụ token và chi phí (chỉ tính tiền khi có đơn giá được cấu hình rõ).
     */
    public record UsageMetrics(
            String model,
            int estimatedInputTokens,
            Integer actualInputTokens,
            Integer actualOutputTokens,
            Integer actualTotalTokens,
            BigDecimal estimatedCostUsd,
            boolean pricingConfigured,
            String pricingVersion,
            long durationMs
    ) {}

    /**
     * Phiếu nhận xét sơ bộ theo Rubric (status luôn là AI_DRAFT, không phải phê duyệt chính thức).
     */
    public record RubricDraftReport(
            String draftId,
            String status,
            String badgeLabel,
            long documentId,
            Long versionId,
            int versionNumber,
            String documentTitle,
            String documentStatus,
            String indexId,
            String rubricVersion,
            String promptVersion,
            String requestedByName,
            String createdAt,
            boolean reusedFromCache,
            boolean staleVersion,
            String staleVersionNotice,
            String overallSummary,
            List<RubricCriterionAssessment> criteria,
            SamplingCoverage coverage,
            List<String> limitations,
            List<String> validationNotices,
            int droppedInvalidCitations,
            String disclaimer,
            UsageMetrics usage
    ) {
        public RubricDraftReport withRuntimeFlags(boolean reused, boolean stale, String staleNotice) {
            return new RubricDraftReport(
                    draftId, status, badgeLabel, documentId, versionId, versionNumber, documentTitle, documentStatus,
                    indexId, rubricVersion, promptVersion, requestedByName, createdAt,
                    reused, stale, staleNotice,
                    overallSummary, criteria, coverage, limitations, validationNotices,
                    droppedInvalidCitations, disclaimer, usage
            );
        }
    }

    /**
     * Phản hồi kiểm tra tiền điều kiện trước khi gọi OpenAI (0 lượt gọi LLM).
     */
    public record RubricPreflightResponse(
            long documentId,
            String documentTitle,
            String documentStatus,
            String documentStatusLabel,
            Long currentVersionId,
            Integer currentVersionNumber,
            String preflightStatus,
            boolean canEvaluate,
            String message,
            String indexId,
            String indexStatus,
            int totalChunks,
            int plannedSampleChunkCount,
            int plannedSampleChars,
            int estimatedInputTokens,
            String model,
            String costNotice,
            boolean hasReusableDraft,
            RubricDraftReport latestDraft
    ) {}
}
