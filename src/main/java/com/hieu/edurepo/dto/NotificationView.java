package com.hieu.edurepo.dto;

import com.hieu.edurepo.entity.Notification;
import com.hieu.edurepo.enums.NotificationLevel;
import com.hieu.edurepo.enums.NotificationType;

import java.time.LocalDateTime;

/**
 * DTO hiển thị chi tiết thông báo trên giao diện người dùng và trung tâm thông báo (Notification Bell).
 *
 * @param id ID của thông báo
 * @param title Tiêu đề thông báo
 * @param message Nội dung chi tiết thông báo
 * @param type Loại sự kiện (APPROVAL, REJECTION, FEEDBACK, SYSTEM,...)
 * @param documentId ID của tài liệu liên quan trực tiếp (nếu có)
 * @param read Trạng thái đã xem hay chưa
 * @param createdAt Thời điểm tạo thông báo
 * @param senderName Tên hiển thị của người gửi (hoặc "Hệ thống")
 * @param receiverName Tên người nhận thông báo
 * @param level Mức độ quan trọng (NORMAL, IMPORTANT, URGENT)
 * @param sendAt Thời điểm lập lịch phát hành
 * @param readAt Thời điểm người dùng đọc thông báo
 */
public record NotificationView(Long id, String title, String message, NotificationType type,
                               Long documentId, boolean read, LocalDateTime createdAt,
                               String senderName, String receiverName, NotificationLevel level,
                               LocalDateTime sendAt, LocalDateTime readAt) {

    /**
     * Chuyển đổi từ thực thể Notification sang DTO NotificationView.
     * @param notification thực thể cơ sở dữ liệu
     * @return đối tượng view đầy đủ thông tin
     */
    public static NotificationView from(Notification notification) {
        String senderName = notification.getSender() == null
                ? "Hệ thống"
                : displayName(notification.getSender().getFullName(), notification.getSender().getEmail());
        String receiverName = notification.getRecipient() == null
                ? ""
                : displayName(notification.getRecipient().getFullName(), notification.getRecipient().getEmail());
        return new NotificationView(notification.getId(), notification.getTitle(), notification.getMessage(),
                notification.getType(), notification.getDocumentId(), notification.isRead(), notification.getCreatedAt(),
                senderName, receiverName, notification.getLevel(), notification.getSendAt(), notification.getReadAt());
    }

    public String content() {
        return message;
    }

    public boolean readStatus() {
        return read;
    }

    private static String displayName(String fullName, String email) {
        return fullName == null || fullName.isBlank() ? email : fullName;
    }
}
