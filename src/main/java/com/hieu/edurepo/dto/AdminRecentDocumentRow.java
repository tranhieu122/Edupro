package com.hieu.edurepo.dto;

import com.hieu.edurepo.enums.DocumentStatus;

import java.time.LocalDateTime;

/**
 * Projection DTO cho bảng "Tài liệu vừa cập nhật gần đây" trên Admin Dashboard.
 */
public record AdminRecentDocumentRow(
        Long id,
        String title,
        String submitterFullName,
        String submitterEmail,
        String categoryName,
        DocumentStatus status,
        LocalDateTime updatedAt
) {
    public String displaySubmitter() {
        if (submitterFullName != null && !submitterFullName.isBlank()) {
            return submitterFullName.trim();
        }
        if (submitterEmail != null && !submitterEmail.isBlank()) {
            return submitterEmail.trim();
        }
        return "Chưa xác định";
    }

    public String displayCategory() {
        return categoryName != null && !categoryName.isBlank() ? categoryName.trim() : "Chưa phân loại";
    }
}
