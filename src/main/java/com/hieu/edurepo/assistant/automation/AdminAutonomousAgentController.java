package com.hieu.edurepo.assistant.automation;

import com.hieu.edurepo.security.CustomUserPrincipal;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * Admin-only REST controller for the 8-Stage EduRepo Autonomous Night Agent.
 */
@RestController
@RequestMapping("/api/admin/autonomous-agent")
@PreAuthorize("hasRole('ADMIN')")
public class AdminAutonomousAgentController {

    private final AutonomousNightAgentService agentService;

    public AdminAutonomousAgentController(AutonomousNightAgentService agentService) {
        this.agentService = agentService;
    }

    public record ToggleRequest(boolean enabled) {}
    public record RunRequest(String goal) {}

    @GetMapping("/status")
    public Map<String, Object> status() {
        return agentService.getStatus();
    }

    @PostMapping("/toggle")
    public Map<String, Object> toggle(@AuthenticationPrincipal CustomUserPrincipal principal,
                                      @RequestBody ToggleRequest req) {
        String actor = principal != null ? principal.getUsername() : "admin";
        return agentService.setEnabled(req.enabled(), actor);
    }

    @PostMapping("/run-now")
    public ResponseEntity<?> runNow(@AuthenticationPrincipal CustomUserPrincipal principal,
                                    @RequestBody(required = false) RunRequest req) {
        String actor = principal != null ? principal.getUsername() : "admin";
        String goal = (req != null && req.goal() != null) ? req.goal() : null;
        try {
            return ResponseEntity.ok(agentService.runCycle("MANUAL_ADMIN", actor, goal));
        } catch (IllegalStateException busy) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", busy.getMessage()));
        }
    }
}
