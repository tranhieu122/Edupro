package com.hieu.edurepo.dto;

import java.util.List;

/**
 * DTO tổng hợp dữ liệu bảng điều khiển cá nhân của người dùng (User Dashboard),
 * bao gồm chỉ số KPI theo kỳ lọc, biểu đồ xu hướng 7 ngày và phân bố chủ đề quan tâm.
 */
public record UserDashboardMetricsDto(
        String period,
        String periodLabel,
        String rangeDescription,
        long viewsCount,
        String viewsSubtitle,
        long downloadsCount,
        String downloadsSubtitle,
        long bookmarksCount,
        long collectionsCount,
        long reviewsCount,
        double averageRatingGiven,
        String reviewsSubtitle,
        long weeklyInteractions,
        List<ActivityPoint> activityTrend,
        List<CategoryCount> topCategories
) {
    public record ActivityPoint(String label, long views, long downloads) {}

    public record CategoryCount(String name, long count) {}
}
