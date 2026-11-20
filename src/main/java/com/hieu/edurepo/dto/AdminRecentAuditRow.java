package com.hieu.edurepo.dto;

import com.hieu.edurepo.enums.AuditAction;
import com.hieu.edurepo.enums.AuditResult;
import com.hieu.edurepo.enums.AuditTargetType;

import java.time.LocalDateTime;

/**
 * Projection DTO cho bảng "Hoạt động quản trị gần đây" trên Admin Dashboard.
 */
public record AdminRecentAuditRow(
        Long id,
        LocalDateTime occurredAt,
        String actorName,
        String actorIdentifier,
        String actorRoles,
        AuditAction action,
        AuditTargetType targetType,
        Long targetId,
        String targetName,
        AuditResult result
) {
    public String displayActor() {
        if (actorName != null && !actorName.isBlank()) {
            return actorName.trim();
        }
        if (actorIdentifier != null && !actorIdentifier.isBlank()) {
            return actorIdentifier.trim();
        }
        return "Hệ thống/Khách";
    }

    public String displayTargetLabel() {
        return targetType != null ? targetType.getLabel() : "Hệ thống";
    }

    public String displayTargetDetail() {
        if (targetName != null && !targetName.isBlank()) {
            return targetName.trim();
        }
        if (targetId != null) {
            return "ID #" + targetId;
        }
        return null;
    }
}
