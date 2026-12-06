package com.hieu.edurepo.dto;

import com.hieu.edurepo.enums.AuditAction;

public record AuditActionMetric(AuditAction action, long count) {
    public String label() { return action.getLabel(); }
}
