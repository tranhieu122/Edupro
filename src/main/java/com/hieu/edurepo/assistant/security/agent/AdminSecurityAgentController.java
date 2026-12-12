package com.hieu.edurepo.assistant.security.agent;

import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.security.CustomUserPrincipal;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.Set;

/**
 * Admin-only REST API for EduRepo Agent 7.0 – Phase 02: Intelligent Security Agent (§13).
 *
 * <p>Intentionally exposes NO endpoint or toggle to disable mandatory security protections.</p>
 */
@RestController
@RequestMapping("/api/admin/security-agent")
@PreAuthorize("hasRole('ADMIN')")
public class AdminSecurityAgentController {

    private final SecurityAgentService securityAgent;

    public AdminSecurityAgentController(SecurityAgentService securityAgent) {
        this.securityAgent = securityAgent;
    }

    public record ApprovalDecisionRequest(String note) {}

    @GetMapping("/overview")
    public Map<String, Object> overview() {
        return securityAgent.buildAdminOverview();
    }

    @GetMapping("/chart")
    public Map<String, Object> chart(@RequestParam(defaultValue = "day") String range) {
        return securityAgent.getChartSeries(range);
    }

    @PostMapping("/approvals/{approvalId}/approve")
    public ResponseEntity<?> approve(@AuthenticationPrincipal CustomUserPrincipal principal,
                                     @PathVariable String approvalId,
                                     @RequestBody(required = false) ApprovalDecisionRequest req) {
        long adminId = principal != null ? principal.getId() : 1L;
        String note = req != null ? req.note() : "Phê duyệt bởi Quản trị viên";
        var res = securityAgent.approveRequest(approvalId, adminId, Set.of(RoleName.ADMIN), false, null, note);
        if (res.isBlocked()) {
            return ResponseEntity.badRequest().body(Map.of("error", res.messageVi(), "code", res.code()));
        }
        return ResponseEntity.ok(Map.of("status", "APPROVED", "message", res.messageVi(), "overview", securityAgent.buildAdminOverview()));
    }

    @PostMapping("/approvals/{approvalId}/reject")
    public ResponseEntity<?> reject(@AuthenticationPrincipal CustomUserPrincipal principal,
                                    @PathVariable String approvalId,
                                    @RequestBody(required = false) ApprovalDecisionRequest req) {
        long adminId = principal != null ? principal.getId() : 1L;
        String note = req != null ? req.note() : "Từ chối bởi Quản trị viên";
        var res = securityAgent.rejectRequest(approvalId, adminId, Set.of(RoleName.ADMIN), note);
        return ResponseEntity.ok(Map.of("status", "REJECTED", "message", res.messageVi(), "overview", securityAgent.buildAdminOverview()));
    }
}
