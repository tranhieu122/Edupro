package com.hieu.edurepo.assistant.learning;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.learning.AdaptiveLearningModels.*;
import com.hieu.edurepo.assistant.maintenance.MaintenanceModels.ResourceSample;
import com.hieu.edurepo.assistant.maintenance.ResourceHealthMonitor;
import com.hieu.edurepo.assistant.security.agent.SecurityDecision.AgentIdentity;
import com.hieu.edurepo.enums.RoleName;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Unified Adaptive Learning Orchestrator &amp; Adaptive Night Job Service (EduRepo Agent 8.0 – Phase 08, §13–§15).
 *
 * <p>Cleanly separates:
 * <ul>
 *   <li><b>Synchronous user path:</b> sub-millisecond Experience lookup, Adaptive RAG strategy selection,
 *       and Intelligent Tool Selection without adding latency to chatbot responses.</li>
 *   <li><b>Asynchronous learning path:</b> bounded single-thread background executor for post-turn experience
 *       scoring, feedback processing, and isolated dataset candidate staging.</li>
 *   <li><b>Adaptive Night Agent cycle:</b> lock-guarded, idempotent, checkpoint-resumable, cancellable
 *       maintenance &amp; evaluation job that NEVER auto-trains or auto-deploys models.</li>
 * </ul>
 */
@Service
public class AdaptiveLearningOrchestratorService {

    private static final Logger log = LoggerFactory.getLogger(AdaptiveLearningOrchestratorService.class);
    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    public record SyncTurnGuidance(
            List<ExperienceMatch> similarExperiences,
            RagStrategySelection ragStrategy,
            ToolSelectionRecommendation toolRecommendation,
            long overheadMs
    ) {}

    private final AdaptiveLearningPolicy policy;
    private final ExperienceMemoryService experienceMemory;
    private final FailureMemoryService failureMemory;
    private final AdaptiveRagService adaptiveRag;
    private final FeedbackLearningService feedbackLearning;
    private final IntelligentToolSelectionService toolSelection;
    private final AdaptiveKnowledgeGapService knowledgeGap;
    private final AutomatedDatasetService datasetService;
    private final ControlledFineTuningService fineTuning;
    private final ContinuousEvaluationService evaluationService;
    private final ModelRegistryService modelRegistry;
    private final ResourceHealthMonitor resourceMonitor;
    private final AssistantProperties assistantProperties;
    private final ObjectMapper objectMapper;

    private final ExecutorService asyncLearningExecutor = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().daemon().name("edurepo-adaptive-learning-", 0).factory());
    private final AtomicBoolean nightJobRunning = new AtomicBoolean(false);
    private final AtomicBoolean nightJobCancelRequested = new AtomicBoolean(false);
    private final ConcurrentHashMap<String, LearningJobRecord> jobsByIdempotencyKey = new ConcurrentHashMap<>();
    private final Deque<LearningJobRecord> jobHistory = new ConcurrentLinkedDeque<>();

    @Autowired
    public AdaptiveLearningOrchestratorService(
            AdaptiveLearningPolicy policy,
            ExperienceMemoryService experienceMemory,
            FailureMemoryService failureMemory,
            AdaptiveRagService adaptiveRag,
            FeedbackLearningService feedbackLearning,
            IntelligentToolSelectionService toolSelection,
            AdaptiveKnowledgeGapService knowledgeGap,
            AutomatedDatasetService datasetService,
            ControlledFineTuningService fineTuning,
            ContinuousEvaluationService evaluationService,
            ModelRegistryService modelRegistry,
            @Autowired(required = false) ResourceHealthMonitor resourceMonitor,
            @Autowired(required = false) AssistantProperties assistantProperties,
            ObjectMapper objectMapper
    ) {
        this.policy = policy;
        this.experienceMemory = experienceMemory;
        this.failureMemory = failureMemory;
        this.adaptiveRag = adaptiveRag;
        this.feedbackLearning = feedbackLearning;
        this.toolSelection = toolSelection;
        this.knowledgeGap = knowledgeGap;
        this.datasetService = datasetService;
        this.fineTuning = fineTuning;
        this.evaluationService = evaluationService;
        this.modelRegistry = modelRegistry;
        this.resourceMonitor = resourceMonitor;
        this.assistantProperties = assistantProperties;
        this.objectMapper = objectMapper;
    }

    @PreDestroy
    public void shutdown() {
        nightJobCancelRequested.set(true);
        asyncLearningExecutor.shutdown();
        try {
            if (!asyncLearningExecutor.awaitTermination(1, TimeUnit.SECONDS)) {
                asyncLearningExecutor.shutdownNow();
            }
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            asyncLearningExecutor.shutdownNow();
        }
    }

    // -------------------------------------------------------------------------
    // §15: Synchronous Fast User-Serving Path (Zero LLM / Zero heavy I/O)
    // -------------------------------------------------------------------------

    public SyncTurnGuidance prepareSyncGuidance(
            String question,
            String intent,
            QueryComplexity complexity,
            String languageCode,
            long actorId,
            Set<RoleName> actorRoles,
            List<String> recentToolsInTurn,
            String requestId
    ) {
        long t0 = System.currentTimeMillis();
        if (!policy.isEnabled()) {
            return new SyncTurnGuidance(
                    List.of(),
                    adaptiveRag.selectStrategy(null),
                    new ToolSelectionRecommendation(true, true, false, null, null, 0, 0.5, "Adaptive Learning tắt."),
                    System.currentTimeMillis() - t0);
        }

        List<ExperienceMatch> similar = experienceMemory.retrieveSimilar(new ExperienceQuery(
                question, intent, actorId, actorRoles, true, 3));
        RagStrategySelection ragSel = adaptiveRag.selectStrategy(new RagStrategyRequest(
                question, complexity, "GENERAL", languageCode, 0.0, true));
        ToolSelectionRecommendation toolRec = toolSelection.recommendTool(
                intent, recentToolsInTurn, AgentIdentity.CHAT_AGENT, actorId, actorRoles, requestId);

        return new SyncTurnGuidance(similar, ragSel, toolRec, System.currentTimeMillis() - t0);
    }

    // -------------------------------------------------------------------------
    // §15: Asynchronous Learning Path (Never delays chatbot response!)
    // -------------------------------------------------------------------------

    public Future<?> recordTurnOutcomeAsync(ExperienceWriteRequest expReq, RagRetrievalOutcome ragOutcome) {
        if (!policy.isEnabled()) return CompletableFuture.completedFuture(null);
        Runnable work = () -> {
            try {
                if (expReq != null) experienceMemory.recordExperience(expReq);
                if (ragOutcome != null) adaptiveRag.recordRetrievalOutcome(ragOutcome);
            } catch (Exception ex) {
                log.debug("Async adaptive learning task skipped: {}", ex.getMessage());
            }
        };
        if (policy.isAsyncLearningEnabled()) {
            return asyncLearningExecutor.submit(work);
        }
        work.run();
        return CompletableFuture.completedFuture(null);
    }

    // -------------------------------------------------------------------------
    // Module 12 – Adaptive Night Agent Cycle (§14, §18 #9 Checkpoint Recovery)
    // -------------------------------------------------------------------------

    public LearningJobRecord runAdaptiveNightCycle(String idempotencyKey, String actor, String resumeFromStep) {
        String key = (idempotencyKey == null || idempotencyKey.isBlank())
                ? "adaptive-night-" + LocalDate.now(VN_ZONE)
                : idempotencyKey.strip();
        String effectiveActor = (actor == null || actor.isBlank()) ? "system-night" : actor;

        // Idempotency guard: return completed record if same idempotencyKey already completed
        LearningJobRecord prev = jobsByIdempotencyKey.get(key);
        if (prev != null && "COMPLETED".equals(prev.status())) {
            return prev;
        }
        if (!nightJobRunning.compareAndSet(false, true)) {
            return new LearningJobRecord(
                    "job_busy_" + UUID.randomUUID().toString().substring(0, 8),
                    "ADAPTIVE_NIGHT_CYCLE", key, "PARTIAL_SUCCESS", "LOCK_CONTENTION",
                    0, 2, effectiveActor,
                    Map.of("reason", "Một chu kỳ Adaptive Night Job khác đang chạy (chống trùng lặp)."),
                    Instant.now().toString(), Instant.now().toString());
        }

        nightJobCancelRequested.set(false);
        String jobId = "ajob_" + UUID.randomUUID().toString().substring(0, 10);
        String startedAt = Instant.now().toString();
        String lastCheckpoint = resumeFromStep != null ? resumeFromStep : loadCheckpointStep(key);
        List<String> stepsOrder = List.of(
                "STEP_1_PURGE_EXPIRED_EXPERIENCES",
                "STEP_2_EVALUATE_RAG_REGRESSION",
                "STEP_3_SUMMARIZE_FAILURES_AND_FEEDBACK",
                "STEP_4_AUDIT_GAPS_AND_DATASETS",
                "STEP_5_VERIFY_MODEL_HEALTH"
        );

        Map<String, Object> summary = new LinkedHashMap<>();
        List<String> executedSteps = new ArrayList<>();
        String currentStep = lastCheckpoint == null ? "INIT" : lastCheckpoint;
        boolean skipUntilReached = lastCheckpoint != null && stepsOrder.contains(lastCheckpoint);

        try {
            for (String step : stepsOrder) {
                if (skipUntilReached) {
                    if (step.equals(lastCheckpoint)) {
                        skipUntilReached = false; // resume AFTER last completed checkpoint!
                    }
                    continue;
                }
                if (nightJobCancelRequested.get()) {
                    LearningJobRecord cancelled = new LearningJobRecord(
                            jobId, "ADAPTIVE_NIGHT_CYCLE", key, "CANCELLED", currentStep,
                            0, 2, effectiveActor, summary, startedAt, Instant.now().toString());
                    saveCheckpoint(key, currentStep);
                    storeJob(cancelled);
                    return cancelled;
                }

                switch (step) {
                    case "STEP_1_PURGE_EXPIRED_EXPERIENCES" -> {
                        int purged = experienceMemory.purgeExpiredAndEnforceCapacity();
                        summary.put("purgedExpiredExperiences", purged);
                        summary.put("experienceMetrics", experienceMemory.getSummaryMetrics());
                    }
                    case "STEP_2_EVALUATE_RAG_REGRESSION" -> {
                        boolean rolledBack = adaptiveRag.evaluateAndRollbackIfRegressed(effectiveActor);
                        summary.put("ragAutoRolledBack", rolledBack);
                        summary.put("ragActiveStrategy", adaptiveRag.getActiveProfile().strategyVersionId());
                    }
                    case "STEP_3_SUMMARIZE_FAILURES_AND_FEEDBACK" -> {
                        summary.put("failureMetrics", failureMemory.getSummaryMetrics());
                        summary.put("feedbackMetrics", feedbackLearning.getSummaryMetrics());
                    }
                    case "STEP_4_AUDIT_GAPS_AND_DATASETS" -> {
                        summary.put("knowledgeGapSummary", knowledgeGap.buildAdminGapReport());
                        summary.put("datasetSummary", datasetService.getSummaryMetrics());
                    }
                    case "STEP_5_VERIFY_MODEL_HEALTH" -> {
                        summary.put("activeProductionModel", modelRegistry.getActiveProductionModel().modelName());
                        summary.put("evaluationSummary", evaluationService.getSummaryMetrics());
                        summary.put("adminApprovalRequiredForTraining", true);
                    }
                }
                currentStep = step;
                executedSteps.add(step);
                saveCheckpoint(key, currentStep);
            }

            summary.put("executedSteps", executedSteps);
            summary.put("resumedFromCheckpoint", lastCheckpoint != null);
            clearCheckpoint(key);

            LearningJobRecord done = new LearningJobRecord(
                    jobId, "ADAPTIVE_NIGHT_CYCLE", key, "COMPLETED", currentStep,
                    0, 2, effectiveActor, summary, startedAt, Instant.now().toString());
            storeJob(done);
            return done;
        } catch (Exception ex) {
            LearningJobRecord failed = new LearningJobRecord(
                    jobId, "ADAPTIVE_NIGHT_CYCLE", key, "CHECKPOINTED", currentStep,
                    1, 2, effectiveActor,
                    Map.of("error", String.valueOf(ex.getMessage()), "lastCompletedStep", currentStep, "executedSteps", executedSteps),
                    startedAt, Instant.now().toString());
            saveCheckpoint(key, currentStep);
            storeJob(failed);
            return failed;
        } finally {
            nightJobRunning.set(false);
        }
    }

    public void requestCancelNightJob() {
        nightJobCancelRequested.set(true);
    }

    // -------------------------------------------------------------------------
    // Module 11 – Learning Dashboard Real-Data Overview & Charts (§13)
    // -------------------------------------------------------------------------

    public Map<String, Object> getLearningDashboardOverview() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("enabled", policy.isEnabled());
        out.put("autoFineTuningEnabled", false);
        out.put("experience", experienceMemory.getSummaryMetrics());
        out.put("failure", failureMemory.getSummaryMetrics());
        out.put("feedback", feedbackLearning.getSummaryMetrics());
        out.put("rag", adaptiveRag.getPerformanceSummary());
        out.put("tools", toolSelection.getSummaryMetrics());
        out.put("knowledgeGaps", knowledgeGap.buildAdminGapReport());
        out.put("dataset", datasetService.getSummaryMetrics());
        out.put("evaluation", evaluationService.getSummaryMetrics());
        out.put("activeProductionModel", modelRegistry.getActiveProductionModel());
        out.put("deploymentHistory", modelRegistry.listDeploymentHistory());
        out.put("recentJobs", jobHistory.stream().limit(10).toList());
        if (resourceMonitor != null) {
            try {
                ResourceSample rs = resourceMonitor.sampleNow();
                out.put("hardware", rs != null ? rs.toDisplayMap() : Map.of());
            } catch (Exception ignored) {
                out.put("hardware", Map.of());
            }
        } else {
            out.put("hardware", Map.of());
        }
        return out;
    }

    /** Multi-range time-series chart across day / week / month / year (§13). */
    public Map<String, Object> getTrendChart(String range) {
        String r = range == null ? "day" : range.strip().toLowerCase(Locale.ROOT);
        DateTimeFormatter fmt = switch (r) {
            case "year" -> DateTimeFormatter.ofPattern("yyyy").withZone(VN_ZONE);
            case "month" -> DateTimeFormatter.ofPattern("yyyy-MM").withZone(VN_ZONE);
            case "week" -> DateTimeFormatter.ofPattern("yyyy-'W'ww").withZone(VN_ZONE);
            default -> DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(VN_ZONE);
        };

        Map<String, int[]> buckets = new TreeMap<>(); // [experiences, positiveFb, negativeFb, failures]
        buckets.putIfAbsent(fmt.format(Instant.now()), new int[4]);

        for (ExperienceRecord e : experienceMemory.listRecent(500)) {
            buckets.computeIfAbsent(bucketFor(e.createdAtUtc(), fmt), k -> new int[4])[0]++;
        }
        for (FeedbackRecord fb : feedbackLearning.listRecent(500)) {
            int[] arr = buckets.computeIfAbsent(bucketFor(fb.createdAtUtc(), fmt), k -> new int[4]);
            if ("ACCEPTED".equals(fb.validationStatus())) {
                if (fb.positive()) arr[1]++; else arr[2]++;
            }
        }
        for (FailureMemoryRecord fm : failureMemory.listAll()) {
            buckets.computeIfAbsent(bucketFor(fm.lastSeenAtUtc(), fmt), k -> new int[4])[3] += fm.recurrenceCount();
        }

        List<String> labels = new ArrayList<>(buckets.keySet());
        List<Integer> exps = new ArrayList<>(), pos = new ArrayList<>(), neg = new ArrayList<>(), fails = new ArrayList<>();
        for (int[] v : buckets.values()) {
            exps.add(v[0]); pos.add(v[1]); neg.add(v[2]); fails.add(v[3]);
        }
        return Map.of("range", r, "labels", labels, "experiences", exps, "positiveFeedback", pos, "negativeFeedback", neg, "failures", fails);
    }

    private static String bucketFor(String utc, DateTimeFormatter fmt) {
        try {
            return fmt.format(Instant.parse(utc));
        } catch (Exception ex) {
            return LocalDate.now(VN_ZONE).toString();
        }
    }

    private void storeJob(LearningJobRecord job) {
        jobsByIdempotencyKey.put(job.idempotencyKey(), job);
        jobHistory.addFirst(job);
        while (jobHistory.size() > 50) jobHistory.pollLast();
    }

    private Path checkpointPath(String key) {
        String safe = key.replaceAll("[^A-Za-z0-9._-]", "_");
        String dir = (assistantProperties != null && assistantProperties.getLocalTrainerDir() != null)
                ? assistantProperties.getLocalTrainerDir() : "local-trainer";
        return Path.of(dir, "reports", "adaptive_checkpoint_" + safe + ".json");
    }

    public void saveCheckpoint(String key, String step) {
        try {
            Path p = checkpointPath(key);
            Files.createDirectories(p.getParent());
            Files.writeString(p, objectMapper.writeValueAsString(Map.of(
                    "idempotencyKey", key, "checkpointStep", step, "savedAtUtc", Instant.now().toString())),
                    StandardCharsets.UTF_8);
        } catch (Exception ignored) {}
    }

    public String loadCheckpointStep(String key) {
        try {
            Path p = checkpointPath(key);
            if (!Files.exists(p)) return null;
            var node = objectMapper.readTree(Files.readString(p, StandardCharsets.UTF_8));
            return node.has("checkpointStep") ? node.get("checkpointStep").asText() : null;
        } catch (Exception ex) {
            return null;
        }
    }

    private void clearCheckpoint(String key) {
        try {
            Files.deleteIfExists(checkpointPath(key));
        } catch (Exception ignored) {}
    }
}
