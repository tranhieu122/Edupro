package com.hieu.edurepo.dto;

import java.time.LocalDateTime;

/**
 * Projection gọn cho truy vấn GROUP BY điểm đánh giá trung bình và số lượt đánh giá không phát sinh N+1 query.
 */
public record DocumentRatingRankingProjection(
        Long documentId,
        String title,
        String categoryName,
        String authorName,
        String creatorFullName,
        LocalDateTime publishedAt,
        Double averageRating,
        long reviewCount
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
