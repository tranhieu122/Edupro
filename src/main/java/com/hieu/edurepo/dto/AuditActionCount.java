package com.hieu.edurepo.dto;

/** Một cột trong biểu đồ hành động của nhật ký hệ thống. */
public record AuditActionCount(String label, long count, double percentage, boolean aggregate) {
    public AuditActionCount(String label, long count, double percentage) {
        this(label, count, percentage, false);
    }
}
