package com.hieu.edurepo.controller.admin;

import com.hieu.edurepo.assistant.provider.AdminAiUsageService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Admin AI Usage, Cost & Latency Dashboard API (Phase 14.4).
 * Protected by both SecurityConfig (/api/admin/** -> ROLE_ADMIN) and @PreAuthorize.
 */
@RestController
@RequestMapping("/api/admin/ai-usage")
@PreAuthorize("hasRole('ADMIN')")
public class AdminAiUsageController {

    private final AdminAiUsageService usageService;

    public AdminAiUsageController(AdminAiUsageService usageService) {
        this.usageService = usageService;
    }

    @GetMapping("/summary")
    public ResponseEntity<Map<String, Object>> summary(@RequestParam(defaultValue = "7") int days) {
        return ResponseEntity.ok(usageService.buildUsageSummary(days));
    }
}
