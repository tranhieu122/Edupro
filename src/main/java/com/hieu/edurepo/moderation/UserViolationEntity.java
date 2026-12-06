package com.hieu.edurepo.moderation;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "user_violations")
public class UserViolationEntity {

    @Id
    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "violation_count", nullable = false)
    private int violationCount;

    @Column(name = "active_risk_points", nullable = false)
    private int activeRiskPoints;

    @Column(name = "last_violation_at")
    private LocalDateTime lastViolationAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    public UserViolationEntity() {}
    public UserViolationEntity(Long userId) { this.userId = userId; this.updatedAt = LocalDateTime.now(); }

    @PrePersist @PreUpdate void touch() { updatedAt = LocalDateTime.now(); }

    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public int getViolationCount() { return violationCount; }
    public void setViolationCount(int violationCount) { this.violationCount = violationCount; }
    public int getActiveRiskPoints() { return activeRiskPoints; }
    public void setActiveRiskPoints(int activeRiskPoints) { this.activeRiskPoints = activeRiskPoints; }
    public LocalDateTime getLastViolationAt() { return lastViolationAt; }
    public void setLastViolationAt(LocalDateTime lastViolationAt) { this.lastViolationAt = lastViolationAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
}
