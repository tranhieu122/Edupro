package com.hieu.edurepo.assistant.dto;

import com.hieu.edurepo.assistant.dto.RubricReviewDtos.RubricEvidence;
import com.hieu.edurepo.assistant.dto.RubricReviewDtos.SamplingCoverage;
import com.hieu.edurepo.assistant.dto.RubricReviewDtos.UsageMetrics;

import java.util.List;

/**
 * Các DTO cho chức năng "Trợ lý AI hỗ trợ kiểm duyệt tài liệu" dành cho REVIEWER và ADMIN.
 * Tách biệt hoàn toàn với ReviewForm và ApprovalHistory chính thức.
 */
public final class ReviewAssistDtos {

    private ReviewAssistDtos() {}

    public record AnalyzeReviewRequest(boolean forceRefresh) {}

    /**
     * Đánh giá sơ bộ từng tiêu chí rubric (1..5 hoặc null nếu chưa đủ căn cứ).
     */
    public record ReviewCriterionAssist(
            String key,
            String label,
            Integer suggestedScore,
            boolean sufficientEvidence,
            String evidenceLevelLabel,
            String assessment,
            List<String> strengths,
            List<String> issuesToVerify,
            List<RubricEvidence> evidence
    ) {}

    /**
     * Một mục có bằng chứng chỉnh sửa trong phần so sánh phiên bản gửi lại (RESUBMITTED).
     */
    public record ResubmissionFinding(
            String summary,
            List<RubricEvidence> evidence
    ) {}

    /**
     * Phần so sánh bản gửi lại (RESUBMITTED) với nhận xét kiểm duyệt và phiên bản trước.
     */
    public record ResubmissionComparison(
            boolean applicable,
            boolean available,
            Long previousVersionId,
            Integer previousVersionNumber,
            String unavailableReason,
            List<String> previousRevisionRequests,
            List<ResubmissionFinding> addressedItems,
            List<String> unverifiedOrMissingItems,
            List<String> newChangesToReview,
            String comparisonDisclaimer
    ) {}

    /**
     * Tóm tắt một phiếu trong lịch sử phiếu AI (phân biệt bản hiện tại và "Thuộc phiên bản cũ").
     */
    public record ReviewAssistHistoryItem(
            String draftId,
            Long versionId,
            int versionNumber,
            String indexId,
            String model,
            String requestedByName,
            String createdAt,
            boolean staleVersion,
            String versionBadgeLabel,
            boolean forceRefresh
    ) {}

    /**
     * Phiếu hỗ trợ kiểm duyệt AI đầy đủ (status luôn là AI_DRAFT).
     */
    public record ReviewAssistReport(
            String draftId,
            String status,
            String badgeLabel,
            long documentId,
            String documentTitle,
            String authorName,
            String submitterName,
            String documentStatus,
            String documentStatusLabel,
            Long versionId,
            int versionNumber,
            String indexId,
            String indexScope,
            String rubricVersion,
            String promptVersion,
            String requestedByName,
            String createdAt,
            boolean reusedFromCache,
            boolean staleVersion,
            String staleVersionNotice,
            String contentSummary,
            SamplingCoverage coverage,
            List<String> uncoveredAreas,
            List<ReviewCriterionAssist> criteria,
            List<String> reviewerChecklist,
            ResubmissionComparison resubmissionComparison,
            List<String> limitations,
            List<String> validationNotices,
            int droppedInvalidCitations,
            String disclaimer,
            UsageMetrics usage,
            String originalDocumentUrl,
            String reviewFormUrl
    ) {
        public ReviewAssistReport withRuntimeFlags(boolean reused, boolean stale, String staleNotice) {
            return new ReviewAssistReport(
                    draftId, status, badgeLabel, documentId, documentTitle, authorName, submitterName,
                    documentStatus, documentStatusLabel, versionId, versionNumber, indexId, indexScope,
                    rubricVersion, promptVersion, requestedByName, createdAt,
                    reused, stale, staleNotice,
                    contentSummary, coverage, uncoveredAreas, criteria, reviewerChecklist,
                    resubmissionComparison, limitations, validationNotices, droppedInvalidCitations,
                    disclaimer, usage, originalDocumentUrl, reviewFormUrl
            );
        }
    }

    /**
     * Phản hồi preflight trước khi gọi OpenAI (0 lượt gọi LLM).
     */
    public record ReviewAssistPreflightResponse(
            long documentId,
            String documentTitle,
            String authorName,
            String submitterName,
            String documentStatus,
            String documentStatusLabel,
            Long currentVersionId,
            Integer currentVersionNumber,
            String preflightStatus,
            boolean canAnalyze,
            String message,
            String indexId,
            String indexScope,
            String indexStatus,
            int totalChunks,
            int plannedSampleChunkCount,
            int plannedSampleChars,
            int estimatedInputTokens,
            boolean resubmissionComparisonAvailable,
            String resubmissionComparisonNote,
            String model,
            String costNotice,
            int reanalyzeRemaining,
            int reanalyzeLimit,
            int reanalyzeWindowMinutes,
            boolean hasReusableDraft,
            ReviewAssistReport latestDraft,
            List<ReviewAssistHistoryItem> history,
            String originalDocumentUrl,
            String reviewFormUrl
    ) {}
}
