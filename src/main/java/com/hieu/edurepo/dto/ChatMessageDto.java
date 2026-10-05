package com.hieu.edurepo.dto;

import java.time.LocalDateTime;
import java.util.List;

/**
 * DTO chứa thông tin tin nhắn trong phiên trò chuyện EduBot, bao gồm metadata nguồn trích dẫn đầy đủ.
 *
 * @param id ID định danh duy nhất của tin nhắn trong cơ sở dữ liệu
 * @param sessionId ID của phiên trò chuyện chứa tin nhắn này
 * @param senderType Loại người gửi: USER, BOT, hoặc SYSTEM
 * @param content Nội dung văn bản của tin nhắn (hỗ trợ Markdown)
 * @param citations Danh sách các tài liệu / đoạn văn bản trích dẫn làm căn cứ sinh câu trả lời
 * @param feedbackRating Đánh giá của người dùng cho tin nhắn (1: Thích/Hữu ích, -1: Không thích, null: Chưa đánh giá)
 * @param clientMessageId Mã định danh phía frontend gửi lên để đối soát và chống trùng lặp
 * @param createdAt Thời điểm tin nhắn được gửi
 */
public record ChatMessageDto(
        Long id,
        Long sessionId,
        String senderType,
        String content,
        List<RagSource> citations,
        Integer feedbackRating,
        String clientMessageId,
        LocalDateTime createdAt
) {}
