package com.hieu.edurepo.dto;

import jakarta.validation.constraints.Size;

/**
 * DTO tiếp nhận yêu cầu khởi tạo phiên trò chuyện mới với trợ lý AI EduBot.
 *
 * @param title Tiêu đề tùy chỉnh của phiên trò chuyện (tối đa 255 ký tự, tự động tạo nếu null)
 * @param scopeType Phạm vi hội thoại: GLOBAL (toàn thư viện) hoặc DOCUMENT (tài liệu chuyên biệt)
 * @param scopedDocumentId ID tài liệu cần neo phạm vi trả lời (nếu scopeType == DOCUMENT)
 * @param initialQuestion Câu hỏi đầu tiên của người dùng gửi kèm để bot trả lời ngay khi mở phiên
 */
public record CreateChatSessionRequest(
        @Size(max = 255, message = "Tiêu đề không được vượt quá 255 ký tự")
        String title,
        String scopeType,
        Long scopedDocumentId,
        String initialQuestion
) {}
