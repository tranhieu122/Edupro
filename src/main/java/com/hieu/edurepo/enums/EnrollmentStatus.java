package com.hieu.edurepo.enums;

/**
 * Trạng thái ghi danh / đăng ký khóa học của học viên.
 */
public enum EnrollmentStatus {
    ACTIVE("Đang học"),
    COMPLETED("Đã hoàn thành"),
    CANCELLED("Đã hủy");

    private final String displayName;

    EnrollmentStatus(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }
}
