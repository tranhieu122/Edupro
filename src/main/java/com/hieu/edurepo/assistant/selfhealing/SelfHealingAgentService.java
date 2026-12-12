package com.hieu.edurepo.assistant.selfhealing;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.governance.AgentErrorGovernance;
import com.hieu.edurepo.assistant.governance.GlobalExecutionContext;
import com.hieu.edurepo.assistant.governance.GlobalExecutionContext.WorkloadProfile;
import com.hieu.edurepo.assistant.knowledge.KnowledgeAgentService;
import com.hieu.edurepo.assistant.memory.agent.MemoryAgentModels.*;
import com.hieu.edurepo.assistant.memory.agent.MemoryAgentService;
import com.hieu.edurepo.assistant.security.agent.SecurityDecision.AgentIdentity;
import com.hieu.edurepo.assistant.selfhealing.IncidentClassificationService.ClassificationResult;
import com.hieu.edurepo.assistant.selfhealing.IncidentCorrelationService.CorrelationDecision;
import com.hieu.edurepo.assistant.selfhealing.SelfHealingModels.*;
import com.hieu.edurepo.enums.RoleName;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Unified Intelligent Self-Healing Agent Service (EduRepo Agent 7.0 – Phase 07).
 *
 * <p>Executes the bounded, permission-guarded Adaptive Recovery Loop:
 * {@code Detect → Classify → Correlate → Diagnose (RCA) → Retrieve Experience → Select Strategy →
 * Authorize (SafetyGuard + SecurityAgent) → Execute (Task Scheduler) → Verify (Java + Reflection) →
 * Resolve / Rollback / Alternate Strategy / Escalate → Learn (Memory Agent)}.</p>
 */
@Service
public class SelfHealingAgentService {

    private static final Logger log = LoggerFactory.getLogger(SelfHealingAgentService.class);
    private static final int MAX_EVENTS = 500;
    private static final int MAX_INCIDENTS = 400;

    private final ReentrantLock persistLock = new ReentrantLock();
    private final AtomicBoolean persistDirty = new AtomicBoolean(false);

    private final SelfHealingPolicy policy;
    private final IncidentDetectionService detectionService;
    private final IncidentClassificationService classificationService;
    private final IncidentCorrelationService correlationService;
    private final RootCauseAnalysisService rcaService;
    private final RecoveryPlaybookRegistry playbookRegistry;
    private final RecoveryStrategyService strategyService;
    private final RecoverySafetyGuard safetyGuard;
    private final RecoveryCircuitBreaker circuitBreaker;
    private final RecoveryExecutionService executionService;
    private final RecoveryVerificationService verificationService;
    private final RecoveryRollbackService rollbackService;
    private final RecoveryEscalationService escalationService;
    private final PredictiveFailureDetector predictiveDetector;
    private final SelfHealingMetricsService metricsService;
    private final MemoryAgentService memoryAgentService;
    private final KnowledgeAgentService knowledgeAgentService;
    private final AgentErrorGovernance errorGovernance;
    private final AssistantProperties assistantProperties;
    private final ObjectMapper objectMapper;

    private final ConcurrentHashMap<String, IncidentRecord> incidents = new ConcurrentHashMap<>();
    private final Deque<IncidentEvent> eventLog = new ConcurrentLinkedDeque<>();
    private final ConcurrentHashMap<String, String> subCategoryByIncident = new ConcurrentHashMap<>();
    private volatile boolean autoHealingPausedByAdmin = false;

    @Autowired
    public SelfHealingAgentService(
            SelfHealingPolicy policy,
            IncidentDetectionService detectionService,
            IncidentClassificationService classificationService,
            IncidentCorrelationService correlationService,
            RootCauseAnalysisService rcaService,
            RecoveryPlaybookRegistry playbookRegistry,
            RecoveryStrategyService strategyService,
            RecoverySafetyGuard safetyGuard,
            RecoveryCircuitBreaker circuitBreaker,
            RecoveryExecutionService executionService,
            RecoveryVerificationService verificationService,
            RecoveryRollbackService rollbackService,
            RecoveryEscalationService escalationService,
            PredictiveFailureDetector predictiveDetector,
            SelfHealingMetricsService metricsService,
            @Autowired(required = false) MemoryAgentService memoryAgentService,
            @Lazy @Autowired(required = false) KnowledgeAgentService knowledgeAgentService,
            @Autowired(required = false) AgentErrorGovernance errorGovernance,
            @Autowired(required = false) AssistantProperties assistantProperties,
            ObjectMapper objectMapper
    ) {
        this.policy = policy;
        this.detectionService = detectionService;
        this.classificationService = classificationService;
        this.correlationService = correlationService;
        this.rcaService = rcaService;
        this.playbookRegistry = playbookRegistry;
        this.strategyService = strategyService;
        this.safetyGuard = safetyGuard;
        this.circuitBreaker = circuitBreaker;
        this.executionService = executionService;
        this.verificationService = verificationService;
        this.rollbackService = rollbackService;
        this.escalationService = escalationService;
        this.predictiveDetector = predictiveDetector;
        this.metricsService = metricsService;
        this.memoryAgentService = memoryAgentService;
        this.knowledgeAgentService = knowledgeAgentService;
        this.errorGovernance = errorGovernance;
        this.assistantProperties = assistantProperties;
        this.objectMapper = objectMapper;
        loadPersistedState();
    }

    // -------------------------------------------------------------------------
    // Core Adaptive Recovery Loop (§11, §16)
    // -------------------------------------------------------------------------

    /** Processes an incoming fault signal through the full Self-Healing pipeline. */
    public SelfHealingOutcome reportAndHandle(IncidentSignal signal) {
        return reportAndHandle(signal, false, false);
    }

    public SelfHealingOutcome reportAndHandle(IncidentSignal signal, boolean dryRun, boolean adminApproved) {
        if (!policy.isEnabled()) {
            return new SelfHealingOutcome(false, false, dryRun, null, "Self-Healing Agent đang bị tắt qua cấu hình.");
        }
        long detectStart = System.currentTimeMillis();
        if (!detectionService.isActionableIncident(signal)) {
            return new SelfHealingOutcome(false, false, dryRun, null,
                    "Tín hiệu không đạt ngưỡng xác nhận sự cố (đã lọc cảnh báo nhiễu/trạng thái bình thường).");
        }

        Instant now = Instant.now();
        String fingerprint = detectionService.computeFingerprint(signal);
        ClassificationResult cls = classificationService.classify(signal);
        IncidentSeverity severity = classificationService.enforceSeverityFloor(cls.incidentType(), cls.severity());

        CorrelationDecision corr = correlationService.correlate(
                signal, cls.incidentType(), fingerprint, incidents.values(),
                policy.getCorrelationWindowSeconds(), now);

        // Merge into existing active correlated incident (prevents Incident Storm & Recovery Storm §6)
        if (corr.mergeIntoExisting() && corr.targetIncidentId() != null) {
            IncidentRecord existing = incidents.get(corr.targetIncidentId());
            if (existing != null) {
                List<String> corrSigs = new ArrayList<>(existing.correlatedSignalIds());
                corrSigs.add(signal.sourceComponent() + ":" + signal.errorCode() + "@" + now);
                IncidentRecord merged = new IncidentRecord(
                        existing.incidentId(), existing.correlationId(), existing.errorFingerprint(),
                        existing.incidentType(),
                        severity.rank() < existing.severity().rank() ? severity : existing.severity(),
                        existing.recoverability(), existing.status(), existing.sourceComponent(),
                        existing.affectedResource(), existing.title(), existing.errorCode(),
                        existing.sanitizedMessage(), existing.documentId(), existing.taskId(),
                        existing.idempotencyKey(), existing.cacheId(), existing.rca(),
                        existing.selectedPlaybookId(), existing.selectedPlaybookVersion(),
                        existing.recoveryAttemptCount(), existing.recurrenceCount(),
                        existing.resolutionMode(), existing.verificationStatus(),
                        existing.executionPrincipal(), existing.actorRoles(),
                        existing.firstDetectedAtUtc(), now.toString(), existing.resolvedAtUtc(),
                        existing.detectionLatencyMs(), existing.recoveryDurationMs(),
                        List.copyOf(corrSigs), existing.attempts(), existing.verifications(),
                        existing.rollbacks(), existing.escalation(), existing.metadata()
                );
                incidents.put(merged.incidentId(), merged);
                recordEvent(merged.incidentId(), merged.status(), merged.status(), "CORRELATED_MERGE",
                        signal.executionPrincipal(), corr.reasonVi());
                return new SelfHealingOutcome(true, true, dryRun, merged, corr.reasonVi());
            }
        }

        // Recurrence reopening (§16): NEVER hide a recurring RESOLVED incident!
        IncidentRecord incident;
        if (corr.reopenedRecurrence() && corr.targetIncidentId() != null && incidents.containsKey(corr.targetIncidentId())) {
            IncidentRecord prev = incidents.get(corr.targetIncidentId());
            IncidentRecord reopened = prev.withStatus(IncidentStatus.REOPENED);
            incident = new IncidentRecord(
                    reopened.incidentId(), reopened.correlationId(), reopened.errorFingerprint(),
                    reopened.incidentType(), severity, cls.recoverability(), IncidentStatus.REOPENED,
                    reopened.sourceComponent(), reopened.affectedResource(), reopened.title(),
                    signal.errorCode(), detectionService.sanitizeDiagnosticMessage(signal.message()),
                    reopened.documentId(), reopened.taskId(), reopened.idempotencyKey(), reopened.cacheId(),
                    reopened.rca(), reopened.selectedPlaybookId(), reopened.selectedPlaybookVersion(),
                    0, reopened.recurrenceCount() + 1, null, "REOPENED",
                    signal.executionPrincipal() == null ? "system-self-healing" : signal.executionPrincipal(),
                    signal.actorRoles() == null ? Set.of(RoleName.ADMIN) : signal.actorRoles(),
                    reopened.firstDetectedAtUtc(), now.toString(), null,
                    Math.max(1L, System.currentTimeMillis() - detectStart), 0L,
                    reopened.correlatedSignalIds(), reopened.attempts(), reopened.verifications(),
                    reopened.rollbacks(), null,
                    signal.metadata() == null ? reopened.metadata() : signal.metadata());
            incidents.put(incident.incidentId(), incident);
            subCategoryByIncident.put(incident.incidentId(), cls.subCategory());
            recordEvent(incident.incidentId(), IncidentStatus.RESOLVED, IncidentStatus.REOPENED, "INCIDENT_REOPENED",
                    incident.executionPrincipal(), "Sự cố tái phát lần #" + incident.recurrenceCount());
        } else {
            String incId = "inc_" + UUID.randomUUID().toString().substring(0, 10);
            String title = buildIncidentTitle(cls.incidentType(), signal);
            String cleanMsg = detectionService.sanitizeDiagnosticMessage(signal.message());
            incident = new IncidentRecord(
                    incId, corr.correlationId(), fingerprint, cls.incidentType(), severity, cls.recoverability(),
                    IncidentStatus.DETECTED,
                    signal.sourceComponent() == null ? "UNKNOWN" : signal.sourceComponent(),
                    signal.affectedResource() == null ? "system" : signal.affectedResource(),
                    title,
                    signal.errorCode() == null ? "UNKNOWN" : signal.errorCode(),
                    cleanMsg,
                    signal.documentId(), signal.taskId(), signal.idempotencyKey(), signal.cacheId(),
                    null, null, null, 0, 0, null, "PENDING",
                    signal.executionPrincipal() == null ? "system-self-healing" : signal.executionPrincipal(),
                    signal.actorRoles() == null ? Set.of() : signal.actorRoles(),
                    now.toString(), now.toString(), null,
                    Math.max(1L, System.currentTimeMillis() - detectStart), 0L,
                    List.of(signal.sourceComponent() + ":" + signal.errorCode()),
                    List.of(), List.of(), List.of(), null,
                    signal.metadata() == null ? Map.of() : new LinkedHashMap<>(signal.metadata()));
            incidents.put(incId, incident);
            subCategoryByIncident.put(incId, cls.subCategory());
            trimOldIncidentsIfNeeded();
            recordEvent(incId, null, IncidentStatus.DETECTED, "INCIDENT_DETECTED", incident.executionPrincipal(), title);
        }

        // Transition: DETECTED/REOPENED -> CLASSIFIED -> DIAGNOSING -> DIAGNOSED
        incident = transition(incident, IncidentStatus.CLASSIFIED, "CLASSIFIED", incident.executionPrincipal(),
                cls.incidentType() + " / " + severity + " / " + cls.recoverability());
        incident = transition(incident, IncidentStatus.DIAGNOSING, "RCA_STARTED", incident.executionPrincipal(),
                "Thu thập bằng chứng và truy xuất kinh nghiệm Memory Agent.");

        RootCauseAnalysis rca = rcaService.analyze(incident, corr.rootCauseCandidate());
        incident = withRca(incident, rca);
        incident = transition(incident, IncidentStatus.DIAGNOSED, "RCA_COMPLETED", incident.executionPrincipal(),
                rca.certainty() + ": " + rca.rootCauseSummaryVi());

        // Security incident or UNKNOWN high-severity failure -> immediate Escalation (§5, §7, §21)
        if (incident.incidentType() == IncidentType.SECURITY_INCIDENT) {
            incident = escalateIncident(incident, "Sự cố bảo mật bắt buộc Admin xử lý trực tiếp — cấm tự bỏ qua.");
            persistCompactStateSafely();
            return new SelfHealingOutcome(true, false, dryRun, incident,
                    "Đã phát hiện sự cố bảo mật và chuyển khẩn cấp tới Admin.");
        }
        if (incident.incidentType() == IncidentType.DATA_INTEGRITY_FAILURE && !adminApproved && !dryRun) {
            incident = transition(incident, IncidentStatus.WAITING_FOR_APPROVAL, "APPROVAL_REQUIRED",
                    incident.executionPrincipal(), "Sự cố toàn vẹn dữ liệu yêu cầu Admin phê duyệt trước khi khôi phục.");
            persistCompactStateSafely();
            return new SelfHealingOutcome(true, false, dryRun, incident,
                    "Sự cố toàn vẹn dữ liệu đang chờ Admin phê duyệt.");
        }
        if (incident.incidentType() == IncidentType.UNKNOWN_FAILURE) {
            incident = escalateIncident(incident, "Không xác định được nguyên nhân gốc (UNKNOWN) — chuyển Admin kiểm tra.");
            persistCompactStateSafely();
            return new SelfHealingOutcome(true, false, dryRun, incident,
                    "Nguyên nhân chưa xác định (UNKNOWN) — đã chuyển Admin kiểm tra.");
        }

        if (autoHealingPausedByAdmin && !adminApproved && !dryRun) {
            incident = transition(incident, IncidentStatus.MONITORING, "AUTO_HEALING_PAUSED",
                    incident.executionPrincipal(), "Admin đang tạm dừng tự động phục hồi — chỉ giám sát.");
            persistCompactStateSafely();
            return new SelfHealingOutcome(true, false, dryRun, incident,
                    "Đã ghi nhận và chẩn đoán sự cố (tự phục hồi đang tạm dừng bởi Admin).");
        }

        return runAdaptiveRecoveryLoop(incident, cls.subCategory(), dryRun, adminApproved, incident.actorRoles());
    }

    /**
     * Bounded Adaptive Recovery Loop (§11): tries up to {@code maxStrategies} distinct playbooks
     * and {@code maxRecoveryAttempts} total attempts inside a shared {@link GlobalExecutionContext}.
     */
    private SelfHealingOutcome runAdaptiveRecoveryLoop(
            IncidentRecord incident,
            String subCategory,
            boolean dryRun,
            boolean adminApproved,
            Set<RoleName> currentActorRoles
    ) {
        long loopStart = System.currentTimeMillis();
        long deadlineMs = loopStart + policy.getMaxIncidentProcessingMs();
        Double healthBefore = verificationService.sampleHealthScore();

        try (GlobalExecutionContext.Scope scope = GlobalExecutionContext.openOrJoin(
                incident.incidentId(), incident.executionPrincipal(),
                WorkloadProfile.INTERACTIVE_CHAT, Instant.ofEpochMilli(deadlineMs))) {
            try (AutoCloseable agentGuard = scope.context().enterAgent("SELF_HEALING_AGENT")) {
                List<RecoveryPlaybook> candidates = strategyService.selectStrategies(incident, subCategory, Set.of());
                if (candidates.isEmpty()) {
                    if (dryRun) {
                        recordEvent(incident.incidentId(), incident.status(), incident.status(), "DRY_RUN_NO_PLAYBOOK",
                                incident.executionPrincipal(), "DRY RUN: Không có Recovery Playbook đã phê duyệt phù hợp.");
                        return new SelfHealingOutcome(true, false, true, incident,
                                "DRY RUN: Không tìm thấy Recovery Playbook đã phê duyệt phù hợp (không thay đổi trạng thái sự cố).");
                    }
                    incident = escalateIncident(incident, "Không tìm thấy Recovery Playbook đã phê duyệt phù hợp.");
                    persistCompactStateSafely();
                    return new SelfHealingOutcome(true, false, dryRun, incident,
                            "Không có Playbook được phê duyệt phù hợp — đã chuyển Admin.");
                }

                // Enforce max concurrency lock on affected resource (§12, §22)
                boolean locked = dryRun || safetyGuard.tryLockResource(incident.affectedResource(), incident.incidentId());
                if (!locked) {
                    incident = transition(incident, IncidentStatus.WAITING_FOR_RESOURCES, "RESOURCE_LOCKED",
                            incident.executionPrincipal(), "Tài nguyên đang có quy trình phục hồi khác chạy.");
                    persistCompactStateSafely();
                    return new SelfHealingOutcome(true, false, dryRun, incident,
                            "Đã tránh chạy trùng — tài nguyên đang được xử lý bởi quy trình khác.");
                }

                try {
                    int totalAttemptsUsed = incident.recoveryAttemptCount();
                    int maxAttempts = policy.getMaxRecoveryAttempts();
                    int strategiesTried = 0;
                    int maxStrategies = policy.getMaxStrategies();

                    List<RecoveryAttempt> allAttempts = new ArrayList<>(incident.attempts());
                    List<RecoveryVerification> allVerifications = new ArrayList<>(incident.verifications());
                    List<RecoveryRollback> allRollbacks = new ArrayList<>(incident.rollbacks());

                    for (RecoveryPlaybook playbook : candidates) {
                        if (strategiesTried >= maxStrategies || totalAttemptsUsed >= maxAttempts) break;
                        if (System.currentTimeMillis() >= deadlineMs) break;

                        // Check SafetyGuard (RBAC, SecurityAgent veto, Approved Playbook, Healing Level, Circuit Breaker, Resources)
                        SafetyGuardDecision guard = safetyGuard.evaluate(
                                incident, playbook, dryRun, adminApproved, currentActorRoles);

                        if (!guard.allowed()) {
                            if (dryRun) {
                                recordEvent(incident.incidentId(), incident.status(), incident.status(), "DRY_RUN_GUARD_BLOCKED",
                                        incident.executionPrincipal(), guard.reasonVi());
                                return new SelfHealingOutcome(true, false, true, incident,
                                        "DRY RUN bị chặn bởi Safety Guard (" + guard.code() + "): " + guard.reasonVi());
                            }
                            if (guard.requiresAdminApproval()) {
                                incident = withSelectedPlaybook(incident, playbook);
                                incident = transition(incident, IncidentStatus.WAITING_FOR_APPROVAL, guard.code(),
                                        incident.executionPrincipal(), guard.reasonVi());
                                persistCompactStateSafely();
                                return new SelfHealingOutcome(true, false, dryRun, incident, guard.reasonVi());
                            }
                            if (guard.deferForResources()) {
                                incident = withSelectedPlaybook(incident, playbook);
                                incident = transition(incident, IncidentStatus.WAITING_FOR_RESOURCES, guard.code(),
                                        incident.executionPrincipal(), guard.reasonVi());
                                persistCompactStateSafely();
                                return new SelfHealingOutcome(true, false, dryRun, incident, guard.reasonVi());
                            }
                            // Hard security/policy/circuit-breaker refusal -> escalate cleanly without retrying
                            incident = escalateIncident(incident, guard.reasonVi());
                            persistCompactStateSafely();
                            return new SelfHealingOutcome(true, false, dryRun, incident, guard.reasonVi());
                        }

                        // Dry Run executes purely read-only BEFORE any state transition or live map mutation (§28)
                        if (dryRun) {
                            RecoveryAttempt dryAtt = executionService.execute(incident, playbook, totalAttemptsUsed + 1, true);
                            List<RecoveryAttempt> previewAttempts = new ArrayList<>(allAttempts);
                            previewAttempts.add(dryAtt);
                            IncidentRecord preview = buildDryRunPreview(incident, playbook, previewAttempts);
                            recordEvent(incident.incidentId(), incident.status(), incident.status(), "DRY_RUN_COMPLETED",
                                    incident.executionPrincipal(), dryAtt.summaryVi());
                            return new SelfHealingOutcome(true, false, true, preview, dryAtt.summaryVi());
                        }

                        strategiesTried++;
                        incident = withSelectedPlaybook(incident, playbook);
                        if (incident.status() != IncidentStatus.RECOVERY_PLANNED) {
                            incident = transition(incident, IncidentStatus.RECOVERY_PLANNED, "PLAYBOOK_SELECTED",
                                    incident.executionPrincipal(), "Chọn " + playbook.playbookId() + "@" + playbook.version());
                        }

                        // Execute up to allowed attempts for this playbook within global maxRecoveryAttempts
                        int pbMax = Math.min(playbook.maxAttempts(), maxAttempts - totalAttemptsUsed);
                        boolean strategySucceeded = false;

                        for (int k = 0; k < pbMax && totalAttemptsUsed < maxAttempts; k++) {
                            if (System.currentTimeMillis() >= deadlineMs) break;
                            totalAttemptsUsed++;

                            incident = transition(incident, IncidentStatus.RECOVERING, "RECOVERY_STARTED",
                                    incident.executionPrincipal(),
                                    "Lần thử #" + totalAttemptsUsed + " với " + playbook.playbookId());

                            RecoveryAttempt att = executionService.execute(incident, playbook, totalAttemptsUsed, false);
                            allAttempts.add(att);
                            incident = withExecutionArtifacts(incident, allAttempts, allVerifications, allRollbacks, totalAttemptsUsed);

                            incident = transition(incident, IncidentStatus.VERIFYING, "VERIFICATION_STARTED",
                                    incident.executionPrincipal(), "Đang kiểm chứng hậu phục hồi.");

                            RecoveryVerification ver = verificationService.verify(incident, playbook, att, healthBefore);
                            allVerifications.add(ver);
                            incident = withExecutionArtifacts(incident, allAttempts, allVerifications, allRollbacks, totalAttemptsUsed);

                            if (ver.passed()) {
                                strategySucceeded = true;
                                circuitBreaker.recordSuccess(playbook.playbookId(), incident.errorFingerprint());
                                strategyService.recordHistoricalOutcome(playbook.playbookId(), true);

                                long recDuration = Math.max(1L, System.currentTimeMillis() - loopStart);
                                incident = transition(incident, IncidentStatus.MONITORING, "VERIFIED_OK",
                                        incident.executionPrincipal(), ver.summaryVi());
                                incident = resolveIncident(incident,
                                        adminApproved ? ResolutionMode.MANUAL_ADMIN_RESOLVED : ResolutionMode.AUTO_RECOVERED,
                                        "VERIFIED_PASSED", recDuration);
                                recordVerifiedExperienceInMemory(incident, playbook, ver, true);
                                persistCompactStateSafely();
                                return new SelfHealingOutcome(true, false, false, incident,
                                        "Đã phục hồi và kiểm chứng thành công bằng " + playbook.playbookId() + ".");
                            }

                            if (ver.partial()) {
                                strategySucceeded = true;
                                strategyService.recordHistoricalOutcome(playbook.playbookId(), false);
                                incident = transition(incident, IncidentStatus.PARTIALLY_RESOLVED, "PARTIAL_RECOVERY",
                                        incident.executionPrincipal(), ver.summaryVi());
                                incident = withVerificationStatus(incident, "PARTIALLY_VERIFIED");
                                recordVerifiedExperienceInMemory(incident, playbook, ver, false);
                                persistCompactStateSafely();
                                return new SelfHealingOutcome(true, false, false, incident, ver.summaryVi());
                            }

                            // Verification or execution FAILED -> record failure, rollback if data modified, trip breaker
                            strategyService.recordHistoricalOutcome(playbook.playbookId(), false);
                            boolean tripped = circuitBreaker.recordFailure(playbook.playbookId(), incident.errorFingerprint(), ver.summaryVi());
                            recordVerifiedExperienceInMemory(incident, playbook, ver, false);

                            if (policy.isAutoRollbackEnabled() && (playbook.modifiesData() || Boolean.TRUE.equals(incident.metadata().get("forceRollbackOnFail")))) {
                                incident = transition(incident, IncidentStatus.ROLLBACK_REQUIRED, "ROLLBACK_TRIGGERED",
                                        incident.executionPrincipal(), "Phục hồi không đạt kiểm chứng — tiến hành rollback.");
                                RecoveryRollback rb = rollbackService.rollback(incident, playbook, att);
                                allRollbacks.add(rb);
                                incident = withExecutionArtifacts(incident, allAttempts, allVerifications, allRollbacks, totalAttemptsUsed);

                                if (rb.succeeded() && rb.verifiedAfterRollback()) {
                                    incident = transition(incident, IncidentStatus.ROLLED_BACK, "ROLLBACK_VERIFIED",
                                            incident.executionPrincipal(), rb.detailVi());
                                } else {
                                    // Rollback failed -> IMMEDIATE escalation, stop all retries!
                                    incident = escalateIncident(incident, "Rollback thất bại: " + rb.detailVi());
                                    persistCompactStateSafely();
                                    return new SelfHealingOutcome(true, false, false, incident,
                                            "Rollback thất bại — đã dừng phục hồi và chuyển Admin khẩn cấp.");
                                }
                            } else {
                                incident = transition(incident, IncidentStatus.FAILED, "ATTEMPT_FAILED",
                                        incident.executionPrincipal(), ver.summaryVi());
                            }

                            if (tripped || circuitBreaker.isSafeModeActive()) {
                                incident = escalateIncident(incident, "Circuit Breaker đã kích hoạt cho " + playbook.playbookId());
                                persistCompactStateSafely();
                                return new SelfHealingOutcome(true, false, false, incident,
                                        "Circuit Breaker kích hoạt — dừng lặp và chuyển Admin.");
                            }

                            // Switch to next strategy if available, otherwise continue bounded retries on current strategy
                            if (candidates.size() > strategiesTried) {
                                if (incident.status() == IncidentStatus.FAILED || incident.status() == IncidentStatus.ROLLED_BACK) {
                                    incident = transition(incident, IncidentStatus.RECOVERY_PLANNED, "SWITCHING_STRATEGY",
                                            incident.executionPrincipal(), "Chuyển sang chiến lược phục hồi thay thế.");
                                }
                                break;
                            }
                            if (k + 1 < pbMax && totalAttemptsUsed < maxAttempts) {
                                incident = transition(incident, IncidentStatus.RECOVERY_PLANNED, "RETRY_PLANNED",
                                        incident.executionPrincipal(), "Chuẩn bị thử lại lần kế tiếp trong ngân sách.");
                            }
                        }

                        if (strategySucceeded) break;
                    }

                    // Exhausted all allowed attempts/strategies -> Escalate to Admin (§18)
                    incident = escalateIncident(incident,
                            "Đã hết ngân sách tự phục hồi (" + totalAttemptsUsed + "/" + maxAttempts + " lần thử) — chuyển Admin xử lý.");
                    persistCompactStateSafely();
                    return new SelfHealingOutcome(true, false, false, incident,
                            "Chưa thể tự khắc phục sau " + totalAttemptsUsed + " lần thử — đã chuyển Admin.");
                } finally {
                    if (!dryRun) {
                        safetyGuard.unlockResource(incident.affectedResource());
                    }
                }
            }
        } catch (Exception ex) {
            if (dryRun) {
                recordEvent(incident.incidentId(), incident.status(), incident.status(), "DRY_RUN_FAILED",
                        incident.executionPrincipal(), detectionService.sanitizeDiagnosticMessage(ex.getMessage()));
                return new SelfHealingOutcome(false, false, true, incident,
                        "DRY RUN gặp lỗi mô phỏng an toàn (không làm thay đổi trạng thái sự cố): "
                                + detectionService.sanitizeDiagnosticMessage(ex.getMessage()));
            }
            if (errorGovernance != null) {
                errorGovernance.recordAndClassify(ex, "SELF_HEALING_AGENT", "SelfHealingAgentService",
                        incident.affectedResource(), true);
            }
            incident = escalateIncident(incident, "Lỗi nội bộ trong vòng phục hồi: " + detectionService.sanitizeDiagnosticMessage(ex.getMessage()));
            persistCompactStateSafely();
            return new SelfHealingOutcome(true, false, dryRun, incident,
                    "Vòng phục hồi gặp lỗi nội bộ và đã chuyển Admin an toàn.");
        }
    }

    // -------------------------------------------------------------------------
    // Admin Operations & Human-in-the-Loop Controls (§13, §28)
    // -------------------------------------------------------------------------

    /** Runs an immediate live diagnostic scan across Maintenance monitors & Scheduler (§28). */
    public Map<String, Object> runImmediateScan(String actor) {
        List<IncidentSignal> signals = detectionService.scanLiveSystemSignals(actor);
        List<String> createdOrMerged = new ArrayList<>();
        for (IncidentSignal s : signals) {
            SelfHealingOutcome out = reportAndHandle(s, false, false);
            if (out.incident() != null) {
                createdOrMerged.add(out.incident().incidentId());
            }
        }
        return Map.of(
                "scannedSignals", signals.size(),
                "affectedIncidentIds", createdOrMerged,
                "overview", getAdminOverview()
        );
    }

    /** Executes a non-mutating Dry Run for an existing incident (§28, §34 Stage B). */
    public SelfHealingOutcome runDryRun(String incidentId, String actor, Set<RoleName> roles) {
        IncidentRecord inc = incidents.get(incidentId);
        if (inc == null) {
            return new SelfHealingOutcome(false, false, true, null, "Không tìm thấy sự cố " + incidentId);
        }
        String sub = subCategoryByIncident.getOrDefault(incidentId, "");
        return runAdaptiveRecoveryLoop(inc, sub, true, false, roles);
    }

    /** Admin approves a WAITING_FOR_APPROVAL or ESCALATED incident for controlled/high-risk recovery (§13, §28). */
    public SelfHealingOutcome approveAndExecute(String incidentId, String adminActor, Set<RoleName> currentRoles) {
        IncidentRecord inc = incidents.get(incidentId);
        if (inc == null) {
            return new SelfHealingOutcome(false, false, false, null, "Không tìm thấy sự cố " + incidentId);
        }
        if (currentRoles == null || !currentRoles.contains(RoleName.ADMIN)) {
            return new SelfHealingOutcome(false, false, false, inc, "Từ chối: chỉ tài khoản ADMIN có quyền phê duyệt phục hồi.");
        }
        if (inc.incidentType() == IncidentType.SECURITY_INCIDENT) {
            return new SelfHealingOutcome(false, false, false, inc, "Sự cố bảo mật phải xử lý thủ công, không chạy tự động.");
        }
        String sub = subCategoryByIncident.getOrDefault(incidentId, "");
        IncidentRecord prepared = inc;
        if (prepared.status() == IncidentStatus.WAITING_FOR_APPROVAL || prepared.status() == IncidentStatus.ESCALATED
                || prepared.status() == IncidentStatus.FAILED || prepared.status() == IncidentStatus.WAITING_FOR_RESOURCES) {
            prepared = transition(prepared, IncidentStatus.RECOVERY_PLANNED, "ADMIN_APPROVED", adminActor,
                    "Admin phê duyệt thực thi phục hồi.");
        }
        return runAdaptiveRecoveryLoop(prepared, sub, false, true, currentRoles);
    }

    /** Admin rejects or dismisses an incident (strictly NOT counted as recovery success §29). */
    public Optional<IncidentRecord> dismissIncident(String incidentId, String adminActor, String reason) {
        IncidentRecord inc = incidents.get(incidentId);
        if (inc == null) return Optional.empty();
        if (!IncidentStateMachine.canTransition(inc.status(), IncidentStatus.DISMISSED)) {
            return Optional.of(inc);
        }
        IncidentRecord d = transition(inc, IncidentStatus.DISMISSED, "ADMIN_DISMISSED", adminActor,
                reason == null ? "Admin bỏ qua/từ chối sự cố." : reason);
        IncidentRecord updated = new IncidentRecord(
                d.incidentId(), d.correlationId(), d.errorFingerprint(), d.incidentType(), d.severity(),
                d.recoverability(), d.status(), d.sourceComponent(), d.affectedResource(), d.title(),
                d.errorCode(), d.sanitizedMessage(), d.documentId(), d.taskId(), d.idempotencyKey(),
                d.cacheId(), d.rca(), d.selectedPlaybookId(), d.selectedPlaybookVersion(),
                d.recoveryAttemptCount(), d.recurrenceCount(), ResolutionMode.DISMISSED, "DISMISSED",
                d.executionPrincipal(), d.actorRoles(), d.firstDetectedAtUtc(), d.lastDetectedAtUtc(),
                Instant.now().toString(), d.detectionLatencyMs(), 0L, d.correlatedSignalIds(),
                d.attempts(), d.verifications(), d.rollbacks(), d.escalation(), d.metadata());
        incidents.put(incidentId, updated);
        persistCompactStateSafely();
        return Optional.of(updated);
    }

    /** Marks an incident manually resolved by Admin (distinct from AUTO_RECOVERED §29). */
    public Optional<IncidentRecord> markManualResolved(String incidentId, String adminActor, String note) {
        IncidentRecord inc = incidents.get(incidentId);
        if (inc == null) return Optional.empty();
        IncidentRecord cur = inc;
        if (cur.status() == IncidentStatus.DETECTED) cur = transition(cur, IncidentStatus.ESCALATED, "MANUAL_TAKEOVER", adminActor, note);
        if (cur.status() == IncidentStatus.CLASSIFIED || cur.status() == IncidentStatus.DIAGNOSING || cur.status() == IncidentStatus.DIAGNOSED) {
            cur = transition(cur, IncidentStatus.ESCALATED, "MANUAL_TAKEOVER", adminActor, note);
        }
        if (!IncidentStateMachine.canTransition(cur.status(), IncidentStatus.RESOLVED)) {
            cur = transition(cur, IncidentStatus.ESCALATED, "MANUAL_TAKEOVER", adminActor, note);
        }
        IncidentRecord resolved = resolveIncident(cur, ResolutionMode.MANUAL_ADMIN_RESOLVED, "ADMIN_VERIFIED", 1L);
        persistCompactStateSafely();
        return Optional.of(resolved);
    }

    public void setAutoHealingPausedByAdmin(boolean paused) {
        this.autoHealingPausedByAdmin = paused;
    }

    public boolean isAutoHealingPausedByAdmin() { return autoHealingPausedByAdmin; }

    public void setHealingLevel(HealingLevel newLevel, String adminActor) {
        policy.setMode(newLevel);
        recordEvent("system", IncidentStatus.MONITORING, IncidentStatus.MONITORING, "HEALING_LEVEL_CHANGED",
                adminActor, "Chuyển cấp độ tự phục hồi sang " + newLevel);
    }

    // -------------------------------------------------------------------------
    // Knowledge Agent & Night Agent Integrations (§24, §25, §30)
    // -------------------------------------------------------------------------

    /**
     * Phase 05 Knowledge Agent -> Phase 07 Self-Healing handoff when RETRIEVAL_GAP is detected (§24).
     * Never attempts technical healing for genuine CONTENT_GAP.
     */
    public SelfHealingOutcome handleRetrievalGapFromKnowledgeAgent(
            String topic, Long documentId, boolean contentGapOnly, String actor) {
        IncidentSignal sig = new IncidentSignal(
                "KNOWLEDGE_AGENT",
                contentGapOnly ? "CONTENT_GAP_ONLY" : "RETRIEVAL_GAP",
                contentGapOnly
                        ? "Thiếu tài liệu kiến thức trong kho cho chủ đề: " + topic
                        : "Phát hiện RETRIEVAL_GAP kỹ thuật cho chủ đề: " + topic,
                documentId != null ? "document:" + documentId : "topic:" + topic,
                documentId, null, null, null,
                actor == null ? "knowledge-agent" : actor,
                Set.of(RoleName.ADMIN),
                true, 2, 0, 0,
                Map.of("topic", String.valueOf(topic), "contentGap", contentGapOnly),
                Instant.now().toString());
        return reportAndHandle(sig, false, false);
    }

    /**
     * Night Agent 02:00 integration (§25, §30): scans live faults, runs bounded safe self-healing,
     * and produces the Self-Healing Morning Digest section.
     */
    public Map<String, Object> runNightlySelfHealingCycle(String actor) {
        if (!policy.isEnabled()) {
            return Map.of("status", "DISABLED", "newIncidents", 0);
        }
        List<IncidentSignal> signals = detectionService.scanLiveSystemSignals(actor == null ? "system-night" : actor);
        int handled = 0;
        for (IncidentSignal s : signals) {
            if (handled >= policy.getMaxConcurrentIncidents()) break;
            reportAndHandle(s, false, false);
            handled++;
        }
        return buildMorningDigest();
    }

    /** Structured Self-Healing Morning Digest for Night Agent (§30). */
    public Map<String, Object> buildMorningDigest() {
        Map<String, Object> summary = metricsService.computeSummaryMetrics(
                incidents.values(), playbookRegistry.listAll(), circuitBreaker, policy);

        List<String> usedPlaybooks = incidents.values().stream()
                .flatMap(i -> i.attempts().stream())
                .filter(a -> !a.dryRun())
                .map(RecoveryAttempt::playbookId)
                .distinct().toList();

        List<String> failedPlaybooks = incidents.values().stream()
                .flatMap(i -> i.attempts().stream())
                .filter(a -> !a.dryRun() && !"SUCCEEDED".equals(a.outcome()))
                .map(RecoveryAttempt::playbookId)
                .distinct().toList();

        List<String> verifiedCauses = incidents.values().stream()
                .filter(i -> i.rca() != null && i.rca().certainty() == RootCauseCertainty.VERIFIED_CAUSE)
                .map(i -> i.incidentType() + ": " + i.rca().rootCauseSummaryVi())
                .distinct().limit(5).toList();

        List<String> hypotheses = incidents.values().stream()
                .filter(i -> i.rca() != null && i.rca().certainty() != RootCauseCertainty.VERIFIED_CAUSE)
                .map(i -> i.incidentType() + ": " + i.rca().rootCauseSummaryVi())
                .distinct().limit(5).toList();

        List<String> adminActions = incidents.values().stream()
                .filter(i -> i.status() == IncidentStatus.WAITING_FOR_APPROVAL || i.status() == IncidentStatus.ESCALATED)
                .map(i -> "[" + i.severity() + "] " + i.incidentId() + " (" + i.status() + "): " + i.title())
                .limit(8).toList();

        Map<String, Object> digest = new LinkedHashMap<>();
        digest.put("status", circuitBreaker.isSafeModeActive() ? "SAFE_MODE" : "ACTIVE");
        digest.put("healingLevel", policy.getMode().name());
        digest.put("totalDetected", summary.get("totalIncidents"));
        digest.put("autoRecovered", summary.get("autoRecoveredIncidents"));
        digest.put("unresolvedOrEscalated", summary.get("manualInterventionIncidents"));
        digest.put("waitingApproval", summary.get("waitingApprovalIncidents"));
        digest.put("recurredCount", summary.get("recurredIncidents"));
        digest.put("mttrMs", summary.get("mttrMs"));
        digest.put("verifiedRootCauses", verifiedCauses);
        digest.put("unverifiedHypotheses", hypotheses);
        digest.put("playbooksUsed", usedPlaybooks);
        digest.put("failedPlaybooks", failedPlaybooks);
        digest.put("predictiveWarnings", predictiveDetector.getActiveWarnings());
        digest.put("recommendedAdminActions", adminActions);
        digest.put("healthScoreSnapshot", verificationService.sampleHealthScore());
        return digest;
    }

    // -------------------------------------------------------------------------
    // Queries & Admin Dashboard Payloads (§28, §29)
    // -------------------------------------------------------------------------

    public Map<String, Object> getAdminOverview() {
        Map<String, Object> m = metricsService.computeSummaryMetrics(
                incidents.values(), playbookRegistry.listAll(), circuitBreaker, policy);
        m.put("autoHealingPausedByAdmin", autoHealingPausedByAdmin);
        m.put("circuitBreaker", circuitBreaker.getSummary());
        m.put("predictiveWarnings", predictiveDetector.getActiveWarnings());
        m.put("recentEvents", eventLog.stream().limit(20).toList());
        return m;
    }

    public Map<String, Object> getTrendChart(String range) {
        return metricsService.buildTrendChart(incidents.values(), range);
    }

    public List<IncidentRecord> listIncidents(String statusFilter, String severityFilter) {
        return incidents.values().stream()
                .filter(i -> statusFilter == null || statusFilter.isBlank() || i.status().name().equalsIgnoreCase(statusFilter))
                .filter(i -> severityFilter == null || severityFilter.isBlank() || i.severity().name().equalsIgnoreCase(severityFilter))
                .sorted(Comparator.comparing(IncidentRecord::lastDetectedAtUtc).reversed())
                .toList();
    }

    public Optional<IncidentRecord> getIncident(String incidentId) {
        return incidentId == null ? Optional.empty() : Optional.ofNullable(incidents.get(incidentId));
    }

    public List<IncidentEvent> getIncidentHistory(String incidentId) {
        return eventLog.stream().filter(e -> Objects.equals(incidentId, e.incidentId())).toList();
    }

    public List<RecoveryPlaybook> listPlaybooks() {
        return playbookRegistry.listAll();
    }

    public Optional<PredictiveWarning> recordPredictiveMetric(
            String metricName, String component, double value, double threshold, boolean higherIsWorse, String actionVi) {
        if (!policy.isPredictiveMonitoringEnabled()) return Optional.empty();
        return predictiveDetector.recordSample(metricName, component, value, threshold, higherIsWorse, actionVi);
    }

    public RecoveryPlaybook proposeDraftPlaybook(RecoveryPlaybook proposal) {
        return playbookRegistry.registerProposedDraft(proposal);
    }

    // -------------------------------------------------------------------------
    // Internal Helpers & Memory Learning (§19)
    // -------------------------------------------------------------------------

    private void recordVerifiedExperienceInMemory(
            IncidentRecord inc, RecoveryPlaybook pb, RecoveryVerification ver, boolean succeeded) {
        if (!policy.isMemoryLearningEnabled() || memoryAgentService == null) return;
        // §19: Only record verified outcomes (both verified success AND verified failure to avoid repeating failures!)
        if (succeeded && !ver.passed()) return;
        try {
            String cause = String.format(Locale.ROOT,
                    "incidentType=%s; fingerprint=%s; rootCause=%s; attempts=%d; outcome=%s",
                    inc.incidentType(), inc.errorFingerprint(),
                    inc.rca() != null ? inc.rca().rootCauseCandidate() : "UNKNOWN",
                    inc.recoveryAttemptCount(), succeeded ? "RESOLVED" : "FAILED");
            String strategy = pb.playbookId() + "@" + pb.version() + " (verified=" + ver.passed() + ")";
            Integer scoreBefore = ver.healthScoreBefore() != null ? (int) Math.round(ver.healthScoreBefore()) : null;
            Integer scoreAfter = ver.healthScoreAfter() != null ? (int) Math.round(ver.healthScoreAfter()) : null;
            memoryAgentService.recordEpisodicEvent(
                    AgentIdentity.SELF_HEALING_AGENT,
                    inc.incidentType().name(),
                    cause,
                    pb.allowedTools(),
                    strategy,
                    succeeded ? "RESOLVED" : "FAILED",
                    ver.passed(),
                    inc.rca() != null ? inc.rca().modelVersion() : "edurepo-qwen35:2b",
                    scoreBefore,
                    scoreAfter,
                    succeeded && ver.passed()
            );
            // Also persist searchable EPISODIC memory for both verified successes and verified failures (§19)
            memoryAgentService.storeMemory(
                    MemoryType.EPISODIC,
                    VisibilityScope.SHARED_OPERATIONAL,
                    null,
                    inc.incidentId(),
                    AgentIdentity.SELF_HEALING_AGENT,
                    0L,
                    Set.of(RoleName.ADMIN),
                    inc.incidentType().name() + ":" + pb.playbookId(),
                    cause + " | strategy=" + strategy,
                    "SELF_HEALING:" + inc.incidentId(),
                    succeeded ? 0.85 : 0.75,
                    succeeded ? 0.90 : 0.80,
                    true,
                    true,
                    null
            );
        } catch (Exception ex) {
            log.debug("Memory experience store skipped: {}", ex.getMessage());
        }
    }

    private IncidentRecord transition(IncidentRecord inc, IncidentStatus to, String eventType, String actor, String detail) {
        IncidentStatus from = inc.status();
        IncidentRecord updated = inc.withStatus(to);
        incidents.put(updated.incidentId(), updated);
        recordEvent(updated.incidentId(), from, to, eventType, actor, detail);
        return updated;
    }

    private IncidentRecord resolveIncident(IncidentRecord inc, ResolutionMode mode, String verificationStatus, long durationMs) {
        IncidentStatus from = inc.status();
        IncidentRecord moved = inc.withStatus(IncidentStatus.RESOLVED);
        IncidentRecord resolved = new IncidentRecord(
                moved.incidentId(), moved.correlationId(), moved.errorFingerprint(), moved.incidentType(),
                moved.severity(), moved.recoverability(), IncidentStatus.RESOLVED, moved.sourceComponent(),
                moved.affectedResource(), moved.title(), moved.errorCode(), moved.sanitizedMessage(),
                moved.documentId(), moved.taskId(), moved.idempotencyKey(), moved.cacheId(), moved.rca(),
                moved.selectedPlaybookId(), moved.selectedPlaybookVersion(), moved.recoveryAttemptCount(),
                moved.recurrenceCount(), mode, verificationStatus, moved.executionPrincipal(),
                moved.actorRoles(), moved.firstDetectedAtUtc(), moved.lastDetectedAtUtc(),
                Instant.now().toString(), moved.detectionLatencyMs(), durationMs,
                moved.correlatedSignalIds(), moved.attempts(), moved.verifications(),
                moved.rollbacks(), moved.escalation(), moved.metadata());
        incidents.put(resolved.incidentId(), resolved);
        recordEvent(resolved.incidentId(), from, IncidentStatus.RESOLVED, "INCIDENT_RESOLVED",
                resolved.executionPrincipal(), "mode=" + mode + ", verification=" + verificationStatus);
        return resolved;
    }

    private IncidentRecord escalateIncident(IncidentRecord inc, String reasonVi) {
        EscalationReport esc = escalationService.buildEscalation(inc, reasonVi, inc.attempts(), inc.rollbacks());
        IncidentStatus from = inc.status();
        IncidentRecord moved = IncidentStateMachine.canTransition(from, IncidentStatus.ESCALATED)
                ? inc.withStatus(IncidentStatus.ESCALATED) : inc;
        IncidentRecord escalated = new IncidentRecord(
                moved.incidentId(), moved.correlationId(), moved.errorFingerprint(), moved.incidentType(),
                moved.severity(), moved.recoverability(), moved.status(), moved.sourceComponent(),
                moved.affectedResource(), moved.title(), moved.errorCode(), moved.sanitizedMessage(),
                moved.documentId(), moved.taskId(), moved.idempotencyKey(), moved.cacheId(), moved.rca(),
                moved.selectedPlaybookId(), moved.selectedPlaybookVersion(), moved.recoveryAttemptCount(),
                moved.recurrenceCount(), moved.resolutionMode(), "ESCALATED", moved.executionPrincipal(),
                moved.actorRoles(), moved.firstDetectedAtUtc(), moved.lastDetectedAtUtc(), moved.resolvedAtUtc(),
                moved.detectionLatencyMs(), moved.recoveryDurationMs(), moved.correlatedSignalIds(),
                moved.attempts(), moved.verifications(), moved.rollbacks(), esc, moved.metadata());
        incidents.put(escalated.incidentId(), escalated);
        recordEvent(escalated.incidentId(), from, escalated.status(), "INCIDENT_ESCALATED",
                escalated.executionPrincipal(), reasonVi);
        return escalated;
    }

    private IncidentRecord withRca(IncidentRecord i, RootCauseAnalysis rca) {
        IncidentRecord u = new IncidentRecord(
                i.incidentId(), i.correlationId(), i.errorFingerprint(), i.incidentType(), i.severity(),
                i.recoverability(), i.status(), i.sourceComponent(), i.affectedResource(), i.title(),
                i.errorCode(), i.sanitizedMessage(), i.documentId(), i.taskId(), i.idempotencyKey(),
                i.cacheId(), rca, i.selectedPlaybookId(), i.selectedPlaybookVersion(),
                i.recoveryAttemptCount(), i.recurrenceCount(), i.resolutionMode(), i.verificationStatus(),
                i.executionPrincipal(), i.actorRoles(), i.firstDetectedAtUtc(), i.lastDetectedAtUtc(),
                i.resolvedAtUtc(), i.detectionLatencyMs(), i.recoveryDurationMs(), i.correlatedSignalIds(),
                i.attempts(), i.verifications(), i.rollbacks(), i.escalation(), i.metadata());
        incidents.put(u.incidentId(), u);
        return u;
    }

    private IncidentRecord withSelectedPlaybook(IncidentRecord i, RecoveryPlaybook pb) {
        IncidentRecord u = new IncidentRecord(
                i.incidentId(), i.correlationId(), i.errorFingerprint(), i.incidentType(), i.severity(),
                i.recoverability(), i.status(), i.sourceComponent(), i.affectedResource(), i.title(),
                i.errorCode(), i.sanitizedMessage(), i.documentId(), i.taskId(), i.idempotencyKey(),
                i.cacheId(), i.rca(), pb.playbookId(), pb.version(),
                i.recoveryAttemptCount(), i.recurrenceCount(), i.resolutionMode(), i.verificationStatus(),
                i.executionPrincipal(), i.actorRoles(), i.firstDetectedAtUtc(), i.lastDetectedAtUtc(),
                i.resolvedAtUtc(), i.detectionLatencyMs(), i.recoveryDurationMs(), i.correlatedSignalIds(),
                i.attempts(), i.verifications(), i.rollbacks(), i.escalation(), i.metadata());
        incidents.put(u.incidentId(), u);
        return u;
    }

    private IncidentRecord withVerificationStatus(IncidentRecord i, String verStatus) {
        IncidentRecord u = new IncidentRecord(
                i.incidentId(), i.correlationId(), i.errorFingerprint(), i.incidentType(), i.severity(),
                i.recoverability(), i.status(), i.sourceComponent(), i.affectedResource(), i.title(),
                i.errorCode(), i.sanitizedMessage(), i.documentId(), i.taskId(), i.idempotencyKey(),
                i.cacheId(), i.rca(), i.selectedPlaybookId(), i.selectedPlaybookVersion(),
                i.recoveryAttemptCount(), i.recurrenceCount(),
                "PARTIALLY_VERIFIED".equals(verStatus) ? ResolutionMode.PARTIAL_RECOVERY : i.resolutionMode(),
                verStatus, i.executionPrincipal(), i.actorRoles(), i.firstDetectedAtUtc(),
                i.lastDetectedAtUtc(), i.resolvedAtUtc(), i.detectionLatencyMs(), i.recoveryDurationMs(),
                i.correlatedSignalIds(), i.attempts(), i.verifications(), i.rollbacks(), i.escalation(), i.metadata());
        incidents.put(u.incidentId(), u);
        return u;
    }

    private IncidentRecord withExecutionArtifacts(
            IncidentRecord i,
            List<RecoveryAttempt> attempts,
            List<RecoveryVerification> verifications,
            List<RecoveryRollback> rollbacks,
            int attemptCount
    ) {
        IncidentRecord u = new IncidentRecord(
                i.incidentId(), i.correlationId(), i.errorFingerprint(), i.incidentType(), i.severity(),
                i.recoverability(), i.status(), i.sourceComponent(), i.affectedResource(), i.title(),
                i.errorCode(), i.sanitizedMessage(), i.documentId(), i.taskId(), i.idempotencyKey(),
                i.cacheId(), i.rca(), i.selectedPlaybookId(), i.selectedPlaybookVersion(),
                attemptCount, i.recurrenceCount(), i.resolutionMode(), i.verificationStatus(),
                i.executionPrincipal(), i.actorRoles(), i.firstDetectedAtUtc(), i.lastDetectedAtUtc(),
                i.resolvedAtUtc(), i.detectionLatencyMs(), i.recoveryDurationMs(), i.correlatedSignalIds(),
                List.copyOf(attempts), List.copyOf(verifications), List.copyOf(rollbacks), i.escalation(), i.metadata());
        incidents.put(u.incidentId(), u);
        return u;
    }

    private void recordEvent(String incId, IncidentStatus from, IncidentStatus to, String type, String actor, String detail) {
        eventLog.addFirst(new IncidentEvent(
                "evt_" + UUID.randomUUID().toString().substring(0, 8),
                incId, from, to, type,
                actor == null ? "system" : actor,
                detail == null ? "" : detail,
                Instant.now().toString()));
        while (eventLog.size() > MAX_EVENTS) eventLog.pollLast();
    }

    private void trimOldIncidentsIfNeeded() {
        if (incidents.size() <= MAX_INCIDENTS) return;
        incidents.values().stream()
                .filter(i -> i.status() == IncidentStatus.RESOLVED || i.status() == IncidentStatus.DISMISSED)
                .sorted(Comparator.comparing(IncidentRecord::lastDetectedAtUtc))
                .limit(50)
                .forEach(i -> incidents.remove(i.incidentId()));
    }

    private static IncidentRecord buildDryRunPreview(
            IncidentRecord i, RecoveryPlaybook pb, List<RecoveryAttempt> previewAttempts
    ) {
        return new IncidentRecord(
                i.incidentId(), i.correlationId(), i.errorFingerprint(), i.incidentType(), i.severity(),
                i.recoverability(), i.status(), i.sourceComponent(), i.affectedResource(), i.title(),
                i.errorCode(), i.sanitizedMessage(), i.documentId(), i.taskId(), i.idempotencyKey(),
                i.cacheId(), i.rca(), pb.playbookId(), pb.version(),
                i.recoveryAttemptCount(), i.recurrenceCount(), i.resolutionMode(), i.verificationStatus(),
                i.executionPrincipal(), i.actorRoles(), i.firstDetectedAtUtc(), i.lastDetectedAtUtc(),
                i.resolvedAtUtc(), i.detectionLatencyMs(), i.recoveryDurationMs(), i.correlatedSignalIds(),
                List.copyOf(previewAttempts), i.verifications(), i.rollbacks(), i.escalation(), i.metadata());
    }

    private void persistCompactStateSafely() {
        if (assistantProperties == null || assistantProperties.getLocalTrainerDir() == null
                || assistantProperties.getLocalTrainerDir().isBlank() || objectMapper == null) return;
        persistDirty.set(true);
        if (!persistLock.tryLock()) {
            // Another thread is actively flushing the latest incidents snapshot; never stall recovery lock holders
            return;
        }
        try {
            while (persistDirty.compareAndSet(true, false)) {
                Path dir = Path.of(assistantProperties.getLocalTrainerDir(), "reports");
                Files.createDirectories(dir);
                Path out = dir.resolve("self_healing_store.json");
                List<IncidentRecord> persistedIncidents = incidents.values().stream()
                        .sorted(Comparator.comparing(IncidentRecord::lastDetectedAtUtc).reversed())
                        .limit(100)
                        .toList();
                Map<String, String> persistedSubCategories = new LinkedHashMap<>();
                for (IncidentRecord rec : persistedIncidents) {
                    String sub = subCategoryByIncident.get(rec.incidentId());
                    if (sub != null && !sub.isBlank()) {
                        persistedSubCategories.put(rec.incidentId(), sub);
                    }
                }
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("savedAtUtc", Instant.now().toString());
                payload.put("healingLevel", policy.getMode().name());
                payload.put("safeModeActive", circuitBreaker.isSafeModeActive());
                payload.put("incidentCount", incidents.size());
                payload.put("incidents", persistedIncidents);
                payload.put("subCategories", persistedSubCategories);
                Files.writeString(out, objectMapper.writeValueAsString(payload), StandardCharsets.UTF_8);
            }
        } catch (Exception ex) {
            log.debug("Could not persist self-healing store: {}", ex.getMessage());
        } finally {
            persistLock.unlock();
        }
    }

    @SuppressWarnings("unchecked")
    private void loadPersistedState() {
        if (assistantProperties == null || assistantProperties.getLocalTrainerDir() == null
                || assistantProperties.getLocalTrainerDir().isBlank() || objectMapper == null) return;
        Path file = Path.of(assistantProperties.getLocalTrainerDir(), "reports", "self_healing_store.json")
                .toAbsolutePath().normalize();
        if (!Files.exists(file)) return;
        try {
            var root = objectMapper.readTree(Files.readString(file, StandardCharsets.UTF_8));
            if (root.has("incidents") && root.get("incidents").isArray()) {
                for (var node : root.get("incidents")) {
                    IncidentRecord rec = objectMapper.treeToValue(node, IncidentRecord.class);
                    if (rec != null && rec.incidentId() != null && !rec.incidentId().isBlank()) {
                        incidents.put(rec.incidentId(), rec);
                    }
                }
            }
            if (root.has("subCategories") && root.get("subCategories").isObject()) {
                Map<String, Object> rawSubs = objectMapper.treeToValue(root.get("subCategories"), Map.class);
                if (rawSubs != null) {
                    rawSubs.forEach((k, v) -> {
                        if (k != null && v != null) subCategoryByIncident.put(k, String.valueOf(v));
                    });
                }
            }
            if (!incidents.isEmpty()) {
                log.info("Self-Healing Agent hydrated {} persisted incidents from {}", incidents.size(), file.getFileName());
            }
        } catch (Exception ex) {
            log.debug("Could not hydrate self-healing store: {}", ex.getMessage());
        }
    }

    private static String buildIncidentTitle(IncidentType type, IncidentSignal sig) {
        return type.name() + " tại " + (sig.sourceComponent() == null ? "SYSTEM" : sig.sourceComponent())
                + " (" + (sig.affectedResource() == null ? "default" : sig.affectedResource()) + ")";
    }
}
