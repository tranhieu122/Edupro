package com.hieu.edurepo.assistant.agent;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.hieu.edurepo.assistant.agent.AgentModels.*;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.dto.DocumentCardDto;
import com.hieu.edurepo.assistant.retrieval.AssistantMonitoringService;
import com.hieu.edurepo.assistant.service.AdminWebResearchService;
import com.hieu.edurepo.enums.RoleName;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Bounded, Permission-aware, Cost-aware AI Agent Orchestrator for EduRepo 6.0.
 *
 * <p>Enforces:
 * <ul>
 *   <li>Explicit {@link AgentState} state machine transitions.</li>
 *   <li>Strict backend RBAC ({@link AgentPermissionGuard}) and schema validation ({@link AgentArgumentValidator}).</li>
 *   <li>Bounded tool calls, bounded planning iterations, bounded parallel execution (max 2 workers).</li>
 *   <li>Per-tool timeouts, per-tool circuit breaker, scope-isolated result caching, and idempotency deduplication.</li>
 *   <li>Human-in-the-loop Confirmation Gate for write-intent actions.</li>
 *   <li>Real SSE step event streaming (no fake progress bars) and clean cancellation propagation.</li>
 * </ul>
 */
@Service
public class BoundedAgentOrchestrator {

    private static final Logger log = LoggerFactory.getLogger(BoundedAgentOrchestrator.class);
    private static final long DEFAULT_TASK_BUDGET_MS = 18_000L;
    private static final int CIRCUIT_FAILURE_THRESHOLD = 5;
    private static final long CIRCUIT_OPEN_MS = 30_000L;

    private static final class CircuitState {
        final AtomicInteger consecutiveFailures = new AtomicInteger(0);
        final AtomicLong openUntilEpochMs = new AtomicLong(0L);

        boolean isOpen() {
            return System.currentTimeMillis() < openUntilEpochMs.get();
        }

        void recordSuccess() {
            consecutiveFailures.set(0);
            openUntilEpochMs.set(0L);
        }

        void recordFailure() {
            if (consecutiveFailures.incrementAndGet() >= CIRCUIT_FAILURE_THRESHOLD) {
                openUntilEpochMs.set(System.currentTimeMillis() + CIRCUIT_OPEN_MS);
            }
        }
    }

    private final AgentTaskPlanner planner;
    @Autowired(required = false)
    private DynamicStudyPlanner study;

    public boolean routesStudy(long owner, String question, Long scope) {
        return owner > 0 && study != null && properties.isAgentEnabled() && properties.isToolCallingEnabled()
                && planner.studyRequest(question, scope) && study.available(question);
    }

    public void bindStudy(long owner, AgentOutcome outcome, String session) {
        if (study != null && "STUDY_COMPLETE".equals(outcome.code())) study.bind(owner, outcome.taskId(), session);
    }
    private final AgentToolRegistry registry;
    private final AgentPermissionGuard permissionGuard;
    private final AgentArgumentValidator validator;
    private final AgentToolResultCache toolCache;
    private final AgentConfirmationGate confirmationGate;
    private final AssistantProperties properties;
    private final AssistantMonitoringService monitoring;
    @Autowired(required = false)
    private com.hieu.edurepo.assistant.reflection.ReflectionAgentService reflectionAgent;
    @Autowired(required = false)
    private com.hieu.edurepo.assistant.security.agent.SecurityAgentService securityAgent;

    private final ExecutorService parallelPool = new ThreadPoolExecutor(
            2, 2, 30L, TimeUnit.SECONDS, new ArrayBlockingQueue<>(32),
            Thread.ofPlatform().daemon().name("edurepo-agent6-worker-", 0).factory(),
            new ThreadPoolExecutor.CallerRunsPolicy());

    private final ConcurrentHashMap<String, CircuitState> circuits = new ConcurrentHashMap<>();
    private final Cache<String, AgentOutcome> idempotencyCache = Caffeine.newBuilder()
            .maximumSize(256)
            .expireAfterWrite(Duration.ofSeconds(60))
            .build();

    @Autowired
    public BoundedAgentOrchestrator(
            AgentTaskPlanner planner,
            AgentToolRegistry registry,
            AgentPermissionGuard permissionGuard,
            AgentArgumentValidator validator,
            AgentToolResultCache toolCache,
            AgentConfirmationGate confirmationGate,
            AssistantProperties properties,
            @Autowired(required = false) AssistantMonitoringService monitoring
    ) {
        this.planner = planner;
        this.registry = registry;
        this.permissionGuard = permissionGuard;
        this.validator = validator;
        this.toolCache = toolCache;
        this.confirmationGate = confirmationGate;
        this.properties = properties;
        this.monitoring = monitoring != null ? monitoring : AssistantMonitoringService.noop();
    }

    private org.springframework.transaction.support.TransactionTemplate writeTransaction;
    private com.hieu.edurepo.repository.UserRepository accounts;

    @Autowired
    void configureWrites(org.springframework.transaction.PlatformTransactionManager manager,
                         com.hieu.edurepo.repository.UserRepository users) {
        writeTransaction = new org.springframework.transaction.support.TransactionTemplate(manager);
        writeTransaction.setTimeout(10);
        accounts = users;
    }

    @PreDestroy
    void shutdown() {
        parallelPool.shutdownNow();
    }

    /** Clears per-tool circuit breakers (used in tests or admin reset). */
    public void resetCircuitBreakers() {
        circuits.clear();
    }

    /**
     * Attempts to handle a user request through the Bounded Agent 6.0 pipeline.
     * Returns {@link AgentOutcome#notHandled(ExecutionMode)} when the request belongs
     * to standard RAG 5.0 / cache / greetings / existing specialized flows (preserving 0 extra LLM calls).
     */
    public AgentOutcome execute(
            long actorId,
            Set<RoleName> actorRoles,
            boolean isAdmin,
            String sessionId,
            String requestId,
            String clientMessageId,
            String question,
            Long scopedDocumentId,
            List<DocumentCardDto> priorSessionDocuments,
            AdminWebResearchService.StreamListener listener
    ) {
        if (!properties.isAgentEnabled() || !properties.isToolCallingEnabled()) {
            return AgentOutcome.notHandled(ExecutionMode.MODE_2_STANDARD_RAG);
        }

        // Idempotency guard for identical (actorId, clientMessageId) re-submissions (F5 / double-click)
        String idemKey = (actorId > 0 && clientMessageId != null && !clientMessageId.isBlank())
                ? actorId + "|" + Objects.toString(sessionId, "") + "|" + clientMessageId.strip() : null;
        if (idemKey != null) {
            AgentOutcome cachedOutcome = idempotencyCache.getIfPresent(idemKey);
            if (cachedOutcome != null) {
                monitoring.recordAgent6DuplicatePrevented();
                return cachedOutcome;
            }
        }

        long startedNanos = System.nanoTime();
        AdminWebResearchService.StreamListener safeListener = listener != null
                ? listener : AdminWebResearchService.StreamListener.noop();

        AgentState state = AgentState.CREATED;
        // Phase 02 §10: Central Security Agent pre-request check (Rate limit + Prompt Injection)
        if (securityAgent != null) {
            var reqSec = securityAgent.validateUserRequest(
                    requestId,
                    com.hieu.edurepo.assistant.security.agent.SecurityDecision.AgentIdentity.TOOL_AGENT,
                    actorId, actorRoles, question);
            if (reqSec.isBlocked()) {
                long dur = elapsedMs(startedNanos);
                monitoring.recordAgent6Task(ExecutionMode.MODE_0_DIRECT.name(), AgentState.BLOCKED.name(), 0, 0, dur, true, false);
                safeListener.onStage("TASK_BLOCKED", reqSec.messageVi(), 0);
                return new AgentOutcome(true, "sec_" + UUID.randomUUID().toString().substring(0, 8),
                        ExecutionMode.MODE_0_DIRECT, AgentState.BLOCKED,
                        reqSec.messageVi(), reqSec.code(), reqSec.code(), "SECURITY_AGENT",
                        List.of(), List.of(), 0, 0, dur, null);
            }
        }

        // Chat-inline confirmation / cancellation for pending confirmation-gated write actions ("Xác nhận agcfm_..." / "Hủy agcfm_...")
        AgentOutcome inlineConfirmOutcome = tryHandleInlineConfirmationCommand(
                actorId, actorRoles, isAdmin, question, startedNanos, safeListener);
        if (inlineConfirmOutcome != null) {
            return inlineConfirmOutcome;
        }
        var planning = planner.plan(question, isAdmin, scopedDocumentId, priorSessionDocuments);
        TaskPlan plan = planning.plan();

        if (!planning.blocked() && routesStudy(actorId, question, scopedDocumentId)
                && actorRoles != null && !actorRoles.isEmpty()) {
            String studyId = "study_" + UUID.randomUUID();
            long deadline = startedNanos + TimeUnit.SECONDS.toNanos(properties.getTimeoutSeconds());
            var history = new LinkedHashMap<String,ToolResult>();
            var outcome = study.run(actorId, actorRoles, isAdmin, sessionId, question, studyId, deadline, safeListener, step -> {
                var result = executeSingleStep(step, studyId, actorId, actorRoles, isAdmin, sessionId,
                        requestId, idemKey, null, deadline, history, safeListener);
                history.put(step.stepId(), result);
                return result;
            });
            monitoring.recordAgent6Task(outcome.mode().name(), outcome.finalState().name(),
                    outcome.toolCallsExecuted(), outcome.modelCallsExecuted(), outcome.totalDurationMs(),
                    outcome.finalState() == AgentState.BLOCKED, false);
            return outcome;
        }

        // Standard RAG / existing flows: zero overhead pass-through
        if (!planning.blocked() && planning.clarificationMessageVi() == null
                && plan.mode() == ExecutionMode.MODE_2_STANDARD_RAG && plan.steps().isEmpty()) {
            return AgentOutcome.notHandled(ExecutionMode.MODE_2_STANDARD_RAG);
        }

        state = transition(state, AgentState.PLANNING);
        if (safeListener.isCancelled() || Thread.currentThread().isInterrupted()) {
            state = transition(state, AgentState.CANCELLED);
            long dur = elapsedMs(startedNanos);
            monitoring.recordAgent6Task(plan.mode().name(), state.name(), 0, 0, dur, false, false);
            safeListener.onStage("TASK_CANCELLED", "Tác vụ AI Agent đã được hủy theo yêu cầu.", 0);
            return new AgentOutcome(true, plan.taskId(), plan.mode(), state,
                    "Tác vụ đã được dừng theo yêu cầu của bạn.", "CANCELLED", plan.intentLabel(),
                    "AGENT", List.of(), List.of(), 0, 0, dur, null);
        }
        safeListener.onStage("TASK_STARTED", "Đang phân tích yêu cầu và lập kế hoạch công cụ...", 0);

        // Forbidden action blocked unconditionally
        if (planning.blocked()) {
            state = transition(state, AgentState.BLOCKED);
            long dur = elapsedMs(startedNanos);
            monitoring.recordAgent6Task(plan.mode().name(), state.name(), 0, 0, dur, true, false);
            safeListener.onStage("TASK_BLOCKED", "Yêu cầu bị chặn bởi chính sách an toàn AI Agent.", 0);
            AgentOutcome outcome = new AgentOutcome(
                    true, plan.taskId(), plan.mode(), state,
                    planning.blockMessageVi(), planning.blockCode(), planning.blockCode(),
                    "AGENT_GUARD", List.of(),
                    List.of(new AgentTraceStep("guard", "permission_guard", "Kiểm tra chính sách an toàn",
                            "BLOCKED", dur, 0, "BACKEND_GUARD", planning.blockCode())),
                    0, 0, dur, null);
            cacheIfIdempotent(idemKey, outcome);
            return outcome;
        }

        // Clarification mode (missing mandatory parameters)
        if (planning.clarificationMessageVi() != null) {
            state = transition(state, AgentState.READY);
            state = transition(state, AgentState.RUNNING);
            state = transition(state, AgentState.VALIDATING);
            state = transition(state, AgentState.COMPLETED);
            long dur = elapsedMs(startedNanos);
            monitoring.recordAgent6Task(plan.mode().name(), state.name(), 0, 0, dur, false, false);
            safeListener.onStage("TASK_COMPLETED", "Cần bổ sung thông tin để thực thi chính xác.", 0);
            AgentOutcome outcome = new AgentOutcome(
                    true, plan.taskId(), ExecutionMode.MODE_6_CLARIFICATION, state,
                    planning.clarificationMessageVi(), "AGENT_CLARIFY", plan.intentLabel(),
                    "AGENT_PLANNER", List.of(), List.of(), 0, 0, dur, null);
            cacheIfIdempotent(idemKey, outcome);
            return outcome;
        }

        // Validate DAG plan before executing anything
        var validation = planner.validatePlan(plan);
        if (!validation.valid()) {
            state = transition(state, AgentState.FAILED);
            long dur = elapsedMs(startedNanos);
            monitoring.recordAgent6Task(plan.mode().name(), state.name(), 0, 0, dur, false, false);
            return new AgentOutcome(true, plan.taskId(), plan.mode(), state,
                    "Không thể lập kế hoạch thực thi hợp lệ: " + String.join("; ", validation.errors()),
                    "INVALID_PLAN", plan.intentLabel(), "AGENT_PLANNER",
                    List.of(), List.of(), 0, 0, dur, null);
        }

        safeListener.onStage("PLAN_CREATED", "Đã lập kế hoạch gồm " + plan.steps().size() + " bước xử lý.", plan.steps().size());
        state = transition(state, AgentState.READY);
        state = transition(state, AgentState.RUNNING);

        long deadlineNanos = startedNanos + TimeUnit.MILLISECONDS.toNanos(DEFAULT_TASK_BUDGET_MS);
        Map<String, ToolResult> resultsByStep = new ConcurrentHashMap<>();
        List<AgentTraceStep> traceSteps = Collections.synchronizedList(new ArrayList<>());
        Set<String> completedIds = ConcurrentHashMap.newKeySet();
        List<TaskStep> remaining = new ArrayList<>(plan.steps());
        int totalExecuted = 0;
        int maxIterations = Math.max(1, properties.getAgentMaxPlanningIterations() + 2);
        int iteration = 0;
        boolean anyOptionalFailed = false;
        boolean confirmationRequired = false;
        Map<String, Object> confirmationPayload = null;
        String hardFailureCode = null;
        String hardFailureMessage = null;
        boolean deniedHard = false;

        while (!remaining.isEmpty() && iteration < maxIterations) {
            iteration++;
            if (safeListener.isCancelled() || Thread.currentThread().isInterrupted()) {
                state = transition(state, AgentState.CANCELLED);
                long dur = elapsedMs(startedNanos);
                monitoring.recordAgent6Task(plan.mode().name(), state.name(), totalExecuted, 0, dur, false, false);
                safeListener.onStage("TASK_CANCELLED", "Tác vụ AI Agent đã được hủy theo yêu cầu.", totalExecuted);
                return new AgentOutcome(true, plan.taskId(), plan.mode(), state,
                        "Tác vụ đã được dừng theo yêu cầu của bạn.", "CANCELLED", plan.intentLabel(),
                        "AGENT", List.of(), List.copyOf(traceSteps), totalExecuted, 0, dur, null);
            }
            if (System.nanoTime() >= deadlineNanos) {
                state = transition(state, AgentState.TIMED_OUT);
                long dur = elapsedMs(startedNanos);
                monitoring.recordAgent6Task(plan.mode().name(), state.name(), totalExecuted, 0, dur, false, false);
                return new AgentOutcome(true, plan.taskId(), plan.mode(), state,
                        "Tác vụ vượt quá thời gian xử lý cho phép. Vui lòng thử thu hẹp phạm vi câu hỏi.",
                        "TIMED_OUT", plan.intentLabel(), "AGENT",
                        List.of(), List.copyOf(traceSteps), totalExecuted, 0, dur, null);
            }

            List<TaskStep> readyWave = new ArrayList<>();
            for (TaskStep s : remaining) {
                boolean depsReady = s.dependencies() == null || completedIds.containsAll(s.dependencies());
                if (depsReady) {
                    readyWave.add(s);
                }
            }
            if (readyWave.isEmpty()) {
                hardFailureCode = "UNSATISFIABLE_DEPENDENCIES";
                hardFailureMessage = "Không thể tiếp tục kế hoạch do bước phụ thuộc chưa hoàn thành.";
                break;
            }
            remaining.removeAll(readyWave);

            // Execute ready wave (bounded parallel if > 1 and parallelExecutionEnabled)
            List<Map.Entry<TaskStep, ToolResult>> waveOutcomes;
            if (readyWave.size() > 1 && properties.isParallelExecutionEnabled()) {
                List<CompletableFuture<Map.Entry<TaskStep, ToolResult>>> futures = new ArrayList<>();
                for (TaskStep step : readyWave) {
                    futures.add(CompletableFuture.supplyAsync(() -> Map.entry(step,
                            executeSingleStep(step, plan.taskId(), actorId, actorRoles, isAdmin,
                                    sessionId, requestId, idemKey, scopedDocumentId,
                                    deadlineNanos, resultsByStep, safeListener)), parallelPool));
                }
                waveOutcomes = new ArrayList<>(futures.size());
                for (int i = 0; i < futures.size(); i++) {
                    var f = futures.get(i);
                    try {
                        waveOutcomes.add(f.get(Math.max(1_000L, remainingMs(deadlineNanos)), TimeUnit.MILLISECONDS));
                    } catch (TimeoutException te) {
                        cancelRemainingFutures(futures, i);
                        hardFailureCode = "TOOL_TIMEOUT";
                        hardFailureMessage = "Một bước xử lý vượt quá thời gian chờ.";
                        break;
                    } catch (InterruptedException ie) {
                        cancelRemainingFutures(futures, i);
                        Thread.currentThread().interrupt();
                        hardFailureCode = "CANCELLED";
                        hardFailureMessage = "Tác vụ đã bị gián đoạn khi thực thi công cụ song song.";
                        break;
                    } catch (Exception ex) {
                        cancelRemainingFutures(futures, i);
                        hardFailureCode = "PARALLEL_EXECUTION_ERROR";
                        hardFailureMessage = "Lỗi đồng bộ khi thực thi công cụ song song.";
                        break;
                    }
                }
            } else {
                waveOutcomes = new ArrayList<>(readyWave.size());
                for (TaskStep step : readyWave) {
                    waveOutcomes.add(Map.entry(step,
                            executeSingleStep(step, plan.taskId(), actorId, actorRoles, isAdmin,
                                    sessionId, requestId, idemKey, scopedDocumentId,
                                    deadlineNanos, resultsByStep, safeListener)));
                }
            }

            for (var entry : waveOutcomes) {
                TaskStep step = entry.getKey();
                ToolResult res = entry.getValue();
                totalExecuted++;
                resultsByStep.put(step.stepId(), res);
                String labelVi = registry.findMetadata(step.toolId()).map(ToolMetadata::friendlyLabelVi).orElse(step.toolId());
                int count = extractResultCount(res);
                traceSteps.add(new AgentTraceStep(
                        step.stepId(), step.toolId(), labelVi, res.status().name(),
                        res.executionTimeMs(), count, res.source(),
                        res.isSuccess() ? null : res.errorCode()
                ));

                if (res.status() == ToolStatus.CONFIRMATION_REQUIRED) {
                    confirmationRequired = true;
                    confirmationPayload = res.data();
                    completedIds.add(step.stepId());
                } else if (res.isSuccess()) {
                    completedIds.add(step.stepId());
                } else if (res.status() == ToolStatus.DENIED) {
                    deniedHard = true;
                    hardFailureCode = res.errorCode();
                    hardFailureMessage = String.valueOf(res.data().getOrDefault("message",
                            "Bạn không có quyền thực hiện công cụ này."));
                    break;
                } else if (step.optional()) {
                    anyOptionalFailed = true;
                    completedIds.add(step.stepId());
                } else {
                    hardFailureCode = res.errorCode() != null ? res.errorCode() : "TOOL_FAILED";
                    hardFailureMessage = String.valueOf(res.data().getOrDefault("message",
                            "Không thể hoàn tất bước truy vấn dữ liệu."));
                    break;
                }
            }

            if (deniedHard || hardFailureCode != null || confirmationRequired) {
                break;
            }
        }

        if (!deniedHard && !confirmationRequired && hardFailureCode == null && !remaining.isEmpty()) {
            hardFailureCode = "MAX_ITERATIONS_EXCEEDED";
            hardFailureMessage = "Kế hoạch vượt quá số vòng thực thi cho phép trước khi hoàn tất tất cả các bước.";
        }

        // Finalize state & aggregate verified answer
        long totalMs = elapsedMs(startedNanos);
        if (deniedHard) {
            state = transition(state, AgentState.BLOCKED);
            monitoring.recordAgent6Task(plan.mode().name(), state.name(), totalExecuted, 0, totalMs, true, false);
            safeListener.onStage("TASK_BLOCKED", hardFailureMessage, totalExecuted);
            AgentOutcome deniedOutcome = new AgentOutcome(
                    true, plan.taskId(), plan.mode(), state,
                    hardFailureMessage, hardFailureCode, plan.intentLabel(), "AGENT_GUARD",
                    List.of(), List.copyOf(traceSteps), totalExecuted, 0, totalMs, null);
            cacheIfIdempotent(idemKey, deniedOutcome);
            return deniedOutcome;
        }

        if (confirmationRequired && confirmationPayload != null) {
            state = transition(state, AgentState.WAITING_FOR_CONFIRMATION);
            monitoring.recordAgent6Task(plan.mode().name(), state.name(), totalExecuted, 0, totalMs, false, true);
            safeListener.onStage("CONFIRMATION_REQUIRED", "Chờ xác nhận của người dùng trước khi thực thi.", totalExecuted);
            String md = formatConfirmationMarkdown(confirmationPayload);
            AgentOutcome confirmOutcome = new AgentOutcome(
                    true, plan.taskId(), plan.mode(), state,
                    md, "CONFIRMATION_REQUIRED", plan.intentLabel(), "CONFIRMATION_GATE",
                    List.of(), List.copyOf(traceSteps), totalExecuted, 0, totalMs, confirmationPayload);
            return confirmOutcome;
        }

        if (hardFailureCode != null) {
            state = transition(state, AgentState.FAILED);
            monitoring.recordAgent6Task(plan.mode().name(), state.name(), totalExecuted, 0, totalMs, false, false);
            safeListener.onStage("TOOL_FAILED", hardFailureMessage, totalExecuted);
            return new AgentOutcome(
                    true, plan.taskId(), plan.mode(), state,
                    hardFailureMessage, hardFailureCode, plan.intentLabel(), "AGENT_ERROR",
                    List.of(), List.copyOf(traceSteps), totalExecuted, 0, totalMs, null);
        }

        state = transition(state, AgentState.VALIDATING);
        safeListener.onStage("RESULT_VALIDATED", "Đang kiểm tra và tổng hợp kết quả từ dữ liệu thực tế...", totalExecuted);

        AggregationOutput agg = aggregateResults(plan, resultsByStep, anyOptionalFailed);
        String finalMarkdown = agg.markdown();
        var compared = resultsByStep.get("step_compare");
        if (compared != null && compared.isSuccess()) {
            int found = compared.data().get("comparedCount") instanceof Number count ? count.intValue() : 0;
            var requested = java.util.regex.Pattern.compile("(\\d{1,2})\\s+(tai lieu|giao trinh|hoc lieu)")
                    .matcher(com.hieu.edurepo.assistant.service.QueryNormalizationService.fold(question));
            if (requested.find() && found < Integer.parseInt(requested.group(1))) {
                finalMarkdown += "\n\nChỉ tìm thấy " + found + "/" + requested.group(1) + " học liệu phù hợp để so sánh.";
                anyOptionalFailed = true;
            }
            if (Boolean.TRUE.equals(compared.data().get("adviceIncomplete"))) anyOptionalFailed = true;
        }
        if (reflectionAgent != null && finalMarkdown != null && !finalMarkdown.isBlank()) {
            var flowType = switch (plan.intentLabel()) {
                case "TIME_BOUNDED_STATISTICS" -> com.hieu.edurepo.assistant.reflection.ReflectionResult.ReflectionFlowType.STATISTICS;
                case "PERSONALIZED_LEARNING_NEXT_STEP" -> com.hieu.edurepo.assistant.reflection.ReflectionResult.ReflectionFlowType.RECOMMENDATION;
                case "MULTI_TOOL_CATALOG_ANALYSIS" -> com.hieu.edurepo.assistant.reflection.ReflectionResult.ReflectionFlowType.CATALOG_SEARCH;
                default -> com.hieu.edurepo.assistant.reflection.ReflectionResult.ReflectionFlowType.TOOL_CALLING;
            };
            List<com.hieu.edurepo.assistant.reflection.ReflectionResult.ExecutedToolCall> execCalls = plan.steps().stream()
                    .map(s -> new com.hieu.edurepo.assistant.reflection.ReflectionResult.ExecutedToolCall(s.toolId(), s.input()))
                    .toList();
            var refOut = reflectionAgent.reflect(
                    com.hieu.edurepo.assistant.reflection.ReflectionResult.ReflectionInput
                            .builder(question, finalMarkdown, flowType)
                            .toolResults(resultsByStep)
                            .executedToolCalls(execCalls)
                            .actor(actorRoles, isAdmin)
                            .scopedDocumentId(scopedDocumentId)
                            .modelVersion(properties.getActiveChatModel())
                            .build()
            );
            finalMarkdown = refOut.finalAnswer();
            if (refOut.securityBlocked()) {
                state = transition(state, AgentState.BLOCKED);
                totalMs = elapsedMs(startedNanos);
                monitoring.recordAgent6Task(plan.mode().name(), state.name(), totalExecuted, 0, totalMs, true, false);
                return new AgentOutcome(true, plan.taskId(), plan.mode(), state,
                        finalMarkdown, "REFLECTION_SECURITY_BLOCK", plan.intentLabel(), "REFLECTION_GUARD",
                        List.of(), List.copyOf(traceSteps), totalExecuted, 0, totalMs, null);
            }
        }
        state = transition(state, anyOptionalFailed ? AgentState.PARTIALLY_COMPLETED : AgentState.COMPLETED);
        totalMs = elapsedMs(startedNanos);
        monitoring.recordAgent6Task(plan.mode().name(), state.name(), totalExecuted, 0, totalMs, false, false);
        safeListener.onStage("TASK_COMPLETED", "Hoàn tất tác vụ AI Agent (" + totalExecuted + " công cụ).", agg.cards().size());

        AgentOutcome finalOutcome = new AgentOutcome(
                true, plan.taskId(), plan.mode(), state,
                finalMarkdown,
                anyOptionalFailed ? "AGENT_PARTIAL" : "AGENT_RESULT",
                plan.intentLabel(),
                agg.source(),
                agg.cards(),
                List.copyOf(traceSteps),
                totalExecuted,
                0,
                totalMs,
                null,
                agg.structuredBlocks()
        );
        cacheIfIdempotent(idemKey, finalOutcome);
        return finalOutcome;
    }

    /**
     * Executes a previously previewed action after verifying the single-use confirmation token
     * AND re-checking backend RBAC.
     */
    public ToolResult confirmPendingAction(long actorId, Set<RoleName> roles, boolean isAdmin,
                                           String token, String toolId, Map<String, Object> submittedArgs) {
        long t0 = System.nanoTime();
        if (token == null || token.isBlank() || toolId == null || toolId.isBlank()) {
            return ToolResult.error(toolId == null ? "unknown" : toolId, ToolStatus.DENIED,
                    "CONFIRMATION_INVALID_REQUEST", "Thiếu mã xác nhận hoặc tên công cụ.", elapsedMs(t0));
        }
        Optional<AgentToolHandler> handlerOpt = registry.findHandler(toolId);
        if (handlerOpt.isEmpty()) {
            return ToolResult.error(toolId, ToolStatus.DENIED, "TOOL_NOT_FOUND",
                    "Công cụ không hợp lệ.", elapsedMs(t0));
        }
        AgentToolHandler handler = handlerOpt.get();
        ToolExecutionContext ctx = new ToolExecutionContext(
                "confirm_" + UUID.randomUUID().toString().substring(0, 8),
                token, null, actorId, roles == null ? Set.of() : roles, isAdmin,
                null, token, () -> false, System.nanoTime() + TimeUnit.SECONDS.toNanos(10), Map.of());
        var auth = permissionGuard.authorize(handler.metadata(), ctx);
        if (!auth.allowed()) {
            return ToolResult.error(toolId, ToolStatus.DENIED, auth.code(), auth.messageVi(), elapsedMs(t0));
        }
        if (!handler.metadata().requiresConfirmation() || handler.metadata().readOnly()) {
            return ToolResult.error(toolId, ToolStatus.DENIED, "CONFIRMATION_TOOL_MISMATCH", "Công cụ không hỗ trợ xác nhận.", elapsedMs(t0));
        }
        // Compare before coercion, filtering unpublished IDs or removing duplicates.
        if (Set.of(AgentDeterministicTools.TOOL_BOOKMARK_DOCUMENTS, AgentDeterministicTools.TOOL_UPDATE_LEARNING_PLAN,
                AgentDeterministicTools.TOOL_CREATE_COLLECTION, AgentDeterministicTools.TOOL_CREATE_STUDY_SCHEDULE).contains(toolId)) {
            var check = confirmationGate.verify(token, actorId, toolId, submittedArgs, false);
            if (!check.valid()) return ToolResult.error(toolId, ToolStatus.DENIED, check.errorCode(), check.messageVi(), elapsedMs(t0));
            submittedArgs = check.record().frozenArgs();
        }
        Map<String, Object> mergedArgs = new LinkedHashMap<>(submittedArgs == null ? Map.of() : submittedArgs);
        mergedArgs.put("confirmedToken", token);
        var val = validator.validate(handler.metadata(), mergedArgs);
        if (!val.valid()) {
            return ToolResult.error(toolId, ToolStatus.ERROR, val.errorCode(),
                    String.join("; ", val.errors()), elapsedMs(t0));
        }
        try {
            ToolResult res = writeTransaction == null ? handler.execute(val.sanitizedArgs(), ctx)
                    : writeTransaction.execute(tx -> {
                        var actor = accounts.lockById(actorId).filter(u -> u.isEnabled() && u.getDeletedAt() == null);
                        if (actor.isEmpty() || actor.get().getRoles().stream().noneMatch(role ->
                                ctx.actorRoles().contains(role.getName()) && handler.metadata().supportedRoles().contains(role.getName()))) {
                            return ToolResult.error(toolId, ToolStatus.DENIED, "ACTOR_DISABLED", "Quyền tài khoản đã thay đổi.", elapsedMs(t0));
                        }
                        var result = handler.execute(val.sanitizedArgs(), ctx);
                        if (result == null || !result.isSuccess()) tx.setRollbackOnly();
                        return result;
                    });
            if (res == null) {
                res = ToolResult.error(toolId, ToolStatus.ERROR, "EMPTY_TOOL_RESULT",
                        "Công cụ không trả kết quả sau khi xác nhận.", elapsedMs(t0));
            }
            monitoring.recordAgent6ToolCall(toolId, res.status().name(), res.executionTimeMs(), false);
            return res;
        } catch (Exception ex) {
            log.warn("Agent 6.0 confirmPendingAction error toolId={}: {}", toolId, ex.getClass().getSimpleName());
            ToolResult err = ToolResult.error(toolId, ToolStatus.ERROR, "TOOL_EXECUTION_EXCEPTION",
                    "Lỗi nội bộ khi thực thi thao tác đã xác nhận.", elapsedMs(t0));
            monitoring.recordAgent6ToolCall(toolId, err.status().name(), err.executionTimeMs(), false);
            return err;
        }
    }

    private ToolResult executeSingleStep(
            TaskStep step,
            String taskId,
            long actorId,
            Set<RoleName> actorRoles,
            boolean isAdmin,
            String sessionId,
            String requestId,
            String idempotencyKey,
            Long scopedDocumentId,
            long deadlineNanos,
            Map<String, ToolResult> priorResults,
            AdminWebResearchService.StreamListener listener
    ) {
        long t0 = System.nanoTime();
        String toolId = step.toolId();
        Optional<AgentToolHandler> handlerOpt = registry.findHandler(toolId);
        if (handlerOpt.isEmpty()) {
            monitoring.recordAgent6ToolCall(toolId, ToolStatus.DENIED.name(), elapsedMs(t0), false);
            return ToolResult.error(toolId, ToolStatus.DENIED, "TOOL_NOT_ALLOWED",
                    "Công cụ `" + toolId + "` không nằm trong danh sách được phép.", elapsedMs(t0));
        }

        AgentToolHandler handler = handlerOpt.get();
        ToolMetadata meta = handler.metadata();

        ToolExecutionContext ctx = new ToolExecutionContext(
                taskId, requestId, sessionId, actorId,
                actorRoles == null ? Set.of() : actorRoles, isAdmin,
                scopedDocumentId, idempotencyKey,
                listener::isCancelled, deadlineNanos,
                Collections.unmodifiableMap(new LinkedHashMap<>(priorResults))
        );

        // 1. Backend Permission Guard + Central Security Agent Pre-Tool Check
        var auth = permissionGuard.authorize(meta, ctx);
        if (!auth.allowed()) {
            monitoring.recordAgent6ToolCall(toolId, ToolStatus.DENIED.name(), elapsedMs(t0), false);
            return ToolResult.error(toolId, ToolStatus.DENIED, auth.code(), auth.messageVi(), elapsedMs(t0));
        }
        boolean userSelfConfirmedWrite = meta.requiresConfirmation()
                && (AgentDeterministicTools.TOOL_SUBMIT_DOCUMENT_PREVIEW.equals(toolId)
                    || AgentDeterministicTools.TOOL_CREATE_COLLECTION.equals(toolId)
                    || AgentDeterministicTools.TOOL_BOOKMARK_DOCUMENTS.equals(toolId)
                    || AgentDeterministicTools.TOOL_UPDATE_LEARNING_PLAN.equals(toolId)
                    || AgentDeterministicTools.TOOL_CREATE_STUDY_SCHEDULE.equals(toolId));
        if (securityAgent != null && !userSelfConfirmedWrite) {
            var toolSec = securityAgent.validateToolCall(
                    requestId,
                    com.hieu.edurepo.assistant.security.agent.SecurityDecision.AgentIdentity.TOOL_AGENT,
                    actorId, actorRoles, toolId, step.input(), null);
            if (toolSec.isBlocked()) {
                monitoring.recordAgent6ToolCall(toolId, ToolStatus.DENIED.name(), elapsedMs(t0), false);
                return ToolResult.error(toolId, ToolStatus.DENIED, toolSec.code(), toolSec.messageVi(), elapsedMs(t0));
            }
        }

        // 2. Strict Argument Validation
        var validation = validator.validate(meta, step.input());
        if (!validation.valid()) {
            monitoring.recordAgent6ToolCall(toolId, ToolStatus.ERROR.name(), elapsedMs(t0), false);
            return ToolResult.error(toolId, ToolStatus.ERROR, validation.errorCode(),
                    String.join("; ", validation.errors()), elapsedMs(t0));
        }

        // 3. Circuit Breaker Guard
        CircuitState circuit = circuits.computeIfAbsent(toolId, k -> new CircuitState());
        if (circuit.isOpen()) {
            monitoring.recordAgent6ToolCall(toolId, ToolStatus.ERROR.name(), elapsedMs(t0), false);
            return ToolResult.error(toolId, ToolStatus.ERROR, "CIRCUIT_OPEN",
                    "Công cụ `" + meta.friendlyLabelVi() + "` đang tạm ngắt để bảo vệ hệ thống sau nhiều lỗi liên tiếp.",
                    elapsedMs(t0));
        }

        listener.onStage("TOOL_STARTED:" + toolId, "Đang chạy: " + meta.friendlyLabelVi() + "...", priorResults.size());

        // 4. Scope-Isolated Tool Result Cache
        if (properties.isToolResultCacheEnabled()) {
            Optional<ToolResult> cached = toolCache.get(meta, validation.sanitizedArgs(), ctx);
            if (cached.isPresent()) {
                ToolResult hit = cached.get();
                monitoring.recordAgent6ToolCall(toolId, hit.status().name(), 0L, true);
                listener.onStage("TOOL_COMPLETED:" + toolId, "Đã lấy nhanh từ cache: " + meta.friendlyLabelVi(), extractResultCount(hit));
                return hit;
            }
        }

        // 5. Execute with bounded retries + timeout
        int attempts = 1 + Math.max(0, meta.maxRetries());
        ToolResult lastResult = null;
        for (int attempt = 1; attempt <= attempts; attempt++) {
            if (ctx.isCancelled()) {
                return ToolResult.error(toolId, ToolStatus.CANCELLED, "CANCELLED", "Tác vụ đã bị hủy.", elapsedMs(t0));
            }
            if (System.nanoTime() >= deadlineNanos) {
                return ToolResult.error(toolId, ToolStatus.TIMEOUT, "TOOL_TIMEOUT",
                        "Công cụ `" + meta.friendlyLabelVi() + "` vượt quá ngân sách thời gian.", elapsedMs(t0));
            }
            try {
                if (attempt > 1) log.info("Agent taskId={} tool={} retry={}", taskId, toolId, attempt - 1);
                lastResult = handler.execute(validation.sanitizedArgs(), ctx);
                if (lastResult == null) {
                    lastResult = ToolResult.error(toolId, ToolStatus.ERROR, "EMPTY_TOOL_RESULT",
                            "Công cụ không trả kết quả.", elapsedMs(t0));
                    circuit.recordFailure();
                    break;
                }
                if (lastResult.isSuccess() || lastResult.status() == ToolStatus.CONFIRMATION_REQUIRED
                        || lastResult.status() == ToolStatus.DENIED) {
                    circuit.recordSuccess();
                    break;
                }
                if (isTransientError(lastResult.errorCode()) && attempt < attempts) {
                    continue;
                }
                circuit.recordFailure();
                break;
            } catch (Exception ex) {
                log.warn("Agent 6.0 tool execution error toolId={} attempt={}: {}", toolId, attempt, ex.getClass().getSimpleName());
                lastResult = ToolResult.error(toolId, ToolStatus.ERROR, "TOOL_EXECUTION_EXCEPTION",
                        "Lỗi nội bộ khi thực thi công cụ `" + meta.friendlyLabelVi() + "`.", elapsedMs(t0));
                if (attempt >= attempts) {
                    circuit.recordFailure();
                }
            }
        }

        if (lastResult == null) {
            lastResult = ToolResult.error(toolId, ToolStatus.ERROR, "EMPTY_TOOL_RESULT", "Công cụ không trả kết quả.", elapsedMs(t0));
        }

        if (lastResult.status() == ToolStatus.SUCCESS && properties.isToolResultCacheEnabled()) {
            toolCache.put(meta, validation.sanitizedArgs(), ctx, lastResult, extractDocumentIds(lastResult));
        }

        monitoring.recordAgent6ToolCall(toolId, lastResult.status().name(), lastResult.executionTimeMs(), false);
        if (lastResult.isSuccess()) {
            listener.onStage("TOOL_COMPLETED:" + toolId, "Hoàn tất: " + meta.friendlyLabelVi(), extractResultCount(lastResult));
        } else if (lastResult.status() != ToolStatus.CONFIRMATION_REQUIRED) {
            listener.onStage("TOOL_FAILED:" + toolId, "Lỗi ở bước: " + meta.friendlyLabelVi(), 0);
        }
        return lastResult;
    }

    private record AggregationOutput(
            String markdown,
            String source,
            List<DocumentCardDto> cards,
            List<com.hieu.edurepo.assistant.mentor.MentorDtos.StructuredBlock> structuredBlocks
    ) {
        AggregationOutput(String markdown, String source, List<DocumentCardDto> cards) {
            this(markdown, source, cards, List.of());
        }
    }

    @SuppressWarnings("unchecked")
    private AggregationOutput aggregateResults(TaskPlan plan, Map<String, ToolResult> results, boolean partial) {
        StringBuilder sb = new StringBuilder();
        List<DocumentCardDto> cards = new ArrayList<>();
        List<com.hieu.edurepo.assistant.mentor.MentorDtos.StructuredBlock> structuredBlocks = new ArrayList<>();
        String primarySource = "AGENT_TOOLS";

        // Collect real DocumentCardDtos from search or recommend steps
        for (TaskStep step : plan.steps()) {
            ToolResult res = results.get(step.stepId());
            if (res == null || !res.isSuccess()) continue;
            if (res.data().get("cards") instanceof List<?> rawCards) {
                for (Object c : rawCards) {
                    if (c instanceof DocumentCardDto dto) {
                        cards.add(dto);
                    }
                }
            }
        }

        // Format according to intent / executed tools
        switch (plan.intentLabel()) {
            case "LOCAL_CALCULATION", "LOCAL_STATISTICS" -> {
                ToolResult r = firstSuccess(results);
                primarySource = "LOCAL_CALCULATOR";
                sb.append(r != null ? String.valueOf(r.data().getOrDefault("markdown", r.data().getOrDefault("result", ""))) : "");
            }
            case "VERIFIED_DIAGRAM" -> {
                ToolResult r = firstSuccess(results);
                primarySource = "LOCAL_DIAGRAM";
                sb.append(r != null ? String.valueOf(r.data().getOrDefault("markdown", "")) : "");
            }
            case "TIME_BOUNDED_STATISTICS" -> {
                ToolResult r = firstSuccess(results);
                primarySource = "DATABASE";
                if (r != null) {
                    Map<String, Object> d = r.data();
                    String window = String.valueOf(d.getOrDefault("windowLabel", ""));
                    String metric = String.valueOf(d.getOrDefault("metric", "downloads"));
                    String metricVi = "views".equals(metric) ? "lượt xem" : "lượt tải";
                    sb.append("### Thống kê thực tế — ").append(window).append("\n\n");
                    if (d.containsKey("totalEvents")) {
                        sb.append("- **Tổng số ").append(metricVi).append(" ghi nhận:** **")
                                .append(d.get("totalEvents")).append("**\n");
                        sb.append("- **Số người dùng/phiên duy nhất (unique actors):** **")
                                .append(d.get("uniqueActors")).append("**\n");
                        sb.append("- **Múi giờ:** `").append(d.getOrDefault("timezone", "Asia/Ho_Chi_Minh")).append("`\n");
                        sb.append("- **Nguồn dữ liệu:** Bảng sự kiện MySQL `").append(d.getOrDefault("eventTable", "")).append("`\n");
                        if (d.containsKey("note")) {
                            sb.append("\n> ").append(d.get("note")).append("\n");
                        }
                    } else {
                        sb.append("- **Tổng tài liệu đã công bố:** **").append(d.getOrDefault("publishedDocuments", 0)).append("**\n");
                        sb.append("- **Tổng lượt tải tích lũy:** **").append(d.getOrDefault("cumulativeDownloads", 0)).append("**\n");
                        sb.append("- **Tổng lượt xem tích lũy:** **").append(d.getOrDefault("cumulativeViews", 0)).append("**\n");
                    }
                }
            }
            case "PRACTICE_QUIZ_WORKFLOW" -> {
                primarySource = "LEARNING_AGENT";
                ToolResult quizRes = results.get("step_quiz");
                if (quizRes != null && quizRes.isSuccess()) {
                    sb.append(String.valueOf(quizRes.data().getOrDefault("markdown", "")));
                    if (quizRes.data().get("quizBlock") instanceof com.hieu.edurepo.assistant.mentor.MentorDtos.StructuredBlock block) {
                        structuredBlocks.add(block);
                    }
                } else {
                    sb.append("Chưa thể tạo bài kiểm tra từ học liệu EduRepo lúc này.");
                }
            }
            case "MULTI_DOC_SYNTHESIS_WORKFLOW" -> {
                primarySource = "STUDY_SYNTHESIS_AGENT";
                ToolResult synRes = results.get("step_synthesize");
                if (synRes != null && synRes.isSuccess()) {
                    sb.append(String.valueOf(synRes.data().getOrDefault("markdown", "")));
                    if (synRes.data().get("studyGuideBlock") instanceof com.hieu.edurepo.assistant.mentor.MentorDtos.StructuredBlock block) {
                        structuredBlocks.add(block);
                    }
                    String synTopic = String.valueOf(synRes.data().getOrDefault("topic", "chủ đề trên"));
                    List<Map<String, Object>> synActions = List.of(
                            Map.of("label", "Tạo bài kiểm tra 3 câu từ đề cương này",
                                    "actionType", "SEND_PROMPT",
                                    "prompt", "Tạo bài kiểm tra 3 câu về " + synTopic + " dựa trên tài liệu trong kho"),
                            Map.of("label", "Lưu các tài liệu này vào Thư viện",
                                    "actionType", "SEND_PROMPT",
                                    "prompt", "Lưu các tài liệu ở trên vào danh sách yêu thích của tôi")
                    );
                    structuredBlocks.add(new com.hieu.edurepo.assistant.mentor.MentorDtos.StructuredBlock(
                            "suggested_actions", "Bước tiếp theo từ đề cương", Map.of("actions", synActions)));
                } else {
                    String err = synRes != null && synRes.data() != null
                            ? String.valueOf(synRes.data().getOrDefault("message", "")) : "";
                    sb.append(!err.isBlank() ? err : "Chưa tìm thấy đủ tài liệu đã công bố trong EduRepo để tổng hợp đề cương lúc này.");
                }
            }
            case "LEARNING_PROGRESS_REVIEW" -> {
                primarySource = "LEARNING_AGENT";
                ToolResult progRes = results.get("step_progress");
                if (progRes != null && progRes.isSuccess()) {
                    sb.append(String.valueOf(progRes.data().getOrDefault("markdown", "")));
                    if (progRes.data().get("structuredBlocks") instanceof List<?> blkList) {
                        for (Object b : blkList) {
                            if (b instanceof com.hieu.edurepo.assistant.mentor.MentorDtos.StructuredBlock block) {
                                structuredBlocks.add(block);
                            }
                        }
                    }
                } else {
                    sb.append("Chưa thể đọc báo cáo tiến độ học tập lúc này.");
                }
            }
            case "PERSONALIZED_LEARNING_NEXT_STEP" -> {
                primarySource = "LEARNING_AGENT";
                ToolResult prof = results.get("step_profile");
                ToolResult rec = results.get("step_recommend");
                String activeTopic = "Java";
                sb.append("### Gợi ý học tập hôm nay dựa trên hồ sơ của bạn\n\n");
                if (prof != null && prof.isSuccess()) {
                    Map<String, Object> p = prof.data();
                    boolean configured = Boolean.TRUE.equals(p.get("hasConfiguredProfile"));
                    String cg = String.valueOf(p.getOrDefault("careerGoal", "")).strip();
                    String ft = String.valueOf(p.getOrDefault("currentFocusTopic", "")).strip();
                    if (!ft.isBlank()) activeTopic = ft;
                    else if (!cg.isBlank()) activeTopic = cg;
                    if (configured) {
                        if (!String.valueOf(p.getOrDefault("major", "")).isBlank()) {
                            sb.append("- **Ngành học:** ").append(p.get("major")).append("\n");
                        }
                        if (!cg.isBlank()) {
                            sb.append("- **Mục tiêu nghề nghiệp:** ").append(cg).append("\n");
                        }
                        if (!ft.isBlank()) {
                            sb.append("- **Chủ đề đang tập trung:** ").append(ft).append("\n");
                        }
                        sb.append("- **Quỹ thời gian:** ~").append(p.getOrDefault("hoursPerWeek", 6)).append(" giờ/tuần\n");
                        if (p.get("weakSkills") instanceof List<?> weakList && !weakList.isEmpty()) {
                            sb.append("\n**Kỹ năng nên ưu tiên ôn tập (từ kết quả kiểm tra gần nhất):**\n");
                            for (Object w : weakList) {
                                if (w instanceof Map<?, ?> rawWm) {
                                    Map<String, Object> wm = (Map<String, Object>) rawWm;
                                    String skName = String.valueOf(wm.getOrDefault("skillName", ""));
                                    sb.append("- **").append(skName).append("** — điểm gần nhất: ")
                                            .append(wm.getOrDefault("masteryScore", 0)).append("%\n");
                                    if (!skName.isBlank()) activeTopic = skName;
                                }
                            }
                        }
                        sb.append("\n");
                    } else {
                        sb.append("> Hồ sơ học tập cá nhân của bạn chưa thiết lập ngành/mục tiêu cụ thể. "
                                + "Dưới đây là các học liệu nổi bật thực tế trong EduRepo để bạn bắt đầu:\n\n");
                    }
                }
                if (rec != null && rec.isSuccess() && rec.data().get("documents") instanceof List<?> docs && !docs.isEmpty()) {
                    sb.append("**Tài liệu đề xuất tiếp theo trong EduRepo:**\n");
                    for (Object o : docs) {
                        if (o instanceof Map<?, ?> rawMap) {
                            Map<String, Object> m = (Map<String, Object>) rawMap;
                            sb.append("- [").append(m.get("title")).append("](").append(m.get("viewUrl"))
                                    .append(") — ").append(m.getOrDefault("downloadCount", 0))
                                    .append(" lượt tải · ").append(m.getOrDefault("averageRating", 0.0)).append(" ★\n");
                        }
                    }
                } else {
                    sb.append("Hiện chưa tìm thấy tài liệu đã công bố khớp trực tiếp với chủ đề trong hồ sơ của bạn.");
                }
                List<Map<String, Object>> quickActions = List.of(
                        Map.of("label", "Làm bài kiểm tra 3 câu về " + activeTopic,
                                "actionType", "SEND_PROMPT",
                                "prompt", "Tạo bài kiểm tra 3 câu về " + activeTopic + " dựa trên tài liệu trong kho"),
                        Map.of("label", "Tạo lịch học tuần này",
                                "actionType", "SEND_PROMPT",
                                "prompt", "Tạo lịch học tuần này cho mục tiêu " + activeTopic + " 10 giờ/tuần")
                );
                structuredBlocks.add(new com.hieu.edurepo.assistant.mentor.MentorDtos.StructuredBlock(
                        "suggested_actions", "Bước tiếp theo đề xuất", Map.of("actions", quickActions)));
            }
            default -> {
                primarySource = "MULTI_TOOL_AGENT";
                ToolResult searchRes = results.get("step_search");
                ToolResult compareRes = results.get("step_compare");
                ToolResult chartRes = results.get("step_chart");
                ToolResult exportRes = results.get("step_export");

                if (searchRes != null && searchRes.isSuccess()) {
                    int total = searchRes.data().get("total") instanceof Number n ? n.intValue() : 0;
                    String kw = String.valueOf(searchRes.data().getOrDefault("keyword", ""));
                    if (total == 0) {
                        sb.append("Chưa tìm thấy tài liệu đã công bố nào trong kho EduRepo")
                                .append(kw.isBlank() ? "." : (" cho từ khóa **" + kw + "**."));
                        return new AggregationOutput(sb.toString(), "DATABASE", List.of());
                    }
                    sb.append("### Kết quả phân tích ").append(total).append(" tài liệu thực tế trong EduRepo");
                    if (!kw.isBlank()) sb.append(" — *").append(kw).append("*");
                    sb.append("\n\n");
                }
                if (compareRes != null && compareRes.isSuccess()) {
                    sb.append(compareRes.data().getOrDefault("markdownTable", "")).append("\n");
                }
                if (chartRes != null && chartRes.isSuccess()) {
                    sb.append(chartRes.data().getOrDefault("chartMarkdown", "")).append("\n\n");
                }
                if (exportRes != null && exportRes.isSuccess()) {
                    sb.append("#### Dữ liệu xuất (`").append(exportRes.data().get("format")).append("`)\n\n")
                            .append(exportRes.data().getOrDefault("content", "")).append("\n");
                }
            }
        }

        if (partial) {
            sb.append("\n> *Lưu ý: Một bước phụ trợ không hoàn tất nên kết quả chỉ hiển thị các phần đã kiểm chứng thành công.*");
        }
        return new AggregationOutput(sb.toString().strip(), primarySource, cards, structuredBlocks);
    }

    private AgentOutcome tryHandleInlineConfirmationCommand(
            long actorId,
            Set<RoleName> actorRoles,
            boolean isAdmin,
            String question,
            long startedNanos,
            AdminWebResearchService.StreamListener safeListener
    ) {
        if (question == null || question.isBlank() || confirmationGate == null) {
            return null;
        }
        String trimmed = question.strip();
        var confirmMatch = java.util.regex.Pattern
                .compile("(?iu)^(?:xác\\s+nhận|xac\\s+nhan|confirm)\\s+(agcfm_[a-f0-9]{16,64})$")
                .matcher(trimmed);
        if (confirmMatch.matches()) {
            String token = confirmMatch.group(1).strip();
            var pendingOpt = confirmationGate.peek(token, actorId);
            if (pendingOpt.isEmpty()) {
                long dur = elapsedMs(startedNanos);
                return new AgentOutcome(true, "cfm_" + UUID.randomUUID().toString().substring(0, 8),
                        ExecutionMode.MODE_3_SINGLE_TOOL, AgentState.BLOCKED,
                        "Mã xác nhận không tồn tại, đã hết hạn, đã được dùng hoặc không thuộc tài khoản của bạn.",
                        "CONFIRMATION_TOKEN_INVALID", "AGENT_CONFIRMATION", "CONFIRMATION_GATE",
                        List.of(), List.of(), 0, 0, dur, null);
            }
            var rec = pendingOpt.get();
            ToolResult res = confirmPendingAction(actorId, actorRoles, isAdmin, token, rec.toolId(), rec.frozenArgs());
            long dur = elapsedMs(startedNanos);
            AgentState finalState = res.isSuccess() ? AgentState.COMPLETED
                    : (res.status() == ToolStatus.DENIED ? AgentState.BLOCKED : AgentState.FAILED);
            String msg = String.valueOf(res.data().getOrDefault("message",
                    res.isSuccess() ? "Đã thực thi thao tác đã xác nhận." : "Không thể thực thi thao tác đã xác nhận."));
            safeListener.onStage(res.isSuccess() ? "TASK_COMPLETED" : "TASK_BLOCKED", msg, 1);
            monitoring.recordAgent6Task(ExecutionMode.MODE_3_SINGLE_TOOL.name(), finalState.name(), 1, 0, dur,
                    finalState == AgentState.BLOCKED, false);
            return new AgentOutcome(true, "cfm_" + UUID.randomUUID().toString().substring(0, 8),
                    ExecutionMode.MODE_3_SINGLE_TOOL, finalState,
                    msg, res.isSuccess() ? "AGENT_CONFIRMED" : (res.errorCode() != null ? res.errorCode() : "CONFIRM_FAILED"),
                    "AGENT_CONFIRMATION", res.source(),
                    List.of(),
                    List.of(new AgentTraceStep("step_confirm", rec.toolId(), rec.toolId(),
                            res.status().name(), res.executionTimeMs(), 1, res.source(), res.errorCode())),
                    1, 0, dur, null);
        }

        var cancelMatch = java.util.regex.Pattern
                .compile("(?iu)^(?:hủy|huy|cancel)\\s+(agcfm_[a-f0-9]{16,64})$")
                .matcher(trimmed);
        if (cancelMatch.matches()) {
            String token = cancelMatch.group(1).strip();
            boolean cancelled = confirmationGate.cancel(token, actorId);
            long dur = elapsedMs(startedNanos);
            String msg = cancelled
                    ? "Đã hủy yêu cầu chờ xác nhận. Không có thay đổi nào được ghi."
                    : "Không tìm thấy yêu cầu chờ xác nhận thuộc tài khoản của bạn.";
            return new AgentOutcome(true, "cancel_" + UUID.randomUUID().toString().substring(0, 8),
                    ExecutionMode.MODE_3_SINGLE_TOOL, cancelled ? AgentState.CANCELLED : AgentState.BLOCKED,
                    msg, cancelled ? "CONFIRMATION_CANCELLED" : "CONFIRMATION_TOKEN_INVALID",
                    "AGENT_CONFIRMATION", "CONFIRMATION_GATE",
                    List.of(), List.of(), 0, 0, dur, null);
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static String formatConfirmationMarkdown(Map<String, Object> payload) {
        Map<String, Object> preview = payload.get("preview") instanceof Map<?, ?> m
                ? (Map<String, Object>) m : Map.of();
        String toolId = String.valueOf(payload.getOrDefault("toolId", ""));
        String token = String.valueOf(payload.getOrDefault("confirmationToken", ""));
        StringBuilder sb = new StringBuilder();
        sb.append("### Yêu cầu xác nhận trước khi thực thi\n\n")
                .append("- **Hành động:** ").append(payload.getOrDefault("actionSummary", "")).append("\n");

        if (AgentDeterministicTools.TOOL_CREATE_COLLECTION.equals(toolId)) {
            sb.append("- **Tên bộ sưu tập:** ").append(preview.getOrDefault("name", "")).append("\n");
            if (payload.get("verifiedDocumentTitles") instanceof List<?> titles && !titles.isEmpty()) {
                sb.append("- **Học liệu đã xác minh (").append(titles.size()).append("):** ")
                        .append(String.join(", ", titles.stream().map(String::valueOf).toList())).append("\n");
            } else if (preview.get("documentIds") instanceof List<?> ids && !ids.isEmpty()) {
                sb.append("- **Số học liệu đính kèm:** ").append(ids.size()).append("\n");
            }
            sb.append("- **Chế độ an toàn:** Chỉ ghi vào Thư viện cá nhân sau khi bạn xác nhận một lần.\n")
                    .append("- **Mã xác nhận (hiệu lực 5 phút):** `").append(token).append("`\n\n")
                    .append("Gửi **`Xác nhận ").append(token).append("`** để thực thi, **`Hủy ").append(token)
                    .append("`** để bỏ qua, hoặc xác nhận qua API `/api/assistant/agent/confirm`.");
            return sb.toString();
        }

        if (AgentDeterministicTools.TOOL_BOOKMARK_DOCUMENTS.equals(toolId)) {
            if (payload.get("verifiedDocumentTitles") instanceof List<?> titles && !titles.isEmpty()) {
                sb.append("- **Học liệu đã xác minh (").append(titles.size()).append("):** ")
                        .append(String.join(", ", titles.stream().map(String::valueOf).toList())).append("\n");
            } else if (preview.get("documentIds") instanceof List<?> ids && !ids.isEmpty()) {
                sb.append("- **Số học liệu sẽ đánh dấu:** ").append(ids.size()).append("\n");
            }
            sb.append("- **Chế độ an toàn:** Chỉ thêm vào danh sách Yêu thích của bạn sau khi xác nhận (không gỡ các mục đã lưu trước đó).\n")
                    .append("- **Mã xác nhận (hiệu lực 5 phút):** `").append(token).append("`\n\n")
                    .append("Gửi **`Xác nhận ").append(token).append("`** để thực thi, **`Hủy ").append(token)
                    .append("`** để bỏ qua, hoặc xác nhận qua API `/api/assistant/agent/confirm`.");
            return sb.toString();
        }

        if (AgentDeterministicTools.TOOL_UPDATE_LEARNING_PLAN.equals(toolId)) {
            Map<String, Object> cur = payload.get("currentProfile") instanceof Map<?, ?> m
                    ? (Map<String, Object>) m : Map.of();
            if (preview.containsKey("careerGoal")) {
                sb.append("- **Mục tiêu học:** `").append(cur.getOrDefault("careerGoal", "Chưa đặt"))
                        .append("` → **").append(preview.get("careerGoal")).append("**\n");
            }
            if (preview.containsKey("hoursPerWeek")) {
                sb.append("- **Quỹ thời gian:** `").append(cur.getOrDefault("hoursPerWeek", ""))
                        .append(" giờ/tuần` → **").append(preview.get("hoursPerWeek")).append(" giờ/tuần**\n");
            }
            if (preview.containsKey("learningStyle")) {
                sb.append("- **Phong cách học:** **").append(preview.get("learningStyle")).append("**\n");
            }
            sb.append("- **Chế độ an toàn:** Chỉ cập nhật hồ sơ cá nhân của chính bạn sau khi xác nhận.\n")
                    .append("- **Mã xác nhận (hiệu lực 5 phút):** `").append(token).append("`\n\n")
                    .append("Gửi **`Xác nhận ").append(token).append("`** để lưu thay đổi, **`Hủy ").append(token)
                    .append("`** để bỏ qua, hoặc xác nhận qua API `/api/assistant/agent/confirm`.");
            return sb.toString();
        }

        if (AgentDeterministicTools.TOOL_CREATE_STUDY_SCHEDULE.equals(toolId)) {
            sb.append("- **Mục tiêu:** ").append(preview.getOrDefault("careerGoal", "")).append("\n")
                    .append("- **Quỹ thời gian:** **").append(preview.getOrDefault("hoursPerWeek", 10))
                    .append(" giờ/tuần** (").append(preview.getOrDefault("daysPerWeek", 5)).append(" buổi)\n");
            if (payload.get("scheduleSlots") instanceof List<?> slots && !slots.isEmpty()) {
                sb.append("\n**Lịch học dự kiến:**\n");
                for (Object slot : slots) {
                    sb.append("- ").append(slot).append("\n");
                }
                sb.append("\n");
            }
            sb.append("- **Chế độ an toàn:** Chỉ lưu vào hồ sơ & bộ nhớ học tập cá nhân sau khi bạn xác nhận một lần.\n")
                    .append("- **Mã xác nhận (hiệu lực 5 phút):** `").append(token).append("`\n\n")
                    .append("Gửi **`Xác nhận ").append(token).append("`** để lưu lịch học, **`Hủy ").append(token)
                    .append("`** để bỏ qua, hoặc xác nhận qua API `/api/assistant/agent/confirm`.");
            return sb.toString();
        }

        sb.append("- **Tiêu đề bản nháp:** ").append(preview.getOrDefault("title", "")).append("\n")
                .append("- **Danh mục dự kiến:** ").append(preview.getOrDefault("category", "")).append("\n")
                .append("- **Chế độ an toàn:** Bản nháp (`DRAFT`), **không tự động phê duyệt hay xuất bản**.\n")
                .append("- **Mã xác nhận (hiệu lực 5 phút):** `").append(token).append("`\n\n")
                .append("Gửi **`Xác nhận ").append(token).append("`** hoặc xác nhận qua API `/api/assistant/agent/confirm`, hoặc tải tệp trực tiếp tại [Trang nộp học liệu](/documents/upload).");
        return sb.toString();
    }

    private static ToolResult firstSuccess(Map<String, ToolResult> results) {
        return results.values().stream().filter(ToolResult::isSuccess).findFirst().orElse(null);
    }

    private static int extractResultCount(ToolResult res) {
        if (res == null || res.data() == null) return 0;
        if (res.data().get("total") instanceof Number n) return n.intValue();
        if (res.data().get("comparedCount") instanceof Number n) return n.intValue();
        if (res.data().get("pointCount") instanceof Number n) return n.intValue();
        if (res.data().get("chunkCount") instanceof Number n) return n.intValue();
        if (res.data().get("totalEvents") instanceof Number n) return n.intValue();
        return res.isSuccess() ? 1 : 0;
    }

    private static void cancelRemainingFutures(List<? extends Future<?>> futures, int fromIndex) {
        for (int j = fromIndex; j < futures.size(); j++) {
            futures.get(j).cancel(true);
        }
    }

    private static Set<Long> extractDocumentIds(ToolResult res) {
        if (res == null || res.data() == null) return Set.of();
        Set<Long> ids = new HashSet<>();
        if (res.data().get("documentId") instanceof Number n) ids.add(n.longValue());
        if (res.data().get("documentIds") instanceof Collection<?> col) {
            for (Object o : col) {
                if (o instanceof Number n) ids.add(n.longValue());
            }
        }
        if (res.data().get("cards") instanceof Collection<?> cards) {
            for (Object c : cards) {
                if (c instanceof DocumentCardDto dto && dto.id() != null) {
                    ids.add(dto.id());
                }
            }
        }
        if (res.data().get("documents") instanceof Collection<?> docs) {
            for (Object d : docs) {
                if (d instanceof Map<?, ?> m) {
                    Object idObj = m.get("id") != null ? m.get("id") : m.get("documentId");
                    if (idObj instanceof Number n) ids.add(n.longValue());
                }
            }
        }
        return ids;
    }

    private static boolean isTransientError(String code) {
        return "TIMEOUT".equals(code) || "TOOL_TIMEOUT".equals(code) || "TRANSIENT_IO".equals(code);
    }

    private static AgentState transition(AgentState from, AgentState to) {
        if (!from.canTransitionTo(to)) {
            throw new IllegalStateException("Illegal AgentState transition: " + from + " -> " + to);
        }
        return to;
    }

    private void cacheIfIdempotent(String idemKey, AgentOutcome outcome) {
        if (idemKey != null && outcome != null) {
            idempotencyCache.put(idemKey, outcome);
        }
    }

    private static long elapsedMs(long startNanos) {
        return Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
    }

    private static long remainingMs(long deadlineNanos) {
        return Math.max(0L, (deadlineNanos - System.nanoTime()) / 1_000_000L);
    }
}
