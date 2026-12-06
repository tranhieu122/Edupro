package com.hieu.edurepo.moderation;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "moderation_policies")
public class ModerationPolicyEntity {

    @Id
    @Column(name = "policy_key", nullable = false, length = 80)
    private String policyKey;

    @Column(name = "policy_value", nullable = false, length = 120)
    private String policyValue;

    @Column(length = 255)
    private String description;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    public ModerationPolicyEntity() {}
    public ModerationPolicyEntity(String key, String value, String desc) {
        this.policyKey = key;
        this.policyValue = value;
        this.description = desc;
        this.updatedAt = LocalDateTime.now();
    }

    @PrePersist @PreUpdate void touch() { updatedAt = LocalDateTime.now(); }

    public String getPolicyKey() { return policyKey; }
    public void setPolicyKey(String policyKey) { this.policyKey = policyKey; }
    public String getPolicyValue() { return policyValue; }
    public void setPolicyValue(String policyValue) { this.policyValue = policyValue; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
}
