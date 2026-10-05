package com.hieu.edurepo.dto;

import java.time.LocalDateTime;

/**
 * DTO đại diện cho phiên trò chuyện EduBot trả về cho frontend hiển thị trên thanh bên (sidebar).
 *
 * @param id ID định danh duy nhất của phiên trò chuyện
 * @param title Tiêu đề tóm tắt của phiên trò chuyện
 * @param scopeType Phạm vi ngữ cảnh trò chuyện: GLOBAL (toàn hệ thống) hoặc DOCUMENT (tài liệu cụ thể)
 * @param scopedDocumentId ID tài liệu được đính kèm vào phiên chat (nếu có)
 * @param scopedDocumentTitle Tên tài liệu được đính kèm vào phiên chat (nếu có)
 * @param status Trạng thái phiên chat (ACTIVE, ARCHIVED,...)
 * @param createdAt Thời điểm tạo phiên chat
 * @param updatedAt Thời điểm gửi tin nhắn gần nhất
 * @param lastMessageSnippet Đoạn trích ngắn của tin nhắn cuối cùng để hiển thị preview
 */
public record ChatSessionDto(
        Long id,
        String title,
        String scopeType,
        Long scopedDocumentId,
        String scopedDocumentTitle,
        String status,
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        String lastMessageSnippet
) {}
