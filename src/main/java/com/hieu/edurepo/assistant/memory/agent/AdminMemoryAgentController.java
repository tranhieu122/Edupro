package com.hieu.edurepo.assistant.memory.agent;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * Admin-only REST API for EduRepo Agent 7.0 – Phase 03: Intelligent Memory Agent (§14).
 */
@RestController
@RequestMapping("/api/admin/memory-agent")
@PreAuthorize("hasRole('ADMIN')")
public class AdminMemoryAgentController {

    private final MemoryAgentService memoryAgent;

    public AdminMemoryAgentController(MemoryAgentService memoryAgent) {
        this.memoryAgent = memoryAgent;
    }

    public record InvalidateRequest(String reason) {}

    @GetMapping("/overview")
    public Map<String, Object> overview() {
        return memoryAgent.buildAdminOverview();
    }

    @GetMapping("/chart")
    public Map<String, Object> chart(@RequestParam(defaultValue = "day") String range) {
        return memoryAgent.getChartSeries(range);
    }

    @GetMapping("/search")
    public Map<String, Object> search(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String type,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return memoryAgent.searchAdminRecords(q, type, status, page, size);
    }

    @PostMapping("/records/{memoryId}/invalidate")
    public ResponseEntity<?> invalidate(@PathVariable String memoryId,
                                        @RequestBody(required = false) InvalidateRequest req) {
        boolean ok = memoryAgent.invalidateRecord(memoryId, req != null ? req.reason() : "ADMIN_INVALIDATED");
        if (!ok) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(Map.of("status", "QUARANTINED", "memoryId", memoryId));
    }

    @PostMapping("/audit-now")
    public Map<String, Object> auditNow() {
        return Map.of("summary", memoryAgent.runConsolidationAndMaintenance(), "overview", memoryAgent.buildAdminOverview());
    }

    @PostMapping("/consolidate-now")
    public Map<String, Object> consolidateNow() {
        return Map.of("summary", memoryAgent.runConsolidationAndMaintenance(), "overview", memoryAgent.buildAdminOverview());
    }
}
