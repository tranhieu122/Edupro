package com.hieu.edurepo.dto;

import java.time.LocalDateTime;

/**
 * Projection gọn cho truy vấn GROUP BY lượt xem và lượt tải tài liệu không phát sinh N+1 query.
 */
public record DocumentEventRankingProjection(
        Long documentId,
        String title,
        String categoryName,
        String authorName,
        String creatorFullName,
        LocalDateTime publishedAt,
        long eventCount
) {
    public String resolvedAuthor() {
        if (authorName != null && !authorName.isBlank()) {
            return authorName.trim();
        }
        if (creatorFullName != null && !creatorFullName.isBlank()) {
            return creatorFullName.trim();
        }
        return "EduRepo";
    }

    public String resolvedCategory() {
        if (categoryName != null && !categoryName.isBlank()) {
            return categoryName.trim();
        }
        return "Chưa phân loại";
    }
}
