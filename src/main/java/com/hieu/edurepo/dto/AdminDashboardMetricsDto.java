package com.hieu.edurepo.dto;

import java.util.List;

/**
 * Dữ liệu thống kê các chỉ số KPI chính và chuỗi xu hướng 6 tháng trên trang quản trị.
 */
public record AdminDashboardMetricsDto(
        String period,
        String periodLabel,
        String rangeDescription,
        String viewsSubtitle,
        String downloadsSubtitle,
        String reviewsSubtitle,
        long userCount,
        long documentCount,
        long pendingCount,
        long publishedCount,
        long rejectedCount,
        long totalViews,
        long totalDownloads,
        long totalReviews,
        double averageRating,
        List<MonthlyTrendPoint> monthlyTrend
) {
    public record MonthlyTrendPoint(String label, long views, long downloads) {}

    public AdminDashboardMetricsDto(
            String period,
            String periodLabel,
            String rangeDescription,
            String viewsSubtitle,
            String downloadsSubtitle,
            long userCount,
            long documentCount,
            long pendingCount,
            long publishedCount,
            long rejectedCount,
            long totalViews,
            long totalDownloads) {
        this(period, periodLabel, rangeDescription, viewsSubtitle, downloadsSubtitle,
                "Tổng đánh giá học liệu", userCount, documentCount, pendingCount,
                publishedCount, rejectedCount, totalViews, totalDownloads, 0L, 0.0, List.of());
    }
}
