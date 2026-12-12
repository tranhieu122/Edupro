package com.hieu.edurepo.assistant.reflection;

import com.hieu.edurepo.assistant.reflection.ReflectionResult.ConfiguredMode;
import com.hieu.edurepo.security.CustomUserPrincipal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.Locale;
import java.util.Map;

/**
 * Admin-only REST API for EduRepo Agent 7.0 – Phase 01: Intelligent Reflection Agent (§9).
 * All metrics come strictly from live {@link ReflectionMetricsService} records (zero mock data).
 */
@RestController
@RequestMapping("/api/admin/reflection")
@PreAuthorize("hasRole('ADMIN')")
public class AdminReflectionController {

    private static final Logger log = LoggerFactory.getLogger(AdminReflectionController.class);

    private final ReflectionConfiguration config;
    private final ReflectionMetricsService metricsService;

    public AdminReflectionController(ReflectionConfiguration config, ReflectionMetricsService metricsService) {
        this.config = config;
        this.metricsService = metricsService;
    }

    public record ConfigUpdateRequest(Boolean enabled, String mode) {}

    @GetMapping("/overview")
    public Map<String, Object> overview() {
        return metricsService.buildAdminOverview();
    }

    @GetMapping("/summary-24h")
    public Map<String, Object> summary24h() {
        return metricsService.buildLast24HoursSummary();
    }

    @PostMapping("/config")
    public ResponseEntity<?> updateConfig(@AuthenticationPrincipal CustomUserPrincipal principal,
                                          @RequestBody ConfigUpdateRequest req) {
        String actor = principal != null ? principal.getUsername() : "admin";
        if (req == null) {
            return ResponseEntity.badRequest().body(Map.of("error", "Thiếu dữ liệu cấu hình."));
        }
        if (req.enabled() != null) {
            config.setEnabled(req.enabled());
        }
        if (req.mode() != null && !req.mode().isBlank()) {
            try {
                ConfiguredMode parsed = ConfiguredMode.valueOf(req.mode().strip().toUpperCase(Locale.ROOT));
                config.setMode(parsed);
            } catch (IllegalArgumentException ex) {
                return ResponseEntity.badRequest().body(Map.of("error", "Chế độ không hợp lệ: " + req.mode()));
            }
        }
        log.info("Reflection Agent config updated by {}: enabled={}, mode={}", actor, config.isEnabled(), config.getMode());
        return ResponseEntity.ok(metricsService.buildAdminOverview());
    }
}
