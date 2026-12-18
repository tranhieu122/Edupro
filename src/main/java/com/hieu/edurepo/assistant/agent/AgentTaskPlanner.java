package com.hieu.edurepo.assistant.agent;

import com.hieu.edurepo.assistant.agent.AgentModels.*;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.dto.DocumentCardDto;
import com.hieu.edurepo.assistant.service.QueryNormalizationService;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic Execution Mode Selector (Modes 0–6) and Dependency-Aware DAG Task Planner
 * for EduRepo AI Agent 6.0.
 *
 * <p>Runs 100% locally (0 OpenAI calls) and validates every generated plan for cycle-freedom,
 * missing dependencies, duplicate step IDs, step budget caps, and forbidden tool rejection.</p>
 */
@Component
public class AgentTaskPlanner {

    private static final Pattern HOUR_RANGE_PATTERN = Pattern.compile(
            "(?i)(?:tu|from)\\s+(\\d{1,2})\\s*(?:h|gio|:00)?\\s*(?:den|toi|to|-)\\s*(\\d{1,2})\\s*(?:h|gio|:00)?");
    private static final Pattern TOP_N_PATTERN = Pattern.compile(
            "(?i)(?:top|tim|liet ke|cho toi|goi y|xem)?\\s*\\b(\\d{1,2})\\s+(?:tai lieu|hoc lieu|documents?|bai|giao trinh)\\b");
    private static final Pattern QUOTED_TITLE = Pattern.compile("[\"“'`]([^\"”'`]{2,180})[\"”'`]");
    private static final Pattern STATS_NUMBERS = Pattern.compile("-?\\d+(?:[.,]\\d+)?");
    private static final Pattern MULTI_OP_ARITHMETIC = Pattern.compile(
            "^[0-9.,+\\-*/×÷%^()\\s]+$");
    private static final Pattern SYNTHESIS_LEAD_POLITE = Pattern.compile(
            "(?iu)^(?:hãy|hay|giúp tôi|giup toi|cho tôi|cho toi)\\s+");
    private static final Pattern SYNTHESIS_LEAD_VERB = Pattern.compile(
            "(?iu)^(?:tổng hợp|tong hop|tóm tắt|tom tat|lập|lap|tạo|tao|xây dựng|xay dung)\\s+");
    private static final Pattern SYNTHESIS_LEAD_NOUN = Pattern.compile(
            "(?iu)^(?:đề cương ôn tập|đề cương ôn thi|đề cương|de cuong on tap|de cuong on thi|de cuong|nhiều tài liệu|nhieu tai lieu|đa tài liệu|da tai lieu|các tài liệu|cac tai lieu|tài liệu|tai lieu|học liệu|hoc lieu|study guide|exam guide)\\s*");
    private static final Pattern SYNTHESIS_LEAD_CONJ = Pattern.compile(
            "(?iu)^(?:và|va)\\s+(?:lập|lap|tạo|tao)\\s+(?:đề cương ôn tập|đề cương ôn thi|đề cương|de cuong on tap|de cuong on thi|de cuong)\\s*");
    private static final Pattern SYNTHESIS_LEAD_PREP = Pattern.compile(
            "(?iu)^(?:về|ve|cho|môn|mon|chủ đề|chu de)\\s+");
    private static final Pattern SYNTHESIS_TRAIL_SCOPE = Pattern.compile(
            "(?iu)\\s+(?:từ|tu|trong|ở|o)\\s+(?:kho(?:\\s+học liệu|\\s+tài liệu)?|EduRepo|nhiều tài liệu|các tài liệu)\\b.*$");
    private static final Pattern SYNTHESIS_DEICTIC = Pattern.compile(
            "(?iu)\\b(?:ở trên|vừa tìm|vừa rồi|này|đó)\\b");
    private static final Pattern MULTI_DOC_SYNTHESIS_INTENT = Pattern.compile(
            "\\b(tong hop (?:cac |nhieu |da )?(?:tai lieu|hoc lieu|giao trinh)|lap de cuong|tao de cuong|de cuong on (?:tap|thi)|tom tat (?:nhieu|cac|da) (?:tai lieu|hoc lieu)|study guide|exam guide)\\b");
    private static final Pattern LEARNING_PROGRESS_INTENT = Pattern.compile(
            "\\b(xem tien do hoc|tien do hoc tap|bao cao (?:tien do|hoc tap)|danh gia tien do|lo hong ky nang|toi dang yeu (?:phan|ky nang|mon) nao|diem manh diem yeu|toi (?:da )?hoc den dau|progress report)\\b");

    private final AgentPermissionGuard permissionGuard;
    private final AssistantProperties properties;

    public AgentTaskPlanner(AgentPermissionGuard permissionGuard, AssistantProperties properties) {
        this.permissionGuard = permissionGuard;
        this.properties = properties;
    }

    public record PlanValidation(boolean valid, List<String> errors) {
        public static PlanValidation ok() { return new PlanValidation(true, List.of()); }
        public static PlanValidation fail(List<String> errors) { return new PlanValidation(false, List.copyOf(errors)); }
    }

    public record PlanningOutcome(
            TaskPlan plan,
            boolean blocked,
            String blockCode,
            String blockMessageVi,
            String clarificationMessageVi
    ) {
        public static PlanningOutcome planned(TaskPlan plan) {
            return new PlanningOutcome(plan, false, null, null, null);
        }

        public static PlanningOutcome blocked(String taskId, String code, String messageVi) {
            TaskPlan empty = new TaskPlan(taskId, ExecutionMode.MODE_0_DIRECT, List.of(), 0, 0, code, messageVi);
            return new PlanningOutcome(empty, true, code, messageVi, null);
        }

        public static PlanningOutcome clarify(String taskId, String intent, String messageVi) {
            TaskPlan empty = new TaskPlan(taskId, ExecutionMode.MODE_6_CLARIFICATION, List.of(), 0, 0, intent, messageVi);
            return new PlanningOutcome(empty, false, null, null, messageVi);
        }

        public static PlanningOutcome passThroughToRag(String taskId, String rationale) {
            TaskPlan empty = new TaskPlan(taskId, ExecutionMode.MODE_2_STANDARD_RAG, List.of(), 0, 1, "STANDARD_RAG", rationale);
            return new PlanningOutcome(empty, false, null, null, null);
        }
    }

    /**
     * Selects the optimal Execution Mode (0..6) and builds a validated dependency-aware {@link TaskPlan}.
     */
    public PlanningOutcome plan(String rawQuestion,
                                boolean isAdmin,
                                Long scopedDocumentId,
                                List<DocumentCardDto> priorSessionDocuments) {
        String taskId = "agt_" + UUID.randomUUID().toString().substring(0, 10);
        if (rawQuestion == null || rawQuestion.isBlank()) {
            return PlanningOutcome.passThroughToRag(taskId, "empty_question");
        }
        String original = rawQuestion.strip();
        String folded = QueryNormalizationService.fold(original);
        int maxTools = Math.max(1, Math.min(8, properties.getAgentMaxToolCalls()));

        // 0. Unconditional Forbidden Action Guard (auto-approve/reject/publish, bulk delete, role change, arbitrary SQL/shell/code)
        var forbidden = permissionGuard.inspectForbiddenAction(original);
        if (forbidden.forbidden()) {
            return PlanningOutcome.blocked(taskId, forbidden.category(), forbidden.messageVi());
        }

        // 1. Explicit Internet search by non-Admin -> route explicitly to search_internet so Backend Permission Guard denies cleanly
        boolean explicitWebAsk = isExplicitInternetSearchRequest(folded);
        if (explicitWebAsk && !isAdmin) {
            TaskStep step = new TaskStep("step_web", AgentDeterministicTools.TOOL_SEARCH_INTERNET,
                    Map.of("query", truncate(original, 220)), List.of(), 5_000L, false);
            return PlanningOutcome.planned(new TaskPlan(taskId, ExecutionMode.MODE_3_SINGLE_TOOL,
                    List.of(step), maxTools, 0, "ADMIN_WEB_SEARCH_CHECK",
                    "Non-admin explicit internet search must be evaluated by AgentPermissionGuard"));
        }
        // Admin web search continues seamlessly through existing AdminWebResearchService streaming pipeline
        if (explicitWebAsk) {
            return PlanningOutcome.passThroughToRag(taskId, "admin_web_research_pipeline");
        }

        // 2. Document-scoped chat (when scopedDocumentId != null) -> keep Advanced RAG 5.0 intact unless explicitly local calc/diagram
        if (scopedDocumentId != null && scopedDocumentId > 0) {
            if (isDiagramRequest(folded)) {
                return buildDiagramPlan(taskId, folded, maxTools);
            }
            Optional<PlanningOutcome> calc = tryBuildCalculationPlan(taskId, original, folded, maxTools);
            if (calc.isPresent()) return calc.get();
            return PlanningOutcome.passThroughToRag(taskId, "scoped_document_rag");
        }

        // 3. Verified Mermaid Diagram templates (Mode 1 Local Tool, 0 OpenAI calls)
        if (properties.isLocalToolExecutionEnabled() && isDiagramRequest(folded)) {
            return buildDiagramPlan(taskId, folded, maxTools);
        }

        // 4. Deterministic Local Calculation & Descriptive Statistics (Mode 1 Local Tool, 0 OpenAI calls)
        if (properties.isLocalToolExecutionEnabled()) {
            Optional<PlanningOutcome> calcPlan = tryBuildCalculationPlan(taskId, original, folded, maxTools);
            if (calcPlan.isPresent()) {
                return calcPlan.get();
            }
        }

        // 5. Follow-up visualization or comparison on prior turn's documents (Scenario 10)
        if (isFollowUpChartOrCompare(folded)) {
            List<DocumentCardDto> prior = priorSessionDocuments == null ? List.of() : priorSessionDocuments;
            if (prior.isEmpty()) {
                return PlanningOutcome.clarify(taskId, "FOLLOWUP_CLARIFICATION",
                        "Mình chưa thấy danh sách tài liệu nào từ lượt tìm kiếm trước trong phiên này. "
                                + "Bạn hãy nêu chủ đề tài liệu (ví dụ: *\"Tìm 5 tài liệu Spring Boot có lượt tải cao nhất và vẽ biểu đồ\"*) để mình truy xuất và dựng biểu đồ từ dữ liệu thực tế nhé.");
            }
            return buildFollowUpVisualizationPlan(taskId, folded, prior, maxTools);
        }

        // 6. Time-bounded real statistics query (Scenario 1: "Có bao nhiêu lượt tải từ 8 giờ đến 12 giờ hôm nay?")
        if (isTimeBoundedStatsRequest(folded)) {
            return buildTimeBoundedStatsPlan(taskId, folded, maxTools);
        }

        // 7. Confirmation-gated Write Actions (Submission Draft, Create Collection, Bookmark Documents, Update Learning Plan)
        if (isSubmissionDraftRequest(folded)) {
            return buildSubmissionDraftPlan(taskId, original, folded, maxTools);
        }
        if (isCreateCollectionRequest(original, folded)) {
            return buildCreateCollectionPlan(taskId, original, folded, priorSessionDocuments, maxTools);
        }
        if (isBookmarkRequest(folded)) {
            return buildBookmarkPlan(taskId, original, folded, priorSessionDocuments, maxTools);
        }
        if (isUpdateLearningPlanRequest(original, folded)) {
            return buildUpdateLearningPlanPlan(taskId, original, folded, maxTools);
        }
        if (isCreateStudyScheduleRequest(folded)) {
            return buildCreateStudySchedulePlan(taskId, original, folded, maxTools);
        }

        // 7b. Grounded Practice Quiz workflow (search -> retrieve -> generate interactive quiz)
        if (properties.isMultiToolExecutionEnabled() && isPracticeQuizRequest(folded)) {
            return buildPracticeQuizPlan(taskId, original, folded, maxTools);
        }

        // 7c. Multi-Document Synthesis & Exam Study Guide workflow (Tier 3)
        if (properties.isMultiToolExecutionEnabled() && isMultiDocSynthesisRequest(folded)) {
            return buildMultiDocSynthesisPlan(taskId, original, folded, priorSessionDocuments, maxTools);
        }

        // 7d. Personal Learning Progress & Skill Gap Review (Tier 3)
        if (isLearningProgressReviewRequest(folded)) {
            return buildLearningProgressReviewPlan(taskId, original, maxTools);
        }

        // 8. Personal Learning Profile + Proactive Daily Study Brief + Recommended Next Documents (Scenario 4)
        if (isLearningProfileRecommendationRequest(folded)) {
            return buildLearningProfilePlan(taskId, original, folded, maxTools);
        }

        // 9. Multi-tool Document Search + Compare + Chart / Export (Scenario 3, Mode 4 Multi-Tool)
        if (properties.isMultiToolExecutionEnabled() && isMultiToolCatalogWorkflow(folded)) {
            return buildMultiToolCatalogPlan(taskId, original, folded, maxTools);
        }

        // 10. All other queries (standard RAG content Q&A, simple catalog, HRAM, greetings, mentor) pass through unchanged!
        return PlanningOutcome.passThroughToRag(taskId, "preserve_existing_rag5_and_cache_pipeline");
    }

    private static final Pattern STUDY_MONTHS = Pattern.compile("\\b([1-9][0-9]?)\\s*(?:thang|months?)\\b");
    private static final Pattern WEEKLY_STUDY_PLAN = Pattern.compile(
            "\\b(tuan\\s*nay|tuan\\s*1|tuan\\s*dau|ke\\s*hoach(?:\\s*hoc)?\\s*tuan|lich\\s*hoc\\s*tuan|this\\s*week|weekly\\s*plan|week\\s*1)\\b");

    static int studyMonths(String goal) {
        var match = STUDY_MONTHS.matcher(QueryNormalizationService.fold(goal));
        return match.find() ? Integer.parseInt(match.group(1)) : 0;
    }

    static boolean isWeeklyStudyPlan(String goal) {
        if (goal == null || goal.isBlank() || studyMonths(goal) > 0) return false;
        return WEEKLY_STUDY_PLAN.matcher(QueryNormalizationService.fold(goal)).find();
    }

    boolean studyRequest(String question, Long scope) {
        if (scope != null || question == null || !properties.isMultiToolExecutionEnabled()) return false;
        String q = QueryNormalizationService.fold(question);
        if (isExplicitInternetSearchRequest(q) || isSubmissionDraftRequest(q)
                || isCreateCollectionRequest(question, q) || isBookmarkRequest(q)
                || isUpdateLearningPlanRequest(question, q)
                || isCreateStudyScheduleRequest(q) || isPracticeQuizRequest(q)) {
            return false;
        }
        if (StudyActions.command(question)) return true;
        boolean mentionsResources = q.matches(".*(tai lieu|hoc lieu|giao trinh|sach|textbooks?|documents?|resources?).*");
        if (!mentionsResources) return false;
        boolean asksPlan = q.matches(".*(lo trinh|ke hoach(?: hoc)?|lich hoc|learning path|roadmap|study plan|weekly plan).*");
        boolean asksDeepResearchSynthesis = q.matches(".*(so sanh noi dung|danh gia chi tiet|tong hop kien thuc|phan tich chuyen sau|de xuat bai tap).*")
                && !q.matches(".*(bieu do|chart|luot tai|luot xem|top\\s*\\d+).*");
        return asksPlan || asksDeepResearchSynthesis;
    }

    /** Validates a TaskPlan DAG: max step budget, no duplicate IDs, valid dependencies, acyclic, no forbidden tools. */
    public PlanValidation validatePlan(TaskPlan plan) {
        if (plan == null) {
            return PlanValidation.fail(List.of("TaskPlan is null."));
        }
        List<String> errors = new ArrayList<>();
        List<TaskStep> steps = plan.steps() == null ? List.of() : plan.steps();
        if (steps.size() > Math.max(1, plan.maxToolCalls()) && !steps.isEmpty()) {
            errors.add("Plan exceeds maxToolCalls (" + steps.size() + " > " + plan.maxToolCalls() + ").");
        }

        Map<String, TaskStep> byId = new LinkedHashMap<>();
        for (TaskStep s : steps) {
            if (s.stepId() == null || s.stepId().isBlank()) {
                errors.add("Step has blank stepId.");
                continue;
            }
            if (byId.putIfAbsent(s.stepId(), s) != null) {
                errors.add("Duplicate stepId: " + s.stepId());
            }
            if (s.toolId() == null || s.toolId().isBlank()) {
                errors.add("Step " + s.stepId() + " has blank toolId.");
            } else if (AgentPermissionGuard.FORBIDDEN_TOOL_IDS.contains(s.toolId())) {
                errors.add("Step " + s.stepId() + " references forbidden tool: " + s.toolId());
            }
        }

        // Check dependency existence
        for (TaskStep s : steps) {
            if (s.dependencies() == null) continue;
            for (String dep : s.dependencies()) {
                if (!byId.containsKey(dep)) {
                    errors.add("Step " + s.stepId() + " depends on missing step: " + dep);
                }
                if (Objects.equals(dep, s.stepId())) {
                    errors.add("Step " + s.stepId() + " cannot depend on itself.");
                }
            }
        }

        // Kahn's topological cycle detection
        if (errors.isEmpty() && !steps.isEmpty()) {
            Map<String, Integer> inDegree = new HashMap<>();
            Map<String, List<String>> adj = new HashMap<>();
            for (TaskStep s : steps) {
                inDegree.put(s.stepId(), s.dependencies() == null ? 0 : s.dependencies().size());
                adj.put(s.stepId(), new ArrayList<>());
            }
            for (TaskStep s : steps) {
                if (s.dependencies() != null) {
                    for (String dep : s.dependencies()) {
                        adj.get(dep).add(s.stepId());
                    }
                }
            }
            Deque<String> queue = new ArrayDeque<>();
            for (var e : inDegree.entrySet()) {
                if (e.getValue() == 0) queue.add(e.getKey());
            }
            int visited = 0;
            while (!queue.isEmpty()) {
                String cur = queue.poll();
                visited++;
                for (String nxt : adj.getOrDefault(cur, List.of())) {
                    int deg = inDegree.get(nxt) - 1;
                    inDegree.put(nxt, deg);
                    if (deg == 0) queue.add(nxt);
                }
            }
            if (visited < steps.size()) {
                errors.add("TaskPlan contains circular step dependencies.");
            }
        }
        return errors.isEmpty() ? PlanValidation.ok() : PlanValidation.fail(errors);
    }

    private PlanningOutcome buildDiagramPlan(String taskId, String folded, int maxTools) {
        String template = "document_review_workflow";
        if (folded.contains("rag")) {
            template = "rag_architecture";
        } else if (folded.contains("agent") || folded.contains("tool calling")) {
            template = "agent_architecture";
        } else if (folded.contains("submitter") || folded.contains("dang ky quyen")) {
            template = "submitter_onboarding";
        }
        TaskStep step = new TaskStep("step_diagram", AgentDeterministicTools.TOOL_BUILD_DIAGRAM_TEMPLATE,
                Map.of("template", template), List.of(), 2_000L, false);
        return PlanningOutcome.planned(new TaskPlan(taskId, ExecutionMode.MODE_1_LOCAL_TOOL,
                List.of(step), maxTools, 0, "VERIFIED_DIAGRAM", "Local verified EduRepo Mermaid template"));
    }

    private Optional<PlanningOutcome> tryBuildCalculationPlan(String taskId, String original, String folded, int maxTools) {
        // Descriptive statistics request (mean, median, stddev, variance)
        boolean asksStats = (folded.contains("trung binh") || folded.contains("trung vi")
                || folded.contains("do lech chuan") || folded.contains("phuong sai")
                || folded.contains("mean") || folded.contains("median") || folded.contains("stddev"))
                && !folded.contains("tai lieu") && !folded.contains("danh gia");
        if (asksStats) {
            List<Double> nums = extractNumbers(original);
            if (nums.size() >= 2) {
                TaskStep step = new TaskStep("step_calc_stats", AgentDeterministicTools.TOOL_CALCULATE_EXPRESSION,
                        Map.of("mode", "statistics", "values", nums), List.of(), 2_000L, false);
                return Optional.of(PlanningOutcome.planned(new TaskPlan(taskId, ExecutionMode.MODE_1_LOCAL_TOOL,
                        List.of(step), maxTools, 0, "LOCAL_STATISTICS", "Deterministic descriptive statistics")));
            }
        }

        // Complex multi-operator or parenthesized arithmetic expression
        String cleaned = original.strip()
                .replaceAll("[?？!！]+$", "")
                .replaceFirst("(?iu)^(?:tính|hãy tính|tinh|hay tinh|calculate|compute|kết quả|ket qua)\\s+", "")
                .replaceFirst("(?iu)\\s*(?:bằng bao nhiêu|bang bao nhieu|là bao nhiêu|la bao nhieu|bằng mấy|bang may)$", "")
                .strip();
        if (cleaned.endsWith("=")) cleaned = cleaned.substring(0, cleaned.length() - 1).strip();
        boolean hasParenthesesOrPower = cleaned.contains("(") || cleaned.contains("^");
        int opCount = countOperators(cleaned);
        if ((hasParenthesesOrPower || opCount >= 2) && MULTI_OP_ARITHMETIC.matcher(cleaned).matches()
                && cleaned.matches(".*\\d.*")) {
            TaskStep step = new TaskStep("step_calc", AgentDeterministicTools.TOOL_CALCULATE_EXPRESSION,
                    Map.of("mode", "arithmetic", "expression", cleaned), List.of(), 1_500L, false);
            return Optional.of(PlanningOutcome.planned(new TaskPlan(taskId, ExecutionMode.MODE_1_LOCAL_TOOL,
                    List.of(step), maxTools, 0, "LOCAL_CALCULATION", "Deterministic multi-operator BigDecimal math")));
        }
        return Optional.empty();
    }

    private PlanningOutcome buildTimeBoundedStatsPlan(String taskId, String folded, int maxTools) {
        Map<String, Object> args = new LinkedHashMap<>();
        String metric = (folded.contains("luot xem") || folded.contains("xem") && !folded.contains("tai"))
                ? "views" : "downloads";
        args.put("metric", metric);

        Matcher hm = HOUR_RANGE_PATTERN.matcher(folded);
        if (hm.find()) {
            int startH = Integer.parseInt(hm.group(1));
            int endH = Integer.parseInt(hm.group(2));
            args.put("period", "custom_hours");
            args.put("startHour", startH);
            args.put("endHour", endH);
        } else if (folded.contains("hom qua") || folded.contains("yesterday")) {
            args.put("period", "yesterday");
        } else if (folded.contains("tuan nay") || folded.contains("this week")) {
            args.put("period", "this_week");
        } else if (folded.contains("thang nay") || folded.contains("this month")) {
            args.put("period", "this_month");
        } else if (folded.contains("nam nay") || folded.contains("this year")) {
            args.put("period", "this_year");
        } else if (folded.contains("hom nay") || folded.contains("today")) {
            args.put("period", "today");
        } else {
            args.put("period", "all_time");
        }

        TaskStep step = new TaskStep("step_stats", AgentDeterministicTools.TOOL_GET_DOCUMENT_STATISTICS,
                args, List.of(), 4_000L, false);
        return PlanningOutcome.planned(new TaskPlan(taskId, ExecutionMode.MODE_3_SINGLE_TOOL,
                List.of(step), maxTools, 0, "TIME_BOUNDED_STATISTICS", "Real MySQL time-bounded statistics"));
    }

    private PlanningOutcome buildSubmissionDraftPlan(String taskId, String original, String folded, int maxTools) {
        String title = "";
        Matcher qm = QUOTED_TITLE.matcher(original);
        if (qm.find()) {
            title = qm.group(1).strip();
        } else {
            // Try extracting after "tiêu đề" / "tên" / "về"
            Matcher tm = Pattern.compile("(?iu)(?:tiêu đề|tieu de|tên tài liệu|ten tai lieu|nộp tài liệu)\\s*:?\\s*(.{3,160})$")
                    .matcher(original);
            if (tm.find()) {
                title = tm.group(1).replaceAll("[.?!]+$", "").strip();
            }
        }
        if (title.isBlank() || title.length() < 3) {
            return PlanningOutcome.clarify(taskId, "SUBMISSION_TITLE_REQUIRED",
                    "Để tạo bản nháp nộp tài liệu an toàn (có bước xác nhận trước khi gửi), vui lòng cho biết **tiêu đề tài liệu** trong dấu ngoặc kép (ví dụ: *\"Tạo bản nháp nộp tài liệu \\\"Giáo trình Spring Boot 3\\\"\"*).");
        }
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("title", truncate(title, 180));
        args.put("category", "Học liệu chuyên ngành");
        args.put("description", "Bản nháp được chuẩn bị qua AI Agent 6.0 (yêu cầu người dùng xác nhận và kiểm duyệt thủ công).");
        TaskStep step = new TaskStep("step_submit_preview", AgentDeterministicTools.TOOL_SUBMIT_DOCUMENT_PREVIEW,
                args, List.of(), 3_000L, false);
        return PlanningOutcome.planned(new TaskPlan(taskId, ExecutionMode.MODE_3_SINGLE_TOOL,
                List.of(step), maxTools, 0, "SUBMISSION_DRAFT_PREVIEW",
                "High-risk submission preview requiring confirmation gate"));
    }

    private PlanningOutcome buildCreateCollectionPlan(String taskId, String original, String folded,
                                                      List<DocumentCardDto> prior, int maxTools) {
        String name = extractCollectionName(original);
        if (name.isBlank() || name.length() < 2) {
            return PlanningOutcome.clarify(taskId, "COLLECTION_NAME_REQUIRED",
                    "Để tạo bộ sưu tập học liệu an toàn (có bước xem trước và xác nhận), bạn hãy nêu **tên bộ sưu tập** trong dấu ngoặc kép (ví dụ: *\"Tạo bộ sưu tập \\\"Java Backend Tuần 1\\\" từ các tài liệu vừa tìm\"*).");
        }
        List<Long> docIds = extractReferencedDocumentIds(original, prior);
        boolean wantsFreshSearch = docIds.isEmpty() && startsWithFreshSearchIntent(folded);
        if (wantsFreshSearch && properties.isMultiToolExecutionEnabled()) {
            Map<String, Object> searchArgs = buildChainedSearchArgs(original, folded);
            TaskStep searchStep = new TaskStep("step_search", AgentDeterministicTools.TOOL_SEARCH_DOCUMENTS,
                    searchArgs, List.of(), 4_000L, false);
            Map<String, Object> colArgs = new LinkedHashMap<>();
            colArgs.put("name", truncate(name, 120));
            colArgs.put("description", "Bộ sưu tập học liệu được tìm và chuẩn bị bởi EduRepo AI Agent (cần xác nhận trước khi lưu).");
            colArgs.put("sourceStepId", "step_search");
            TaskStep colStep = new TaskStep("step_create_collection", AgentDeterministicTools.TOOL_CREATE_COLLECTION,
                    colArgs, List.of("step_search"), 4_000L, false);
            return PlanningOutcome.planned(new TaskPlan(taskId, ExecutionMode.MODE_4_MULTI_TOOL,
                    List.of(searchStep, colStep), maxTools, 0, "SEARCH_AND_CREATE_COLLECTION_PREVIEW",
                    "Multi-step search then confirmation-gated personal collection creation"));
        }

        Map<String, Object> args = new LinkedHashMap<>();
        args.put("name", truncate(name, 120));
        args.put("description", "Bộ sưu tập học liệu được chuẩn bị qua EduRepo AI Agent (cần xác nhận trước khi lưu).");
        if (!docIds.isEmpty()) {
            args.put("documentIds", docIds);
        }
        TaskStep step = new TaskStep("step_create_collection", AgentDeterministicTools.TOOL_CREATE_COLLECTION,
                args, List.of(), 4_000L, false);
        return PlanningOutcome.planned(new TaskPlan(taskId, ExecutionMode.MODE_3_SINGLE_TOOL,
                List.of(step), maxTools, 0, "CREATE_COLLECTION_PREVIEW",
                "Confirmation-gated personal collection creation"));
    }

    private PlanningOutcome buildBookmarkPlan(String taskId, String original, String folded,
                                              List<DocumentCardDto> prior, int maxTools) {
        List<Long> docIds = extractReferencedDocumentIds(original, prior);
        if (docIds.isEmpty() && startsWithFreshSearchIntent(folded) && properties.isMultiToolExecutionEnabled()) {
            Map<String, Object> searchArgs = buildChainedSearchArgs(original, folded);
            TaskStep searchStep = new TaskStep("step_search", AgentDeterministicTools.TOOL_SEARCH_DOCUMENTS,
                    searchArgs, List.of(), 4_000L, false);
            TaskStep bmStep = new TaskStep("step_bookmark", AgentDeterministicTools.TOOL_BOOKMARK_DOCUMENTS,
                    Map.of("sourceStepId", "step_search"), List.of("step_search"), 4_000L, false);
            return PlanningOutcome.planned(new TaskPlan(taskId, ExecutionMode.MODE_4_MULTI_TOOL,
                    List.of(searchStep, bmStep), maxTools, 0, "SEARCH_AND_BOOKMARK_PREVIEW",
                    "Multi-step search then confirmation-gated bookmarking"));
        }
        if (docIds.isEmpty()) {
            return PlanningOutcome.clarify(taskId, "BOOKMARK_DOCUMENTS_REQUIRED",
                    "Mình chưa thấy tài liệu nào từ lượt tra cứu trước để lưu yêu thích. Bạn hãy tìm kiếm tài liệu trước hoặc thử: *\"Tìm 3 tài liệu Java tải nhiều nhất rồi lưu vào yêu thích\"*.");
        }
        TaskStep step = new TaskStep("step_bookmark", AgentDeterministicTools.TOOL_BOOKMARK_DOCUMENTS,
                Map.of("documentIds", docIds), List.of(), 4_000L, false);
        return PlanningOutcome.planned(new TaskPlan(taskId, ExecutionMode.MODE_3_SINGLE_TOOL,
                List.of(step), maxTools, 0, "BOOKMARK_DOCUMENTS_PREVIEW",
                "Confirmation-gated personal bookmarking"));
    }

    private boolean startsWithFreshSearchIntent(String folded) {
        if (folded.contains("vua tim") || folded.contains("vua roi") || folded.contains("o tren") || folded.contains("cac tai lieu nay")) {
            return false;
        }
        return folded.contains("tim ") || folded.contains("top ") || TOP_N_PATTERN.matcher(folded).find();
    }

    private Map<String, Object> buildChainedSearchArgs(String original, String folded) {
        int limit = 5;
        Matcher lm = TOP_N_PATTERN.matcher(folded);
        if (lm.find()) {
            try {
                limit = Math.max(1, Math.min(20, Integer.parseInt(lm.group(1))));
            } catch (NumberFormatException ignored) {}
        }
        String sortBy = "relevance";
        if (folded.contains("luot tai") || folded.contains("tai nhieu") || folded.contains("download")) {
            sortBy = "downloads";
        } else if (folded.contains("danh gia") || folded.contains("hay nhat") || folded.contains("rating")) {
            sortBy = "rating";
        } else if (folded.contains("luot xem") || folded.contains("xem nhieu")) {
            sortBy = "views";
        } else if (folded.contains("moi nhat")) {
            sortBy = "newest";
        }
        String beforeAction = original.replaceAll("(?iu)(?:rồi|roi|và|va|để|de)?\\s*(?:tạo\\s+bộ\\s+sưu\\s+tập|tao\\s+bo\\s+suu\\s+tap|lưu\\s+vào|luu\\s+vao|đánh\\s+dấu|danh\\s+dau|bookmark).*$", "").strip();
        String keyword = extractCatalogTopic(beforeAction.isBlank() ? original : beforeAction);
        Map<String, Object> searchArgs = new LinkedHashMap<>();
        if (!keyword.isBlank()) {
            searchArgs.put("keyword", truncate(keyword, 140));
        }
        searchArgs.put("sortBy", sortBy);
        searchArgs.put("limit", limit);
        return searchArgs;
    }

    private PlanningOutcome buildUpdateLearningPlanPlan(String taskId, String original, String folded, int maxTools) {
        Map<String, Object> args = new LinkedHashMap<>();
        Matcher hm = Pattern.compile("\\b([1-5]?\\d)\\s*(?:gio|h)\\s*(?:/|moi\\s*)?tuan\\b").matcher(folded);
        if (hm.find()) {
            try {
                int hours = Integer.parseInt(hm.group(1));
                if (hours >= 1 && hours <= 60) {
                    args.put("hoursPerWeek", hours);
                }
            } catch (NumberFormatException ignored) {
            }
        }
        String goal = extractUpdatedCareerGoal(original);
        if (!goal.isBlank()) {
            args.put("careerGoal", truncate(goal, 180));
        }
        if (folded.contains("du an") || folded.contains("project")) {
            args.put("learningStyle", "PROJECT_BASED");
        } else if (folded.contains("thuc hanh") || folded.contains("practical")) {
            args.put("learningStyle", "PRACTICAL");
        } else if (folded.contains("ly thuyet") || folded.contains("theoretical")) {
            args.put("learningStyle", "THEORETICAL");
        } else if (folded.contains("can bang") || folded.contains("balanced")) {
            args.put("learningStyle", "BALANCED");
        }
        if (args.isEmpty()) {
            return PlanningOutcome.clarify(taskId, "LEARNING_PLAN_CHANGE_REQUIRED",
                    "Vui lòng nêu rõ thông tin bạn muốn cập nhật trong kế hoạch học (ví dụ: *\"Cập nhật kế hoạch học: mục tiêu \\\"Java Backend Developer\\\", 12 giờ/tuần\"*).");
        }
        TaskStep step = new TaskStep("step_update_plan", AgentDeterministicTools.TOOL_UPDATE_LEARNING_PLAN,
                args, List.of(), 4_000L, false);
        return PlanningOutcome.planned(new TaskPlan(taskId, ExecutionMode.MODE_3_SINGLE_TOOL,
                List.of(step), maxTools, 0, "UPDATE_LEARNING_PLAN_PREVIEW",
                "Confirmation-gated learning profile and plan update"));
    }

    private PlanningOutcome buildCreateStudySchedulePlan(String taskId, String original, String folded, int maxTools) {
        Map<String, Object> args = new LinkedHashMap<>();
        Matcher hm = Pattern.compile("\\b([1-5]?\\d)\\s*(?:gio|h)\\s*(?:/|moi\\s*)?tuan\\b").matcher(folded);
        if (hm.find()) {
            try {
                int hours = Integer.parseInt(hm.group(1));
                if (hours >= 2 && hours <= 60) args.put("hoursPerWeek", hours);
            } catch (NumberFormatException ignored) {}
        }
        Matcher dm = Pattern.compile("\\b([2-7])\\s*(?:ngay|buoi)\\b").matcher(folded);
        if (dm.find()) {
            try {
                args.put("daysPerWeek", Integer.parseInt(dm.group(1)));
            } catch (NumberFormatException ignored) {}
        }
        String goal = extractUpdatedCareerGoal(original);
        if (goal.isBlank()) {
            String topic = extractTopicAfterKeywords(original);
            if (!topic.isBlank()) goal = topic;
        }
        if (!goal.isBlank()) {
            args.put("careerGoal", truncate(goal, 180));
            args.put("focusTopic", truncate(goal, 120));
        }
        TaskStep step = new TaskStep("step_schedule", AgentDeterministicTools.TOOL_CREATE_STUDY_SCHEDULE,
                args, List.of(), 4_000L, false);
        return PlanningOutcome.planned(new TaskPlan(taskId, ExecutionMode.MODE_3_SINGLE_TOOL,
                List.of(step), maxTools, 0, "CREATE_STUDY_SCHEDULE_PREVIEW",
                "Confirmation-gated weekly study schedule builder"));
    }

    private PlanningOutcome buildPracticeQuizPlan(String taskId, String original, String folded, int maxTools) {
        int count = 3;
        Matcher cm = Pattern.compile("\\b([2-5])\\s*(?:cau(?:\\s*hoi)?|questions?)\\b").matcher(folded);
        if (cm.find()) {
            try { count = Integer.parseInt(cm.group(1)); } catch (NumberFormatException ignored) {}
        }
        String topic = extractQuizTopic(original);
        if (topic.isBlank()) topic = "Java";

        Map<String, Object> searchArgs = new LinkedHashMap<>();
        searchArgs.put("keyword", truncate(topic, 120));
        searchArgs.put("sortBy", "relevance");
        searchArgs.put("level", "beginner");
        searchArgs.put("limit", 3);

        TaskStep searchStep = new TaskStep("step_search", AgentDeterministicTools.TOOL_SEARCH_DOCUMENTS,
                searchArgs, List.of(), 4_000L, false);
        TaskStep retrieveStep = new TaskStep("step_retrieve", AgentDeterministicTools.TOOL_RETRIEVE_DOCUMENT_CHUNKS,
                Map.of("query", truncate(topic, 140), "maxChunks", 4),
                List.of("step_search"), 5_000L, true);
        TaskStep quizStep = new TaskStep("step_quiz", AgentDeterministicTools.TOOL_GENERATE_PRACTICE_QUIZ,
                Map.of("topic", truncate(topic, 120), "count", count,
                        "searchStepId", "step_search", "retrieveStepId", "step_retrieve"),
                List.of("step_search", "step_retrieve"), 3_000L, false);
        return PlanningOutcome.planned(new TaskPlan(taskId, ExecutionMode.MODE_5_BOUNDED_AGENTIC,
                List.of(searchStep, retrieveStep, quizStep), maxTools, 0, "PRACTICE_QUIZ_WORKFLOW",
                "Search EduRepo docs, retrieve chunks, and build grounded interactive quiz"));
    }

    private PlanningOutcome buildMultiDocSynthesisPlan(String taskId, String original, String folded,
                                                       List<DocumentCardDto> prior, int maxTools) {
        String mode = (folded.contains("de cuong") || folded.contains("on thi") || folded.contains("exam"))
                ? "exam_guide"
                : (folded.contains("trong tam") || folded.contains("khai niem") || folded.contains("key concept"))
                ? "key_concepts"
                : "synthesis";
        String topic = extractSynthesisTopic(original);
        boolean refersPrior = folded.contains("o tren") || folded.contains("vua tim")
                || folded.contains("vua roi") || folded.contains("cac tai lieu nay")
                || folded.contains("cac tai lieu do");
        List<Long> explicitIds = extractReferencedDocumentIds(original, refersPrior ? prior : List.of());

        if (!explicitIds.isEmpty() && (refersPrior || topic.isBlank())) {
            String effectiveTopic = topic.isBlank() ? "Học liệu đã chọn" : topic;
            Map<String, Object> synArgs = new LinkedHashMap<>();
            synArgs.put("topic", truncate(effectiveTopic, 120));
            synArgs.put("mode", mode);
            synArgs.put("documentIds", explicitIds.stream().limit(4).toList());
            TaskStep synStep = new TaskStep("step_synthesize", AgentDeterministicTools.TOOL_SYNTHESIZE_DOCUMENTS,
                    synArgs, List.of(), 5_000L, false);
            return PlanningOutcome.planned(new TaskPlan(taskId, ExecutionMode.MODE_3_SINGLE_TOOL,
                    List.of(synStep), maxTools, 0, "MULTI_DOC_SYNTHESIS_WORKFLOW",
                    "Synthesize explicitly referenced or prior session EduRepo documents"));
        }

        if (topic.isBlank()) topic = "Java";
        Map<String, Object> searchArgs = new LinkedHashMap<>();
        searchArgs.put("keyword", truncate(topic, 120));
        searchArgs.put("sortBy", "relevance");
        searchArgs.put("level", "any");
        searchArgs.put("limit", 4);

        TaskStep searchStep = new TaskStep("step_search", AgentDeterministicTools.TOOL_SEARCH_DOCUMENTS,
                searchArgs, List.of(), 4_000L, false);
        TaskStep retrieveStep = new TaskStep("step_retrieve", AgentDeterministicTools.TOOL_RETRIEVE_DOCUMENT_CHUNKS,
                Map.of("query", truncate(topic, 140), "maxChunks", 6),
                List.of("step_search"), 5_000L, true);
        TaskStep synStep = new TaskStep("step_synthesize", AgentDeterministicTools.TOOL_SYNTHESIZE_DOCUMENTS,
                Map.of("topic", truncate(topic, 120), "mode", mode,
                        "searchStepId", "step_search", "retrieveStepId", "step_retrieve"),
                List.of("step_search", "step_retrieve"), 5_000L, false);
        return PlanningOutcome.planned(new TaskPlan(taskId, ExecutionMode.MODE_5_BOUNDED_AGENTIC,
                List.of(searchStep, retrieveStep, synStep), maxTools, 0, "MULTI_DOC_SYNTHESIS_WORKFLOW",
                "Search multiple EduRepo documents, retrieve chunks, and build a grounded study guide"));
    }

    private PlanningOutcome buildLearningProgressReviewPlan(String taskId, String original, int maxTools) {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("includeGaps", true);
        String focus = extractTopicAfterKeywords(original);
        if (!focus.isBlank()) {
            args.put("focusTopic", truncate(focus, 120));
        }
        TaskStep step = new TaskStep("step_progress", AgentDeterministicTools.TOOL_REVIEW_LEARNING_PROGRESS,
                args, List.of(), 4_000L, false);
        return PlanningOutcome.planned(new TaskPlan(taskId, ExecutionMode.MODE_3_SINGLE_TOOL,
                List.of(step), maxTools, 0, "LEARNING_PROGRESS_REVIEW",
                "Inspect user's active roadmap progress, quiz skill gaps, and weekly schedule"));
    }

    private static String extractSynthesisTopic(String raw) {
        if (raw == null || raw.isBlank()) return "";
        String s = raw.length() > 260 ? raw.substring(0, 260) : raw;
        s = s.replaceAll("\\s+", " ").strip();
        s = SYNTHESIS_LEAD_POLITE.matcher(s).replaceFirst("").strip();
        s = SYNTHESIS_LEAD_VERB.matcher(s).replaceFirst("").strip();
        s = SYNTHESIS_LEAD_NOUN.matcher(s).replaceFirst("").strip();
        s = SYNTHESIS_LEAD_CONJ.matcher(s).replaceFirst("").strip();
        s = SYNTHESIS_LEAD_PREP.matcher(s).replaceFirst("").strip();
        s = SYNTHESIS_TRAIL_SCOPE.matcher(s).replaceFirst("").strip();
        s = SYNTHESIS_DEICTIC.matcher(s).replaceAll("").replaceAll("\\s+", " ").strip();
        s = s.replaceAll("[.,;?!]+$", "").strip();
        return s.length() > 80 ? s.substring(0, 80).strip() : s;
    }

    private static String extractQuizTopic(String raw) {
        if (raw == null || raw.isBlank()) return "";
        String s = raw.strip()
                .replaceAll("(?iu)^(?:hãy|hay|giúp tôi|giup toi|cho tôi|cho toi)?\\s*(?:tạo|tao|làm|lam|sinh|cho)?\\s*(?:một|mot)?\\s*(?:bài\\s*kiểm\\s*tra|bai\\s*kiem\\s*tra|bài\\s*trắc\\s*nghiệm|bai\\s*trac\\s*nghiem|quiz|kiểm\\s*tra\\s*kiến\\s*thức|kiem\\s*tra\\s*kien\\s*thuc|test\\s*nhanh)\\s*(?:nhanh|thực\\s*hành|thuc\\s*hanh|ôn\\s*tập|on\\s*tap)?\\s*(?:\\d+\\s*câu(?:\\s*hỏi)?)?\\s*(?:về|ve|chủ\\s*đề|chu\\s*de|môn|mon)?\\s*", "")
                .replaceAll("(?iu)\\s+(?:dựa\\s+trên|dua\\s+tren|từ|tu|trong|ở|o)\\s+(?:tài\\s*liệu|tai\\s*lieu|học\\s*liệu|hoc\\s*lieu|kho|EduRepo).*$", "")
                .replaceAll("(?iu)\\s+của\\s+tôi\\b.*$", "")
                .replaceAll("[.,;?!]+$", "")
                .strip();
        return s.length() > 80 ? s.substring(0, 80).strip() : s;
    }

    private static String extractCollectionName(String original) {
        Matcher qm = QUOTED_TITLE.matcher(original);
        if (qm.find()) {
            return qm.group(1).strip();
        }
        Matcher m = Pattern.compile("(?iu)(?:tạo\\s+bộ\\s+sưu\\s+tập|tao\\s+bo\\s+suu\\s+tap|vào\\s+bộ\\s+sưu\\s+tập|vao\\s+bo\\s+suu\\s+tap)\\s*(?:tên|ten|là|la|:)?\\s*([^,.;!?]{2,100})").matcher(original);
        if (m.find()) {
            String candidate = m.group(1)
                    .replaceAll("(?iu)\\s+(?:gồm|gom|từ|tu|với|voi|cho|các\\s+tài\\s+liệu|cac\\s+tai\\s+lieu).*$", "")
                    .strip();
            if (candidate.length() >= 2) {
                return candidate;
            }
        }
        return "";
    }

    private static List<Long> extractReferencedDocumentIds(String original, List<DocumentCardDto> prior) {
        Set<Long> ids = new LinkedHashSet<>();
        Matcher idm = Pattern.compile("(?iu)(?:#|tài\\s*liệu\\s*#?|tai\\s*lieu\\s*#?|id\\s*[:=]?\\s*)([1-9]\\d{0,7})\\b").matcher(original);
        while (idm.find() && ids.size() < 20) {
            try {
                ids.add(Long.parseLong(idm.group(1)));
            } catch (NumberFormatException ignored) {
            }
        }
        if (ids.isEmpty() && prior != null) {
            for (DocumentCardDto card : prior) {
                if (card != null && card.id() != null && card.id() > 0) {
                    ids.add(card.id());
                    if (ids.size() >= 20) break;
                }
            }
        }
        return List.copyOf(ids);
    }

    private static String extractUpdatedCareerGoal(String original) {
        Matcher qm = QUOTED_TITLE.matcher(original);
        if (qm.find()) {
            return qm.group(1).strip();
        }
        Matcher m = Pattern.compile("(?iu)(?:mục\\s+tiêu(?:\\s+nghề\\s+nghiệp|\\s+học)?|muc\\s+tieu(?:\\s+nghe\\s+nghiep|\\s+hoc)?)\\s*(?:là|la|thành|thanh|sang|:)?\\s*([^,.;!?\\n]{3,120})").matcher(original);
        if (m.find()) {
            String candidate = m.group(1)
                    .replaceAll("(?iu)\\s+(?:với|voi|và|va)?\\s*\\d+\\s*(?:giờ|gio|h).*$", "")
                    .strip();
            if (candidate.length() >= 3) {
                return candidate;
            }
        }
        return "";
    }

    private PlanningOutcome buildLearningProfilePlan(String taskId, String original, String folded, int maxTools) {
        TaskStep profileStep = new TaskStep("step_profile", AgentDeterministicTools.TOOL_GET_LEARNING_PROFILE,
                Map.of(), List.of(), 3_000L, false);
        Map<String, Object> recArgs = new LinkedHashMap<>();
        String topic = extractTopicAfterKeywords(original);
        if (!topic.isBlank()) {
            recArgs.put("topic", topic);
        }
        recArgs.put("limit", 5);
        TaskStep recStep = new TaskStep("step_recommend", AgentDeterministicTools.TOOL_RECOMMEND_DOCUMENTS,
                recArgs, List.of(), 4_000L, false);
        return PlanningOutcome.planned(new TaskPlan(taskId, ExecutionMode.MODE_4_MULTI_TOOL,
                List.of(profileStep, recStep), maxTools, 0, "PERSONALIZED_LEARNING_NEXT_STEP",
                "Parallel learning profile lookup + catalog recommendation"));
    }

    private PlanningOutcome buildMultiToolCatalogPlan(String taskId, String original, String folded, int maxTools) {
        int limit = 5;
        Matcher lm = TOP_N_PATTERN.matcher(folded);
        if (lm.find()) {
            try {
                limit = Math.max(1, Math.min(20, Integer.parseInt(lm.group(1))));
            } catch (NumberFormatException ignored) {}
        }

        String sortBy = "relevance";
        String chartMetric = "downloadCount";
        if (folded.contains("luot tai") || folded.contains("tai nhieu") || folded.contains("download")) {
            sortBy = "downloads";
            chartMetric = "downloadCount";
        } else if (folded.contains("danh gia") || folded.contains("rating") || folded.contains("sao")) {
            sortBy = "rating";
            chartMetric = "averageRating";
        } else if (folded.contains("luot xem") || folded.contains("xem nhieu") || folded.contains("view")) {
            sortBy = "views";
            chartMetric = "viewCount";
        } else if (folded.contains("moi nhat") || folded.contains("gan day") || folded.contains("newest")) {
            sortBy = "newest";
        }

        String keyword = extractCatalogTopic(original);
        boolean wantsStudyAdvice = folded.matches(".*(uu nhuoc|uu diem|nhuoc diem|hoc truoc|doc truoc|diem manh).*");
        boolean wantsBeginner = wantsStudyAdvice
                || folded.matches(".*\\b(nguoi moi|moi bat dau|co ban|nhap mon|tu dau|beginner)\\b.*");
        Map<String, Object> searchArgs = new LinkedHashMap<>();
        if (!keyword.isBlank()) searchArgs.put("keyword", truncate(keyword, 140));
        searchArgs.put("sortBy", sortBy);
        searchArgs.put("limit", limit);
        if (wantsBeginner && "relevance".equals(sortBy)) {
            searchArgs.put("level", "beginner");
        }

        List<TaskStep> steps = new ArrayList<>();
        steps.add(new TaskStep("step_search", AgentDeterministicTools.TOOL_SEARCH_DOCUMENTS,
                searchArgs, List.of(), 4_000L, false));

        boolean wantsCompare = folded.contains("so sanh") || folded.contains("bang so sanh") || folded.contains("compare");
        boolean wantsChart = folded.contains("bieu do") || folded.contains("ve bieu do") || folded.contains("chart")
                || folded.contains("truc quan");
        boolean wantsCsv = folded.contains("csv");
        boolean wantsJson = folded.contains("json");

        if (wantsCompare) {
            steps.add(new TaskStep("step_compare", AgentDeterministicTools.TOOL_COMPARE_DOCUMENTS,
                    Map.of("sourceStepId", "step_search", "columns", selectComparisonColumns(folded),
                            "studyAdvice", wantsStudyAdvice),
                    List.of("step_search"), 3_000L, false));
        }
        if (wantsChart) {
            String chartType = detectChartType(folded);
            String title = keyword.isBlank()
                    ? "Biểu đồ " + metricLabelVi(chartMetric) + " các tài liệu nổi bật"
                    : "Biểu đồ " + metricLabelVi(chartMetric) + " — " + keyword;
            steps.add(new TaskStep("step_chart", AgentDeterministicTools.TOOL_BUILD_CHART_DATA,
                    Map.of("sourceStepId", "step_search", "chartType", chartType, "metric", chartMetric, "title", truncate(title, 120)),
                    List.of("step_search"), 2_000L, true));
        }
        if (wantsCsv || wantsJson) {
            steps.add(new TaskStep("step_export", AgentDeterministicTools.TOOL_EXPORT_REPORT,
                    Map.of("sourceStepId", "step_search", "format", wantsCsv ? "csv" : "json"),
                    List.of("step_search"), 2_000L, true));
        }

        ExecutionMode mode = steps.size() >= 3 ? ExecutionMode.MODE_5_BOUNDED_AGENTIC : ExecutionMode.MODE_4_MULTI_TOOL;
        return PlanningOutcome.planned(new TaskPlan(taskId, mode, steps, maxTools, 0,
                "MULTI_TOOL_CATALOG_ANALYSIS", "Search documents then run compare/chart steps in parallel"));
    }

    private PlanningOutcome buildFollowUpVisualizationPlan(String taskId, String folded,
                                                           List<DocumentCardDto> prior, int maxTools) {
        String metric = folded.contains("luot xem") ? "viewCount"
                : folded.contains("danh gia") || folded.contains("sao") ? "averageRating" : "downloadCount";
        List<String> labels = new ArrayList<>();
        List<Double> values = new ArrayList<>();
        List<Long> docIds = new ArrayList<>();
        for (DocumentCardDto d : prior.stream().limit(10).toList()) {
            boolean chartRequested = folded.contains("bieu do") || folded.contains("chart") || folded.contains("ve ");
            if (chartRequested && (("viewCount".equals(metric) && d.viewCount() == null)
                    || ("averageRating".equals(metric) && d.averageRating() == null)
                    || ("downloadCount".equals(metric) && d.downloadCount() == null))) {
                return PlanningOutcome.clarify(taskId, "NO_STATISTICS", "Không có số liệu hiện hành để vẽ biểu đồ cho tài liệu này.");
            }
            labels.add(d.title() != null ? d.title() : ("Tài liệu #" + d.id()));
            double val = switch (metric) {
                case "viewCount" -> d.viewCount() != null ? d.viewCount().doubleValue() : 0.0;
                case "averageRating" -> d.averageRating() != null ? d.averageRating() : 0.0;
                default -> d.downloadCount() != null ? d.downloadCount().doubleValue() : 0.0;
            };
            values.add(val);
            if (d.id() != null) docIds.add(d.id());
        }

        List<TaskStep> steps = new ArrayList<>();
        boolean wantsChart = folded.contains("bieu do") || folded.contains("chart") || folded.contains("ve ");
        boolean wantsCompare = folded.contains("so sanh") || folded.contains("bang");
        if (wantsChart || !wantsCompare) {
            steps.add(new TaskStep("step_chart", AgentDeterministicTools.TOOL_BUILD_CHART_DATA,
                    Map.of(
                            "chartType", detectChartType(folded),
                            "metric", metric,
                            "title", "Biểu đồ " + metricLabelVi(metric) + " các tài liệu vừa tra cứu",
                            "labels", labels,
                            "values", values
                    ), List.of(), 2_000L, false));
        }
        if (wantsCompare && !docIds.isEmpty()) {
            steps.add(new TaskStep("step_compare", AgentDeterministicTools.TOOL_COMPARE_DOCUMENTS,
                    Map.of("documentIds", docIds, "columns", selectComparisonColumns(folded)),
                    List.of(), 3_000L, true));
        }
        if (steps.isEmpty()) {
            return PlanningOutcome.clarify(taskId, "FOLLOWUP_VISUALIZATION",
                    "Không tìm thấy mã tài liệu hợp lệ từ lượt trước để so sánh. Bạn vui lòng tìm kiếm tài liệu trước rồi yêu cầu so sánh nhé.");
        }
        ExecutionMode mode = steps.size() > 1 ? ExecutionMode.MODE_4_MULTI_TOOL : ExecutionMode.MODE_3_SINGLE_TOOL;
        return PlanningOutcome.planned(new TaskPlan(taskId, mode, steps, maxTools, 0,
                "FOLLOWUP_VISUALIZATION", "Visualize/compare verified documents from previous turn"));
    }

    private static boolean isExplicitInternetSearchRequest(String folded) {
        return folded.matches(".*\\b(tim(?:\\s+kiem)?|tra\\s+cuu)\\s+(?:tren\\s+)?(internet|mang|google|web)\\b.*")
                || folded.contains("search internet") || folded.contains("search the web")
                || folded.contains("web search");
    }

    private static boolean isDiagramRequest(String folded) {
        boolean asksDiagram = folded.contains("so do") || folded.contains("flowchart") || folded.contains("mermaid")
                || folded.contains("diagram");
        if (!asksDiagram) return false;
        return folded.contains("kiem duyet") || folded.contains("duyet tai lieu") || folded.contains("quy trinh")
                || folded.contains("rag") || folded.contains("agent") || folded.contains("submitter")
                || folded.contains("edurepo");
    }

    private static boolean isTimeBoundedStatsRequest(String folded) {
        boolean asksCount = folded.contains("bao nhieu") || folded.contains("thong ke")
                || folded.contains("tong so") || folded.contains("so luot");
        boolean asksMetric = folded.contains("luot tai") || folded.contains("luot xem") || folded.contains("download");
        boolean hasTimeWindow = HOUR_RANGE_PATTERN.matcher(folded).find()
                || folded.contains("hom nay") || folded.contains("hom qua")
                || folded.contains("tuan nay") || folded.contains("thang nay")
                || folded.contains("nam nay") || folded.contains("today") || folded.contains("yesterday");
        return asksCount && asksMetric && hasTimeWindow;
    }

    private static boolean isSubmissionDraftRequest(String folded) {
        return (folded.contains("ban nhap") && (folded.contains("nop tai lieu") || folded.contains("dang tai") || folded.contains("tai lieu")))
                || (folded.contains("nop tai lieu moi") && !folded.contains("quy trinh") && !folded.contains("huong dan") && !folded.contains("so do"));
    }

    private static boolean isCreateCollectionRequest(String original, String folded) {
        if (StudyActions.command(original)) return false;
        boolean mentionsCollection = folded.contains("bo suu tap") || folded.contains("collection");
        if (!mentionsCollection) return false;
        return folded.contains("tao bo suu tap") || folded.contains("luu ") || folded.contains("them ")
                || folded.contains("create collection");
    }

    private static boolean isBookmarkRequest(String folded) {
        boolean mentionsBookmark = folded.contains("yeu thich") || folded.contains("bookmark")
                || folded.contains("thu vien cua toi");
        if (!mentionsBookmark) return false;
        return folded.contains("luu ") || folded.contains("danh dau") || folded.contains("them ")
                || folded.contains("bookmark");
    }

    private static boolean isUpdateLearningPlanRequest(String original, String folded) {
        if (StudyActions.command(original)) return false;
        boolean hasUpdateVerb = folded.contains("cap nhat") || folded.contains("chinh sua")
                || folded.contains("thay doi") || folded.contains("doi ") || folded.contains("update ");
        if (!hasUpdateVerb) return false;
        return folded.contains("ke hoach hoc") || folded.contains("muc tieu")
                || folded.contains("quy thoi gian") || folded.contains("thoi gian hoc")
                || folded.contains("ho so hoc tap") || folded.matches(".*\\b\\d+\\s*(?:gio|h)\\s*(?:/|moi\\s*)?tuan\\b.*");
    }

    public static boolean isCreateStudyScheduleRequest(String folded) {
        if (folded == null || folded.isBlank()) return false;
        if (studyMonths(folded) > 0) return false;
        boolean asksSchedule = folded.matches(".*\\b(tao|luu|lap)\\s+lich\\s+hoc(?:\\s+tuan|\\s+hang\\s+tuan|\\s+tuan\\s+nay)\\b.*");
        return asksSchedule && !folded.contains("tai lieu") && !folded.contains("giao trinh");
    }

    private static boolean isPracticeQuizRequest(String folded) {
        if (folded == null || folded.isBlank()) return false;
        if (folded.contains("lo trinh") || folded.contains("bo suu tap") || folded.contains("yeu thich")) return false;
        return folded.matches(".*\\b(tao\\s+(?:bai\\s+)?(?:kiem\\s+tra|trac\\s+nghiem|quiz)|bai\\s+(?:kiem\\s+tra|trac\\s+nghiem)|kiem\\s+tra\\s+kien\\s+thuc|lam\\s+(?:bai\\s+)?quiz|quiz\\s+(?:nhanh|on\\s+tap|thuc\\s+hanh)|test\\s+nhanh)\\b.*");
    }

    private static boolean isMultiDocSynthesisRequest(String folded) {
        if (folded == null || folded.isBlank()) return false;
        if (studyMonths(folded) > 0) return false;
        String norm = folded.replaceAll("\\s+", " ");
        return MULTI_DOC_SYNTHESIS_INTENT.matcher(norm).find();
    }

    private static boolean isLearningProgressReviewRequest(String folded) {
        if (folded == null || folded.isBlank()) return false;
        String norm = folded.replaceAll("\\s+", " ");
        return LEARNING_PROGRESS_INTENT.matcher(norm).find();
    }

    private static boolean isLearningProfileRecommendationRequest(String folded) {
        boolean mentionsProfile = folded.contains("ho so hoc tap") || folded.contains("learning profile")
                || folded.contains("lo trinh cua toi");
        boolean asksNext = folded.contains("nen hoc") || folded.contains("tiep theo")
                || folded.contains("de xuat") || folded.contains("goi y") || folded.contains("xem ho so");
        boolean proactiveDaily = folded.matches(".*\\b(hom nay(?:\\s+toi|\\s+minh)?\\s+(?:nen\\s+)?hoc\\s+gi|hom nay\\s+on\\s+(?:tap\\s+)?gi|tiep\\s+tuc\\s+hoc\\s+hom\\s+nay|goi\\s+y\\s+hoc\\s+hom\\s+nay|nen\\s+on\\s+tap\\s+gi)\\b.*");
        return (mentionsProfile && asksNext) || proactiveDaily;
    }

    private static boolean isFollowUpChartOrCompare(String folded) {
        // Explicit new search requests ("Tìm 5 tài liệu ... so sánh chúng và vẽ biểu đồ") belong to multi-tool workflow
        boolean startsNewSearch = folded.contains("tim ") || folded.contains("top ") || folded.contains("liet ke")
                || TOP_N_PATTERN.matcher(folded).find();
        if (startsNewSearch) return false;
        boolean asksVizOrCompare = folded.contains("bieu do") || folded.contains("ve chart")
                || folded.contains("so sanh");
        boolean refersPrior = folded.contains("cua chung") || folded.contains("cac tai lieu do")
                || folded.contains("cac tai lieu nay") || folded.contains("vua tim")
                || folded.contains("vua roi") || folded.contains("o tren")
                || folded.matches(".*\\bchung\\b.*");
        return asksVizOrCompare && refersPrior;
    }

    private static boolean isMultiToolCatalogWorkflow(String folded) {
        boolean mentionsCatalog = folded.contains("tai lieu") || folded.contains("hoc lieu") || folded.contains("giao trinh");
        boolean asksCompareOrChart = folded.contains("bieu do") || folded.contains("chart")
                || (folded.contains("so sanh") && (TOP_N_PATTERN.matcher(folded).find() || folded.contains("tim") || folded.contains("top")
                || folded.contains("luot tai") || folded.contains("danh gia") || folded.contains("luot xem")));
        return mentionsCatalog && asksCompareOrChart;
    }

    private static List<String> selectComparisonColumns(String folded) {
        if (folded == null || folded.isBlank()) {
            return List.of("downloads", "rating");
        }
        boolean wantsFull = folded.contains("day du") || folded.contains("chi tiet")
                || folded.contains("tat ca") || folded.contains("toan bo")
                || folded.contains("full") || folded.contains("all columns");
        if (wantsFull) {
            return List.of("category", "downloads", "views", "rating", "publishedAt");
        }
        List<String> cols = new ArrayList<>();
        if (folded.contains("danh muc") || folded.contains("bo mon") || folded.contains("chuyen nganh")
                || folded.contains("khoa ") || folded.contains("mon hoc")) {
            cols.add("category");
        }
        if (folded.contains("tac gia") || folded.contains("author")) {
            cols.add("author");
        }
        if (folded.contains("luot tai") || folded.contains("tai nhieu") || folded.contains("pho bien")
                || folded.contains("download")) {
            cols.add("downloads");
        }
        if (folded.contains("luot xem") || folded.contains("xem nhieu") || folded.contains("view")) {
            cols.add("views");
        }
        if (folded.contains("danh gia") || folded.contains("rating") || folded.contains("sao")
                || folded.contains("chat luong") || folded.contains("tot nhat")) {
            cols.add("rating");
        }
        if (folded.contains("moi nhat") || folded.contains("xuat ban") || folded.contains("gan day")
                || folded.contains("ngay dang") || folded.contains("newest")) {
            cols.add("publishedAt");
        }
        if (cols.isEmpty()) {
            return List.of("downloads", "rating");
        }
        return cols;
    }

    private static String detectChartType(String folded) {
        if (folded.contains("tron") || folded.contains("pie")) return "pie";
        if (folded.contains("donut")) return "donut";
        if (folded.contains("duong") || folded.contains("line") || folded.contains("xu huong")) return "line";
        if (folded.contains("ngang") || folded.contains("horizontal")) return "horizontal_bar";
        return "bar";
    }

    private static String metricLabelVi(String metric) {
        return switch (metric) {
            case "viewCount" -> "lượt xem";
            case "averageRating" -> "điểm đánh giá";
            default -> "lượt tải";
        };
    }

    private static String extractCatalogTopic(String raw) {
        if (raw == null || raw.isBlank()) return "";
        // Strip leading command verbs and trailing compare/chart clauses
        String s = raw.strip()
                .replaceAll("(?iu)^(?:hãy|hay|giúp tôi|giup toi|cho tôi|cho toi)?\\s*(?:tìm|tim|chọn|chon|liệt kê|liet ke|top|xem)?\\s*(?:top\\s+)?\\d{0,2}\\s*(?:tài liệu|tai lieu|học liệu|hoc lieu|giáo trình|giao trinh)?\\s*(?:về|ve|chủ đề|chu de)?\\s*", "")
                .replaceAll("(?iu)(?:,\\s*|\\s+(?:và|va|rồi|roi|kèm|kem)\\s+|\\s+)(?:có lượt tải|co luot tai|được tải|duoc tai|có đánh giá|co danh gia|được đánh giá|duoc danh gia|có lượt xem|co luot xem|cao nhất|cao nhat|nhiều nhất|nhieu nhat|mới nhất|moi nhat|so sánh|so sanh|vẽ biểu đồ|ve bieu do|biểu đồ|bieu do|xuất csv|xuat csv|xuất json|xuat json).*$", "")
                .replaceAll("(?iu)\\s+(?:trong|ở|o|trên|tren|tại|tai)\\s+(?:kho(?:\\s+học\\s+liệu|\\s+tài\\s+liệu)?\\s*)?(?:EduRepo|hệ\\s+thống|he\\s+thong)\\b.*$", "")
                .replaceAll("[.,;?!]+$", "")
                .strip();
        if (s.length() > 80) s = s.substring(0, 80).strip();
        return s;
    }

    private static String extractTopicAfterKeywords(String raw) {
        Matcher m = Pattern.compile("(?iu)(?:về|ve|chủ đề|chu de|môn|mon)\\s+([\\p{L}\\p{N}\\s+#.-]{2,60}?)(?:[,?.!]|$)")
                .matcher(raw == null ? "" : raw);
        return m.find() ? m.group(1).strip() : "";
    }

    private static List<Double> extractNumbers(String text) {
        List<Double> nums = new ArrayList<>();
        Matcher m = STATS_NUMBERS.matcher(text == null ? "" : text);
        while (m.find() && nums.size() < 500) {
            try {
                nums.add(Double.parseDouble(m.group().replace(',', '.')));
            } catch (NumberFormatException ignored) {}
        }
        return nums;
    }

    private static int countOperators(String expr) {
        int count = 0;
        for (int i = 0; i < expr.length(); i++) {
            char c = expr.charAt(i);
            if (c == '+' || c == '-' || c == '*' || c == '/' || c == '×' || c == '÷' || c == '^' || c == '%') {
                if (i > 0) count++;
            }
        }
        return count;
    }

    private static String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max);
    }
}
