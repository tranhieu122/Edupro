package com.hieu.edurepo.assistant.memory.agent;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "agent_memory_events")
public class AgentMemoryEventEntity {

    @Id
    @Column(name = "event_id", length = 64)
    private String eventId;

    @Column(name = "occurred_at", nullable = false)
    private LocalDateTime occurredAt;

    @Column(name = "agent_id", nullable = false, length = 40)
    private String agentId;

    @Column(name = "task_type", nullable = false, length = 64)
    private String taskType;

    @Column(name = "cause_summary", nullable = false, length = 255)
    private String causeSummary;

    @Column(name = "tools_used", length = 255)
    private String toolsUsed;

    @Column(name = "strategy_applied", nullable = false, length = 255)
    private String strategyApplied;

    @Column(name = "outcome_status", nullable = false, length = 32)
    private String outcomeStatus;

    @Column(name = "verification_status", nullable = false, length = 24)
    private String verificationStatus;

    @Column(name = "model_version", length = 64)
    private String modelVersion;

    @Column(name = "score_before")
    private Integer scoreBefore;

    @Column(name = "score_after")
    private Integer scoreAfter;

    @Column(name = "reusable", nullable = false)
    private boolean reusable = true;

    public String getEventId() { return eventId; }
    public void setEventId(String eventId) { this.eventId = eventId; }
    public LocalDateTime getOccurredAt() { return occurredAt; }
    public void setOccurredAt(LocalDateTime occurredAt) { this.occurredAt = occurredAt; }
    public String getAgentId() { return agentId; }
    public void setAgentId(String agentId) { this.agentId = agentId; }
    public String getTaskType() { return taskType; }
    public void setTaskType(String taskType) { this.taskType = taskType; }
    public String getCauseSummary() { return causeSummary; }
    public void setCauseSummary(String causeSummary) { this.causeSummary = causeSummary; }
    public String getToolsUsed() { return toolsUsed; }
    public void setToolsUsed(String toolsUsed) { this.toolsUsed = toolsUsed; }
    public String getStrategyApplied() { return strategyApplied; }
    public void setStrategyApplied(String strategyApplied) { this.strategyApplied = strategyApplied; }
    public String getOutcomeStatus() { return outcomeStatus; }
    public void setOutcomeStatus(String outcomeStatus) { this.outcomeStatus = outcomeStatus; }
    public String getVerificationStatus() { return verificationStatus; }
    public void setVerificationStatus(String verificationStatus) { this.verificationStatus = verificationStatus; }
    public String getModelVersion() { return modelVersion; }
    public void setModelVersion(String modelVersion) { this.modelVersion = modelVersion; }
    public Integer getScoreBefore() { return scoreBefore; }
    public void setScoreBefore(Integer scoreBefore) { this.scoreBefore = scoreBefore; }
    public Integer getScoreAfter() { return scoreAfter; }
    public void setScoreAfter(Integer scoreAfter) { this.scoreAfter = scoreAfter; }
    public boolean isReusable() { return reusable; }
    public void setReusable(boolean reusable) { this.reusable = reusable; }
}
