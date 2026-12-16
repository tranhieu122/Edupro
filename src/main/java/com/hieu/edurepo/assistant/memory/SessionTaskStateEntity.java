package com.hieu.edurepo.assistant.memory;

import jakarta.persistence.*;
import java.time.LocalDateTime;

/**
 * Persistent per-user, per-session learning task state and rolling conversation summary.
 * Prevents long multi-turn chats from losing the user's learning goal, roadmap progress,
 * selected documents, or active programming language across turns and page reloads.
 */
@Entity
@Table(
        name = "assistant_session_task_states",
        uniqueConstraints = @UniqueConstraint(
                name = "uq_session_task_owner_session",
                columnNames = {"owner_id", "session_id"}
        )
)
public class SessionTaskStateEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "owner_id", nullable = false)
    private Long ownerId;

    @Column(name = "session_id", nullable = false, length = 64)
    private String sessionId;

    @Column(name = "learning_goal", length = 200)
    private String learningGoal;

    @Column(name = "primary_language", length = 80)
    private String primaryLanguage;

    @Column(name = "learner_level", length = 64)
    private String learnerLevel;

    @Column(name = "duration_plan", length = 64)
    private String durationPlan;

    @Column(name = "current_stage", length = 120)
    private String currentStage;

    @Column(name = "active_topic", length = 200)
    private String activeTopic;

    @Column(name = "selected_resources_json", columnDefinition = "TEXT")
    private String selectedResourcesJson;

    @Column(name = "roadmap_outline", columnDefinition = "TEXT")
    private String roadmapOutline;

    @Column(name = "rolling_summary", columnDefinition = "TEXT")
    private String rollingSummary;

    @Column(name = "previous_goal", length = 200)
    private String previousGoal;

    @Column(name = "previous_topic", length = 200)
    private String previousTopic;

    @Column(name = "turn_count", nullable = false)
    private int turnCount = 0;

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

    public Long getOwnerId() { return ownerId; }
    public void setOwnerId(Long ownerId) { this.ownerId = ownerId; }

    public String getSessionId() { return sessionId; }
    public void setSessionId(String sessionId) { this.sessionId = sessionId; }

    public String getLearningGoal() { return learningGoal; }
    public void setLearningGoal(String learningGoal) { this.learningGoal = learningGoal; }

    public String getPrimaryLanguage() { return primaryLanguage; }
    public void setPrimaryLanguage(String primaryLanguage) { this.primaryLanguage = primaryLanguage; }

    public String getLearnerLevel() { return learnerLevel; }
    public void setLearnerLevel(String learnerLevel) { this.learnerLevel = learnerLevel; }

    public String getDurationPlan() { return durationPlan; }
    public void setDurationPlan(String durationPlan) { this.durationPlan = durationPlan; }

    public String getCurrentStage() { return currentStage; }
    public void setCurrentStage(String currentStage) { this.currentStage = currentStage; }

    public String getActiveTopic() { return activeTopic; }
    public void setActiveTopic(String activeTopic) { this.activeTopic = activeTopic; }

    public String getSelectedResourcesJson() { return selectedResourcesJson; }
    public void setSelectedResourcesJson(String selectedResourcesJson) { this.selectedResourcesJson = selectedResourcesJson; }

    public String getRoadmapOutline() { return roadmapOutline; }
    public void setRoadmapOutline(String roadmapOutline) { this.roadmapOutline = roadmapOutline; }

    public String getRollingSummary() { return rollingSummary; }
    public void setRollingSummary(String rollingSummary) { this.rollingSummary = rollingSummary; }

    public String getPreviousGoal() { return previousGoal; }
    public void setPreviousGoal(String previousGoal) { this.previousGoal = previousGoal; }

    public String getPreviousTopic() { return previousTopic; }
    public void setPreviousTopic(String previousTopic) { this.previousTopic = previousTopic; }

    public int getTurnCount() { return turnCount; }
    public void setTurnCount(int turnCount) { this.turnCount = turnCount; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
