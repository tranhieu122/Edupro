package com.hieu.edurepo.assistant.learning;

import com.hieu.edurepo.assistant.agent.AgentDeterministicTools;
import com.hieu.edurepo.assistant.governance.GlobalExecutionContext;
import com.hieu.edurepo.assistant.learning.AdaptiveLearningModels.*;
import com.hieu.edurepo.assistant.security.agent.AgentSecurityPolicy;
import com.hieu.edurepo.assistant.security.agent.SecurityAgentService;
import com.hieu.edurepo.assistant.security.agent.SecurityDecision.*;
import com.hieu.edurepo.enums.RoleName;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Module 05 – Intelligent Tool Selection (EduRepo Agent 8.0 – Phase 08, §7).
 *
 * <p>Tracks per-tool success/failure rate, execution latency, resource cost, and loop frequency.
 * Ranks candidate tools by intent suitability and empirical reliability, avoids unnecessary tool
 * calls, detects call loops, switches to approved fallback tools on repeated failures, respects
 * {@link GlobalExecutionContext} budgets, and ALWAYS enforces RBAC via {@link SecurityAgentService}
 * at execution time.</p>
 */
@Service
public class IntelligentToolSelectionService {

    private static final Map<String, List<String>> INTENT_TOOL_CHAINS = Map.of(
            "SEARCH_DOCUMENT", List.of(AgentDeterministicTools.TOOL_SEARCH_DOCUMENTS, AgentDeterministicTools.TOOL_RECOMMEND_DOCUMENTS),
            "RAG_QA", List.of(AgentDeterministicTools.TOOL_RETRIEVE_DOCUMENT_CHUNKS, AgentDeterministicTools.TOOL_SEARCH_DOCUMENTS),
            "COMPARE_DOCUMENTS", List.of(AgentDeterministicTools.TOOL_COMPARE_DOCUMENTS, AgentDeterministicTools.TOOL_GET_DOCUMENT_DETAILS),
            "STATISTICS", List.of(AgentDeterministicTools.TOOL_GET_DOCUMENT_STATISTICS, AgentDeterministicTools.TOOL_BUILD_CHART_DATA),
            "CALCULATE", List.of(AgentDeterministicTools.TOOL_CALCULATE_EXPRESSION),
            "DIAGRAM", List.of(AgentDeterministicTools.TOOL_BUILD_DIAGRAM_TEMPLATE),
            "LEARNING_PROFILE", List.of(AgentDeterministicTools.TOOL_GET_LEARNING_PROFILE),
            "EXPORT_REPORT", List.of(AgentDeterministicTools.TOOL_EXPORT_REPORT)
    );

    private static final Set<String> NO_TOOL_INTENTS = Set.of("GREETING", "SMALL_TALK", "CHIT_CHAT", "THANKS");

    private final AdaptiveLearningPolicy policy;
    private final SecurityAgentService securityAgent;
    private final AgentSecurityPolicy securityPolicy;

    private final ConcurrentHashMap<String, ToolMetricSnapshot> metricsByTool = new ConcurrentHashMap<>();

    @Autowired
    public IntelligentToolSelectionService(
            AdaptiveLearningPolicy policy,
            @Autowired(required = false) SecurityAgentService securityAgent,
            @Autowired(required = false) AgentSecurityPolicy securityPolicy
    ) {
        this.policy = policy;
        this.securityAgent = securityAgent;
        this.securityPolicy = securityPolicy;
    }

    /** Records an actual tool execution outcome to continuously calibrate tool rankings. */
    public ToolMetricSnapshot recordToolExecution(
            String toolId, boolean succeeded, long durationMs, double resourceCost, String errorCode) {
        if (toolId == null || toolId.isBlank()) {
            throw new IllegalArgumentException("toolId không được rỗng.");
        }
        String key = toolId.strip().toLowerCase(Locale.ROOT);
        String now = Instant.now().toString();
        return metricsByTool.compute(key, (k, cur) -> {
            long total = (cur == null ? 0L : cur.totalCalls()) + 1L;
            long ok = (cur == null ? 0L : cur.successCalls()) + (succeeded ? 1L : 0L);
            long fail = (cur == null ? 0L : cur.failureCalls()) + (succeeded ? 0L : 1L);
            double prevAvgDur = cur == null ? 0.0 : cur.avgDurationMs();
            double avgDur = ((prevAvgDur * (total - 1)) + Math.max(0L, durationMs)) / total;
            double prevAvgCost = cur == null ? 0.1 : cur.avgResourceCost();
            double avgCost = ((prevAvgCost * (total - 1)) + Math.max(0.0, resourceCost)) / total;
            return new ToolMetricSnapshot(
                    key, total, ok, fail,
                    round4((double) ok / total),
                    round4((double) fail / total),
                    round2(avgDur), round4(avgCost),
                    cur == null ? 0 : cur.loopDetections(),
                    succeeded ? (cur == null ? null : cur.lastErrorCode()) : errorCode,
                    now);
        });
    }

    /**
     * Selects the best authorized tool for an intent, detecting call loops, avoiding unnecessary calls,
     * checking {@link GlobalExecutionContext} budgets, enforcing RBAC via {@link SecurityAgentService},
     * and switching to a healthier fallback tool when primary tool fails continuously (§7, §18 #5).
     */
    public ToolSelectionRecommendation recommendTool(
            String intent,
            List<String> recentToolsInTurn,
            AgentIdentity agent,
            long actorId,
            Set<RoleName> actorRoles,
            String requestId
    ) {
        String normIntent = intent == null ? "" : intent.strip().toUpperCase(Locale.ROOT);

        // 1. Avoid unnecessary tool calls on greetings/small-talk
        if (NO_TOOL_INTENTS.contains(normIntent)) {
            return new ToolSelectionRecommendation(true, true, false, null, null, 0, 1.0,
                    "Ý định " + normIntent + " không cần gọi công cụ.");
        }

        // 2. Enforce GlobalExecutionContext tool-call budget (§7, §17)
        GlobalExecutionContext gctx = GlobalExecutionContext.current();
        if (gctx != null && (gctx.isExpiredOrCancelled() || gctx.toolCallCount() >= gctx.budget().maxToolCalls())) {
            return new ToolSelectionRecommendation(false, true, false, null, null, 0, 0.0,
                    "Đã đạt giới hạn ngân sách gọi công cụ hoặc vượt thời gian xử lý.");
        }

        List<String> candidates = INTENT_TOOL_CHAINS.getOrDefault(normIntent, List.of());
        if (candidates.isEmpty()) {
            return new ToolSelectionRecommendation(true, true, false, null, null, 0, 0.5,
                    "Không có công cụ định sẵn cho ý định " + normIntent + " — trả lời trực tiếp bằng ngữ cảnh hợp lệ.");
        }

        // 3. Detect tool-calling loop in current turn (§7)
        if (recentToolsInTurn != null && !recentToolsInTurn.isEmpty()) {
            Map<String, Integer> freq = new HashMap<>();
            for (String t : recentToolsInTurn) {
                int c = freq.merge(t.toLowerCase(Locale.ROOT), 1, Integer::sum);
                if (c >= policy.getMaxToolLoopCount()) {
                    recordLoopDetection(t.toLowerCase(Locale.ROOT));
                    return new ToolSelectionRecommendation(false, true, true, null, null, 0, 0.0,
                            "Phát hiện vòng lặp gọi công cụ " + t + " (" + c + " lần liên tiếp) — dừng thực thi an toàn.");
                }
            }
        }

        // 4. Filter strictly by RBAC & SecurityAgent authorization at execution layer (§7, §17)
        List<String> authorized = new ArrayList<>();
        for (String toolId : candidates) {
            if (isAuthorizedTool(toolId, agent, actorId, actorRoles, requestId)) {
                authorized.add(toolId);
            }
        }
        if (authorized.isEmpty()) {
            return new ToolSelectionRecommendation(false, true, false, null, null, 0, 0.0,
                    "Tất cả công cụ phù hợp với " + normIntent + " đều bị từ chối bởi chính sách RBAC/Security Agent.");
        }

        // 5. Rank authorized tools by empirical stability (successRate), speed, and resource cost
        authorized.sort(Comparator.comparingDouble(this::computeSuitabilityScore).reversed());
        String primary = authorized.get(0);
        String fallback = authorized.size() > 1 ? authorized.get(1) : null;
        double primaryScore = computeSuitabilityScore(primary);

        // If primary tool has high recent failure rate (>60% with >=3 calls) and fallback exists, prefer fallback!
        ToolMetricSnapshot pm = metricsByTool.get(primary.toLowerCase(Locale.ROOT));
        if (pm != null && pm.totalCalls() >= 3 && pm.failureRate() >= 0.60 && fallback != null) {
            String tmp = primary;
            primary = fallback;
            fallback = tmp;
            primaryScore = computeSuitabilityScore(primary);
            return new ToolSelectionRecommendation(true, false, false, primary, fallback,
                    policy.getMaxToolRetries(), round4(primaryScore),
                    "Công cụ chính có tỷ lệ lỗi cao — tự động chuyển sang phương án thay thế ổn định hơn: " + primary);
        }

        return new ToolSelectionRecommendation(true, false, false, primary, fallback,
                policy.getMaxToolRetries(), round4(primaryScore),
                "Chọn công cụ tối ưu " + primary + " theo độ ổn định lịch sử (score=" + round4(primaryScore) + ").");
    }

    /** Direct RBAC verification helper usable by any caller before executing a specific toolId (§7). */
    public boolean isAuthorizedTool(
            String toolId, AgentIdentity agent, long actorId, Set<RoleName> actorRoles, String requestId) {
        if (toolId == null || toolId.isBlank() || actorRoles == null || actorRoles.isEmpty()) return false;
        if (securityPolicy != null) {
            var polOpt = securityPolicy.findToolPolicy(toolId);
            if (polOpt.isEmpty()) return false;
            var pol = polOpt.get();
            if (pol.permissionLevel() == ToolPermissionLevel.FORBIDDEN) return false;
            if (!pol.allowedRoles().isEmpty() && Collections.disjoint(actorRoles, pol.allowedRoles())) return false;
        }
        if (securityAgent != null) {
            SecurityEvaluation eval = securityAgent.validateToolCall(
                    requestId == null ? "tool_sel" : requestId,
                    agent == null ? AgentIdentity.TOOL_AGENT : agent,
                    actorId, actorRoles, toolId, Map.of(), null);
            return eval.action() == DecisionAction.ALLOW;
        }
        return true;
    }

    private double computeSuitabilityScore(String toolId) {
        ToolMetricSnapshot m = metricsByTool.get(toolId.toLowerCase(Locale.ROOT));
        if (m == null || m.totalCalls() == 0) return 0.75; // Optimistic neutral prior for untried approved tools
        double speedScore = Math.max(0.0, 1.0 - (m.avgDurationMs() / 5_000.0));
        double costScore = Math.max(0.0, 1.0 - Math.min(1.0, m.avgResourceCost()));
        double loopPenalty = Math.min(0.40, m.loopDetections() * 0.10);
        return Math.max(0.0, (0.65 * m.successRate() + 0.20 * speedScore + 0.15 * costScore) - loopPenalty);
    }

    private void recordLoopDetection(String key) {
        metricsByTool.compute(key, (k, cur) -> {
            if (cur == null) {
                return new ToolMetricSnapshot(key, 0, 0, 0, 0, 0, 0, 0.1, 1, "LOOP_DETECTED", Instant.now().toString());
            }
            return new ToolMetricSnapshot(
                    cur.toolId(), cur.totalCalls(), cur.successCalls(), cur.failureCalls(),
                    cur.successRate(), cur.failureRate(), cur.avgDurationMs(), cur.avgResourceCost(),
                    cur.loopDetections() + 1, "LOOP_DETECTED", Instant.now().toString());
        });
    }

    public List<ToolMetricSnapshot> listAllMetrics() {
        return metricsByTool.values().stream()
                .sorted(Comparator.comparingLong(ToolMetricSnapshot::totalCalls).reversed())
                .toList();
    }

    public Map<String, Object> getSummaryMetrics() {
        long calls = 0, ok = 0, fail = 0;
        int loops = 0;
        for (ToolMetricSnapshot m : metricsByTool.values()) {
            calls += m.totalCalls();
            ok += m.successCalls();
            fail += m.failureCalls();
            loops += m.loopDetections();
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("trackedTools", metricsByTool.size());
        out.put("totalCalls", calls);
        out.put("successRatePercent", calls == 0 ? 100.0 : round2((ok * 100.0) / calls));
        out.put("failureCalls", fail);
        out.put("loopDetections", loops);
        out.put("tools", listAllMetrics());
        return out;
    }

    private static double round2(double v) { return Math.round(v * 100.0) / 100.0; }
    private static double round4(double v) { return Math.round(v * 10000.0) / 10000.0; }
}
