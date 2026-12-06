package com.hieu.edurepo.controller.admin;

import com.hieu.edurepo.observability.SystemSelfMonitoringService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Admin System Resilience & Self-Monitoring API (Phase 15.4).
 * Protected by both SecurityConfig (/api/admin/**) and @PreAuthorize("hasRole('ADMIN')").
 */
@RestController
@RequestMapping("/api/admin/system")
@PreAuthorize("hasRole('ADMIN')")
public class AdminSystemMonitoringController {

    private final SystemSelfMonitoringService monitoringService;

    public AdminSystemMonitoringController(SystemSelfMonitoringService monitoringService) {
        this.monitoringService = monitoringService;
    }

    @GetMapping("/monitoring")
    public ResponseEntity<Map<String, Object>> monitoring() {
        return ResponseEntity.ok(monitoringService.collectSnapshot());
    }
}
