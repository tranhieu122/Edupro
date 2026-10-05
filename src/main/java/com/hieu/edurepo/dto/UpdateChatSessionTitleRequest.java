package com.hieu.edurepo.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Request đổi tên tiêu đề phiên trò chuyện EduBot từ giao diện người dùng.
 *
 * @param title Tiêu đề mới của phiên hội thoại (bắt buộc, tối đa 255 ký tự)
 */
public record UpdateChatSessionTitleRequest(
        @NotBlank(message = "Tiêu đề không được để trống")
        @Size(max = 255, message = "Tiêu đề không được vượt quá 255 ký tự")
        String title
) {}
