package com.hieu.edurepo.dto;

/**
 * Bản ghi DTO chứa cặp tên và số lượng thống kê phục vụ biểu đồ và phân nhóm.
 *
 * @param name Tên định danh của mục thống kê (ví dụ: tên khoa, tên danh mục, tên định dạng tệp)
 * @param count Số lượng tích lũy tương ứng
 */
public record NamedCount(String name, long count) {
}
