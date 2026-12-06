package com.hieu.edurepo.assistant.mentor.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "mentor_learning_tasks")
public class LearningTaskEntity {

    public static final String STATUS_NOT_STARTED = "NOT_STARTED";
    public static final String STATUS_IN_PROGRESS = "IN_PROGRESS";
    public static final String STATUS_COMPLETED = "COMPLETED";
    public static final String STATUS_NEEDS_REVIEW = "NEEDS_REVIEW";
    public static final String STATUS_PAUSED = "PAUSED";
    public static final String STATUS_QUIZ_PASSED = "QUIZ_PASSED";

    public static final String TYPE_LESSON = "LESSON";
    public static final String TYPE_EXERCISE = "EXERCISE";
    public static final String TYPE_QUIZ = "QUIZ";
    public static final String TYPE_PROJECT = "PROJECT";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "roadmap_id", nullable = false)
    private Long roadmapId;

    @Column(name = "phase_id", nullable = false)
    private Long phaseId;

    @Column(name = "task_order", nullable = false)
    private int taskOrder;

    @Column(name = "week_number", nullable = false)
    private int weekNumber = 1;

    @Column(name = "title", nullable = false, length = 255)
    private String title;

    @Column(name = "objective", length = 600)
    private String objective;

    @Column(name = "task_type", nullable = false, length = 24)
    private String taskType = TYPE_LESSON;

    @Column(name = "status", nullable = false, length = 24)
    private String status = STATUS_NOT_STARTED;

    @Column(name = "estimated_hours", nullable = false)
    private int estimatedHours = 2;

    @Column(name = "quiz_score")
    private Double quizScore;

    @Column(name = "resources_json", columnDefinition = "TEXT")
    private String resourcesJson;

    @Column(name = "notes", columnDefinition = "TEXT")
    private String notes;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    @PreUpdate
    void touch() {
        updatedAt = LocalDateTime.now();
    }

    public boolean isDone() {
        return STATUS_COMPLETED.equals(status) || STATUS_QUIZ_PASSED.equals(status);
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getRoadmapId() { return roadmapId; }
    public void setRoadmapId(Long roadmapId) { this.roadmapId = roadmapId; }
    public Long getPhaseId() { return phaseId; }
    public void setPhaseId(Long phaseId) { this.phaseId = phaseId; }
    public int getTaskOrder() { return taskOrder; }
    public void setTaskOrder(int taskOrder) { this.taskOrder = taskOrder; }
    public int getWeekNumber() { return weekNumber; }
    public void setWeekNumber(int weekNumber) { this.weekNumber = Math.max(1, weekNumber); }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getObjective() { return objective; }
    public void setObjective(String objective) { this.objective = objective; }
    public String getTaskType() { return taskType; }
    public void setTaskType(String taskType) { this.taskType = taskType; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public int getEstimatedHours() { return estimatedHours; }
    public void setEstimatedHours(int estimatedHours) { this.estimatedHours = Math.max(1, estimatedHours); }
    public Double getQuizScore() { return quizScore; }
    public void setQuizScore(Double quizScore) { this.quizScore = quizScore; }
    public String getResourcesJson() { return resourcesJson; }
    public void setResourcesJson(String resourcesJson) { this.resourcesJson = resourcesJson; }
    public String getNotes() { return notes; }
    public void setNotes(String notes) { this.notes = notes; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
