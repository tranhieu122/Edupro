package com.hieu.edurepo.moderation;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "moderation_events")
public class ModerationEventEntity {

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id")
    private Long userId;

    @Column(name = "content_type", nullable = false, length = 32)
    private String contentType;

    @Column(name = "target_id")
    private Long targetId;

    @Column(name = "violation_type", nullable = false, length = 32)
    private String violationType = "NONE";

    @Column(name = "risk_score", nullable = false)
    private int riskScore;

    @Column(nullable = false, length = 24)
    private String decision;

    @Column(name = "reason_code", length = 64)
    private String reasonCode;

    @Column(name = "reason_summary", length = 255)
    private String reasonSummary;

    @Column(name = "content_hash", length = 64)
    private String contentHash;

    @Column(name = "content_excerpt", length = 240)
    private String contentExcerpt;

    @Column(name = "policy_version", nullable = false, length = 24)
    private String policyVersion = "v1";

    @Column(name = "restored_by_admin", nullable = false)
    private boolean restoredByAdmin = false;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @PrePersist void prePersist() { if (createdAt == null) createdAt = LocalDateTime.now(); }

    public Long getId() { return id; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public String getContentType() { return contentType; }
    public void setContentType(String contentType) { this.contentType = contentType; }
    public Long getTargetId() { return targetId; }
    public void setTargetId(Long targetId) { this.targetId = targetId; }
    public String getViolationType() { return violationType; }
    public void setViolationType(String violationType) { this.violationType = violationType; }
    public int getRiskScore() { return riskScore; }
    public void setRiskScore(int riskScore) { this.riskScore = riskScore; }
    public String getDecision() { return decision; }
    public void setDecision(String decision) { this.decision = decision; }
    public String getReasonCode() { return reasonCode; }
    public void setReasonCode(String reasonCode) { this.reasonCode = reasonCode; }
    public String getReasonSummary() { return reasonSummary; }
    public void setReasonSummary(String reasonSummary) { this.reasonSummary = reasonSummary; }
    public String getContentHash() { return contentHash; }
    public void setContentHash(String contentHash) { this.contentHash = contentHash; }
    public String getContentExcerpt() { return contentExcerpt; }
    public void setContentExcerpt(String contentExcerpt) { this.contentExcerpt = contentExcerpt; }
    public String getPolicyVersion() { return policyVersion; }
    public void setPolicyVersion(String policyVersion) { this.policyVersion = policyVersion; }
    public boolean isRestoredByAdmin() { return restoredByAdmin; }
    public void setRestoredByAdmin(boolean restoredByAdmin) { this.restoredByAdmin = restoredByAdmin; }
    public LocalDateTime getCreatedAt() { return createdAt; }
}
