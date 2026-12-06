package com.hieu.edurepo.moderation;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "moderation_whitelist")
public class ModerationWhitelistEntity {

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 120)
    private String term;

    @Column(name = "normalized_term", nullable = false, unique = true, length = 120)
    private String normalizedTerm;

    @Column(name = "domain_note", length = 200)
    private String domainNote;

    @Column(nullable = false)
    private boolean active = true;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @PrePersist void prePersist() { if (createdAt == null) createdAt = LocalDateTime.now(); }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getTerm() { return term; }
    public void setTerm(String term) { this.term = term; }
    public String getNormalizedTerm() { return normalizedTerm; }
    public void setNormalizedTerm(String normalizedTerm) { this.normalizedTerm = normalizedTerm; }
    public String getDomainNote() { return domainNote; }
    public void setDomainNote(String domainNote) { this.domainNote = domainNote; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
    public LocalDateTime getCreatedAt() { return createdAt; }
}
