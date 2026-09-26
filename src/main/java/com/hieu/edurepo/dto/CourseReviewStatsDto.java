package com.hieu.edurepo.dto;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * DTO thống kê phân bố đánh giá (1-5 sao) của khóa học.
 */
public class CourseReviewStatsDto {

    private double averageRating = 5.0;
    private long totalReviews = 0;
    private Map<Integer, Long> countByStar = new LinkedHashMap<>();
    private Map<Integer, Integer> percentByStar = new LinkedHashMap<>();
    private Map<Integer, String> percentFormattedByStar = new LinkedHashMap<>();

    public CourseReviewStatsDto() {
        for (int i = 5; i >= 1; i--) {
            countByStar.put(i, 0L);
            percentByStar.put(i, 0);
            percentFormattedByStar.put(i, "0,00%");
        }
    }

    public void calculatePercentages() {
        if (totalReviews <= 0) {
            for (int i = 5; i >= 1; i--) {
                percentByStar.put(i, 0);
                percentFormattedByStar.put(i, "0,00%");
            }
            return;
        }
        for (int i = 5; i >= 1; i--) {
            long count = countByStar.getOrDefault(i, 0L);
            double pct = ((double) count / totalReviews) * 100.0;
            percentByStar.put(i, (int) Math.round(pct));
            percentFormattedByStar.put(i, String.format(java.util.Locale.GERMAN, "%.2f%%", pct));
        }
    }

    public double getAverageRating() { return averageRating; }
    public void setAverageRating(double averageRating) { this.averageRating = averageRating; }

    public long getTotalReviews() { return totalReviews; }
    public void setTotalReviews(long totalReviews) { this.totalReviews = totalReviews; }

    public Map<Integer, Long> getCountByStar() { return countByStar; }
    public void setCountByStar(Map<Integer, Long> countByStar) { this.countByStar = countByStar; }

    public Map<Integer, Integer> getPercentByStar() { return percentByStar; }
    public void setPercentByStar(Map<Integer, Integer> percentByStar) { this.percentByStar = percentByStar; }

    public Map<Integer, String> getPercentFormattedByStar() { return percentFormattedByStar; }
    public void setPercentFormattedByStar(Map<Integer, String> percentFormattedByStar) { this.percentFormattedByStar = percentFormattedByStar; }
}
