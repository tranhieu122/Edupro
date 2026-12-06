package com.hieu.edurepo.dto;

/** Một phần của biểu đồ danh mục trong thư viện cá nhân. */
public record LibraryCategorySlice(String label, long count, double share, double offset, String color) {
}
