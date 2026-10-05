package com.hieu.edurepo.dto;

/**
 * Bản ghi DTO chứa tổng hợp điểm số đánh giá phục vụ hiển thị trên thẻ học liệu.
 *
 * @param averageRating Điểm đánh giá trung bình từ 1.0 đến 5.0
 * @param reviewCount Tổng số lượt đánh giá từ người dùng
 */
public record DocumentReviewSummary(double averageRating, long reviewCount) {

    /**
     * Tạo một đối tượng tóm tắt rỗng mặc định khi tài liệu chưa có lượt đánh giá nào.
     * @return đối tượng DocumentReviewSummary với rating=0 và count=0
     */
    public static DocumentReviewSummary empty() { return new DocumentReviewSummary(0, 0); }
}
