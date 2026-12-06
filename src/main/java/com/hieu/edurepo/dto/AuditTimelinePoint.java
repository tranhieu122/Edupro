package com.hieu.edurepo.dto;

import java.time.LocalDate;

public record AuditTimelinePoint(LocalDate date, long success, long failure) {
    public long total() { return success + failure; }
}
