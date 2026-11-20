package com.hieu.edurepo.dto;

import com.hieu.edurepo.enums.DocumentStatus;

import java.time.LocalDateTime;

/**
 * Projection DTO cho bảng "Tài liệu đang chờ duyệt" trên Admin Dashboard.
 */
public record AdminPendingDocumentRow(
        Long id,
        String title,
        String submitterFullName,
        String submitterEmail,
        String categoryName,
        DocumentStatus status,
        LocalDateTime submittedAt,
        LocalDateTime createdAt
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

    public LocalDateTime displaySubmittedAt() {
        return submittedAt != null ? submittedAt : createdAt;
    }
}
