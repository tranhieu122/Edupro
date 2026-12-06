package com.hieu.edurepo.assistant.model;

/**
 * Các nhóm ý định câu hỏi của người dùng gửi tới EduRepo Chatbot.
 * Cho phép phân luồng chính xác giữa truy vấn database trực tiếp và RAG/LLM.
 */
public enum QueryIntent {
    // Nhóm tìm kiếm kho học liệu (MySQL Only - No LLM)
    CATALOG_QUERY,
    CATALOG_SEARCH,
    CATALOG_LATEST,
    CATALOG_MOST_VIEWED,
    CATALOG_MOST_DOWNLOADED,
    CATALOG_TOP_RATED,
    CATALOG_BEST,

    // Nhóm metadata tài liệu (MySQL Only - No LLM)
    DOCUMENT_METADATA_QUERY,
    DOCUMENT_METADATA,

    // Nhóm câu hỏi riêng về tài liệu đang mở
    DOCUMENT_SCOPED_QUESTION,

    // Nhóm FAQ hệ thống
    GENERAL_SYSTEM_QUERY,
    GENERAL_SYSTEM_QUESTION,

    // Nhóm trạng thái nghiệp vụ cá nhân (trạng thái duyệt tài liệu, đơn xin quyền đăng bài)
    USER_WORKFLOW_STATUS_QUERY,
    ADMIN_SYSTEM_QUERY,

    // Nhóm RAG đọc nội dung chuyên sâu
    RAG_CONTENT_QUERY,
    RAG_CONTENT_QUESTION,

    // Không xác định
    UNKNOWN_QUERY,
    UNKNOWN;

    public boolean isCatalog() {
        return this == CATALOG_QUERY
                || this == CATALOG_SEARCH
                || this == CATALOG_LATEST
                || this == CATALOG_MOST_VIEWED
                || this == CATALOG_MOST_DOWNLOADED
                || this == CATALOG_TOP_RATED
                || this == CATALOG_BEST;
    }

    public boolean isDocumentMetadata() {
        return this == DOCUMENT_METADATA_QUERY || this == DOCUMENT_METADATA;
    }

    public boolean isGeneralSystem() {
        return this == GENERAL_SYSTEM_QUERY || this == GENERAL_SYSTEM_QUESTION;
    }

    public boolean isUserWorkflowStatus() {
        return this == USER_WORKFLOW_STATUS_QUERY;
    }
}
