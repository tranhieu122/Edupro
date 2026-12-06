package com.hieu.edurepo.assistant.dto;

import com.hieu.edurepo.assistant.model.RoutingResult.CatalogSortType;

/**
 * Request tìm kiếm tài liệu từ kho học liệu (MySQL).
 */
public record DocumentSearchRequest(
        String keyword,
        CatalogSortType sortType,
        Integer limit,
        Long categoryId,
        String department
) {
    public DocumentSearchRequest withKeyword(String newKeyword) {
        return new DocumentSearchRequest(newKeyword, sortType, limit, categoryId, department);
    }
}

