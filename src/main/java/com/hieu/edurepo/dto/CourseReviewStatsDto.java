package com.hieu.edurepo.dto;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * DTO thống kê phân bố đánh giá (1-5 sao) của khóa học trực tuyến.
 * <p>
 * Lưu trữ điểm đánh giá trung bình, tổng số lượt nhận xét, số lượng theo từng mức sao
 * cùng tỷ lệ phần trăm tương ứng phục vụ render biểu đồ cột đánh giá chi tiết trên giao diện.
 * </p>
 */
public class CourseReviewStatsDto {

    /** Điểm đánh giá trung bình trên thang điểm 5.0 */
    private double averageRating = 5.0;

    /** Tổng số lượng đánh giá hợp lệ của khóa học */
    private long totalReviews = 0;

    /** Bản đồ lưu trữ số lượt đánh giá theo từng mức sao (từ 1 đến 5 sao) */
    private Map<Integer, Long> countByStar = new LinkedHashMap<>();

    /** Bản đồ lưu trữ tỷ lệ phần trăm (số nguyên 0-100) theo từng mức sao */
    private Map<Integer, Integer> percentByStar = new LinkedHashMap<>();

    /** Bản đồ lưu trữ chuỗi phần trăm định dạng chuẩn (ví dụ: "85,50%") theo từng mức sao */
    private Map<Integer, String> percentFormattedByStar = new LinkedHashMap<>();

    /**
     * Khởi tạo đối tượng thống kê với các mức sao khởi tạo ban đầu bằng 0.
     */
    public CourseReviewStatsDto() {
        for (int i = 5; i >= 1; i--) {
            countByStar.put(i, 0L);
            percentByStar.put(i, 0);
            percentFormattedByStar.put(i, "0,00%");
        }
    }

    /**
     * Tính toán lại tỷ lệ phần trăm cho từng mức sao dựa trên tổng số lượt đánh giá hiện tại.
     */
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
