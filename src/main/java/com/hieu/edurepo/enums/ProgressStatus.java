package com.hieu.edurepo.enums;

/**
 * Trạng thái tiến độ học một bài học cụ thể.
 */
public enum ProgressStatus {
    NOT_STARTED("Chưa học"),
    IN_PROGRESS("Đang học"),
    COMPLETED("Đã hoàn thành");

    private final String displayName;

    ProgressStatus(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }
}
