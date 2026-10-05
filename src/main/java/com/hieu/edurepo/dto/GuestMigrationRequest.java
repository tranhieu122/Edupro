package com.hieu.edurepo.dto;

import java.util.List;

/**
 * Request chuyển giao và đồng bộ (migrate) các cuộc trò chuyện từ bộ nhớ khách (localStorage)
 * vào tài khoản người dùng chính thức ngay sau khi đăng nhập thành công.
 *
 * @param sessions Danh sách các phiên trò chuyện tạm thời đã thực hiện ở chế độ khách vãng lai
 */
public record GuestMigrationRequest(
        List<GuestSessionItem> sessions
) {
    /**
     * DTO đại diện cho một phiên trò chuyện ở chế độ khách.
     *
     * @param clientSessionId ID định danh phiên sinh ngẫu nhiên phía trình duyệt
     * @param title Tiêu đề phiên trò chuyện
     * @param scopeType Phạm vi ngữ cảnh (GLOBAL hoặc DOCUMENT)
     * @param scopedDocumentId ID tài liệu neo ngữ cảnh (nếu có)
     * @param messages Danh sách các tin nhắn đã trao đổi trong phiên
     */
    public record GuestSessionItem(
            String clientSessionId,
            String title,
            String scopeType,
            Long scopedDocumentId,
            List<GuestMessageItem> messages
    ) {}

    /**
     * DTO đại diện cho một tin nhắn ở chế độ khách cần đồng bộ lên server.
     *
     * @param senderType Người gửi (USER hoặc BOT)
     * @param content Nội dung tin nhắn
     * @param citations Danh sách nguồn trích dẫn
     * @param rating Đánh giá phản hồi đã chọn (nếu có)
     * @param clientMessageId ID tin nhắn phía client
     */
    public record GuestMessageItem(
            String senderType,
            String content,
            List<RagSource> citations,
            Integer rating,
            String clientMessageId
    ) {}
}
