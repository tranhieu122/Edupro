package com.hieu.edurepo.dto;

import com.hieu.edurepo.enums.AuditActionGroup;

public record AuditGroupMetric(AuditActionGroup group, long count) {
    public String label() { return group.getLabel(); }
}
