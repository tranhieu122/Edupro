package com.hieu.edurepo.dto;

import java.util.List;

/**
 * Phản hồi JSON của API thống kê và xếp hạng học liệu.
 */
public record DocumentRankingResponseDto(
        String type,
        String period,
        String periodLabel,
        int limit,
        int minReviews,
        String timezone,
        String rangeStart,
        String rangeEnd,
        String generatedAt,
        List<DocumentRankingItemDto> items
) {
}
