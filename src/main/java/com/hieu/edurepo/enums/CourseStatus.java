package com.hieu.edurepo.enums;

/**
 * Trạng thái của khóa học trong hệ thống EduRepo.
 */
public enum CourseStatus {
    DRAFT("Bản nháp"),
    PUBLISHED("Đã xuất bản"),
    ARCHIVED("Đã lưu trữ");

    private final String displayName;

    CourseStatus(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }
}
