package com.hieu.edurepo.moderation;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "moderation_keywords")
public class ModerationKeywordEntity {

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 120)
    private String term;

    @Column(name = "normalized_term", nullable = false, length = 120)
    private String normalizedTerm;

    @Column(nullable = false, length = 32)
    private String category = "PROFANITY";

    @Column(nullable = false, length = 24)
    private String severity = "HIGH";

    @Column(name = "is_regex", nullable = false)
    private boolean regex = false;

    @Column(nullable = false)
    private boolean active = true;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist void prePersist() { LocalDateTime n = LocalDateTime.now(); if (createdAt == null) createdAt = n; updatedAt = n; }
    @PreUpdate void preUpdate() { updatedAt = LocalDateTime.now(); }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getTerm() { return term; }
    public void setTerm(String term) { this.term = term; }
    public String getNormalizedTerm() { return normalizedTerm; }
    public void setNormalizedTerm(String normalizedTerm) { this.normalizedTerm = normalizedTerm; }
    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }
    public String getSeverity() { return severity; }
    public void setSeverity(String severity) { this.severity = severity; }
    public boolean isRegex() { return regex; }
    public void setRegex(boolean regex) { this.regex = regex; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
}
