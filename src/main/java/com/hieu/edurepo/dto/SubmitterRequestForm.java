package com.hieu.edurepo.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Biểu mẫu DTO xin cấp quyền tác giả đăng tải học liệu (Submitter Request).
 * <p>
 * Cho phép sinh viên / giảng viên gửi đề xuất lên Quản trị viên để được cấp quyền đăng tải tài liệu vào hệ thống.
 * </p>
 */
public class SubmitterRequestForm {

    /** Lý do và nguyện vọng xin cấp quyền nộp tài liệu (bắt buộc, tối đa 1000 ký tự) */
    @NotBlank(message = "Vui lòng nêu lý do bạn cần quyền nộp tài liệu")
    @Size(max = 1000, message = "Lý do không được vượt quá 1000 ký tự")
    private String reason;

    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
}
