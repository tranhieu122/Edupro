package com.hieu.edurepo.assistant.selfhealing;

import com.hieu.edurepo.assistant.maintenance.ResourceHealthMonitor;
import com.hieu.edurepo.assistant.scheduler.GpuExecutionManager;
import com.hieu.edurepo.assistant.scheduler.SchedulerModels.TaskResourceClass;
import com.hieu.edurepo.assistant.security.agent.SecurityAgentService;
import com.hieu.edurepo.assistant.security.agent.SecurityDecision.*;
import com.hieu.edurepo.assistant.selfhealing.SelfHealingModels.*;
import com.hieu.edurepo.enums.RoleName;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Mandatory Recovery Safety Guard (§12, §13, §15, §21, §22).
 *
 * <p>Every single recovery action must pass all safety gates. Security Agent holds an
 * absolute veto that neither Self-Healing Agent nor Reflection Agent may override.</p>
 */
@Service
public class RecoverySafetyGuard {

    private final SelfHealingPolicy policy;
    private final SecurityAgentService securityAgent;
    private final ResourceHealthMonitor resourceMonitor;
    private final GpuExecutionManager gpuManager;
    private final RecoveryCircuitBreaker circuitBreaker;

    /** Prevents two agents or concurrent runs from mutating the same resource simultaneously (§22). */
    private final ConcurrentHashMap<String, String> activeResourceLocks = new ConcurrentHashMap<>();

    @Autowired
    public RecoverySafetyGuard(
            SelfHealingPolicy policy,
            @Autowired(required = false) SecurityAgentService securityAgent,
            @Autowired(required = false) ResourceHealthMonitor resourceMonitor,
            @Autowired(required = false) GpuExecutionManager gpuManager,
            RecoveryCircuitBreaker circuitBreaker
    ) {
        this.policy = policy;
        this.securityAgent = securityAgent;
        this.resourceMonitor = resourceMonitor;
        this.gpuManager = gpuManager;
        this.circuitBreaker = circuitBreaker;
    }

    public SafetyGuardDecision evaluate(
            IncidentRecord incident,
            RecoveryPlaybook playbook,
            boolean dryRun,
            boolean adminApproved,
            Set<RoleName> currentActorRoles
    ) {
        if (!policy.isEnabled()) {
            return new SafetyGuardDecision(false, false, false, "SELF_HEALING_DISABLED",
                    "Self-Healing Agent đang bị tắt qua cấu hình.");
        }
        if (incident == null || playbook == null) {
            return new SafetyGuardDecision(false, false, false, "INVALID_INPUT",
                    "Thiếu thông tin sự cố hoặc Recovery Playbook.");
        }

        // 1. Security incidents NEVER auto-remediate (must escalate to Admin)
        if (incident.incidentType() == IncidentType.SECURITY_INCIDENT) {
            return new SafetyGuardDecision(false, false, false, "SECURITY_INCIDENT_MANUAL_ONLY",
                    "Sự cố bảo mật nghiêm trọng bắt buộc Admin xử lý thủ công.");
        }

        // 2. Approved Playbook enforcement (§8)
        if (policy.isRequireApprovedPlaybook() && !playbook.status().isAutoExecutable()) {
            return new SafetyGuardDecision(false, false, false, "PLAYBOOK_NOT_APPROVED",
                    "Playbook " + playbook.playbookId() + " đang ở trạng thái " + playbook.status()
                            + " (chưa được phê duyệt/kích hoạt).");
        }

        // 3. Safe Mode & Circuit Breaker (§17)
        if (!dryRun && policy.isCircuitBreakerEnabled()) {
            if (circuitBreaker.isSafeModeActive()) {
                return new SafetyGuardDecision(false, false, false, "SAFE_MODE_ACTIVE",
                        "Hệ thống đang ở chế độ Safe Mode do nhiều quy trình phục hồi thất bại liên tiếp.");
            }
            if (circuitBreaker.isOpen(playbook.playbookId(), incident.errorFingerprint())) {
                return new SafetyGuardDecision(false, false, false, "CIRCUIT_BREAKER_OPEN",
                        "Circuit Breaker đang khóa tạm thời Playbook " + playbook.playbookId() + " để tránh lặp vô hạn.");
            }
        }

        // 4. Execution Principal & RBAC check via Security Agent (§12, §21 — absolute veto!)
        Set<RoleName> effectiveRoles = (currentActorRoles != null) ? currentActorRoles : incident.actorRoles();
        if (effectiveRoles == null || effectiveRoles.isEmpty() || !effectiveRoles.containsAll(playbook.requiredRoles())) {
            return new SafetyGuardDecision(false, false, false, "RBAC_DENIED",
                    "Thiếu quyền thực thi yêu cầu (" + playbook.requiredRoles() + ") cho Playbook " + playbook.playbookId() + ".");
        }
        if (securityAgent != null) {
            String toolId = mapPlaybookToSecurityTool(playbook, dryRun);
            SecurityEvaluation secEval = securityAgent.validateToolCall(
                    incident.incidentId(),
                    AgentIdentity.SELF_HEALING_AGENT,
                    0L,
                    effectiveRoles,
                    toolId,
                    Map.of("playbookId", playbook.playbookId(), "resource", incident.affectedResource()),
                    null
            );
            if (secEval.action() == DecisionAction.DENY || secEval.action() == DecisionAction.RATE_LIMITED) {
                return new SafetyGuardDecision(false, false, false, "SECURITY_AGENT_DENIED",
                        "Security Agent từ chối tuyệt đối: " + secEval.messageVi());
            }
            if (secEval.action() == DecisionAction.REQUIRE_APPROVAL && !adminApproved && !dryRun) {
                return new SafetyGuardDecision(false, true, false, "SECURITY_APPROVAL_REQUIRED",
                        "Security Agent yêu cầu Admin phê duyệt trước khi thực thi: " + secEval.messageVi());
            }
        }

        // 5. Irreversible data mutation guard (§15)
        if (!dryRun && playbook.modifiesData() && !playbook.rollbackSupported() && !adminApproved) {
            return new SafetyGuardDecision(false, true, false, "IRREVERSIBLE_REQUIRES_APPROVAL",
                    "Playbook có thay đổi dữ liệu không thể rollback tự động — yêu cầu Admin phê duyệt.");
        }

        // 6. Graduated Healing Level check (§13)
        if (!dryRun) {
            HealingLevel currentMode = policy.getMode();
            if (playbook.requiredLevel() == HealingLevel.LEVEL_3_APPROVAL_REQUIRED && !adminApproved) {
                return new SafetyGuardDecision(false, true, false, "LEVEL_3_APPROVAL_REQUIRED",
                        "Playbook rủi ro cao (LEVEL_3) yêu cầu Admin phê duyệt riêng.");
            }
            if (currentMode == HealingLevel.LEVEL_0_MONITOR_ONLY && !adminApproved) {
                return new SafetyGuardDecision(false, true, false, "MONITOR_ONLY_MODE",
                        "Self-Healing đang ở chế độ LEVEL_0 (MONITOR_ONLY) — chỉ giám sát và đề xuất, chưa tự thực thi.");
            }
            if (playbook.requiredLevel().tier() > currentMode.tier() && !adminApproved) {
                return new SafetyGuardDecision(false, true, false, "HEALING_LEVEL_EXCEEDED",
                        "Playbook yêu cầu " + playbook.requiredLevel() + " vượt cấp hiện tại " + currentMode + ".");
            }
        }

        // 7. Duplicate in-flight resource lock check (§12, §22) — allow the same incident that already holds the lock
        String resourceKey = normalizeResourceKey(incident.affectedResource());
        String lockOwner = activeResourceLocks.get(resourceKey);
        if (!dryRun && lockOwner != null && !lockOwner.equals(incident.incidentId())) {
            return new SafetyGuardDecision(false, false, true, "RESOURCE_LOCKED_IN_FLIGHT",
                    "Đang có quy trình phục hồi hoặc bảo trì khác chạy trên tài nguyên " + incident.affectedResource() + ".");
        }

        // 8. Resource capacity check (skip GPU/heavy deferral ONLY for playbooks whose purpose IS relieving GPU/RAM/Disk pressure!)
        boolean isPressureReliefPlaybook = "PB_03_GPU_OOM".equals(playbook.playbookId())
                || "PB_04_RAM_PRESSURE".equals(playbook.playbookId())
                || "PB_19_DISK_PRESSURE".equals(playbook.playbookId());
        if (!dryRun && !isPressureReliefPlaybook) {
            if ((playbook.resourceClass() == TaskResourceClass.GPU_INFERENCE || playbook.resourceClass() == TaskResourceClass.GPU_TRAINING)
                    && gpuManager != null && gpuManager.isGpuBusy()) {
                return new SafetyGuardDecision(false, false, true, "GPU_BUSY_DEFER",
                        "GPU RTX 2050 đang bận phục vụ tác vụ khác — tạm hoãn để tránh OOM.");
            }
            if ((playbook.resourceClass() == TaskResourceClass.CPU_HEAVY
                    || playbook.resourceClass() == TaskResourceClass.EMBEDDING_WORKLOAD
                    || playbook.resourceClass() == TaskResourceClass.DISK_HEAVY)
                    && resourceMonitor != null && !resourceMonitor.isHeavyMaintenanceAllowed()) {
                return new SafetyGuardDecision(false, false, true, "RESOURCE_EXHAUSTED_DEFER",
                        "Tài nguyên RAM/CPU/VRAM đang quá tải — tạm hoãn tác vụ phục hồi nặng.");
            }
        }

        return new SafetyGuardDecision(true, false, false, "ALLOWED", "Đạt đủ điều kiện an toàn để thực thi.");
    }

    public boolean tryLockResource(String affectedResource) {
        return tryLockResource(affectedResource, "external-holder");
    }

    public boolean tryLockResource(String affectedResource, String ownerToken) {
        String key = normalizeResourceKey(affectedResource);
        String token = (ownerToken == null || ownerToken.isBlank()) ? "external-holder" : ownerToken;
        String prev = activeResourceLocks.putIfAbsent(key, token);
        return prev == null || prev.equals(token);
    }

    public void unlockResource(String affectedResource) {
        activeResourceLocks.remove(normalizeResourceKey(affectedResource));
    }

    public boolean isResourceLocked(String affectedResource) {
        return activeResourceLocks.containsKey(normalizeResourceKey(affectedResource));
    }

    private static String mapPlaybookToSecurityTool(RecoveryPlaybook pb, boolean dryRun) {
        if (dryRun) return "self_healing_diagnose";
        return switch (pb.requiredLevel()) {
            case LEVEL_0_MONITOR_ONLY -> "self_healing_diagnose";
            case LEVEL_1_SAFE_AUTO_RECOVERY -> "self_healing_safe_recovery";
            case LEVEL_2_CONTROLLED_RECOVERY -> "self_healing_controlled_recovery";
            case LEVEL_3_APPROVAL_REQUIRED -> "self_healing_high_risk_recovery";
        };
    }

    private static String normalizeResourceKey(String resource) {
        return resource == null ? "global" : resource.strip().toLowerCase(Locale.ROOT);
    }
}
