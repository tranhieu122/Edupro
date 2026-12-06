package com.hieu.edurepo.dto;

/**
 * Một mục xếp hạng học liệu trả về cho biểu đồ cột ngang trên giao diện.
 */
public record DocumentRankingItemDto(
        int rank,
        Long documentId,
        String title,
        String categoryName,
        String authorName,
        String detailUrl,
        double value,
        String formattedValue,
        Long viewCount,
        Long downloadCount,
        Double averageRating,
        Long reviewCount
) {
}
