package com.hieu.edurepo.dto;

import com.hieu.edurepo.enums.DocumentStatus;

import java.time.LocalDateTime;

/**
 * Projection DTO cho bảng "Tài liệu cần chỉnh sửa hoặc bị từ chối" trên Admin Dashboard.
 */
public record AdminAttentionDocumentRow(
        Long id,
        String title,
        String submitterFullName,
        String submitterEmail,
        DocumentStatus status,
        LocalDateTime updatedAt,
        String handlerName
) {
    public AdminAttentionDocumentRow(
            Long id,
            String title,
            String submitterFullName,
            String submitterEmail,
            DocumentStatus status,
            LocalDateTime updatedAt
    ) {
        this(id, title, submitterFullName, submitterEmail, status, updatedAt, null);
    }

    public AdminAttentionDocumentRow withHandlerName(String resolvedHandlerName) {
        return new AdminAttentionDocumentRow(
                id,
                title,
                submitterFullName,
                submitterEmail,
                status,
                updatedAt,
                resolvedHandlerName
        );
    }

    public String displaySubmitter() {
        if (submitterFullName != null && !submitterFullName.isBlank()) {
            return submitterFullName.trim();
        }
        if (submitterEmail != null && !submitterEmail.isBlank()) {
            return submitterEmail.trim();
        }
        return "Chưa xác định";
    }

    public String displayHandler() {
        return handlerName != null && !handlerName.isBlank() ? handlerName.trim() : "Chưa ghi nhận";
    }
}
