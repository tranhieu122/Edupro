package com.hieu.edurepo.moderation;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "user_restrictions")
public class UserRestrictionEntity {

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "feature_scope", nullable = false, length = 24)
    private String featureScope = "ALL";

    @Column(length = 255)
    private String reason;

    @Column(name = "restricted_until", nullable = false)
    private LocalDateTime restrictedUntil;

    @Column(nullable = false)
    private boolean active = true;

    @Column(name = "lifted_by_admin_id")
    private Long liftedByAdminId;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @PrePersist void prePersist() { if (createdAt == null) createdAt = LocalDateTime.now(); }

    public boolean isEffectiveAt(LocalDateTime now) {
        return active && restrictedUntil != null && restrictedUntil.isAfter(now);
    }

    public Long getId() { return id; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public String getFeatureScope() { return featureScope; }
    public void setFeatureScope(String featureScope) { this.featureScope = featureScope; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
    public LocalDateTime getRestrictedUntil() { return restrictedUntil; }
    public void setRestrictedUntil(LocalDateTime restrictedUntil) { this.restrictedUntil = restrictedUntil; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
    public Long getLiftedByAdminId() { return liftedByAdminId; }
    public void setLiftedByAdminId(Long liftedByAdminId) { this.liftedByAdminId = liftedByAdminId; }
    public LocalDateTime getCreatedAt() { return createdAt; }
}
