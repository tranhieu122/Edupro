package com.hieu.edurepo.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Biểu mẫu DTO tạo mới hoặc cập nhật thông tin bộ sưu tập tài liệu học tập cá nhân.
 * <p>
 * Cho phép người dùng gom nhóm các tài liệu yêu thích hoặc liên quan theo chủ đề riêng biệt.
 * </p>
 */
public class CollectionForm {

    /** Tên của bộ sưu tập (bắt buộc, tối đa 150 ký tự) */
    @NotBlank(message = "Tên bộ sưu tập không được để trống")
    @Size(max = 150, message = "Tên bộ sưu tập không được vượt quá 150 ký tự")
    private String name;

    /** Mô tả chi tiết mục đích hoặc chủ đề của bộ sưu tập (tối đa 500 ký tự) */
    @Size(max = 500, message = "Mô tả không được vượt quá 500 ký tự")
    private String description;

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
}
