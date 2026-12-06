package com.hieu.edurepo.assistant.mentor.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "mentor_learning_roadmaps")
public class LearningRoadmapEntity {

    public static final String STATUS_DRAFT = "DRAFT";
    public static final String STATUS_ACTIVE = "ACTIVE";
    public static final String STATUS_PAUSED = "PAUSED";
    public static final String STATUS_COMPLETED = "COMPLETED";
    public static final String STATUS_ARCHIVED = "ARCHIVED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "title", nullable = false, length = 255)
    private String title;

    @Column(name = "target_goal", nullable = false, length = 400)
    private String targetGoal;

    @Column(name = "career_track", length = 160)
    private String careerTrack;

    @Column(name = "major", length = 160)
    private String major;

    @Column(name = "hours_per_week", nullable = false)
    private int hoursPerWeek = 6;

    @Column(name = "estimated_weeks", nullable = false)
    private int estimatedWeeks = 8;

    @Column(name = "estimated_total_hours", nullable = false)
    private int estimatedTotalHours = 48;

    @Column(name = "status", nullable = false, length = 24)
    private String status = STATUS_ACTIVE;

    @Column(name = "version", nullable = false)
    private int version = 1;

    @Column(name = "current_phase_order", nullable = false)
    private int currentPhaseOrder = 1;

    @Column(name = "current_task_id")
    private Long currentTaskId;

    @Column(name = "progress_percent", nullable = false)
    private int progressPercent = 0;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    void prePersist() {
        LocalDateTime now = LocalDateTime.now();
        if (createdAt == null) createdAt = now;
        if (updatedAt == null) updatedAt = now;
    }

    @PreUpdate
    void preUpdate() {
        updatedAt = LocalDateTime.now();
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getTargetGoal() { return targetGoal; }
    public void setTargetGoal(String targetGoal) { this.targetGoal = targetGoal; }
    public String getCareerTrack() { return careerTrack; }
    public void setCareerTrack(String careerTrack) { this.careerTrack = careerTrack; }
    public String getMajor() { return major; }
    public void setMajor(String major) { this.major = major; }
    public int getHoursPerWeek() { return hoursPerWeek; }
    public void setHoursPerWeek(int hoursPerWeek) { this.hoursPerWeek = Math.max(1, Math.min(80, hoursPerWeek)); }
    public int getEstimatedWeeks() { return estimatedWeeks; }
    public void setEstimatedWeeks(int estimatedWeeks) { this.estimatedWeeks = Math.max(1, estimatedWeeks); }
    public int getEstimatedTotalHours() { return estimatedTotalHours; }
    public void setEstimatedTotalHours(int estimatedTotalHours) { this.estimatedTotalHours = Math.max(1, estimatedTotalHours); }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public int getVersion() { return version; }
    public void setVersion(int version) { this.version = version; }
    public int getCurrentPhaseOrder() { return currentPhaseOrder; }
    public void setCurrentPhaseOrder(int currentPhaseOrder) { this.currentPhaseOrder = currentPhaseOrder; }
    public Long getCurrentTaskId() { return currentTaskId; }
    public void setCurrentTaskId(Long currentTaskId) { this.currentTaskId = currentTaskId; }
    public int getProgressPercent() { return progressPercent; }
    public void setProgressPercent(int progressPercent) { this.progressPercent = Math.max(0, Math.min(100, progressPercent)); }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
