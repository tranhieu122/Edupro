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
    private final AutomatedDatasetService datasetService;
    private final ControlledFineTuningService fineTuning;
    private final ModelRegistryService modelRegistry;

    public AdminAdaptiveLearningController(
            AdaptiveLearningOrchestratorService orchestrator,
            ExperienceMemoryService experienceMemory,
            FailureMemoryService failureMemory,
            FeedbackLearningService feedbackLearning,
            AdaptiveRagService adaptiveRag,
            AdaptiveKnowledgeGapService knowledgeGap,
            AutomatedDatasetService datasetService,
            ControlledFineTuningService fineTuning,
            ModelRegistryService modelRegistry
    ) {
        this.orchestrator = orchestrator;
        this.experienceMemory = experienceMemory;
        this.failureMemory = failureMemory;
        this.feedbackLearning = feedbackLearning;
        this.adaptiveRag = adaptiveRag;
        this.knowledgeGap = knowledgeGap;
        this.datasetService = datasetService;
        this.fineTuning = fineTuning;
        this.modelRegistry = modelRegistry;
    }

    public record ReasonBody(String reason) {}
    public record PreflightBody(String datasetVersionId, boolean adminApproved) {}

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

    @GetMapping("/datasets/candidates")
    public Map<String, Object> datasetCandidates(@RequestParam(required = false) String status) {
        var items = datasetService.listCandidates(status);
        return Map.of("total", items.size(), "items", items, "versions", datasetService.listVersions());
    }

    @PostMapping("/datasets/candidates/{candidateId}/approve")
    public ResponseEntity<?> approveCandidate(@PathVariable String candidateId, Authentication auth) {
        String actor = auth != null ? auth.getName() : "admin";
        return datasetService.approveCandidate(candidateId, actor)
                .<ResponseEntity<?>>map(c -> ResponseEntity.ok(Map.of("candidate", c, "overview", orchestrator.getLearningDashboardOverview())))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @PostMapping("/datasets/candidates/{candidateId}/reject")
    public ResponseEntity<?> rejectCandidate(
            @PathVariable String candidateId, @RequestBody(required = false) ReasonBody body, Authentication auth) {
        String actor = auth != null ? auth.getName() : "admin";
        String reason = body != null ? body.reason() : "Từ chối bởi Quản trị viên.";
        return datasetService.rejectCandidate(candidateId, actor, reason)
                .<ResponseEntity<?>>map(c -> ResponseEntity.ok(Map.of("candidate", c, "overview", orchestrator.getLearningDashboardOverview())))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @PostMapping("/datasets/versions/build")
    public ResponseEntity<?> buildDatasetVersion(Authentication auth) {
        String actor = auth != null ? auth.getName() : "admin";
        return datasetService.buildVersionedDataset(actor)
                .<ResponseEntity<?>>map(v -> ResponseEntity.ok(Map.of("version", v, "overview", orchestrator.getLearningDashboardOverview())))
                .orElseGet(() -> ResponseEntity.badRequest().body(Map.of("error", "Chưa có mẫu ứng viên APPROVED để đóng gói phiên bản dataset.")));
    }

    @PostMapping("/rag/rollback")
    public Map<String, Object> rollbackRag(Authentication auth) {
        String actor = auth != null ? auth.getName() : "admin";
        var restored = adaptiveRag.rollbackToPrevious(actor);
        return Map.of("activeStrategy", restored, "overview", orchestrator.getLearningDashboardOverview());
    }

    @GetMapping("/models")
    public Map<String, Object> models() {
        return Map.of(
                "activeProduction", modelRegistry.getActiveProductionModel(),
                "versions", modelRegistry.listAllVersions(),
                "history", modelRegistry.listDeploymentHistory()
        );
    }

    @PostMapping("/models/{modelVersionId}/approve")
    public ResponseEntity<?> approveModel(@PathVariable String modelVersionId, Authentication auth) {
        String actor = auth != null ? auth.getName() : "admin";
        try {
            return modelRegistry.approveModel(modelVersionId, actor)
                    .<ResponseEntity<?>>map(m -> ResponseEntity.ok(Map.of("model", m, "overview", orchestrator.getLearningDashboardOverview())))
                    .orElseGet(() -> ResponseEntity.notFound().build());
        } catch (IllegalStateException ex) {
            return ResponseEntity.badRequest().body(Map.of("error", ex.getMessage()));
        }
    }

    @PostMapping("/models/{modelVersionId}/promote")
    public ResponseEntity<?> promoteModel(@PathVariable String modelVersionId, Authentication auth) {
        String actor = auth != null ? auth.getName() : "admin";
        try {
            return modelRegistry.promoteToProduction(modelVersionId, actor)
                    .<ResponseEntity<?>>map(m -> ResponseEntity.ok(Map.of("model", m, "overview", orchestrator.getLearningDashboardOverview())))
                    .orElseGet(() -> ResponseEntity.notFound().build());
        } catch (IllegalStateException ex) {
            return ResponseEntity.badRequest().body(Map.of("error", ex.getMessage()));
        }
    }

    @PostMapping("/models/rollback")
    public ResponseEntity<?> rollbackModel(@RequestBody(required = false) ReasonBody body, Authentication auth) {
        String actor = auth != null ? auth.getName() : "admin";
        String reason = body != null ? body.reason() : "Admin yêu cầu rollback mô hình.";
        return modelRegistry.rollbackProduction(actor, reason)
                .<ResponseEntity<?>>map(m -> ResponseEntity.ok(Map.of("activeProduction", m, "overview", orchestrator.getLearningDashboardOverview())))
                .orElseGet(() -> ResponseEntity.badRequest().body(Map.of("error", "Không có phiên bản rollback mục tiêu khả dụng.")));
    }

    @PostMapping("/finetune/preflight")
    public ResponseEntity<?> preflightTraining(@RequestBody(required = false) PreflightBody body) {
        if (body == null || body.datasetVersionId() == null || body.datasetVersionId().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Thiếu datasetVersionId."));
        }
        return ResponseEntity.ok(fineTuning.checkPreflight(body.datasetVersionId(), body.adminApproved(), Set.of(RoleName.ADMIN)));
    }

    @PostMapping("/night-cycle/run")
    public Map<String, Object> runNightCycle(Authentication auth) {
        String actor = auth != null ? auth.getName() : "admin";
        String key = "manual-adaptive-" + System.currentTimeMillis();
        var job = orchestrator.runAdaptiveNightCycle(key, actor, null);
        return Map.of("job", job, "overview", orchestrator.getLearningDashboardOverview());
    }
}
