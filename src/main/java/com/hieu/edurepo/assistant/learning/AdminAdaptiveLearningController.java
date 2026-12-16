package com.hieu.edurepo.assistant.learning;

import com.hieu.edurepo.enums.RoleName;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.Set;

/**
 * Admin-only REST API for EduRepo Agent 8.0 – Phase 08: Adaptive Learning &amp; Continuous Improvement (§13).
 */
@RestController
@RequestMapping("/api/admin/learning")
@PreAuthorize("hasRole('ADMIN')")
public class AdminAdaptiveLearningController {

    private final AdaptiveLearningOrchestratorService orchestrator;
    private final ExperienceMemoryService experienceMemory;
    private final FailureMemoryService failureMemory;
    private final FeedbackLearningService feedbackLearning;
    private final AdaptiveRagService adaptiveRag;
    private final AdaptiveKnowledgeGapService knowledgeGap;

    public AdminAdaptiveLearningController(
            AdaptiveLearningOrchestratorService orchestrator,
            ExperienceMemoryService experienceMemory,
            FailureMemoryService failureMemory,
            FeedbackLearningService feedbackLearning,
            AdaptiveRagService adaptiveRag,
            AdaptiveKnowledgeGapService knowledgeGap
    ) {
        this.orchestrator = orchestrator;
        this.experienceMemory = experienceMemory;
        this.failureMemory = failureMemory;
        this.feedbackLearning = feedbackLearning;
        this.adaptiveRag = adaptiveRag;
        this.knowledgeGap = knowledgeGap;
    }


    @GetMapping("/overview")
    public Map<String, Object> overview() {
        return orchestrator.getLearningDashboardOverview();
    }

    @GetMapping("/chart")
    public Map<String, Object> chart(@RequestParam(defaultValue = "day") String range) {
        return orchestrator.getTrendChart(range);
    }

    @GetMapping("/experiences")
    public Map<String, Object> experiences(@RequestParam(defaultValue = "20") int limit) {
        var items = experienceMemory.listRecent(Math.min(limit, 100));
        return Map.of("total", items.size(), "items", items);
    }

    @GetMapping("/failures")
    public Map<String, Object> failures() {
        var items = failureMemory.listAll();
        return Map.of("total", items.size(), "items", items);
    }

    @GetMapping("/feedback")
    public Map<String, Object> feedback(@RequestParam(defaultValue = "20") int limit) {
        var items = feedbackLearning.listRecent(Math.min(limit, 100));
        return Map.of("total", items.size(), "items", items);
    }

    @GetMapping("/gaps")
    public Map<String, Object> gaps() {
        return knowledgeGap.buildAdminGapReport();
    }

    @PostMapping("/rag/rollback")
    public Map<String, Object> rollbackRag(Authentication auth) {
        String actor = auth != null ? auth.getName() : "admin";
        var restored = adaptiveRag.rollbackToPrevious(actor);
        return Map.of("activeStrategy", restored, "overview", orchestrator.getLearningDashboardOverview());
    }


    @PostMapping("/night-cycle/run")
    public Map<String, Object> runNightCycle(Authentication auth) {
        String actor = auth != null ? auth.getName() : "admin";
        String key = "manual-adaptive-" + System.currentTimeMillis();
        var job = orchestrator.runAdaptiveNightCycle(key, actor, null);
        return Map.of("job", job, "overview", orchestrator.getLearningDashboardOverview());
    }
}
