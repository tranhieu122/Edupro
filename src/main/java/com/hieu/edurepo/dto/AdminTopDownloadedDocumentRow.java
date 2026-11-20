package com.hieu.edurepo.dto;

import java.time.LocalDateTime;

/**
 * Projection DTO cho bảng "Tài liệu có lượt tải cao nhất" trên Admin Dashboard.
 */
public record AdminTopDownloadedDocumentRow(
        Long id,
        String title,
        String categoryName,
        long viewCount,
        long downloadCount,
        LocalDateTime publishedAt
) {
    public String displayCategory() {
        return categoryName != null && !categoryName.isBlank() ? categoryName.trim() : "Chưa phân loại";
    }
}
