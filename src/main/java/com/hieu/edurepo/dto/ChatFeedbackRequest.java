package com.hieu.edurepo.dto;

import com.hieu.edurepo.enums.FeedbackRating;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * DTO tiếp nhận đánh giá phản hồi (Thumbs Up / Down) từ giao diện người dùng đối với câu trả lời của trợ lý EduBot.
 *
 * @param messageId Chuỗi định danh duy nhất của tin nhắn AI cần phản hồi (bắt buộc)
 * @param rating Mức độ hài lòng: UP (hữu ích) hoặc DOWN (không hữu ích / sai lệch)
 * @param reason Lý do ngắn gọn chọn đánh giá tiêu cực (ví dụ: SAI_THONG_TIN, TRICH_DAN_SAI,...)
 * @param comment Nhận xét chi tiết bổ sung từ người dùng nhằm cải thiện mô hình RAG
 */
public record ChatFeedbackRequest(
        @NotBlank(message = "Mã tin nhắn không được để trống")
        String messageId,

        @NotNull(message = "Đánh giá không được để trống (UP hoặc DOWN)")
        FeedbackRating rating,

        String reason,
        String comment
) {
}
