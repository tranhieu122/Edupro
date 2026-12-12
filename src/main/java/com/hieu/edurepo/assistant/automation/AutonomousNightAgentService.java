package com.hieu.edurepo.assistant.automation;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.dto.AssistantData.ProviderAnswer;
import com.hieu.edurepo.assistant.model.QuestionDifficulty;
import com.hieu.edurepo.assistant.provider.OllamaChatProvider;
import com.hieu.edurepo.assistant.retrieval.DocumentIndexingAdminService;
import com.hieu.edurepo.assistant.retrieval.EmbeddingBackfillService;
import com.hieu.edurepo.dto.DocumentEventRankingProjection;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.repository.DocumentRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/**
 * 8-Stage Autonomous Self-Maintaining RAG Agent for EduRepo.
 *
 * <p>Executes a deterministic, RBAC-safe, observable 8-stage autonomous loop:
 * <ol>
 *   <li><b>Goal:</b> Accepts a default or Admin-supplied goal and resolves active inspection scopes.</li>
 *   <li><b>Planning:</b> Constructs an ordered multi-step plan guarded by live JVM resource checks.</li>
 *   <li><b>Tool Calling:</b> Invokes Spring Boot services (DB, RAG Indexer, Embedding Backfill, Local AI) with full call tracing.</li>
 *   <li><b>Observation:</b> Detects missing indexes, missing/orphan embeddings, missing summaries/keywords, and suspected duplicates.</li>
 *   <li><b>Action:</b> Reindexes failed/unindexed docs (with adaptive strategy switching to Force OCR), backfills embeddings, enriches metadata, and flags duplicates for Admin.</li>
 *   <li><b>Reflection:</b> Re-verifies summary quality and post-action RAG/embedding coverage; adjusts strategy for recurring errors.</li>
 *   <li><b>Memory:</b> Persists structured {@code incidentMemory} and {@code lessonsLearned} across days, automatically recording resolved incidents.</li>
 *   <li><b>Reporting:</b> Produces a structured Admin Report (completed actions, unresolved issues, and prioritized recommendations).</li>
 * </ol>
 */
@Service
public class AutonomousNightAgentService {

    private static final Logger log = LoggerFactory.getLogger(AutonomousNightAgentService.class);
    private static final String DEFAULT_GOAL = "Kiểm tra và tự bảo trì chất lượng toàn bộ kho học liệu EduRepo";
    private static final int MAX_HISTORY = 20;
    private static final int MAX_LESSONS = 30;
    private static final int MAX_RECURRING_ATTEMPTS = 3;
    private static final double MAX_SAFE_HEAP_RATIO = 0.85;
    private static final Set<String> OCR_TRIGGER_ERRORS = Set.of(
            "EMPTY_TEXT", "SCANNED_PDF", "OCR_NEEDED", "LOW_TEXT_QUALITY", "NO_EXTRACTABLE_TEXT"
    );
    private static final Set<String> UNRECOVERABLE_ERRORS = Set.of(
            "FILE_NOT_FOUND", "MISSING_FILE", "UNSUPPORTED_FILE_TYPE", "CORRUPT_FILE"
    );
    private static final List<DocumentStatus> PENDING_STATUSES = List.of(
            DocumentStatus.SUBMITTED,
            DocumentStatus.RESUBMITTED,
            DocumentStatus.UNDER_REVIEW
    );
    private static final DateTimeFormatter LOCAL_TIME_FMT =
            DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss").withZone(ZoneId.systemDefault());

    private final DocumentRepository documentRepository;
    private final OllamaChatProvider ollamaChatProvider;
    private final AssistantProperties assistantProperties;
    private final ObjectMapper objectMapper;
    private final DocumentIndexingAdminService indexingAdminService;
    private final EmbeddingBackfillService embeddingBackfillService;
    private final String cronExpression;
    private final int maxItemsPerRun;
    @Autowired(required = false)
    private com.hieu.edurepo.assistant.reflection.ReflectionAgentService reflectionAgentService;
    @Autowired(required = false)
    private com.hieu.edurepo.assistant.reflection.ReflectionMetricsService reflectionMetricsService;
    @Autowired(required = false)
    private com.hieu.edurepo.assistant.security.agent.SecurityAgentService securityAgentService;
    @Autowired(required = false)
    private com.hieu.edurepo.assistant.memory.agent.MemoryAgentService memoryAgentService;
    @Autowired(required = false)
    private com.hieu.edurepo.assistant.maintenance.MaintenanceAgentService maintenanceAgentService;
    @Autowired(required = false)
    private com.hieu.edurepo.assistant.knowledge.KnowledgeAgentService knowledgeAgentService;
    @Autowired(required = false)
    private com.hieu.edurepo.assistant.scheduler.IntelligentTaskSchedulerService taskSchedulerService;
    @Autowired(required = false)
    private com.hieu.edurepo.assistant.selfhealing.SelfHealingAgentService selfHealingAgentService;
    @Autowired(required = false)
    private com.hieu.edurepo.assistant.learning.AdaptiveLearningOrchestratorService adaptiveLearningService;

    public void setSelfHealingAgentService(com.hieu.edurepo.assistant.selfhealing.SelfHealingAgentService selfHealingAgentService) {
        this.selfHealingAgentService = selfHealingAgentService;
    }

    public void setAdaptiveLearningService(com.hieu.edurepo.assistant.learning.AdaptiveLearningOrchestratorService adaptiveLearningService) {
        this.adaptiveLearningService = adaptiveLearningService;
    }

    public void setMemoryAgentService(com.hieu.edurepo.assistant.memory.agent.MemoryAgentService memoryAgentService) {
        this.memoryAgentService = memoryAgentService;
    }

    public void setMaintenanceAgentService(com.hieu.edurepo.assistant.maintenance.MaintenanceAgentService maintenanceAgentService) {
        this.maintenanceAgentService = maintenanceAgentService;
    }

    public void setKnowledgeAgentService(com.hieu.edurepo.assistant.knowledge.KnowledgeAgentService knowledgeAgentService) {
        this.knowledgeAgentService = knowledgeAgentService;
    }

    public void setTaskSchedulerService(com.hieu.edurepo.assistant.scheduler.IntelligentTaskSchedulerService taskSchedulerService) {
        this.taskSchedulerService = taskSchedulerService;
    }

    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile boolean enabled;

    @Autowired
    public AutonomousNightAgentService(
            DocumentRepository documentRepository,
            OllamaChatProvider ollamaChatProvider,
            AssistantProperties assistantProperties,
            ObjectMapper objectMapper,
            @Autowired(required = false) DocumentIndexingAdminService indexingAdminService,
            @Autowired(required = false) EmbeddingBackfillService embeddingBackfillService,
            @Value("${app.assistant.autonomous-agent-enabled:true}") boolean defaultEnabled,
            @Value("${app.assistant.autonomous-agent-cron:0 0 2 * * *}") String cronExpression,
            @Value("${app.assistant.autonomous-agent-max-items:12}") int maxItemsPerRun) {
        this.documentRepository = documentRepository;
        this.ollamaChatProvider = ollamaChatProvider;
        this.assistantProperties = assistantProperties;
        this.objectMapper = objectMapper;
        this.indexingAdminService = indexingAdminService;
        this.embeddingBackfillService = embeddingBackfillService;
        this.cronExpression = (cronExpression == null || cronExpression.isBlank()) ? "0 0 2 * * *" : cronExpression.strip();
        this.maxItemsPerRun = Math.max(1, Math.min(maxItemsPerRun, 50));
        this.enabled = loadPersistedEnabled(defaultEnabled);
    }

    /** Scheduled nightly execution (default 02:00 AM server local time). */
    @Scheduled(cron = "${app.assistant.autonomous-agent-cron:0 0 2 * * *}")
    public void scheduledNightRun() {
        if (!enabled) {
            log.debug("Autonomous Night Agent skipped: disabled by admin toggle.");
            return;
        }
        try {
            runCycle("SCHEDULED_NIGHT", "system-scheduler", DEFAULT_GOAL);
        } catch (IllegalStateException busy) {
            log.info("Autonomous Night Agent skipped scheduled run: {}", busy.getMessage());
        } catch (Exception ex) {
            log.warn("Autonomous Night Agent scheduled run failed: {}", ex.getMessage());
        }
    }

    public Map<String, Object> getStatus() {
        Map<String, Object> state = readStateMap();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("enabled", enabled);
        out.put("running", running.get());
        out.put("cron", cronExpression);
        out.put("defaultGoal", DEFAULT_GOAL);
        out.put("maxItemsPerRun", maxItemsPerRun);
        out.put("activeModel", ollamaChatProvider.getActiveEduRepoModel());
        out.put("ollamaHealthy", ollamaChatProvider.isEnabled() && ollamaChatProvider.isHealthy());
        out.put("ragMaintenanceAvailable", indexingAdminService != null);
        out.put("embeddingBackfillAvailable", embeddingBackfillService != null);
        out.put("lastRun", state.get("lastRun"));
        out.put("incidentMemory", state.getOrDefault("incidentMemory", Map.of()));
        out.put("lessonsLearned", state.getOrDefault("lessonsLearned", List.of()));
        out.put("history", state.getOrDefault("history", List.of()));
        return out;
    }

    public Map<String, Object> setEnabled(boolean newEnabled, String actor) {
        this.enabled = newEnabled;
        Map<String, Object> state = readStateMap();
        state.put("enabled", newEnabled);
        state.put("updatedAtUtc", Instant.now().toString());
        state.put("updatedBy", actor == null ? "admin" : actor);
        writeStateMap(state);
        log.info("Autonomous Night Agent {} by {}", newEnabled ? "ENABLED" : "DISABLED", actor);
        return getStatus();
    }

    public Map<String, Object> runCycle(String trigger, String actor) {
        return runCycle(trigger, actor, DEFAULT_GOAL);
    }

    /** Executes one full 8-stage autonomous Self-Maintaining RAG cycle. */
    public Map<String, Object> runCycle(String trigger, String actor, String requestedGoal) {
        if (!running.compareAndSet(false, true)) {
            throw new IllegalStateException("Autonomous Night Agent đang chạy một chu kỳ khác. Vui lòng đợi hoàn tất.");
        }
        long t0 = System.currentTimeMillis();
        Instant startedAt = Instant.now();
        String effectiveGoal = (requestedGoal == null || requestedGoal.isBlank()) ? DEFAULT_GOAL : truncate(requestedGoal.strip(), 220);

        List<String> stepLogs = new ArrayList<>();
        List<Map<String, Object>> toolCalls = new ArrayList<>();
        List<Map<String, Object>> stages = buildEightStageTrace();

        try {
            // =========================================================================
            // STAGE 1: GOAL — Tiếp nhận mục tiêu & xác định phạm vi kiểm tra
            // =========================================================================
            Map<String, Boolean> scope = resolveGoalScope(effectiveGoal);
            Map<String, Object> resourceStatus = checkResourceGuard();
            boolean heavyAllowed = Boolean.TRUE.equals(resourceStatus.get("heavyTasksAllowed"));
            boolean useAi = ollamaChatProvider.isEnabled() && ollamaChatProvider.isHealthy();
            updateStage(stages, "1_goal", "COMPLETED", "Mục tiêu: " + effectiveGoal);
            stepLogs.add("[1. Goal] " + effectiveGoal + " | AI=" + (useAi ? ollamaChatProvider.getActiveEduRepoModel() : "deterministic")
                    + " | JVM Heap=" + resourceStatus.get("heapPercent") + "%.");

            // =========================================================================
            // STAGE 2: PLANNING — Tự lập kế hoạch kiểm tra & bảo trì
            // =========================================================================
            List<Map<String, Object>> plan = buildDynamicPlan(scope, heavyAllowed);
            updateStage(stages, "2_planning", "COMPLETED", "Đã lập kế hoạch " + plan.size() + " bước ưu tiên.");
            stepLogs.add("[2. Planning] Đã lập kế hoạch " + plan.size() + " bước cho mục tiêu hiện tại.");

            // =========================================================================
            // STAGE 3: TOOL CALLING + STAGE 4: OBSERVATION — Gọi công cụ & phát hiện vấn đề
            // =========================================================================
            updateStage(stages, "3_tool_calling", "RUNNING", "Đang gọi các service Spring Boot để thu thập dữ liệu…");
            List<Document> publishedDocs = callTool(toolCalls, "db.findPublishedDocuments", "status=PUBLISHED",
                    () -> documentRepository.findByStatus(DocumentStatus.PUBLISHED));
            List<Document> pendingDocs = callTool(toolCalls, "db.findPendingModerationQueue", "SUBMITTED/RESUBMITTED/UNDER_REVIEW",
                    () -> documentRepository.findByStatusInOrderBySubmittedAtAsc(PENDING_STATUSES));

            Map<String, Object> ragBefore = new LinkedHashMap<>();
            List<Map<String, Object>> brokenRagDocs = List.of();
            if (scope.get("checkRagIndex") && indexingAdminService != null) {
                ragBefore = callToolSafe(toolCalls, "rag.getSummary", "PUBLIC_INDEXES",
                        indexingAdminService::getSummary, new LinkedHashMap<>());
                brokenRagDocs = callToolSafe(toolCalls, "rag.listBrokenDocuments", "FAILED+NOT_INDEXED",
                        this::collectBrokenRagDocs, List.of());
            }

            EmbeddingBackfillService.IntegrityAudit embBefore = null;
            if (scope.get("checkEmbeddings") && embeddingBackfillService != null) {
                embBefore = callToolSafe(toolCalls, "embedding.verifyIntegrity", "READY_CHUNKS",
                        embeddingBackfillService::verifyIntegrity, null);
            }

            // Observe metadata gaps & duplicates
            List<Document> missingSummaryDocs = new ArrayList<>();
            List<Document> missingKeywordsDocs = new ArrayList<>();
            Map<String, List<Document>> publishedByNormTitle = new LinkedHashMap<>();
            for (Document doc : publishedDocs) {
                if (isBlank(doc.getSummary())) missingSummaryDocs.add(doc);
                if (isBlank(doc.getKeywords())) missingKeywordsDocs.add(doc);
                String norm = normalizeTitle(doc.getTitle());
                if (!norm.isBlank()) {
                    publishedByNormTitle.computeIfAbsent(norm, k -> new ArrayList<>()).add(doc);
                }
            }

            List<Map<String, Object>> suspectedDuplicates = new ArrayList<>();
            if (scope.get("checkDuplicates")) {
                // Duplicate titles within PUBLISHED catalog
                for (Map.Entry<String, List<Document>> e : publishedByNormTitle.entrySet()) {
                    if (e.getValue().size() > 1) {
                        List<Long> ids = e.getValue().stream().map(Document::getId).toList();
                        Map<String, Object> dup = new LinkedHashMap<>();
                        dup.put("type", "PUBLISHED_DUPLICATE");
                        dup.put("title", safeTitle(e.getValue().get(0)));
                        dup.put("documentIds", ids);
                        dup.put("reason", "Có " + ids.size() + " tài liệu đã công bố trùng tiêu đề chuẩn hóa.");
                        suspectedDuplicates.add(dup);
                    }
                }
                // Pending documents colliding with PUBLISHED catalog
                for (Document pend : pendingDocs) {
                    String norm = normalizeTitle(pend.getTitle());
                    if (!norm.isBlank() && publishedByNormTitle.containsKey(norm)) {
                        Map<String, Object> dup = new LinkedHashMap<>();
                        dup.put("type", "PENDING_VS_PUBLISHED");
                        dup.put("documentId", pend.getId());
                        dup.put("title", safeTitle(pend));
                        dup.put("matchesPublishedIds", publishedByNormTitle.get(norm).stream().map(Document::getId).toList());
                        dup.put("reason", "Tài liệu chờ duyệt #" + pend.getId() + " trùng tiêu đề với tài liệu đã công bố.");
                        suspectedDuplicates.add(dup);
                    }
                }
            }

            long missingEmbCount = embBefore != null
                    ? embBefore.missingEmbeddings()
                    : toLong(ragBefore.getOrDefault("missingOrMismatchedEmbeddings", 0L));
            long orphanEmbCount = embBefore != null ? embBefore.orphanEmbeddings() : 0L;

            Map<String, Object> observations = new LinkedHashMap<>();
            observations.put("publishedCount", publishedDocs.size());
            observations.put("pendingCount", pendingDocs.size());
            observations.put("brokenOrUnindexedCount", brokenRagDocs.size());
            observations.put("missingEmbeddingsCount", Math.max(0L, missingEmbCount));
            observations.put("orphanEmbeddingsCount", Math.max(0L, orphanEmbCount));
            observations.put("missingSummaryCount", missingSummaryDocs.size());
            observations.put("missingKeywordsCount", missingKeywordsDocs.size());
            observations.put("suspectedDuplicateCount", suspectedDuplicates.size());
            observations.put("suspectedDuplicates", suspectedDuplicates);
            String obsHeadline = String.format(
                    "Phát hiện %d tài liệu lỗi/chưa index, %d chunk thiếu embedding, %d tài liệu thiếu tóm tắt, %d thiếu từ khóa và %d trường hợp nghi trùng lặp.",
                    brokenRagDocs.size(), Math.max(0L, missingEmbCount),
                    missingSummaryDocs.size(), missingKeywordsDocs.size(), suspectedDuplicates.size());
            observations.put("summary", obsHeadline);
            updateStage(stages, "4_observation", "COMPLETED", obsHeadline);
            stepLogs.add("[4. Observation] " + obsHeadline);

            // =========================================================================
            // STAGE 5: ACTION — Tự xử lý có kiểm soát & chuyển đổi chiến lược thông minh
            // =========================================================================
            Map<String, Map<String, Object>> incidentMemory = loadIncidentMemory();
            List<Map<String, Object>> lessonsLearned = loadLessonsLearned();
            List<Map<String, Object>> healingActions = new ArrayList<>();
            int healedEnqueued = 0;
            int strategySwitchedCount = 0;
            int flaggedUnrecoverable = 0;

            // 5A: Self-Healing RAG Index (with adaptive strategy switch from memory)
            updatePlanStep(plan, "step_rag_heal", "RUNNING", "Đang tự phục hồi tài liệu lỗi/chưa index…");
            if (!scope.get("checkRagIndex") || indexingAdminService == null) {
                updatePlanStep(plan, "step_rag_heal", "SKIPPED", "Không thuộc phạm vi hoặc dịch vụ chưa khả dụng.");
            } else if (!heavyAllowed) {
                updatePlanStep(plan, "step_rag_heal", "SKIPPED", "Tạm hoãn do JVM Heap > 85%.");
            } else {
                int healBudget = Math.min(brokenRagDocs.size(), maxItemsPerRun);
                for (int i = 0; i < healBudget; i++) {
                    Map<String, Object> row = brokenRagDocs.get(i);
                    long docId = toLong(row.get("documentId"));
                    if (docId <= 0) continue;
                    String docKey = String.valueOf(docId);
                    String title = String.valueOf(row.getOrDefault("title", "Tài liệu #" + docId));
                    String status = String.valueOf(row.getOrDefault("status", "NOT_INDEXED"));
                    String errCode = row.get("errorCode") == null ? "" : String.valueOf(row.get("errorCode")).toUpperCase(Locale.ROOT);

                    Map<String, Object> prior = incidentMemory.getOrDefault(docKey, new LinkedHashMap<>());
                    int prevAttempts = toInt(prior.get("attempts"));
                    String prevStrategy = String.valueOf(prior.getOrDefault("lastStrategy", ""));

                    Map<String, Object> action = new LinkedHashMap<>();
                    action.put("documentId", docId);
                    action.put("title", title);
                    action.put("previousStatus", status);
                    action.put("errorCode", errCode.isBlank() ? "NONE" : errCode);
                    action.put("priorAttempts", prevAttempts);

                    if (UNRECOVERABLE_ERRORS.contains(errCode)) {
                        flaggedUnrecoverable++;
                        action.put("action", "FLAG_ADMIN");
                        action.put("reason", "Lỗi tệp vật lý (" + errCode + ") không thể tự sửa — chuyển Admin kiểm tra tệp gốc.");
                        recordIncident(incidentMemory, docKey, errCode, prevAttempts, "FLAG_ADMIN", "UNRECOVERABLE");
                        addLesson(lessonsLearned, docId, errCode, "FLAG_ADMIN", "ESCALATED_PHYSICAL_ERROR");
                    } else if (prevAttempts >= MAX_RECURRING_ATTEMPTS) {
                        flaggedUnrecoverable++;
                        action.put("action", "ESCALATE_RECURRING");
                        action.put("reason", "Đã thử " + prevAttempts + " chu kỳ liên tiếp nhưng vẫn lỗi — dừng lặp vô hạn và báo Admin.");
                        recordIncident(incidentMemory, docKey, errCode, prevAttempts, "ESCALATE_RECURRING", "MAX_RETRIES_REACHED");
                        addLesson(lessonsLearned, docId, errCode.isBlank() ? status : errCode, "ESCALATE_RECURRING", "STOPPED_AFTER_3_ATTEMPTS");
                    } else {
                        boolean escalatedToOcr = prevAttempts >= 1 && "REINDEX_RETRY".equals(prevStrategy);
                        boolean forceOcr = OCR_TRIGGER_ERRORS.contains(errCode) || escalatedToOcr;
                        String strategy = forceOcr ? "REINDEX_FORCE_OCR" : "REINDEX_RETRY";
                        try {
                            callTool(toolCalls, "rag.reindexSingle", "docId=" + docId + ",forceOcr=" + forceOcr,
                                    () -> indexingAdminService.reindexSingle(docId, forceOcr));
                            healedEnqueued++;
                            if (escalatedToOcr) strategySwitchedCount++;
                            recordIncident(incidentMemory, docKey, errCode.isBlank() ? status : errCode, prevAttempts + 1, strategy, "ENQUEUED");
                            action.put("action", strategy);
                            action.put("strategySwitched", escalatedToOcr);
                            action.put("reason", escalatedToOcr
                                    ? "Lần trước REINDEX_RETRY chưa khắc phục được → tự đổi chiến lược sang Force OCR."
                                    : (forceOcr
                                    ? "Phát hiện lỗi thiếu chữ/PDF scan (" + errCode + ") → tự kích hoạt Force OCR."
                                    : "Tài liệu chưa sẵn sàng (" + status + ") → tự xếp hàng lập chỉ mục lại."));
                        } catch (Exception ex) {
                            flaggedUnrecoverable++;
                            action.put("action", "HEAL_FAILED");
                            action.put("reason", "Không thể xếp hàng reindex: " + ex.getMessage());
                            recordIncident(incidentMemory, docKey, errCode, prevAttempts + 1, strategy, "ENQUEUE_ERROR");
                        }
                    }
                    healingActions.add(action);
                }
                // Detect previously broken docs that are NOW resolved and record lessons!
                Set<String> stillBrokenIds = new HashSet<>();
                for (Map<String, Object> b : brokenRagDocs) {
                    stillBrokenIds.add(String.valueOf(toLong(b.get("documentId"))));
                }
                Iterator<Map.Entry<String, Map<String, Object>>> it = incidentMemory.entrySet().iterator();
                while (it.hasNext()) {
                    Map.Entry<String, Map<String, Object>> entry = it.next();
                    if (!stillBrokenIds.contains(entry.getKey())) {
                        Map<String, Object> resolved = entry.getValue();
                        addLesson(lessonsLearned, toLong(entry.getKey()),
                                String.valueOf(resolved.getOrDefault("errorCode", "UNKNOWN")),
                                String.valueOf(resolved.getOrDefault("lastStrategy", "REINDEX_RETRY")),
                                "RESOLVED");
                        it.remove();
                    }
                }
                updatePlanStep(plan, "step_rag_heal", "SUCCEEDED",
                        "Tự phục hồi " + healedEnqueued + " tài liệu (đổi chiến lược OCR: " + strategySwitchedCount + "), chuyển Admin " + flaggedUnrecoverable + " ca.");
            }

            // 5B: Automated Embedding Backfill
            Map<String, Object> backfillSummary = new LinkedHashMap<>();
            long backfilledVectors = 0L;
            updatePlanStep(plan, "step_embedding_backfill", "RUNNING", "Đang kiểm tra & bổ sung vector embedding…");
            if (!scope.get("checkEmbeddings") || embeddingBackfillService == null) {
                updatePlanStep(plan, "step_embedding_backfill", "SKIPPED", "Không thuộc phạm vi hoặc dịch vụ backfill chưa khả dụng.");
            } else if (!heavyAllowed || embeddingBackfillService.isPaused()) {
                updatePlanStep(plan, "step_embedding_backfill", "SKIPPED", "Tạm hoãn do tài nguyên cao hoặc đang tạm dừng.");
            } else if (missingEmbCount > 0) {
                EmbeddingBackfillService.BackfillResult bfRes = callToolSafe(
                        toolCalls, "embedding.backfillAllMissingOrMismatched", "maxIndexes=" + maxItemsPerRun,
                        () -> embeddingBackfillService.backfillAllMissingOrMismatched(maxItemsPerRun), null);
                if (bfRes != null) {
                    backfilledVectors = bfRes.vectorsUpserted();
                    backfillSummary.put("processedIndexes", bfRes.processedIndexes());
                    backfillSummary.put("succeededIndexes", bfRes.succeededIndexes());
                    backfillSummary.put("failedIndexes", bfRes.failedIndexes());
                    backfillSummary.put("vectorsUpserted", bfRes.vectorsUpserted());
                    backfillSummary.put("coverageBeforePercent", bfRes.coverageBeforePercent());
                    backfillSummary.put("coverageAfterPercent", bfRes.coverageAfterPercent());
                    updatePlanStep(plan, "step_embedding_backfill", "SUCCEEDED",
                            "Đã tạo bổ sung " + bfRes.vectorsUpserted() + " vector (" + bfRes.coverageBeforePercent() + "% → " + bfRes.coverageAfterPercent() + "%).");
                } else {
                    updatePlanStep(plan, "step_embedding_backfill", "FAILED", "Không thể chạy backfill embedding.");
                }
            } else {
                updatePlanStep(plan, "step_embedding_backfill", "SUCCEEDED", "100% chunk đã có embedding hợp lệ.");
            }

            // 5C: Triage pending review queue (non-destructive)
            updatePlanStep(plan, "step_triage_pending", "RUNNING", "Đang sơ duyệt hàng chờ…");
            List<Map<String, Object>> triageItems = new ArrayList<>();
            int readyCount = 0;
            int attentionCount = 0;
            if (scope.get("checkPending")) {
                int triageLimit = Math.min(pendingDocs.size(), maxItemsPerRun);
                for (int i = 0; i < triageLimit; i++) {
                    Document doc = pendingDocs.get(i);
                    Map<String, Object> item = triagePendingDocument(doc, publishedByNormTitle.keySet(), useAi && i < 3);
                    triageItems.add(item);
                    if ("READY_FOR_REVIEW".equals(item.get("verdict"))) readyCount++;
                    else attentionCount++;
                }
                updatePlanStep(plan, "step_triage_pending", "SUCCEEDED",
                        "Sơ duyệt " + triageItems.size() + "/" + pendingDocs.size() + " (" + readyCount + " đạt, " + attentionCount + " lưu ý).");
            } else {
                updatePlanStep(plan, "step_triage_pending", "SKIPPED", "Không thuộc phạm vi mục tiêu.");
            }

            // 5D: Metadata Enrichment (non-destructive, additive only) + Summary quality tracking
            updatePlanStep(plan, "step_enrich_metadata", "RUNNING", "Đang bổ sung tóm tắt/từ khóa…");
            List<Map<String, Object>> enrichedItems = new ArrayList<>();
            int enrichedCount = 0;
            int summaryFallbacksUsed = 0;
            if (scope.get("checkMetadata") && heavyAllowed) {
                for (Document doc : publishedDocs) {
                    if (enrichedCount >= maxItemsPerRun) break;
                    boolean missingSummary = isBlank(doc.getSummary());
                    boolean missingKeywords = isBlank(doc.getKeywords());
                    if (!missingSummary && !missingKeywords) continue;

                    List<String> filledFields = new ArrayList<>();
                    if (missingSummary) {
                        SummaryResult sr = generateAndVerifySummary(doc, useAi && enrichedCount < 3);
                        if (!isBlank(sr.text())) {
                            doc.setSummary(sr.text());
                            filledFields.add("summary");
                            if (sr.usedFallbackAfterQualityCheck()) summaryFallbacksUsed++;
                        }
                    }
                    if (missingKeywords) {
                        String generatedKw = extractKeywords(doc);
                        if (!isBlank(generatedKw)) {
                            doc.setKeywords(generatedKw);
                            filledFields.add("keywords");
                        }
                    }
                    if (!filledFields.isEmpty()) {
                        Document savedDoc = doc;
                        callTool(toolCalls, "db.saveEnrichedDocument", "docId=" + savedDoc.getId(),
                                () -> documentRepository.save(savedDoc));
                        enrichedCount++;
                        Map<String, Object> rec = new LinkedHashMap<>();
                        rec.put("id", doc.getId());
                        rec.put("title", safeTitle(doc));
                        rec.put("filledFields", filledFields);
                        enrichedItems.add(rec);
                    }
                }
                updatePlanStep(plan, "step_enrich_metadata", "SUCCEEDED", "Đã bổ sung metadata cho " + enrichedCount + " tài liệu.");
            } else {
                updatePlanStep(plan, "step_enrich_metadata", "SKIPPED", !heavyAllowed ? "Tạm hoãn do JVM Heap > 85%." : "Không thuộc phạm vi.");
            }

            updateStage(stages, "3_tool_calling", "COMPLETED", "Đã thực thi " + toolCalls.size() + " lời gọi công cụ nội bộ.");
            updateStage(stages, "5_action", "COMPLETED",
                    String.format("Reindex %d tài liệu, backfill %d vector, bổ sung metadata %d tài liệu, sơ duyệt %d tài liệu.",
                            healedEnqueued, backfilledVectors, enrichedCount, triageItems.size()));

            // =========================================================================
            // STAGE 6: REFLECTION — Tự kiểm chứng sau hành động & điều chỉnh phương án
            // =========================================================================
            updatePlanStep(plan, "step_reflect_report", "RUNNING", "Đang tự kiểm chứng kết quả…");
            Map<String, Object> ragAfter = ragBefore;
            if (scope.get("checkRagIndex") && indexingAdminService != null && (healedEnqueued > 0 || backfilledVectors > 0)) {
                ragAfter = callToolSafe(toolCalls, "rag.verifyPostRunSummary", "POST_ACTION_CHECK",
                        indexingAdminService::getSummary, ragBefore);
            }
            EmbeddingBackfillService.IntegrityAudit embAfter = embBefore;
            if (scope.get("checkEmbeddings") && embeddingBackfillService != null && backfilledVectors > 0) {
                embAfter = callToolSafe(toolCalls, "embedding.verifyPostRunIntegrity", "POST_ACTION_CHECK",
                        embeddingBackfillService::verifyIntegrity, embBefore);
            }

            Map<String, Object> reflection = reflectOnCycle(
                    ragBefore, ragAfter, embBefore, embAfter,
                    healedEnqueued, strategySwitchedCount, flaggedUnrecoverable,
                    enrichedCount, summaryFallbacksUsed, suspectedDuplicates.size(), attentionCount, heavyAllowed);
            updateStage(stages, "6_reflection", "COMPLETED",
                    "Trạng thái: " + reflection.get("status") + " — " + reflection.get("summary"));
            stepLogs.add("[6. Reflection] " + reflection.get("status") + ": " + reflection.get("summary"));

            // =========================================================================
            // STAGE 7: MEMORY — Ghi nhớ nguyên nhân lỗi, chiến lược & bài học + Bảo trì Memory Agent 7.0
            // =========================================================================
            int snapshotCount = writeDatasetSnapshot(publishedDocs);
            Map<String, Object> memoryMaintenanceSummary = new LinkedHashMap<>();
            // Phase 06.5 BUG-06: Avoid duplicate memory consolidation when MaintenanceAgent will execute consolidate_memory in this same cycle!
            if (memoryAgentService != null && maintenanceAgentService != null) {
                memoryMaintenanceSummary.put("status", "DELEGATED_TO_MAINTENANCE_AGENT");
            } else if (memoryAgentService != null && heavyAllowed) {
                try {
                    var maint = callToolSafe(toolCalls, "memory.runConsolidationAndMaintenance", "NIGHTLY_MAINTENANCE",
                            memoryAgentService::runConsolidationAndMaintenance, null);
                    if (maint != null) {
                        memoryMaintenanceSummary.put("status", "COMPLETED");
                        memoryMaintenanceSummary.put("runId", maint.runId());
                        memoryMaintenanceSummary.put("completedAtUtc", maint.completedAtUtc());
                        memoryMaintenanceSummary.put("totalRecordsScanned", maint.totalRecordsScanned());
                        memoryMaintenanceSummary.put("scannedRecords", maint.totalRecordsScanned());
                        memoryMaintenanceSummary.put("duplicatesMerged", maint.duplicatesMerged());
                        memoryMaintenanceSummary.put("expiredMarked", maint.expiredMarked());
                        memoryMaintenanceSummary.put("staleMarked", maint.staleMarked());
                        memoryMaintenanceSummary.put("conflictsResolved", maint.conflictsResolved());
                        memoryMaintenanceSummary.put("missingEmbeddingsDetected", maint.missingEmbeddingsDetected());
                        memoryMaintenanceSummary.put("experiencesConsolidated", maint.experiencesConsolidated());
                        memoryMaintenanceSummary.put("notes", maint.notes());
                    }
                } catch (Exception memEx) {
                    memoryMaintenanceSummary.put("status", "ERROR");
                    memoryMaintenanceSummary.put("error", memEx.getMessage());
                }
            } else if (memoryAgentService != null) {
                memoryMaintenanceSummary.put("status", "SKIPPED_HIGH_HEAP");
            }
            updateStage(stages, "7_memory", "COMPLETED",
                    "Lưu " + incidentMemory.size() + " sự cố đang theo dõi, " + lessonsLearned.size() + " bài học lịch sử, snapshot "
                            + snapshotCount + " tài liệu"
                            + (memoryMaintenanceSummary.containsKey("scannedRecords")
                                    ? " & bảo trì " + memoryMaintenanceSummary.get("scannedRecords") + " bản ghi Memory Agent."
                                    : "."));

            // =========================================================================
            // STAGE 8: REPORTING — Tổng hợp báo cáo & đề xuất cụ thể cho Admin
            // =========================================================================
            List<DocumentEventRankingProjection> topViewed =
                    documentRepository.findTopViewedByCumulativeCount(DocumentStatus.PUBLISHED, PageRequest.of(0, 5));
            List<Map<String, Object>> topDocs = new ArrayList<>();
            for (DocumentEventRankingProjection row : topViewed) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", row.documentId());
                m.put("title", row.title());
                m.put("category", row.categoryName());
                m.put("views", row.eventCount());
                topDocs.add(m);
            }

            Map<String, Object> adminReport = buildAdminReport(
                    healedEnqueued, strategySwitchedCount, backfilledVectors, enrichedCount, triageItems.size(),
                    flaggedUnrecoverable, healingActions, suspectedDuplicates, reflection);
            String morningSummary = buildMorningSummary(
                    publishedDocs.size(), pendingDocs.size(), readyCount, attentionCount,
                    enrichedCount, healedEnqueued, backfilledVectors, flaggedUnrecoverable,
                    suspectedDuplicates.size(), reflection, topDocs, useAi);
            // Agent 7.0 – Phase 01: DEEP Reflection audit on Night Agent Morning Digest + 24h Reflection summary (§10)
            if (reflectionAgentService != null) {
                var nightRef = reflectionAgentService.reflect(
                        com.hieu.edurepo.assistant.reflection.ReflectionResult.ReflectionInput
                                .builder(effectiveGoal, morningSummary,
                                        com.hieu.edurepo.assistant.reflection.ReflectionResult.ReflectionFlowType.NIGHT_AGENT_REPORT)
                                .actor(Set.of(com.hieu.edurepo.enums.RoleName.ADMIN), true)
                                .modelVersion(ollamaChatProvider.getActiveEduRepoModel())
                                .build()
                );
                morningSummary = nightRef.finalAnswer();
            }
            Map<String, Object> reflection24hSummary = reflectionMetricsService != null
                    ? reflectionMetricsService.buildLast24HoursSummary()
                    : Map.of("windowHours", 24, "checkedCount", 0);
            Map<String, Object> security24hSummary = securityAgentService != null
                    ? securityAgentService.getLast24HoursSecuritySummary()
                    : Map.of("windowHours", 24, "checkedCount", 0, "blockedCount", 0);
            // Agent 7.0 – Phase 04: Night Agent 12-Step Intelligent Maintenance & Morning Digest (§20, §22)
            Map<String, Object> maintenanceDigest = new LinkedHashMap<>();
            if (maintenanceAgentService != null) {
                try {
                    var mRun = callToolSafe(toolCalls, "maintenance.runNightlyCycle", "NIGHT_AGENT_0200",
                            () -> maintenanceAgentService.runMaintenanceCycle(
                                    "NIGHT_AGENT_MAINTENANCE", actor == null ? "system-night" : actor,
                                    false, false, Set.of(com.hieu.edurepo.enums.RoleName.ADMIN), 0L),
                            null);
                    if (mRun != null) {
                        maintenanceDigest.put("runId", mRun.runId());
                        maintenanceDigest.put("status", mRun.status());
                        maintenanceDigest.put("scoreBefore", mRun.scoreBefore());
                        maintenanceDigest.put("scoreAfter", mRun.scoreAfter());
                        maintenanceDigest.put("gradeAfter", mRun.gradeAfter().name());
                        maintenanceDigest.put("coveragePercent", mRun.coveragePercent());
                        maintenanceDigest.put("reflectionVerified", mRun.reflectionVerified());
                        maintenanceDigest.put("morningDigest", mRun.morningDigest());
                    } else {
                        maintenanceDigest.put("status", "SKIPPED_OR_BUSY");
                        maintenanceDigest.put("reason", "Maintenance Agent đang bận hoặc gặp lỗi khi thực thi.");
                    }
                } catch (Exception mEx) {
                    maintenanceDigest.put("status", "SKIPPED_OR_BUSY");
                    maintenanceDigest.put("reason", mEx.getMessage());
                }
            }
            // Agent 7.0 – Phase 05: Night Agent Incremental Knowledge Gap Analysis & Morning Digest (§20, §23)
            Map<String, Object> knowledgeGapDigest = new LinkedHashMap<>();
            if (knowledgeAgentService != null && heavyAllowed) {
                try {
                    Map<String, Object> kgRes = callToolSafe(toolCalls, "knowledge.runNightlyGapAnalysis", "NIGHT_AGENT_0200",
                            () -> knowledgeAgentService.runKnowledgeAnalysis("NIGHT_AGENT_0200", true), Map.of());
                    if (kgRes != null && !kgRes.isEmpty()) {
                        knowledgeGapDigest.putAll(kgRes);
                    } else {
                        knowledgeGapDigest.put("status", "SKIPPED_OR_BUSY");
                        knowledgeGapDigest.put("reason", "Knowledge Agent đang bận hoặc không trả về kết quả.");
                    }
                } catch (Exception kgEx) {
                    knowledgeGapDigest.put("status", "SKIPPED_OR_BUSY");
                    knowledgeGapDigest.put("reason", kgEx.getMessage());
                }
            } else if (knowledgeAgentService != null) {
                knowledgeGapDigest.put("status", "DEFERRED_HIGH_HEAP");
            }
            // Agent 7.0 – Phase 06: Register Night Agent cycle with Intelligent Task Scheduler & include Morning Digest (§22, §32)
            Map<String, Object> schedulerDigest = new LinkedHashMap<>();
            if (taskSchedulerService != null) {
                try {
                    String idempKey = "night-cycle-" + startedAt.toEpochMilli() / 60_000L;
                    var sub = new com.hieu.edurepo.assistant.scheduler.SchedulerModels.AgentTaskSubmission(
                            "Night Agent Cycle: " + truncate(effectiveGoal, 80),
                            "NIGHT_AGENT_CYCLE",
                            com.hieu.edurepo.assistant.security.agent.SecurityDecision.AgentIdentity.NIGHT_AGENT,
                            "night-" + startedAt.toEpochMilli(),
                            0L,
                            actor == null ? "system-scheduler" : actor,
                            Set.of(com.hieu.edurepo.enums.RoleName.ADMIN),
                            com.hieu.edurepo.assistant.scheduler.SchedulerModels.TaskPriority.P4_BACKGROUND,
                            com.hieu.edurepo.assistant.scheduler.SchedulerModels.TaskResourceClass.CPU_LIGHT,
                            Set.of(com.hieu.edurepo.assistant.scheduler.SchedulerModels.SchedulingPolicyType.PERIODIC,
                                    com.hieu.edurepo.assistant.scheduler.SchedulerModels.SchedulingPolicyType.RESOURCE_AWARE),
                            null, 5000L, startedAt.toString(), null, 60_000L, 300_000L, 1,
                            List.of(), idempKey, false, false, true, Map.of("trigger", trigger == null ? "SCHEDULED_NIGHT" : trigger));
                    taskSchedulerService.submitTask(sub, ctx -> "NIGHT_AGENT_COMPLETED", r -> "NIGHT_AGENT_COMPLETED".equals(r));
                    taskSchedulerService.dispatchReadyTasks();
                    schedulerDigest.putAll(taskSchedulerService.buildMorningDigest());
                } catch (Exception scEx) {
                    schedulerDigest.put("status", "SKIPPED");
                    schedulerDigest.put("reason", scEx.getMessage());
                }
            }
            // Agent 7.0 – Phase 07: Intelligent Self-Healing Night Cycle & Morning Digest (§25, §30)
            Map<String, Object> selfHealingDigest = new LinkedHashMap<>();
            if (selfHealingAgentService != null) {
                try {
                    Map<String, Object> shRes = callToolSafe(toolCalls, "selfHealing.runNightlyCycle", "NIGHT_AGENT_0200",
                            () -> selfHealingAgentService.runNightlySelfHealingCycle(actor == null ? "system-night" : actor),
                            Map.of());
                    if (shRes != null && !shRes.isEmpty()) {
                        selfHealingDigest.putAll(shRes);
                    } else {
                        selfHealingDigest.put("status", "SKIPPED_OR_BUSY");
                    }
                } catch (Exception shEx) {
                    selfHealingDigest.put("status", "SKIPPED_OR_BUSY");
                    selfHealingDigest.put("reason", shEx.getMessage());
                }
            }
            // Agent 8.0 – Phase 08: Adaptive Learning Night Cycle & Continuous Improvement Digest (§14)
            Map<String, Object> adaptiveLearningDigest = new LinkedHashMap<>();
            if (adaptiveLearningService != null) {
                try {
                    String alKey = "night-adaptive-" + startedAt.toEpochMilli() / 60_000L;
                    var alJob = callToolSafe(toolCalls, "adaptiveLearning.runNightCycle", "NIGHT_AGENT_0200",
                            () -> adaptiveLearningService.runAdaptiveNightCycle(alKey, actor == null ? "system-night" : actor, null),
                            null);
                    if (alJob != null) {
                        adaptiveLearningDigest.put("jobId", alJob.jobId());
                        adaptiveLearningDigest.put("status", alJob.status());
                        adaptiveLearningDigest.put("checkpointStep", alJob.checkpointStep());
                        adaptiveLearningDigest.put("summary", alJob.summary());
                    } else {
                        adaptiveLearningDigest.put("status", "SKIPPED_OR_BUSY");
                    }
                } catch (Exception alEx) {
                    adaptiveLearningDigest.put("status", "SKIPPED_OR_BUSY");
                    adaptiveLearningDigest.put("reason", alEx.getMessage());
                }
            }
            if (reflection24hSummary.get("ragRecommendations") instanceof List<?> extraRecs
                    && adminReport.get("adminRecommendations") instanceof List<?> rawRecs) {
                @SuppressWarnings("unchecked")
                List<String> targetRecs = (List<String>) rawRecs;
                for (Object r : extraRecs) {
                    String s = String.valueOf(r);
                    if (!targetRecs.contains(s)) targetRecs.add(s);
                }
            }
            updatePlanStep(plan, "step_reflect_report", "SUCCEEDED",
                    "Reflection: " + reflection.get("status") + " · Báo cáo đã sẵn sàng.");
            updateStage(stages, "8_reporting", "COMPLETED", "Đã tổng hợp báo cáo hoàn chỉnh cho Quản trị viên.");

            long durationMs = System.currentTimeMillis() - t0;
            // Phase 06.5 BUG-06 (§15) + Phase 07/08 Audit: Distinguish PARTIAL_SUCCESS when ANY sub-agent stage errored, checkpointed, or deferred!
            Object selfHealingStatus = selfHealingDigest.get("status");
            Object adaptiveLearningStatus = adaptiveLearningDigest.get("status");
            boolean anySubAgentPartial = "ERROR".equals(memoryMaintenanceSummary.get("status"))
                    || "SKIPPED_HIGH_HEAP".equals(memoryMaintenanceSummary.get("status"))
                    || "SKIPPED_OR_BUSY".equals(maintenanceDigest.get("status"))
                    || "DEFERRED_HIGH_RESOURCE".equals(maintenanceDigest.get("status"))
                    || "SKIPPED_OR_BUSY".equals(knowledgeGapDigest.get("status"))
                    || "DEFERRED_HIGH_HEAP".equals(knowledgeGapDigest.get("status"))
                    || "DEFERRED_HIGH_RESOURCE".equals(knowledgeGapDigest.get("status"))
                    || "SKIPPED".equals(schedulerDigest.get("status"))
                    || "SKIPPED_OR_BUSY".equals(selfHealingStatus)
                    || "ERROR".equals(selfHealingStatus)
                    || "DEFERRED_HIGH_RESOURCE".equals(selfHealingStatus)
                    || "DEFERRED_HIGH_HEAP".equals(selfHealingStatus)
                    || "SKIPPED_OR_BUSY".equals(adaptiveLearningStatus)
                    || "PARTIAL_SUCCESS".equals(adaptiveLearningStatus)
                    || "CHECKPOINTED".equals(adaptiveLearningStatus)
                    || "CANCELLED".equals(adaptiveLearningStatus)
                    || "ERROR".equals(adaptiveLearningStatus)
                    || "FAILED".equals(adaptiveLearningStatus);
            String finalRunStatus = anySubAgentPartial ? "PARTIAL_SUCCESS" : "COMPLETED";
            Map<String, Object> runReport = new LinkedHashMap<>();
            runReport.put("runId", "night-" + startedAt.toEpochMilli());
            runReport.put("goal", effectiveGoal);
            runReport.put("trigger", trigger);
            runReport.put("actor", actor == null ? "system" : actor);
            runReport.put("startedAtUtc", startedAt.toString());
            runReport.put("completedAtLocal", LOCAL_TIME_FMT.format(Instant.now()));
            runReport.put("durationMs", durationMs);
            runReport.put("status", finalRunStatus);
            runReport.put("modelUsed", useAi ? ollamaChatProvider.getActiveEduRepoModel() : "deterministic-fallback");
            runReport.put("resourceGuard", resourceStatus);
            runReport.put("stages", stages);
            runReport.put("plan", plan);
            runReport.put("toolCalls", toolCalls);
            runReport.put("observations", observations);
            runReport.put("ragAudit", ragAfter);
            runReport.put("embeddingBackfill", backfillSummary);
            runReport.put("healedCount", healedEnqueued);
            runReport.put("strategySwitchedCount", strategySwitchedCount);
            runReport.put("backfilledVectorsCount", backfilledVectors);
            runReport.put("flaggedUnrecoverableCount", flaggedUnrecoverable);
            runReport.put("healingActions", healingActions);
            runReport.put("reflection", reflection);
            runReport.put("reflection24hSummary", reflection24hSummary);
            runReport.put("security24hSummary", security24hSummary);
            runReport.put("memoryMaintenanceSummary", memoryMaintenanceSummary);
            runReport.put("maintenanceAgentDigest", maintenanceDigest);
            runReport.put("knowledgeGapDigest", knowledgeGapDigest);
            runReport.put("schedulerDigest", schedulerDigest);
            runReport.put("selfHealingDigest", selfHealingDigest);
            runReport.put("adaptiveLearningDigest", adaptiveLearningDigest);
            runReport.put("adminReport", adminReport);
            runReport.put("publishedCount", publishedDocs.size());
            runReport.put("pendingCount", pendingDocs.size());
            runReport.put("triagedCount", triageItems.size());
            runReport.put("readyForReviewCount", readyCount);
            runReport.put("needsAttentionCount", attentionCount);
            runReport.put("enrichedCount", enrichedCount);
            runReport.put("suspectedDuplicateCount", suspectedDuplicates.size());
            runReport.put("snapshotCount", snapshotCount);
            runReport.put("morningSummary", morningSummary);
            runReport.put("triageItems", triageItems);
            runReport.put("enrichedItems", enrichedItems);
            runReport.put("topViewed", topDocs);
            runReport.put("logs", stepLogs);

            persistRunReport(runReport, incidentMemory, lessonsLearned);
            return runReport;
        } finally {
            running.set(false);
        }
    }

    private record SummaryResult(String text, boolean usedFallbackAfterQualityCheck) {}

    private SummaryResult generateAndVerifySummary(Document doc, boolean useAi) {
        String title = safeTitle(doc);
        String desc = doc.getDescription() == null ? "" : doc.getDescription().strip();
        String categoryName = doc.getCategory() != null && doc.getCategory().getName() != null
                ? doc.getCategory().getName() : "Học liệu tổng hợp";

        boolean fellBack = false;
        if (useAi) {
            try {
                String prompt = "Tóm tắt ngắn gọn trong 2 câu tiếng Việt nội dung tài liệu học thuật sau (không bịa thêm số liệu):\n"
                        + "Tiêu đề: " + title + "\nDanh mục: " + categoryName
                        + (desc.isBlank() ? "" : "\nMô tả: " + truncate(desc, 600));
                ProviderAnswer ans = ollamaChatProvider.generate(prompt, "", "", QuestionDifficulty.SIMPLE);
                String text = cleanSingleParagraph(ans != null ? ans.answer() : "");
                if (isAcceptableSummary(text)) {
                    return new SummaryResult(truncate(text, 480), false);
                }
                fellBack = true;
            } catch (Exception ex) {
                fellBack = true;
                log.debug("AI summary fallback for doc {}: {}", doc.getId(), ex.getMessage());
            }
        }
        String fallback = !desc.isBlank()
                ? truncate(desc, 360)
                : ("Học liệu thuộc chuyên mục " + categoryName + ": " + title + ".");
        return new SummaryResult(fallback, fellBack);
    }

    private static boolean isAcceptableSummary(String text) {
        if (text == null || text.length() < 24) return false;
        String lower = text.toLowerCase(Locale.ROOT);
        if (lower.contains("<tool_call>") || lower.contains("xin lỗi, tôi không")) return false;
        return true;
    }

    private Map<String, Boolean> resolveGoalScope(String goal) {
        String lower = normalizeTitle(goal);
        boolean focused = lower.contains("chi ") || lower.contains("only ");
        Map<String, Boolean> scope = new LinkedHashMap<>();
        if (!focused) {
            scope.put("checkRagIndex", true);
            scope.put("checkEmbeddings", true);
            scope.put("checkMetadata", true);
            scope.put("checkDuplicates", true);
            scope.put("checkPending", true);
            return scope;
        }
        scope.put("checkRagIndex", lower.contains("rag") || lower.contains("index") || lower.contains("chi muc") || lower.contains("chunk") || lower.contains("pdf"));
        scope.put("checkEmbeddings", lower.contains("embedding") || lower.contains("vector") || lower.contains("rag"));
        scope.put("checkMetadata", lower.contains("metadata") || lower.contains("tom tat") || lower.contains("tu khoa"));
        scope.put("checkDuplicates", lower.contains("trung") || lower.contains("duplicate"));
        scope.put("checkPending", lower.contains("cho duyet") || lower.contains("pending") || lower.contains("kiem duyet"));
        if (scope.values().stream().noneMatch(Boolean::booleanValue)) {
            scope.replaceAll((k, v) -> true);
        }
        return scope;
    }

    private List<Map<String, Object>> buildEightStageTrace() {
        List<Map<String, Object>> list = new ArrayList<>();
        list.add(stageItem("1_goal", "1. Tiếp nhận mục tiêu (Goal)"));
        list.add(stageItem("2_planning", "2. Tự lập kế hoạch (Planning)"));
        list.add(stageItem("3_tool_calling", "3. Sử dụng công cụ (Tool Calling)"));
        list.add(stageItem("4_observation", "4. Phát hiện vấn đề (Observation)"));
        list.add(stageItem("5_action", "5. Tự xử lý (Action)"));
        list.add(stageItem("6_reflection", "6. Tự kiểm chứng (Reflection)"));
        list.add(stageItem("7_memory", "7. Ghi nhớ dài hạn (Memory)"));
        list.add(stageItem("8_reporting", "8. Báo cáo Admin (Reporting)"));
        return list;
    }

    private static Map<String, Object> stageItem(String id, String label) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("label", label);
        m.put("status", "PENDING");
        m.put("detail", "");
        return m;
    }

    private static void updateStage(List<Map<String, Object>> stages, String id, String status, String detail) {
        for (Map<String, Object> s : stages) {
            if (id.equals(s.get("id"))) {
                s.put("status", status);
                s.put("detail", detail);
                return;
            }
        }
    }

    private List<Map<String, Object>> buildDynamicPlan(Map<String, Boolean> scope, boolean heavyAllowed) {
        List<Map<String, Object>> steps = new ArrayList<>();
        if (scope.get("checkRagIndex")) {
            steps.add(planStep("step_rag_heal", "Kiểm tra & tự phục hồi chỉ mục RAG / PDF / Chunk" + (heavyAllowed ? "" : " (hoãn vì RAM cao)")));
        }
        if (scope.get("checkEmbeddings")) {
            steps.add(planStep("step_embedding_backfill", "Kiểm tra & backfill vector Embedding còn thiếu"));
        }
        if (scope.get("checkPending")) {
            steps.add(planStep("step_triage_pending", "Sơ duyệt hàng chờ kiểm duyệt & phát hiện trùng tiêu đề"));
        }
        if (scope.get("checkMetadata")) {
            steps.add(planStep("step_enrich_metadata", "Bổ sung tóm tắt & từ khóa còn thiếu cho kho PUBLISHED"));
        }
        steps.add(planStep("step_reflect_report", "Tự kiểm chứng (Reflection), lưu Memory & lập Báo cáo sáng"));
        return steps;
    }

    private static Map<String, Object> planStep(String id, String title) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("title", title);
        m.put("status", "PLANNED");
        m.put("detail", "");
        return m;
    }

    private static void updatePlanStep(List<Map<String, Object>> plan, String id, String status, String detail) {
        for (Map<String, Object> step : plan) {
            if (id.equals(step.get("id"))) {
                step.put("status", status);
                step.put("detail", detail);
                return;
            }
        }
    }

    private <T> T callTool(List<Map<String, Object>> toolCalls, String toolName, String target, Supplier<T> fn) {
        long t0 = System.currentTimeMillis();
        try {
            T res = fn.get();
            Map<String, Object> rec = new LinkedHashMap<>();
            rec.put("tool", toolName);
            rec.put("target", target);
            rec.put("status", "OK");
            rec.put("durationMs", System.currentTimeMillis() - t0);
            toolCalls.add(rec);
            return res;
        } catch (RuntimeException ex) {
            Map<String, Object> rec = new LinkedHashMap<>();
            rec.put("tool", toolName);
            rec.put("target", target);
            rec.put("status", "ERROR");
            rec.put("error", ex.getMessage());
            rec.put("durationMs", System.currentTimeMillis() - t0);
            toolCalls.add(rec);
            throw ex;
        }
    }

    private <T> T callToolSafe(List<Map<String, Object>> toolCalls, String toolName, String target, Supplier<T> fn, T fallback) {
        try {
            return callTool(toolCalls, toolName, target, fn);
        } catch (Exception ex) {
            log.debug("Tool {} failed safely: {}", toolName, ex.getMessage());
            return fallback;
        }
    }

    private Map<String, Object> checkResourceGuard() {
        Runtime rt = Runtime.getRuntime();
        long maxMb = Math.max(1L, rt.maxMemory() / (1024 * 1024));
        long usedMb = Math.max(0L, (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024));
        double ratio = (double) usedMb / (double) maxMb;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("jvmUsedMb", usedMb);
        out.put("jvmMaxMb", maxMb);
        out.put("heapPercent", Math.round(ratio * 1000.0) / 10.0);
        out.put("heavyTasksAllowed", ratio < MAX_SAFE_HEAP_RATIO);
        return out;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> collectBrokenRagDocs() {
        List<Map<String, Object>> broken = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (String filter : List.of("FAILED", "NOT_INDEXED")) {
            Map<String, Object> page = indexingAdminService.listDocuments(filter, "", "", 0, maxItemsPerRun);
            Object itemsObj = page.get("items");
            if (itemsObj instanceof List<?> list) {
                for (Object o : list) {
                    if (o instanceof Map<?, ?> m) {
                        long id = toLong(m.get("documentId"));
                        if (id > 0 && seen.add(id)) {
                            broken.add((Map<String, Object>) m);
                        }
                    }
                }
            }
        }
        return broken;
    }

    private Map<String, Object> reflectOnCycle(
            Map<String, Object> ragBefore, Map<String, Object> ragAfter,
            EmbeddingBackfillService.IntegrityAudit embBefore, EmbeddingBackfillService.IntegrityAudit embAfter,
            int healedEnqueued, int strategySwitchedCount, int flaggedUnrecoverable,
            int enrichedCount, int summaryFallbacksUsed, int duplicateCount, int pendingAttention, boolean heavyAllowed) {

        List<String> checks = new ArrayList<>();
        List<String> adjustments = new ArrayList<>();
        String status = "HEALTHY";

        if (!heavyAllowed) {
            status = "DEGRADED";
            checks.add("Resource Guard tạm hoãn tác vụ nặng do JVM Heap > 85%.");
            adjustments.add("Tự động thử lại ở chu kỳ đêm kế tiếp khi bộ nhớ giảm.");
        }
        if (healedEnqueued > 0) {
            checks.add("Đã tự xếp hàng phục hồi " + healedEnqueued + " tài liệu RAG"
                    + (strategySwitchedCount > 0 ? " (trong đó " + strategySwitchedCount + " ca tự đổi chiến lược sang Force OCR)" : "") + ".");
            if ("HEALTHY".equals(status)) status = "RECOVERING";
        }
        if (embBefore != null && embAfter != null) {
            checks.add("Độ phủ Embedding: " + embBefore.coveragePercent() + "% → " + embAfter.coveragePercent() + "%.");
            if (embAfter.missingEmbeddings() > 0) {
                adjustments.add("Còn " + embAfter.missingEmbeddings() + " chunk chưa có embedding — sẽ tiếp tục backfill đợt sau.");
            }
        }
        if (enrichedCount > 0) {
            checks.add("Kiểm chứng chất lượng tóm tắt: " + enrichedCount + " tài liệu đạt chuẩn"
                    + (summaryFallbacksUsed > 0 ? " (" + summaryFallbacksUsed + " ca tự chuyển sang trích xuất an toàn)." : "."));
        }
        if (flaggedUnrecoverable > 0 || duplicateCount > 0 || pendingAttention > 0) {
            status = "NEEDS_ADMIN_ACTION";
            if (flaggedUnrecoverable > 0) checks.add("Có " + flaggedUnrecoverable + " tài liệu lỗi không thể tự sửa hoặc vượt 3 lần thử.");
            if (duplicateCount > 0) checks.add("Phát hiện " + duplicateCount + " trường hợp nghi ngờ trùng tiêu đề cần Admin xác minh.");
            if (pendingAttention > 0) checks.add("Có " + pendingAttention + " tài liệu chờ duyệt thiếu metadata.");
        }
        if (checks.isEmpty()) {
            checks.add("Toàn bộ kho học liệu, chỉ mục RAG và embedding đều khỏe mạnh.");
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("status", status);
        out.put("summary", String.join(" ", checks));
        out.put("checks", checks);
        out.put("nextCycleAdjustments", adjustments);
        out.put("ragReadyRateBeforePercent", ragBefore.getOrDefault("readyRatePercent", 100.0));
        out.put("ragReadyRateAfterPercent", ragAfter.getOrDefault("readyRatePercent", 100.0));
        out.put("summaryFallbacksUsed", summaryFallbacksUsed);
        return out;
    }

    private Map<String, Object> buildAdminReport(
            int healedEnqueued, int strategySwitchedCount, long backfilledVectors,
            int enrichedCount, int triagedCount, int flaggedUnrecoverable,
            List<Map<String, Object>> healingActions, List<Map<String, Object>> suspectedDuplicates,
            Map<String, Object> reflection) {

        List<String> completed = new ArrayList<>();
        if (healedEnqueued > 0) {
            completed.add("Xếp hàng lập chỉ mục lại cho " + healedEnqueued + " tài liệu"
                    + (strategySwitchedCount > 0 ? " (tự chuyển Force OCR: " + strategySwitchedCount + " ca)." : "."));
        }
        if (backfilledVectors > 0) {
            completed.add("Tạo bổ sung " + backfilledVectors + " vector embedding cho các chunk bị thiếu.");
        }
        if (enrichedCount > 0) {
            completed.add("Tạo và lưu tóm tắt/từ khóa cho " + enrichedCount + " tài liệu đã công bố.");
        }
        if (triagedCount > 0) {
            completed.add("Sơ duyệt tự động " + triagedCount + " tài liệu trong hàng chờ kiểm duyệt.");
        }
        if (completed.isEmpty()) {
            completed.add("Hoàn tất kiểm toán toàn kho — không có tài liệu nào cần sửa chữa tự động.");
        }

        List<String> unresolved = new ArrayList<>();
        for (Map<String, Object> act : healingActions) {
            String kind = String.valueOf(act.get("action"));
            if ("FLAG_ADMIN".equals(kind) || "ESCALATE_RECURRING".equals(kind) || "HEAL_FAILED".equals(kind)) {
                unresolved.add("Tài liệu #" + act.get("documentId") + " (" + act.get("title") + "): " + act.get("reason"));
            }
        }
        for (Map<String, Object> dup : suspectedDuplicates) {
            unresolved.add("Nghi trùng lặp: " + dup.get("reason"));
        }

        List<String> recommendations = new ArrayList<>();
        if (flaggedUnrecoverable > 0) {
            recommendations.add("Kiểm tra tệp PDF gốc hoặc dịch vụ OCR/Embedding đối với " + flaggedUnrecoverable + " tài liệu bị gắn cờ.");
        }
        if (!suspectedDuplicates.isEmpty()) {
            recommendations.add("Xem xét và gộp/từ chối " + suspectedDuplicates.size() + " trường hợp nghi trùng tiêu đề trong trang Quản lý tài liệu.");
        }
        if ("HEALTHY".equals(reflection.get("status"))) {
            recommendations.add("Hệ thống đang ổn định — giữ nguyên chế độ Agent Tự động hóa chạy nền lúc 02:00.");
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("completedActions", completed);
        out.put("unresolvedIssues", unresolved);
        out.put("adminRecommendations", recommendations);
        return out;
    }

    private Map<String, Object> triagePendingDocument(Document doc, Set<String> publishedTitles, boolean useAi) {
        List<String> issues = new ArrayList<>();
        int score = 100;
        String title = safeTitle(doc);
        String normTitle = normalizeTitle(title);

        boolean possibleDuplicate = !normTitle.isBlank() && publishedTitles.contains(normTitle);
        if (possibleDuplicate) {
            issues.add("Tiêu đề trùng với tài liệu đã công bố");
            score -= 40;
        }
        if (title.length() < 8) {
            issues.add("Tiêu đề quá ngắn");
            score -= 20;
        }
        if (isBlank(doc.getDescription()) && isBlank(doc.getSummary())) {
            issues.add("Thiếu mô tả và tóm tắt");
            score -= 25;
        }
        if (doc.getCategory() == null) {
            issues.add("Chưa gắn danh mục");
            score -= 15;
        }
        if (isBlank(doc.getKeywords())) {
            issues.add("Chưa có từ khóa");
            score -= 10;
        }
        score = Math.max(0, score);
        String verdict = (!possibleDuplicate && score >= 70) ? "READY_FOR_REVIEW" : "NEEDS_ATTENTION";

        String note = useAi
                ? generateAiTriageNote(doc, issues, verdict)
                : (issues.isEmpty()
                ? "Hồ sơ đầy đủ metadata, không trùng tiêu đề — sẵn sàng để Admin duyệt."
                : "Cần kiểm tra: " + String.join("; ", issues) + ".");

        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", doc.getId());
        item.put("title", title);
        item.put("status", doc.getStatus() != null ? doc.getStatus().name() : "UNKNOWN");
        item.put("score", score);
        item.put("verdict", verdict);
        item.put("possibleDuplicate", possibleDuplicate);
        item.put("issues", issues);
        item.put("recommendation", note);
        return item;
    }

    private String generateAiTriageNote(Document doc, List<String> issues, String verdict) {
        try {
            String prompt = "Viết đúng 1 câu ngắn (tối đa 28 từ) bằng tiếng Việt nhận xét sơ bộ để Admin kiểm duyệt tài liệu: \""
                    + safeTitle(doc) + "\". Các lỗi metadata phát hiện: "
                    + (issues.isEmpty() ? "không có" : String.join(", ", issues))
                    + ". Kết luận sơ bộ: " + verdict + ".";
            ProviderAnswer ans = ollamaChatProvider.generate(prompt, "", "", QuestionDifficulty.SIMPLE);
            String text = cleanSingleParagraph(ans != null ? ans.answer() : "");
            if (!text.isBlank()) return truncate(text, 240);
        } catch (Exception ex) {
            log.debug("AI triage note fallback for doc {}: {}", doc.getId(), ex.getMessage());
        }
        return issues.isEmpty()
                ? "Hồ sơ đầy đủ metadata, sẵn sàng để Admin duyệt."
                : "Cần kiểm tra: " + String.join("; ", issues) + ".";
    }

    private String extractKeywords(Document doc) {
        LinkedHashSet<String> tokens = new LinkedHashSet<>();
        if (doc.getCategory() != null && !isBlank(doc.getCategory().getName())) {
            tokens.add(doc.getCategory().getName().strip());
        }
        String source = (safeTitle(doc) + " " + (doc.getDescription() == null ? "" : doc.getDescription())).trim();
        for (String raw : source.split("[,;:|/()\\[\\]\\n\\r]+")) {
            String part = raw.strip();
            if (part.length() >= 3 && part.length() <= 40) tokens.add(part);
            if (tokens.size() >= 6) break;
        }
        return String.join(", ", tokens);
    }

    private String buildMorningSummary(int publishedCount, int pendingCount, int readyCount, int attentionCount,
                                       int enrichedCount, int healedEnqueued, long backfilledVectors,
                                       int flaggedUnrecoverable, int duplicateCount,
                                       Map<String, Object> reflection, List<Map<String, Object>> topDocs, boolean useAi) {
        String topTitle = topDocs.isEmpty() ? "chưa có dữ liệu lượt xem" : String.valueOf(topDocs.get(0).get("title"));
        String baseFacts = String.format(
                "Kho hiện có %d tài liệu công bố và %d tài liệu chờ duyệt (%d đạt chuẩn, %d cần lưu ý). "
                        + "Agent đã lập chỉ mục lại %d tài liệu, backfill %d vector embedding, bổ sung metadata %d tài liệu; "
                        + "gắn cờ %d lỗi chưa tự sửa và %d trường hợp nghi trùng lặp. Kết luận Reflection: %s. Nổi bật: %s.",
                publishedCount, pendingCount, readyCount, attentionCount,
                healedEnqueued, backfilledVectors, enrichedCount,
                flaggedUnrecoverable, duplicateCount, reflection.get("status"), topTitle);
        if (!useAi) return baseFacts;
        try {
            String prompt = "Viết lại thật tự nhiên, gọn trong 2-3 câu tiếng Việt thành bản tin 'Báo cáo sáng' cho Quản trị viên EduRepo, giữ chính xác mọi con số sau:\n"
                    + baseFacts;
            ProviderAnswer ans = ollamaChatProvider.generate(prompt, "", "", QuestionDifficulty.SIMPLE);
            String text = cleanSingleParagraph(ans != null ? ans.answer() : "");
            if (text.length() >= 25) return truncate(text, 520);
        } catch (Exception ex) {
            log.debug("AI morning summary fallback: {}", ex.getMessage());
        }
        return baseFacts;
    }

    private int writeDatasetSnapshot(List<Document> publishedDocs) {
        try {
            Path snapshotFile = resolveReportsDir().resolve("nightly_dataset_snapshot.json");
            Files.createDirectories(snapshotFile.getParent());
            List<Map<String, Object>> rows = new ArrayList<>();
            for (Document d : publishedDocs) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", d.getId());
                row.put("title", safeTitle(d));
                row.put("category", d.getCategory() != null ? d.getCategory().getName() : null);
                row.put("summary", truncate(d.getSummary() == null ? "" : d.getSummary(), 260));
                row.put("keywords", d.getKeywords());
                row.put("views", d.getViewCount());
                row.put("downloads", d.getDownloadCount());
                rows.add(row);
            }
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("generatedAtUtc", Instant.now().toString());
            payload.put("publishedCount", rows.size());
            payload.put("documents", rows);
            Files.writeString(snapshotFile, objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(payload),
                    StandardCharsets.UTF_8);
            return rows.size();
        } catch (Exception ex) {
            log.warn("Could not write nightly dataset snapshot: {}", ex.getMessage());
            return 0;
        }
    }

    private static void recordIncident(Map<String, Map<String, Object>> memory, String docKey,
                                       String errorCode, int attempts, String strategy, String outcome) {
        String now = Instant.now().toString();
        Map<String, Object> entry = memory.computeIfAbsent(docKey, k -> {
            Map<String, Object> fresh = new LinkedHashMap<>();
            fresh.put("firstSeenAtUtc", now);
            return fresh;
        });
        entry.put("errorCode", errorCode);
        entry.put("attempts", attempts);
        entry.put("lastStrategy", strategy);
        entry.put("lastOutcome", outcome);
        entry.put("lastSeenAtUtc", now);
    }

    private static void addLesson(List<Map<String, Object>> lessons, long docId, String cause, String strategy, String outcome) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("recordedAtLocal", LOCAL_TIME_FMT.format(Instant.now()));
        item.put("documentId", docId);
        item.put("cause", cause);
        item.put("strategy", strategy);
        item.put("outcome", outcome);
        lessons.add(0, item);
        while (lessons.size() > MAX_LESSONS) {
            lessons.remove(lessons.size() - 1);
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Map<String, Object>> loadIncidentMemory() {
        Map<String, Object> state = readStateMap();
        Map<String, Map<String, Object>> out = new LinkedHashMap<>();
        Object raw = state.get("incidentMemory");
        if (raw instanceof Map<?, ?> m) {
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (e.getKey() != null && e.getValue() instanceof Map<?, ?> vm) {
                    out.put(String.valueOf(e.getKey()), new LinkedHashMap<>((Map<String, Object>) vm));
                }
            }
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> loadLessonsLearned() {
        Map<String, Object> state = readStateMap();
        List<Map<String, Object>> out = new ArrayList<>();
        Object raw = state.get("lessonsLearned");
        if (raw instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof Map<?, ?> m) {
                    out.add(new LinkedHashMap<>((Map<String, Object>) m));
                }
            }
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private synchronized void persistRunReport(
            Map<String, Object> runReport,
            Map<String, Map<String, Object>> incidentMemory,
            List<Map<String, Object>> lessonsLearned) {
        Map<String, Object> state = readStateMap();
        state.put("enabled", enabled);
        state.put("lastRun", runReport);
        state.put("incidentMemory", incidentMemory);
        state.put("lessonsLearned", lessonsLearned);
        List<Map<String, Object>> history = new ArrayList<>();
        Object existing = state.get("history");
        if (existing instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> m) {
                    history.add((Map<String, Object>) m);
                }
            }
        }
        Map<String, Object> compact = new LinkedHashMap<>();
        compact.put("runId", runReport.get("runId"));
        compact.put("goal", runReport.get("goal"));
        compact.put("trigger", runReport.get("trigger"));
        compact.put("actor", runReport.get("actor"));
        compact.put("completedAtLocal", runReport.get("completedAtLocal"));
        compact.put("durationMs", runReport.get("durationMs"));
        compact.put("status", runReport.get("status"));
        compact.put("healedCount", runReport.get("healedCount"));
        compact.put("backfilledVectorsCount", runReport.get("backfilledVectorsCount"));
        compact.put("triagedCount", runReport.get("triagedCount"));
        compact.put("enrichedCount", runReport.get("enrichedCount"));
        Object refl = runReport.get("reflection");
        compact.put("reflectionStatus", refl instanceof Map<?, ?> rm ? rm.get("status") : "HEALTHY");
        compact.put("morningSummary", runReport.get("morningSummary"));
        history.add(0, compact);
        if (history.size() > MAX_HISTORY) {
            history = new ArrayList<>(history.subList(0, MAX_HISTORY));
        }
        state.put("history", history);
        writeStateMap(state);
    }

    private boolean loadPersistedEnabled(boolean defaultValue) {
        Path stateFile = resolveStateFile();
        if (!Files.exists(stateFile)) return defaultValue;
        try {
            JsonNode node = objectMapper.readTree(Files.readString(stateFile, StandardCharsets.UTF_8));
            if (node.has("enabled") && node.get("enabled").isBoolean()) {
                return node.get("enabled").asBoolean();
            }
        } catch (Exception ex) {
            log.debug("Could not read autonomous agent state file: {}", ex.getMessage());
        }
        return defaultValue;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> readStateMap() {
        Path stateFile = resolveStateFile();
        if (!Files.exists(stateFile)) return new LinkedHashMap<>();
        try {
            return objectMapper.readValue(Files.readString(stateFile, StandardCharsets.UTF_8), LinkedHashMap.class);
        } catch (Exception ex) {
            log.debug("Autonomous agent state reset after parse warning: {}", ex.getMessage());
            return new LinkedHashMap<>();
        }
    }

    private void writeStateMap(Map<String, Object> state) {
        try {
            Path stateFile = resolveStateFile();
            Files.createDirectories(stateFile.getParent());
            Files.writeString(stateFile, objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(state),
                    StandardCharsets.UTF_8);
        } catch (Exception ex) {
            log.warn("Failed to persist autonomous agent state: {}", ex.getMessage());
        }
    }

    private Path resolveStateFile() {
        return resolveReportsDir().resolve("autonomous_night_agent.json");
    }

    private Path resolveReportsDir() {
        String configured = assistantProperties.getLocalTrainerDir();
        Path base = (configured == null || configured.isBlank()) ? Path.of("local-trainer") : Path.of(configured);
        return base.resolve("reports").toAbsolutePath().normalize();
    }

    private static long toLong(Object val) {
        if (val instanceof Number n) return n.longValue();
        try {
            return val == null ? -1L : Long.parseLong(String.valueOf(val));
        } catch (NumberFormatException ex) {
            return -1L;
        }
    }

    private static int toInt(Object val) {
        if (val instanceof Number n) return n.intValue();
        try {
            return val == null ? 0 : Integer.parseInt(String.valueOf(val));
        } catch (NumberFormatException ex) {
            return 0;
        }
    }

    private static String normalizeTitle(String raw) {
        if (raw == null || raw.isBlank()) return "";
        String nfd = Normalizer.normalize(raw.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "");
        return nfd.replaceAll("[^a-z0-9]+", " ").trim();
    }

    private static String safeTitle(Document doc) {
        return (doc.getTitle() == null || doc.getTitle().isBlank()) ? ("Tài liệu #" + doc.getId()) : doc.getTitle().strip();
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private static String cleanSingleParagraph(String s) {
        if (s == null) return "";
        return s.replaceAll("[\\r\\n]+", " ").replaceAll("\\s{2,}", " ").strip();
    }

    private static String truncate(String s, int maxLen) {
        if (s == null) return "";
        return s.length() <= maxLen ? s : s.substring(0, Math.max(0, maxLen - 1)).strip() + "…";
    }
}
