package com.hieu.edurepo.assistant.mentor.entity;

import jakarta.persistence.*;

@Entity
@Table(name = "mentor_roadmap_phases")
public class RoadmapPhaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "roadmap_id", nullable = false)
    private Long roadmapId;

    @Column(name = "phase_order", nullable = false)
    private int phaseOrder;

    @Column(name = "title", nullable = false, length = 255)
    private String title;

    @Column(name = "objective", length = 600)
    private String objective;

    @Column(name = "prerequisites", length = 400)
    private String prerequisites;

    @Column(name = "estimated_hours", nullable = false)
    private int estimatedHours = 10;

    @Column(name = "completion_criteria", length = 500)
    private String completionCriteria;

    @Column(name = "expected_outcome", length = 500)
    private String expectedOutcome;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getRoadmapId() { return roadmapId; }
    public void setRoadmapId(Long roadmapId) { this.roadmapId = roadmapId; }
    public int getPhaseOrder() { return phaseOrder; }
    public void setPhaseOrder(int phaseOrder) { this.phaseOrder = phaseOrder; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getObjective() { return objective; }
    public void setObjective(String objective) { this.objective = objective; }
    public String getPrerequisites() { return prerequisites; }
    public void setPrerequisites(String prerequisites) { this.prerequisites = prerequisites; }
    public int getEstimatedHours() { return estimatedHours; }
    public void setEstimatedHours(int estimatedHours) { this.estimatedHours = Math.max(1, estimatedHours); }
    public String getCompletionCriteria() { return completionCriteria; }
    public void setCompletionCriteria(String completionCriteria) { this.completionCriteria = completionCriteria; }
    public String getExpectedOutcome() { return expectedOutcome; }
    public void setExpectedOutcome(String expectedOutcome) { this.expectedOutcome = expectedOutcome; }
}
