package com.hieu.edurepo.dto;

import com.hieu.edurepo.enums.NotificationLevel;
import com.hieu.edurepo.enums.NotificationTargetType;
import com.hieu.edurepo.enums.RoleName;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDateTime;

/**
 * Biểu mẫu DTO dùng cho Quản trị viên (Admin) soạn thảo và phát hành thông báo hệ thống.
 * <p>
 * Hỗ trợ cấu hình mức độ ưu tiên thông báo ({@link NotificationLevel}), phạm vi đối tượng nhận
 * ({@link NotificationTargetType} như toàn hệ thống, theo vai trò cụ thể hoặc gửi riêng cho một người dùng),
 * cùng cơ chế lập lịch gửi theo thời gian mong muốn.
 * </p>
 */
public class AdminNotificationForm {

    /** Tiêu đề ngắn gọn của thông báo hệ thống (bắt buộc, tối đa 180 ký tự) */
    @NotBlank(message = "Tiêu đề thông báo không được để trống")
    @Size(max = 180, message = "Tiêu đề không được vượt quá 180 ký tự")
    private String title;

    /** Nội dung chi tiết của thông báo (bắt buộc, tối đa 1000 ký tự) */
    @NotBlank(message = "Nội dung thông báo không được để trống")
    @Size(max = 1000, message = "Nội dung không được vượt quá 1000 ký tự")
    private String content;

    /** Loại phạm vi đối tượng nhận thông báo (ALL, ROLE, INDIVIDUAL) */
    @NotNull(message = "Vui lòng chọn đối tượng nhận")
    private NotificationTargetType targetType;

    /** Nhóm vai trò nhận thông báo khi {@code targetType == NotificationTargetType.ROLE} */
    private RoleName role;

    /** ID của người dùng nhận đích danh khi {@code targetType == NotificationTargetType.INDIVIDUAL} */
    private Long receiverId;

    /** Mức độ cảnh báo/nghiêm trọng của thông báo (NORMAL, IMPORTANT, URGENT) */
    @NotNull(message = "Vui lòng chọn mức độ thông báo")
    private NotificationLevel level = NotificationLevel.NORMAL;

    /** Thời điểm dự kiến phát hành thông báo (để trống nếu gửi ngay lập tức) */
    @DateTimeFormat(pattern = "yyyy-MM-dd'T'HH:mm")
    private LocalDateTime sendAt;

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
    }

    public NotificationTargetType getTargetType() {
        return targetType;
    }

    public void setTargetType(NotificationTargetType targetType) {
        this.targetType = targetType;
    }

    public RoleName getRole() {
        return role;
    }

    public void setRole(RoleName role) {
        this.role = role;
    }

    public Long getReceiverId() {
        return receiverId;
    }

    public void setReceiverId(Long receiverId) {
        this.receiverId = receiverId;
    }

    public NotificationLevel getLevel() {
        return level;
    }

    public void setLevel(NotificationLevel level) {
        this.level = level;
    }

    public LocalDateTime getSendAt() {
        return sendAt;
    }

    public void setSendAt(LocalDateTime sendAt) {
        this.sendAt = sendAt;
    }
}
