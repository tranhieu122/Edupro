package com.hieu.edurepo.assistant.mentor.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "mentor_user_skills")
public class UserSkillEntity {

    public static final String LEVEL_UNASSESSED = "UNASSESSED";
    public static final String LEVEL_NO_FOUNDATION = "NO_FOUNDATION";
    public static final String LEVEL_BEGINNER = "BEGINNER";
    public static final String LEVEL_INTERMEDIATE = "INTERMEDIATE";
    public static final String LEVEL_ADVANCED = "ADVANCED";

    public static final String SRC_SELF_REPORTED = "SELF_REPORTED";
    public static final String SRC_INFERRED = "INFERRED";
    public static final String SRC_QUIZ_VERIFIED = "QUIZ_VERIFIED";
    public static final String SRC_EXERCISE_VERIFIED = "EXERCISE_VERIFIED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "skill_key", nullable = false, length = 120)
    private String skillKey;

    @Column(name = "skill_name", nullable = false, length = 160)
    private String skillName;

    @Column(name = "level", nullable = false, length = 24)
    private String level = LEVEL_UNASSESSED;

    @Column(name = "evidence_source", nullable = false, length = 24)
    private String evidenceSource = SRC_INFERRED;

    @Column(name = "last_score")
    private Double lastScore;

    @Column(name = "needs_review", nullable = false)
    private boolean needsReview = false;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    @PreUpdate
    void touch() {
        updatedAt = LocalDateTime.now();
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public String getSkillKey() { return skillKey; }
    public void setSkillKey(String skillKey) { this.skillKey = skillKey; }
    public String getSkillName() { return skillName; }
    public void setSkillName(String skillName) { this.skillName = skillName; }
    public String getLevel() { return level; }
    public void setLevel(String level) { this.level = level; }
    public String getEvidenceSource() { return evidenceSource; }
    public void setEvidenceSource(String evidenceSource) { this.evidenceSource = evidenceSource; }
    public Double getLastScore() { return lastScore; }
    public void setLastScore(Double lastScore) { this.lastScore = lastScore; }
    public boolean isNeedsReview() { return needsReview; }
    public void setNeedsReview(boolean needsReview) { this.needsReview = needsReview; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
