package com.hieu.edurepo.assistant.knowledge;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * Admin-only REST API for EduRepo Agent 7.0 – Phase 05: Intelligent Knowledge Gap Detection (§22).
 */
@RestController
@RequestMapping("/api/admin/knowledge-agent")
@PreAuthorize("hasRole('ADMIN')")
public class AdminKnowledgeController {

    private final KnowledgeAgentService knowledgeAgent;

    public AdminKnowledgeController(KnowledgeAgentService knowledgeAgent) {
        this.knowledgeAgent = knowledgeAgent;
    }

    @GetMapping("/overview")
    public Map<String, Object> overview(
            @RequestParam(required = false) String domain,
            @RequestParam(required = false) String priority,
            @RequestParam(required = false) String status) {
        return knowledgeAgent.getAdminOverview(domain, priority, status);
    }

    @GetMapping("/chart/demand")
    public Map<String, Object> demandChart(@RequestParam(defaultValue = "week") String range) {
        return knowledgeAgent.getDemandChart(range);
    }

    @PostMapping("/analyze-now")
    public ResponseEntity<?> analyzeNow() {
        try {
            var res = knowledgeAgent.runKnowledgeAnalysis("ADMIN_MANUAL_ANALYZE", false);
            return ResponseEntity.ok(Map.of("result", res, "overview", knowledgeAgent.getAdminOverview(null, null, null)));
        } catch (IllegalStateException busy) {
            return ResponseEntity.status(409).body(Map.of("error", busy.getMessage()));
        }
    }

    @PostMapping("/verify-now")
    public ResponseEntity<?> verifyNow() {
        try {
            var res = knowledgeAgent.runKnowledgeAnalysis("ADMIN_MANUAL_VERIFY", false);
            return ResponseEntity.ok(Map.of("result", res, "overview", knowledgeAgent.getAdminOverview(null, null, null)));
        } catch (IllegalStateException busy) {
            return ResponseEntity.status(409).body(Map.of("error", busy.getMessage()));
        }
    }

    @PostMapping("/gaps/{gapId}/in-progress")
    public ResponseEntity<?> markInProgress(@PathVariable String gapId) {
        boolean ok = knowledgeAgent.markRecommendationInProgress(gapId);
        if (!ok) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(Map.of("status", "IN_PROGRESS", "gapId", gapId,
                "overview", knowledgeAgent.getAdminOverview(null, null, null)));
    }

    @GetMapping(value = "/export", produces = MediaType.TEXT_MARKDOWN_VALUE)
    public ResponseEntity<String> exportReport() {
        return ResponseEntity.ok()
                .header("Content-Disposition", "attachment; filename=\"edurepo-knowledge-gap-report.md\"")
                .body(knowledgeAgent.exportMarkdownReport());
    }
}
