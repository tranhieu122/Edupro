package com.hieu.edurepo.assistant.mentor.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "mentor_learning_profiles")
public class UserLearningProfileEntity {

    public static final String GOAL_UNSET = "UNSET";
    public static final String GOAL_EXPLORING = "EXPLORING";
    public static final String GOAL_CONFIRMED = "CONFIRMED";

    @Id
    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "major", length = 160)
    private String major;

    @Column(name = "academic_year", length = 64)
    private String academicYear;

    @Column(name = "career_goal", length = 200)
    private String careerGoal;

    @Column(name = "career_goal_status", nullable = false, length = 24)
    private String careerGoalStatus = GOAL_UNSET;

    @Column(name = "hours_per_week", nullable = false)
    private int hoursPerWeek = 6;

    @Column(name = "learning_style", nullable = false, length = 64)
    private String learningStyle = "BALANCED";

    @Column(name = "current_focus_topic", length = 160)
    private String currentFocusTopic;

    @Column(name = "memory_version", nullable = false)
    private long memoryVersion = 1L;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    public UserLearningProfileEntity() {}

    public UserLearningProfileEntity(Long userId) {
        this.userId = userId;
        this.updatedAt = LocalDateTime.now();
    }

    @PrePersist
    @PreUpdate
    void touch() {
        updatedAt = LocalDateTime.now();
        if (careerGoalStatus == null) careerGoalStatus = GOAL_UNSET;
        if (learningStyle == null) learningStyle = "BALANCED";
        if (hoursPerWeek <= 0) hoursPerWeek = 6;
    }

    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public String getMajor() { return major; }
    public void setMajor(String major) { this.major = major; }
    public String getAcademicYear() { return academicYear; }
    public void setAcademicYear(String academicYear) { this.academicYear = academicYear; }
    public String getCareerGoal() { return careerGoal; }
    public void setCareerGoal(String careerGoal) { this.careerGoal = careerGoal; }
    public String getCareerGoalStatus() { return careerGoalStatus; }
    public void setCareerGoalStatus(String careerGoalStatus) { this.careerGoalStatus = careerGoalStatus; }
    public int getHoursPerWeek() { return hoursPerWeek; }
    public void setHoursPerWeek(int hoursPerWeek) { this.hoursPerWeek = Math.max(1, Math.min(80, hoursPerWeek)); }
    public String getLearningStyle() { return learningStyle; }
    public void setLearningStyle(String learningStyle) { this.learningStyle = learningStyle; }
    public String getCurrentFocusTopic() { return currentFocusTopic; }
    public void setCurrentFocusTopic(String currentFocusTopic) { this.currentFocusTopic = currentFocusTopic; }
    public long getMemoryVersion() { return memoryVersion; }
    public void setMemoryVersion(long memoryVersion) { this.memoryVersion = memoryVersion; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
