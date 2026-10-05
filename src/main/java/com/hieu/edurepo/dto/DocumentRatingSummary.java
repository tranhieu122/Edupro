package com.hieu.edurepo.dto;

/**
 * Bản ghi DTO tóm tắt điểm đánh giá sao và tổng số lượt đánh giá của tài liệu.
 *
 * @param documentId ID của tài liệu được đánh giá
 * @param averageRating Điểm đánh giá trung bình từ 1.0 đến 5.0
 * @param reviewCount Tổng số lượng lượt nhận xét/đánh giá
 */
public record DocumentRatingSummary(Long documentId, double averageRating, long reviewCount) {
}
