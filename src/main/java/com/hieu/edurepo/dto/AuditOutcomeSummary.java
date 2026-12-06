package com.hieu.edurepo.dto;

/** Tổng hợp kết quả thực thi của các bản ghi kiểm toán khớp bộ lọc. */
public record AuditOutcomeSummary(long successCount, long failureCount) {
    public long total() {
        return successCount + failureCount;
    }

    public double successPercentage() {
        return total() == 0 ? 0 : successCount * 100.0 / total();
    }
}
