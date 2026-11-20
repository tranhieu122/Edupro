package com.hieu.edurepo.assistant.dto;

import com.hieu.edurepo.enums.DocumentStatus;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * Các DTO có kiểu rõ ràng cho tính năng "Tra cứu và thống kê kho tài liệu bằng hội thoại" của ADMIN.
 * Không trả entity JPA, email, filePath hay dữ liệu nhạy cảm.
 */
public final class AdminInventoryDtos {

    private AdminInventoryDtos() {
    }

    public enum InventoryScope {
        MY_DOCUMENTS,
        ALL_DOCUMENTS
    }

    public enum InventoryIntent {
        MY_DOCUMENTS_LIST,
        MY_DOCUMENTS_COUNT,
        MY_LATEST_DOCUMENT,
        ALL_DOCUMENTS_STATS,
        ALL_DOCUMENTS_COUNT,
        ALL_DOCUMENTS_LIST,
        DOCUMENT_LOOKUP_BY_ID,
        UNSUPPORTED_FILTER,
        CLARIFICATION_REQUIRED
    }

    public enum DateField {
        CREATED_AT("Ngày tạo"),
        SUBMITTED_AT("Ngày gửi duyệt"),
        UPDATED_AT("Ngày cập nhật"),
        PUBLISHED_AT("Ngày công bố");

        private final String label;

        DateField(String label) {
            this.label = label;
        }

        public String getLabel() {
            return label;
        }
    }

    /**
     * Bộ lọc đã được chuẩn hóa cho AdminAssistantQueryService.
     */
    public record InventoryQuerySpec(
            InventoryIntent intent,
            InventoryScope scope,
            List<DocumentStatus> statuses,
            boolean pendingQueueGroup,
            String uploaderQuery,
            String facultyQuery,
            String departmentQuery,
            String categoryQuery,
            Long documentId,
            LocalDate fromDate,
            LocalDate toDate,
            Integer lastDays,
            DateField dateField,
            String keyword,
            List<String> unsupportedFilters,
            String clarificationPrompt,
            int page,
            int size
    ) {
        public InventoryQuerySpec withPage(int nextPage, int pageSize) {
            return new InventoryQuerySpec(
                    intent, scope, statuses, pendingQueueGroup, uploaderQuery,
                    facultyQuery, departmentQuery, categoryQuery, documentId,
                    fromDate, toDate, lastDays, dateField, keyword,
                    unsupportedFilters, clarificationPrompt,
                    Math.max(0, nextPage), Math.max(1, Math.min(20, pageSize))
            );
        }
    }

    /**
     * Request JSON cho endpoint truy vấn/phân trang trực tiếp của ADMIN.
     */
    public record InventoryApiRequest(
            String question,
            InventoryIntent intent,
            InventoryScope scope,
            List<DocumentStatus> statuses,
            Boolean pendingQueueGroup,
            String uploaderQuery,
            String facultyQuery,
            String departmentQuery,
            String categoryQuery,
            Long documentId,
            LocalDate fromDate,
            LocalDate toDate,
            Integer lastDays,
            DateField dateField,
            String keyword,
            Integer page,
            Integer size,
            String sessionId
    ) {
    }

    /**
     * Một dòng tài liệu rút gọn trả về cho chatbot (không chứa email, filePath hay nhận xét nội bộ).
     */
    public record InventoryDocumentItem(
            Long id,
            String title,
            String uploaderName,
            String status,
            String statusLabel,
            String categoryName,
            String departmentName,
            String facultyName,
            String relevantDateLabel,
            String relevantDate,
            String viewUrl
    ) {
    }

    /**
     * Tổng hợp đếm riêng theo từng DocumentStatus từ một truy vấn GROUP BY duy nhất, tránh đếm trùng.
     * Lưu ý: pendingReview = submitted + resubmitted (không gộp underReview).
     */
    public record StatusBreakdown(
            long total,
            long draft,
            long submitted,
            long resubmitted,
            long pendingReview,
            long underReview,
            long revisionRequired,
            long approved,
            long published,
            long rejected,
            long archived
    ) {
        public static StatusBreakdown fromCounts(Map<DocumentStatus, Long> counts) {
            long draft = counts.getOrDefault(DocumentStatus.DRAFT, 0L);
            long submitted = counts.getOrDefault(DocumentStatus.SUBMITTED, 0L);
            long resubmitted = counts.getOrDefault(DocumentStatus.RESUBMITTED, 0L);
            long underReview = counts.getOrDefault(DocumentStatus.UNDER_REVIEW, 0L);
            long revisionRequired = counts.getOrDefault(DocumentStatus.REVISION_REQUIRED, 0L);
            long approved = counts.getOrDefault(DocumentStatus.APPROVED, 0L);
            long published = counts.getOrDefault(DocumentStatus.PUBLISHED, 0L);
            long rejected = counts.getOrDefault(DocumentStatus.REJECTED, 0L);
            long archived = counts.getOrDefault(DocumentStatus.ARCHIVED, 0L);
            long total = draft + submitted + resubmitted + underReview + revisionRequired
                    + approved + published + rejected + archived;
            return new StatusBreakdown(
                    total, draft, submitted, resubmitted, submitted + resubmitted,
                    underReview, revisionRequired, approved, published, rejected, archived
            );
        }
    }

    /**
     * Payload phân trang dùng để nút "Xem thêm" gọi tiếp mà không cần parse lại ngôn ngữ tự nhiên.
     */
    public record PaginationQuery(
            InventoryIntent intent,
            InventoryScope scope,
            List<DocumentStatus> statuses,
            boolean pendingQueueGroup,
            String uploaderQuery,
            String facultyQuery,
            String departmentQuery,
            String categoryQuery,
            Long documentId,
            LocalDate fromDate,
            LocalDate toDate,
            Integer lastDays,
            DateField dateField,
            String keyword,
            int nextPage,
            int size
    ) {
    }

    /**
     * DTO phản hồi đầy đủ theo chuẩn yêu cầu III.4.
     */
    public record InventoryQueryResponse(
            String intent,
            String scope,
            Map<String, Object> filters,
            long total,
            List<InventoryDocumentItem> items,
            int page,
            int size,
            boolean hasNext,
            StatusBreakdown statusBreakdown,
            String queriedAt,
            String answer,
            String sessionId,
            PaginationQuery nextPageQuery
    ) {
        public InventoryQueryResponse withSessionId(String newSessionId) {
            return new InventoryQueryResponse(
                    intent, scope, filters, total, items, page, size, hasNext,
                    statusBreakdown, queriedAt, answer, newSessionId, nextPageQuery
            );
        }
    }
}
