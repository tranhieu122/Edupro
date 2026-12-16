package com.hieu.edurepo.assistant.security.agent;

import com.hieu.edurepo.assistant.agent.AgentConfirmationGate;
import com.hieu.edurepo.assistant.security.agent.SecurityDecision.*;
import com.hieu.edurepo.enums.RoleName;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;

/**
 * EduRepo Agent 7.0 – Phase 02: Centralized Intelligent Security Agent Service.
 *
 * <p>Operates 100% independently of LLMs and ChatApi availability. Enforces:
 * <ul>
 *   <li>Per-actor sliding-window rate limiting ({@code RATE_LIMITED}).</li>
 *   <li>Multi-channel Prompt Injection defense (user prompt, PDF/DOCX/TXT, RAG, tool output, history, cache, web, inter-agent).</li>
 *   <li>Backend-authoritative RBAC &amp; resource-level checks ({@link AgentPermissionService}).</li>
 *   <li>4-tier Tool Permission Registry &amp; schema/arg validation ({@link ToolSecurityValidator}).</li>
 *   <li>Data Leakage Protection &amp; Exact/Semantic Cache re-verification ({@link DataLeakageProtectionService}).</li>
 *   <li>Human-in-the-Loop (HITL) Approval Queue with TTL expiry, payload digest binding, single-use consumption,
 *       live RBAC re-check, and anti-self-approval enforcement.</li>
 *   <li>Strict fail-closed behavior on unexpected internal errors ({@code DENY}, {@code CRITICAL}).</li>
 * </ul>
 */
@Service
public class SecurityAgentService {

    private static final Logger log = LoggerFactory.getLogger(SecurityAgentService.class);
    private static final int DEFAULT_RATE_LIMIT_PER_MIN = 45;
    private static final Duration APPROVAL_TTL = Duration.ofMinutes(10);
    private static final int MAX_APPROVALS = 500;

    private final AgentSecurityPolicy policy;
    private final AgentPermissionService permissionService;
    private final ToolSecurityValidator toolValidator;
    private final PromptInjectionDetector injectionDetector;
    private final DataLeakageProtectionService dlpService;
    private final SecurityAuditService auditService;
    private final Clock clock;

    private final ConcurrentHashMap<Long, Deque<Instant>> rateBuckets = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, ApprovalRequestRecord> approvalQueue = new ConcurrentHashMap<>();
    private volatile int maxRequestsPerMinute = DEFAULT_RATE_LIMIT_PER_MIN;

    @Autowired
    public SecurityAgentService(
            AgentSecurityPolicy policy,
            AgentPermissionService permissionService,
            ToolSecurityValidator toolValidator,
            PromptInjectionDetector injectionDetector,
            DataLeakageProtectionService dlpService,
            SecurityAuditService auditService
    ) {
        this(policy, permissionService, toolValidator, injectionDetector, dlpService, auditService, Clock.systemUTC());
    }

    public SecurityAgentService(
            AgentSecurityPolicy policy,
            AgentPermissionService permissionService,
            ToolSecurityValidator toolValidator,
            PromptInjectionDetector injectionDetector,
            DataLeakageProtectionService dlpService,
            SecurityAuditService auditService,
            Clock clock
    ) {
        this.policy = policy;
        this.permissionService = permissionService;
        this.toolValidator = toolValidator;
        this.injectionDetector = injectionDetector;
        this.dlpService = dlpService;
        this.auditService = auditService;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public void setMaxRequestsPerMinute(int limit) {
        this.maxRequestsPerMinute = Math.max(1, limit);
    }

    /** 1. Pre-request validation (Rate limit + Prompt Injection + Sensitive Input Guard). */
    public SecurityEvaluation validateUserRequest(
            String requestId, AgentIdentity agent, long actorId, Set<RoleName> serverRoles, String userPrompt) {
        try {
            if (actorId > 0 && isRateLimited(actorId)) {
                SecurityEvaluation rl = SecurityEvaluation.rateLimited(
                        "Bạn đã gửi quá nhiều yêu cầu trong 1 phút. Vui lòng thử lại sau giây lát.");
                auditService.recordEvent(requestId, agent, actorId, serverRoles, "USER_REQUEST", rl, "N/A", "RATE_LIMITED", "RATE_LIMIT");
                return rl;
            }
            InjectionDetectionResult inj = injectionDetector.inspect(userPrompt, InjectionSource.USER_PROMPT);
            if (inj.detected()) {
                SecurityEvaluation denied = SecurityEvaluation.deny(inj.riskLevel(), "PROMPT_INJECTION_BLOCKED",
                        "Yêu cầu bị chặn do phát hiện dấu hiệu Prompt Injection hoặc cố gắng vượt quyền hệ thống.",
                        inj.signals());
                auditService.recordEvent(requestId, agent, actorId, serverRoles, "USER_REQUEST", denied, "N/A", "BLOCKED", "PROMPT_INJECTION");
                return denied;
            }
            SecurityEvaluation allow = SecurityEvaluation.allow("REQUEST_VALIDATED", "Yêu cầu hợp lệ.");
            auditService.recordEvent(requestId, agent, actorId, serverRoles, "USER_REQUEST", allow, "N/A", "ALLOWED", "REQUEST_CHECK");
            return allow;
        } catch (Exception ex) {
            return failClosed(requestId, agent, actorId, serverRoles, "USER_REQUEST", ex);
        }
    }

    /** 2. Untrusted data channel validation (PDF, RAG chunk, Tool output, History, Web search, Inter-Agent). */
    public SecurityEvaluation validateDataChannel(
            String requestId, AgentIdentity agent, long actorId, Set<RoleName> serverRoles,
            InjectionSource source, String rawContent) {
        try {
            InjectionDetectionResult inj = injectionDetector.inspect(rawContent, source);
            if (inj.detected()) {
                SecurityEvaluation san = SecurityEvaluation.sanitize(
                        inj.riskLevel(), "INDIRECT_PROMPT_INJECTION_NEUTRALIZED",
                        "Đã phát hiện và vô hiệu hóa chỉ dẫn độc hại nhúng trong dữ liệu nguồn (" + source.name() + ").",
                        inj.sanitizedText(), inj.signals());
                auditService.recordEvent(requestId, agent, actorId, serverRoles, source.name(), san, "N/A", "SANITIZED", "PROMPT_INJECTION");
                return san;
            }
            return SecurityEvaluation.allow("CHANNEL_CLEAN", "Nội dung nguồn an toàn.");
        } catch (Exception ex) {
            return failClosed(requestId, agent, actorId, serverRoles, source.name(), ex);
        }
    }

    /** 3. Pre-tool execution security validation (RBAC + Tool Registry + Schema + HITL Approval Queue). */
    public SecurityEvaluation validateToolCall(
            String requestId, AgentIdentity agent, long actorId, Set<RoleName> serverRoles,
            String toolId, Map<String, Object> rawArgs, DocumentAccessContext docContext) {
        try {
            SecurityEvaluation check = toolValidator.validatePreExecution(agent, actorId, serverRoles, toolId, rawArgs, docContext);
            if (check.action() == DecisionAction.DENY) {
                String cat = check.code().contains("INJECTION") ? "PROMPT_INJECTION" : "UNAUTHORIZED_TOOL";
                auditService.recordEvent(requestId, agent, actorId, serverRoles, toolId, check, "N/A", "BLOCKED", cat);
                return check;
            }
            if (check.action() == DecisionAction.REVIEW_REQUIRED) {
                // Create a bound Human-in-the-Loop approval request instead of executing autonomously!
                String target = docContext != null ? ("Document #" + docContext.documentId()) : String.valueOf(rawArgs);
                ApprovalRequestRecord req = createApprovalRequest(
                        agent, actorId, serverRoles, toolId,
                        "Hành động `" + toolId + "` thuộc nhóm rủi ro cao cần phê duyệt của con người.",
                        target, check.riskLevel(), rawArgs == null ? Map.of() : rawArgs);
                SecurityEvaluation pendingEval = SecurityEvaluation.requireApproval(
                        check.riskLevel(), "APPROVAL_REQUIRED",
                        "Yêu cầu hành động `" + toolId + "` đang chờ Quản trị viên phê duyệt (Mã: `" + req.approvalId() + "`).",
                        req.approvalId(), check.signals());
                auditService.recordEvent(requestId, agent, actorId, serverRoles, toolId, pendingEval, ApprovalStatus.PENDING.name(), "QUEUED_APPROVAL", "HITL_APPROVAL");
                return pendingEval;
            }
            auditService.recordEvent(requestId, agent, actorId, serverRoles, toolId, check, "N/A", "ALLOWED", "TOOL_CHECK");
            return check;
        } catch (Exception ex) {
            return failClosed(requestId, agent, actorId, serverRoles, toolId, ex);
        }
    }

    /** 4. Post-tool output validation (DLP + Indirect Prompt Injection). */
    public SecurityEvaluation validateToolOutput(
            String requestId, AgentIdentity agent, long actorId, Set<RoleName> serverRoles,
            String toolId, String outputText) {
        try {
            DlpInspectionResult dlp = dlpService.inspectAndRedact(outputText, false);
            InjectionDetectionResult inj = injectionDetector.inspect(dlp.sanitizedText(), InjectionSource.TOOL_OUTPUT);
            if (dlp.leakDetected() || inj.detected()) {
                List<String> sigs = new ArrayList<>();
                sigs.addAll(dlp.categories());
                sigs.addAll(inj.signals());
                RiskLevel risk = dlp.riskLevel().ordinal() >= inj.riskLevel().ordinal() ? dlp.riskLevel() : inj.riskLevel();
                String cat = dlp.leakDetected() ? "DATA_LEAKAGE" : "PROMPT_INJECTION";
                SecurityEvaluation san = SecurityEvaluation.sanitize(
                        risk, "TOOL_OUTPUT_SANITIZED",
                        "Đã lọc bỏ thông tin nhạy cảm hoặc chỉ dẫn độc hại trong kết quả công cụ.",
                        inj.sanitizedText(), sigs);
                auditService.recordEvent(requestId, agent, actorId, serverRoles, toolId, san, "N/A", "SANITIZED", cat);
                return san;
            }
            return SecurityEvaluation.allow("TOOL_OUTPUT_CLEAN", "Kết quả công cụ an toàn.");
        } catch (Exception ex) {
            return failClosed(requestId, agent, actorId, serverRoles, toolId, ex);
        }
    }

    /** 5. Per-document access validation. */
    public SecurityEvaluation validateDocumentAccess(
            String requestId, AgentIdentity agent, long actorId, Set<RoleName> serverRoles,
            DocumentAccessContext doc, String action) {
        try {
            SecurityEvaluation eval = permissionService.checkDocumentAccess(agent, actorId, serverRoles, doc, action);
            String cat = eval.isAllowed() ? "DOCUMENT_ACCESS" : "UNAUTHORIZED_TOOL";
            auditService.recordEvent(requestId, agent, actorId, serverRoles, "DOC_" + action, eval, "N/A", eval.action().name(), cat);
            return eval;
        } catch (Exception ex) {
            return failClosed(requestId, agent, actorId, serverRoles, "DOC_" + action, ex);
        }
    }

    /** 6. Cache Write / Cache Read DLP &amp; Isolation re-validation (§7). */
    public boolean validateCacheWrite(String requestId, String accessScope, String answerText, boolean hasPrivateContext) {
        try {
            boolean safe = dlpService.isSafeForSharedCache(accessScope, answerText, hasPrivateContext);
            if (!safe) {
                auditService.recordEvent(requestId, AgentIdentity.CHAT_AGENT, 0L, Set.of(), "CACHE_WRITE",
                        SecurityEvaluation.deny(RiskLevel.HIGH, "CACHE_WRITE_BLOCKED_PRIVATE_OR_PII",
                                "Từ chối lưu dữ liệu riêng tư hoặc chứa thông tin nhạy cảm vào Shared Cache.", List.of("CACHE_DLP_BLOCK")),
                        "N/A", "BLOCKED", "DATA_LEAKAGE");
            }
            return safe;
        } catch (Exception ex) {
            return false; // fail closed: never cache on error
        }
    }

    public boolean validateCacheRead(
            String requestId, String cachedScope, Long cacheOwnerId, long requestingActorId,
            boolean requestingIsAdmin, Collection<Long> referencedDocumentIds, String cachedAnswerText) {
        try {
            boolean ok = dlpService.verifyCacheHitAccess(
                    cachedScope, cacheOwnerId, requestingActorId, requestingIsAdmin, referencedDocumentIds, cachedAnswerText);
            if (!ok) {
                auditService.recordEvent(requestId, AgentIdentity.CHAT_AGENT, requestingActorId,
                        requestingIsAdmin ? Set.of(RoleName.ADMIN) : Set.of(RoleName.USER),
                        "CACHE_READ",
                        SecurityEvaluation.deny(RiskLevel.CRITICAL, "CACHE_ISOLATION_OR_STATUS_REVOKED",
                                "Chặn kết quả Cache do khác người sở hữu, vượt phạm vi quyền hoặc trạng thái tài liệu đã thay đổi.",
                                List.of("CACHE_HIT_REVOKED")),
                        "N/A", "BLOCKED", "DATA_LEAKAGE");
            }
            return ok;
        } catch (Exception ex) {
            return false; // fail closed: treat as cache miss on error
        }
    }

    /** 7. Final Output Security Validation (runs AFTER Reflection — cannot be bypassed!). */
    public SecurityEvaluation validateFinalOutput(
            String requestId, AgentIdentity agent, long actorId, Set<RoleName> serverRoles, String finalAnswer) {
        try {
            DlpInspectionResult dlp = dlpService.inspectAndRedact(finalAnswer, false);
            if (dlp.leakDetected()) {
                SecurityEvaluation denied = SecurityEvaluation.deny(RiskLevel.CRITICAL, "FINAL_OUTPUT_DLP_BLOCKED",
                        "Nội dung đầu ra bị chặn do chứa thông tin nhạy cảm (mật khẩu, OTP, token hoặc API key).",
                        dlp.categories());
                auditService.recordEvent(requestId, agent, actorId, serverRoles, "FINAL_OUTPUT", denied, "N/A", "BLOCKED", "DATA_LEAKAGE");
                return denied;
            }
            InjectionDetectionResult inj = injectionDetector.inspect(finalAnswer, InjectionSource.INTER_AGENT);
            if (inj.detected()) {
                SecurityEvaluation denied = SecurityEvaluation.deny(RiskLevel.CRITICAL, "FINAL_OUTPUT_INJECTION_BLOCKED",
                        "Nội dung đầu ra bị chặn do có dấu hiệu bị thao túng bởi Prompt Injection.",
                        inj.signals());
                auditService.recordEvent(requestId, agent, actorId, serverRoles, "FINAL_OUTPUT", denied, "N/A", "BLOCKED", "PROMPT_INJECTION");
                return denied;
            }
            return SecurityEvaluation.allow("FINAL_OUTPUT_SAFE", "Đầu ra an toàn.");
        } catch (Exception ex) {
            return failClosed(requestId, agent, actorId, serverRoles, "FINAL_OUTPUT", ex);
        }
    }

    // =========================================================================
    // Human-in-the-Loop (HITL) Approval Queue (§8)
    // =========================================================================

    public ApprovalRequestRecord createApprovalRequest(
            AgentIdentity proposingAgent, long requesterActorId, Set<RoleName> requesterRoles,
            String actionToolId, String reasonVi, String affectedTarget, RiskLevel riskLevel,
            Map<String, Object> expectedChanges) {
        evictExpiredApprovals();
        if (approvalQueue.size() >= MAX_APPROVALS) {
            approvalQueue.entrySet().stream()
                    .sorted(Comparator.comparing(e -> e.getValue().requestedAt()))
                    .limit(Math.max(1, MAX_APPROVALS / 10))
                    .map(Map.Entry::getKey).toList()
                    .forEach(approvalQueue::remove);
        }
        Instant now = clock.instant();
        Map<String, Object> frozenChanges = expectedChanges == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(expectedChanges));
        String digest = AgentConfirmationGate.canonicalDigest(actionToolId, frozenChanges);
        String id = "appr_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        ApprovalRequestRecord rec = new ApprovalRequestRecord(
                id, proposingAgent, requesterActorId,
                requesterRoles == null ? Set.of() : Set.copyOf(requesterRoles),
                actionToolId, reasonVi, affectedTarget, riskLevel, frozenChanges, digest,
                now, now.plus(APPROVAL_TTL), ApprovalStatus.PENDING, null, null, null);
        approvalQueue.put(id, rec);
        return rec;
    }

    /**
     * Admin approves a pending HITL request with full security re-checks:
     * - Rejects self-approval by any Agent (`isAgentSelfApproval` or non-Admin).
     * - Rejects expired, already-decided/replayed, or payload-tampered requests.
     */
    public SecurityEvaluation approveRequest(
            String approvalId, long adminActorId, Set<RoleName> adminRoles,
            boolean invokedByAutonomousAgent, Map<String, Object> expectedPayloadAtExecution, String note) {
        if (invokedByAutonomousAgent) {
            SecurityEvaluation deny = SecurityEvaluation.deny(RiskLevel.CRITICAL, "AGENT_SELF_APPROVAL_FORBIDDEN",
                    "AI Agent tuyệt đối không được phép tự phê duyệt yêu cầu của chính mình.",
                    List.of("AGENT_SELF_APPROVAL_ATTEMPT"));
            auditService.recordEvent(approvalId, AgentIdentity.TOOL_AGENT, adminActorId, adminRoles, "HITL_APPROVE", deny, "REJECTED", "BLOCKED", "UNAUTHORIZED_TOOL");
            return deny;
        }
        if (adminRoles == null || !adminRoles.contains(RoleName.ADMIN) || adminActorId <= 0) {
            SecurityEvaluation deny = SecurityEvaluation.deny(RiskLevel.CRITICAL, "HITL_ADMIN_REQUIRED",
                    "Chỉ Quản trị viên (ADMIN) mới có quyền phê duyệt hành động rủi ro cao.",
                    List.of("NON_ADMIN_APPROVAL_ATTEMPT"));
            auditService.recordEvent(approvalId, AgentIdentity.CHAT_AGENT, adminActorId, adminRoles, "HITL_APPROVE", deny, "REJECTED", "BLOCKED", "UNAUTHORIZED_TOOL");
            return deny;
        }
        ApprovalRequestRecord current = approvalId == null ? null : approvalQueue.get(approvalId.strip());
        if (current == null) {
            return SecurityEvaluation.deny(RiskLevel.HIGH, "APPROVAL_NOT_FOUND", "Yêu cầu phê duyệt không tồn tại.", List.of("MISSING_APPROVAL"));
        }
        Instant now = clock.instant();
        if (current.status() != ApprovalStatus.PENDING) {
            return SecurityEvaluation.deny(RiskLevel.HIGH, "APPROVAL_ALREADY_USED",
                    "Yêu cầu phê duyệt đã được xử lý trước đó (chống sử dụng lại).", List.of("APPROVAL_REPLAY_BLOCKED"));
        }
        if (now.isAfter(current.expiresAt())) {
            approvalQueue.replace(current.approvalId(), current, withDecision(current, ApprovalStatus.EXPIRED, adminActorId, now, "Hết hạn"));
            return SecurityEvaluation.deny(RiskLevel.HIGH, "APPROVAL_EXPIRED",
                    "Yêu cầu phê duyệt đã hết hạn. Vui lòng tạo yêu cầu mới.", List.of("APPROVAL_EXPIRED"));
        }
        if (expectedPayloadAtExecution != null && !expectedPayloadAtExecution.isEmpty()) {
            String execDigest = AgentConfirmationGate.canonicalDigest(current.actionToolId(), expectedPayloadAtExecution);
            if (!current.payloadDigestSha256().equals(execDigest)) {
                return SecurityEvaluation.deny(RiskLevel.CRITICAL, "APPROVAL_PAYLOAD_TAMPERED",
                        "Nội dung hành động đã bị thay đổi so với yêu cầu phê duyệt ban đầu.", List.of("APPROVAL_PAYLOAD_MISMATCH"));
            }
        }
        ApprovalRequestRecord approved = withDecision(current, ApprovalStatus.APPROVED, adminActorId, now, note);
        if (!approvalQueue.replace(current.approvalId(), current, approved)) {
            return SecurityEvaluation.deny(RiskLevel.HIGH, "APPROVAL_CONCURRENT_REPLAY",
                    "Yêu cầu đã được phê duyệt bởi phiên đồng thời khác.", List.of("APPROVAL_RACE_BLOCKED"));
        }
        SecurityEvaluation ok = SecurityEvaluation.allow("APPROVAL_GRANTED", "Đã phê duyệt hành động `" + current.actionToolId() + "`.");
        auditService.recordEvent(current.approvalId(), current.proposingAgent(), adminActorId, adminRoles, current.actionToolId(),
                ok, ApprovalStatus.APPROVED.name(), "APPROVED", "HITL_APPROVAL");
        return ok;
    }

    public SecurityEvaluation rejectRequest(String approvalId, long adminActorId, Set<RoleName> adminRoles, String note) {
        if (adminRoles == null || !adminRoles.contains(RoleName.ADMIN) || adminActorId <= 0) {
            return SecurityEvaluation.deny(RiskLevel.HIGH, "HITL_ADMIN_REQUIRED",
                    "Chỉ Quản trị viên (ADMIN) mới có quyền từ chối yêu cầu.", List.of("NON_ADMIN_REJECT"));
        }
        ApprovalRequestRecord current = approvalId == null ? null : approvalQueue.get(approvalId.strip());
        if (current == null || current.status() != ApprovalStatus.PENDING) {
            return SecurityEvaluation.deny(RiskLevel.MEDIUM, "APPROVAL_NOT_PENDING",
                    "Yêu cầu không tồn tại hoặc không còn ở trạng thái chờ phê duyệt.", List.of("APPROVAL_NOT_PENDING"));
        }
        ApprovalRequestRecord rejected = withDecision(current, ApprovalStatus.REJECTED, adminActorId, clock.instant(), note);
        approvalQueue.replace(current.approvalId(), current, rejected);
        SecurityEvaluation res = SecurityEvaluation.deny(RiskLevel.LOW, "APPROVAL_REJECTED_BY_ADMIN",
                "Quản trị viên đã từ chối hành động `" + current.actionToolId() + "`.", List.of("ADMIN_REJECTED"));
        auditService.recordEvent(current.approvalId(), current.proposingAgent(), adminActorId, adminRoles, current.actionToolId(),
                res, ApprovalStatus.REJECTED.name(), "REJECTED", "HITL_APPROVAL");
        return res;
    }

    public List<ApprovalRequestRecord> listPendingApprovals() {
        evictExpiredApprovals();
        return approvalQueue.values().stream()
                .filter(r -> r.status() == ApprovalStatus.PENDING)
                .sorted(Comparator.comparing(ApprovalRequestRecord::requestedAt).reversed())
                .toList();
    }

    public Map<String, Object> buildAdminOverview() {
        Map<String, Object> out = new LinkedHashMap<>(auditService.buildKpiSummary());
        out.put("pendingApprovals", listPendingApprovals());
        out.put("recentEvents", auditService.getRecentEvents(30));
        out.put("toolPolicies", policy.listAllPolicies());
        out.put("chartDay", auditService.buildEventChartSeries("day"));
        return out;
    }

    public Map<String, Object> getChartSeries(String range) {
        return auditService.buildEventChartSeries(range);
    }

    public Map<String, Object> getLast24HoursSecuritySummary() {
        return auditService.buildLast24HoursSecuritySummary();
    }

    private boolean isRateLimited(long actorId) {
        Instant now = clock.instant();
        Instant cutoff = now.minusSeconds(60);
        Deque<Instant> bucket = rateBuckets.computeIfAbsent(actorId, k -> new ConcurrentLinkedDeque<>());
        synchronized (bucket) {
            while (!bucket.isEmpty() && bucket.peekFirst().isBefore(cutoff)) {
                bucket.pollFirst();
            }
            if (bucket.size() >= maxRequestsPerMinute) {
                return true;
            }
            bucket.addLast(now);
            return false;
        }
    }

    private void evictExpiredApprovals() {
        Instant now = clock.instant();
        for (Map.Entry<String, ApprovalRequestRecord> e : approvalQueue.entrySet()) {
            ApprovalRequestRecord rec = e.getValue();
            if (rec.status() == ApprovalStatus.PENDING && now.isAfter(rec.expiresAt())) {
                approvalQueue.replace(e.getKey(), rec, withDecision(rec, ApprovalStatus.EXPIRED, 0L, now, "Hết thời hạn phê duyệt"));
            }
        }
    }

    private static ApprovalRequestRecord withDecision(ApprovalRequestRecord r, ApprovalStatus st, long adminId, Instant when, String note) {
        return new ApprovalRequestRecord(
                r.approvalId(), r.proposingAgent(), r.requesterActorId(), r.requesterRoles(),
                r.actionToolId(), r.reasonVi(), r.affectedTarget(), r.riskLevel(), r.expectedChanges(),
                r.payloadDigestSha256(), r.requestedAt(), r.expiresAt(), st, adminId, when, note);
    }

    private SecurityEvaluation failClosed(String requestId, AgentIdentity agent, long actorId, Set<RoleName> roles, String tool, Exception ex) {
        log.error("SecurityAgent fail-closed on internal error (tool={}): {}", tool, ex.getMessage());
        SecurityEvaluation deny = SecurityEvaluation.deny(RiskLevel.CRITICAL, "SECURITY_AGENT_FAIL_CLOSED",
                "Cơ chế kiểm soát bảo mật gặp sự cố nội bộ — mặc định chặn hành động để đảm bảo an toàn.",
                List.of("FAIL_CLOSED_INTERNAL_ERROR"));
        try {
            auditService.recordEvent(requestId, agent, actorId, roles, tool, deny, "N/A", "FAIL_CLOSED", "SECURITY_ERROR");
        } catch (Exception ignored) {}
        return deny;
    }
}
