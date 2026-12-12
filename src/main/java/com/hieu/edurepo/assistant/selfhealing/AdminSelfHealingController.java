package com.hieu.edurepo.assistant.selfhealing;

import com.hieu.edurepo.assistant.selfhealing.SelfHealingModels.HealingLevel;
import com.hieu.edurepo.assistant.selfhealing.SelfHealingModels.IncidentRecord;
import com.hieu.edurepo.assistant.selfhealing.SelfHealingModels.SelfHealingOutcome;
import com.hieu.edurepo.enums.RoleName;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Admin-only REST API for EduRepo Agent 7.0 – Phase 07: Intelligent Self-Healing Agent (§28, §29).
 *
 * <p>Strictly prohibits arbitrary SQL, shell, or PowerShell execution endpoints.</p>
 */
@RestController
@RequestMapping("/api/admin/self-healing")
@PreAuthorize("hasRole('ADMIN')")
public class AdminSelfHealingController {

    private final SelfHealingAgentService selfHealingAgent;
    private final RecoveryCircuitBreaker circuitBreaker;

    public AdminSelfHealingController(
            SelfHealingAgentService selfHealingAgent,
            RecoveryCircuitBreaker circuitBreaker
    ) {
        this.selfHealingAgent = selfHealingAgent;
        this.circuitBreaker = circuitBreaker;
    }

    public record ModeChangeRequest(String mode) {}
    public record ReasonRequest(String reason) {}

    @GetMapping("/overview")
    public Map<String, Object> overview() {
        return selfHealingAgent.getAdminOverview();
    }

    @GetMapping("/chart")
    public Map<String, Object> chart(@RequestParam(defaultValue = "day") String range) {
        return selfHealingAgent.getTrendChart(range);
    }

    @GetMapping("/incidents")
    public Map<String, Object> incidents(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String severity) {
        var list = selfHealingAgent.listIncidents(status, severity);
        return Map.of("total", list.size(), "items", list);
    }

    @GetMapping("/incidents/{incidentId}")
    public ResponseEntity<?> detail(@PathVariable String incidentId) {
        var opt = selfHealingAgent.getIncident(incidentId);
        if (opt.isEmpty()) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(Map.of(
                "incident", opt.get(),
                "history", selfHealingAgent.getIncidentHistory(incidentId)
        ));
    }

    @GetMapping("/playbooks")
    public Map<String, Object> playbooks() {
        var list = selfHealingAgent.listPlaybooks();
        return Map.of("total", list.size(), "items", list);
    }

    @PostMapping("/scan")
    public Map<String, Object> scanNow(Authentication auth) {
        String actor = auth != null ? auth.getName() : "admin";
        return selfHealingAgent.runImmediateScan(actor);
    }

    @PostMapping("/incidents/{incidentId}/dry-run")
    public ResponseEntity<?> dryRun(@PathVariable String incidentId, Authentication auth) {
        String actor = auth != null ? auth.getName() : "admin";
        SelfHealingOutcome out = selfHealingAgent.runDryRun(incidentId, actor, Set.of(RoleName.ADMIN));
        if (out.incident() == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(Map.of("outcome", out, "overview", selfHealingAgent.getAdminOverview()));
    }

    @PostMapping("/incidents/{incidentId}/approve")
    public ResponseEntity<?> approve(@PathVariable String incidentId, Authentication auth) {
        String actor = auth != null ? auth.getName() : "admin";
        SelfHealingOutcome out = selfHealingAgent.approveAndExecute(incidentId, actor, Set.of(RoleName.ADMIN));
        if (out.incident() == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(Map.of("outcome", out, "overview", selfHealingAgent.getAdminOverview()));
    }

    @PostMapping("/incidents/{incidentId}/dismiss")
    public ResponseEntity<?> dismiss(
            @PathVariable String incidentId,
            @RequestBody(required = false) ReasonRequest req,
            Authentication auth) {
        String actor = auth != null ? auth.getName() : "admin";
        String reason = req != null ? req.reason() : "Admin từ chối/bỏ qua sự cố.";
        var opt = selfHealingAgent.dismissIncident(incidentId, actor, reason);
        if (opt.isEmpty()) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(Map.of("incident", opt.get(), "overview", selfHealingAgent.getAdminOverview()));
    }

    @PostMapping("/incidents/{incidentId}/resolve-manual")
    public ResponseEntity<?> resolveManual(
            @PathVariable String incidentId,
            @RequestBody(required = false) ReasonRequest req,
            Authentication auth) {
        String actor = auth != null ? auth.getName() : "admin";
        String note = req != null && req.reason() != null ? req.reason() : "Admin đã xử lý thủ công.";
        var opt = selfHealingAgent.markManualResolved(incidentId, actor, note);
        if (opt.isEmpty()) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(Map.of("incident", opt.get(), "overview", selfHealingAgent.getAdminOverview()));
    }

    @PostMapping("/mode")
    public ResponseEntity<?> changeMode(@RequestBody(required = false) ModeChangeRequest req, Authentication auth) {
        if (req == null || req.mode() == null || req.mode().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Thiếu cấp độ tự phục hồi (mode)."));
        }
        try {
            HealingLevel lvl = HealingLevel.parseFlexible(req.mode());
            String actor = auth != null ? auth.getName() : "admin";
            selfHealingAgent.setHealingLevel(lvl, actor);
            return ResponseEntity.ok(Map.of("mode", lvl.name(), "overview", selfHealingAgent.getAdminOverview()));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("error", ex.getMessage()));
        }
    }

    @PostMapping("/pause")
    public Map<String, Object> pause() {
        selfHealingAgent.setAutoHealingPausedByAdmin(true);
        return Map.of("paused", true, "overview", selfHealingAgent.getAdminOverview());
    }

    @PostMapping("/resume")
    public Map<String, Object> resume() {
        selfHealingAgent.setAutoHealingPausedByAdmin(false);
        return Map.of("paused", false, "overview", selfHealingAgent.getAdminOverview());
    }

    @PostMapping("/safe-mode/reset")
    public Map<String, Object> resetSafeMode(Authentication auth) {
        String actor = auth != null ? auth.getName() : "admin";
        circuitBreaker.resetSafeMode(actor);
        return Map.of("safeModeActive", false, "overview", selfHealingAgent.getAdminOverview());
    }

    @GetMapping("/report")
    public Map<String, Object> exportReport() {
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("overview", selfHealingAgent.getAdminOverview());
        report.put("morningDigest", selfHealingAgent.buildMorningDigest());
        report.put("playbooks", selfHealingAgent.listPlaybooks());
        report.put("incidents", selfHealingAgent.listIncidents(null, null));
        return report;
    }
}
