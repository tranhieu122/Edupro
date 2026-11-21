package com.hieu.edurepo.assistant.dto;

import java.util.List;

/**
 * Cấu trúc JSON phản hồi tiêu chuẩn cho catalog query / tìm kiếm tài liệu.
 */
public record DocumentSearchResponse(
        boolean success,
        String intent,
        String scope,
        String source,
        boolean llmCalled,
        String keyword,
        String message,
        List<DocumentCardDto> documents,
        int total
) {
    /** Constructor tương thích ngược với 6 tham số */
    public DocumentSearchResponse(boolean success, String intent, String source, String message, List<DocumentCardDto> documents, int total) {
        this(success, intent, "GLOBAL", source,
                "openai".equalsIgnoreCase(source),
                "", message, documents, total);
    }

    public static DocumentSearchResponse empty(String intent, String keyword) {
        String msg = (keyword != null && !keyword.isBlank())
                ? "Chưa tìm thấy tài liệu phù hợp với từ khóa “" + keyword + "”."
                : "Không tìm thấy tài liệu phù hợp trong kho học liệu EduRepo.";
        return new DocumentSearchResponse(true, intent != null ? intent : "CATALOG_SEARCH", "GLOBAL", "DATABASE", false, keyword != null ? keyword : "", msg, List.of(), 0);
    }

    public static DocumentSearchResponse success(String intent, String message, List<DocumentCardDto> docs) {
        List<DocumentCardDto> list = docs != null ? docs : List.of();
        return new DocumentSearchResponse(true, intent != null ? intent : "CATALOG_SEARCH", "GLOBAL", "DATABASE", false, "", message, list, list.size());
    }

    public static DocumentSearchResponse success(String intent, String keyword, String message, List<DocumentCardDto> docs) {
        List<DocumentCardDto> list = docs != null ? docs : List.of();
        return new DocumentSearchResponse(true, intent != null ? intent : "CATALOG_SEARCH", "GLOBAL", "DATABASE", false, keyword != null ? keyword : "", message, list, list.size());
    }
}
