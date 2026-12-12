package com.hieu.edurepo.assistant.maintenance;

import com.hieu.edurepo.enums.RoleName;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.Set;

/**
 * Admin-only REST API for EduRepo Agent 7.0 – Phase 04: Intelligent Maintenance Agent (§21).
 */
@RestController
@RequestMapping("/api/admin/maintenance")
@PreAuthorize("hasRole('ADMIN')")
public class AdminMaintenanceController {

    private final MaintenanceAgentService maintenanceAgent;

    public AdminMaintenanceController(MaintenanceAgentService maintenanceAgent) {
        this.maintenanceAgent = maintenanceAgent;
    }

    @GetMapping("/overview")
    public Map<String, Object> overview() {
        return maintenanceAgent.getAdminOverview();
    }

    @GetMapping("/chart/tasks")
    public Map<String, Object> taskChart(@RequestParam(defaultValue = "day") String range) {
        return maintenanceAgent.getTaskChart(range);
    }

    @PostMapping("/quick-check")
    public Map<String, Object> quickCheck(Authentication auth) {
        String actor = auth != null ? auth.getName() : "admin";
        var snap = maintenanceAgent.runQuickCheck("ADMIN_QUICK_CHECK", actor);
        return Map.of("snapshot", snap, "overview", maintenanceAgent.getAdminOverview());
    }

    @PostMapping("/full-check")
    public Map<String, Object> fullCheck(Authentication auth) {
        String actor = auth != null ? auth.getName() : "admin";
        var snap = maintenanceAgent.runFullCheck("ADMIN_FULL_CHECK", actor, false);
        return Map.of("snapshot", snap, "overview", maintenanceAgent.getAdminOverview());
    }

    @PostMapping("/run-now")
    public ResponseEntity<?> runNow(Authentication auth) {
        String actor = auth != null ? auth.getName() : "admin";
        try {
            var report = maintenanceAgent.runMaintenanceCycle("ADMIN_RUN_NOW", actor, false, false, Set.of(RoleName.ADMIN), 1L);
            return ResponseEntity.ok(Map.of("report", report, "overview", maintenanceAgent.getAdminOverview()));
        } catch (IllegalStateException busy) {
            return ResponseEntity.status(409).body(Map.of("error", busy.getMessage()));
        }
    }

    @PostMapping("/dry-run")
    public ResponseEntity<?> dryRun(Authentication auth) {
        String actor = auth != null ? auth.getName() : "admin";
        try {
            var report = maintenanceAgent.runMaintenanceCycle("ADMIN_DRY_RUN", actor, true, false, Set.of(RoleName.ADMIN), 1L);
            return ResponseEntity.ok(Map.of("report", report, "overview", maintenanceAgent.getAdminOverview()));
        } catch (IllegalStateException busy) {
            return ResponseEntity.status(409).body(Map.of("error", busy.getMessage()));
        }
    }

    @PostMapping("/pause")
    public Map<String, Object> pause() {
        maintenanceAgent.pauseMaintenance();
        return Map.of("paused", true, "overview", maintenanceAgent.getAdminOverview());
    }

    @PostMapping("/resume")
    public Map<String, Object> resume() {
        maintenanceAgent.resumeMaintenance();
        return Map.of("paused", false, "overview", maintenanceAgent.getAdminOverview());
    }

    @PostMapping("/tasks/{taskId}/rollback")
    public ResponseEntity<?> rollback(@PathVariable String taskId) {
        var rolled = maintenanceAgent.rollbackTask(taskId);
        if (rolled.isEmpty()) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(Map.of("task", rolled.get(), "overview", maintenanceAgent.getAdminOverview()));
    }

    @GetMapping(value = "/export", produces = MediaType.TEXT_MARKDOWN_VALUE)
    public ResponseEntity<String> exportReport() {
        return ResponseEntity.ok()
                .header("Content-Disposition", "attachment; filename=\"edurepo-maintenance-report.md\"")
                .body(maintenanceAgent.exportLatestMarkdownReport());
    }
}
