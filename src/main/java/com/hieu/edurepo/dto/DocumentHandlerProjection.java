package com.hieu.edurepo.dto;

/**
 * Projection DTO ánh xạ tài liệu với người xử lý kiểm duyệt gần nhất.
 */
public record DocumentHandlerProjection(
        Long documentId,
        String handlerFullName,
        String handlerEmail
) {
    public String displayName() {
        if (handlerFullName != null && !handlerFullName.isBlank()) {
            return handlerFullName.trim();
        }
        if (handlerEmail != null && !handlerEmail.isBlank()) {
            return handlerEmail.trim();
        }
        return null;
    }
}
