package com.hieu.edurepo.assistant.learning;

import com.hieu.edurepo.assistant.learning.AdaptiveLearningModels.*;
import com.hieu.edurepo.assistant.maintenance.ResourceHealthMonitor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Module 03 – Adaptive RAG Intelligence (EduRepo Agent 8.0 – Phase 08, §5).
 *
 * <p>Preserves EduRepo's baseline {@code 0.70 semantic / 0.30 keyword} hybrid RAG configuration
 * and hard {@code topK <= 10} chunk ceiling. Dynamically tunes per-request retrieval strategy
 * based on complexity, document type, language, evidence quality, historical performance, and
 * live resource limits. Enforces statistical minimum sample gates before system-wide adaptation
 * and supports instant rollback on quality regression.</p>
 */
@Service
public class AdaptiveRagService {

    public static final String BASELINE_VERSION_ID = "rag_strat_baseline_v1";
    private static final int MAX_OUTCOMES = 1_000;

    private final AdaptiveLearningPolicy policy;
    private final ResourceHealthMonitor resourceMonitor;

    private final ConcurrentHashMap<String, RagStrategyProfile> versions = new ConcurrentHashMap<>();
    private final AtomicReference<RagStrategyProfile> activeProfileRef = new AtomicReference<>();
    private final Deque<RagRetrievalOutcome> outcomeHistory = new ConcurrentLinkedDeque<>();

    @Autowired
    public AdaptiveRagService(
            AdaptiveLearningPolicy policy,
            @Autowired(required = false) ResourceHealthMonitor resourceMonitor
    ) {
        this.policy = policy;
        this.resourceMonitor = resourceMonitor;
        RagStrategyProfile baseline = new RagStrategyProfile(
                BASELINE_VERSION_ID,
                "EduRepo Hybrid Baseline (70/30)",
                6, 0.25, 0.30, 3_200, 0.70, 0.30,
                "AUTO", 1, "BASELINE", null, "system", Instant.now().toString());
        versions.put(baseline.strategyVersionId(), baseline);
        activeProfileRef.set(baseline);
    }

    /** Selects per-request Adaptive RAG parameters within hard safety &amp; resource bounds (§5). */
    public RagStrategySelection selectStrategy(RagStrategyRequest req) {
        RagStrategyProfile base = activeProfileRef.get();
        if (!policy.isEnabled() || !policy.isAdaptiveRagEnabled() || req == null) {
            return new RagStrategySelection(
                    base, clampTopK(base.topK()), base.semanticWeight(), base.keywordWeight(),
                    base.retrievalThreshold(), base.rerankingThreshold(), base.contextWindowTokens(),
                    false, 0, false, "Sử dụng cấu hình RAG chuẩn (Adaptive RAG đang tắt).");
        }

        boolean resourceConstrained = resourceMonitor != null && !resourceMonitor.isHeavyMaintenanceAllowed();
        int topK = base.topK();
        double semW = base.semanticWeight();
        double retThresh = base.retrievalThreshold();
        double rerankThresh = base.rerankingThreshold();
        int ctxTokens = base.contextWindowTokens();
        boolean decompose = false;
        int extraRounds = base.maxExtraRetrievalRounds();
        List<String> reasons = new ArrayList<>();

        QueryComplexity comp = req.complexity() == null ? QueryComplexity.MODERATE : req.complexity();
        switch (comp) {
            case SIMPLE -> {
                topK = Math.max(policy.getMinRagTopK(), Math.min(topK, 4));
                decompose = false;
                extraRounds = 0;
                reasons.add("Câu hỏi đơn giản: giảm Top-K=" + topK + " để tối ưu độ trễ");
            }
            case MODERATE -> {
                topK = Math.min(policy.getMaxRagTopK(), topK);
                decompose = false;
                reasons.add("Câu hỏi trung bình: dùng Hybrid RRF cân bằng");
            }
            case COMPLEX_MULTI_HOP -> {
                topK = Math.min(policy.getMaxRagTopK(), topK + 2);
                decompose = !resourceConstrained;
                extraRounds = resourceConstrained ? 0 : Math.min(2, extraRounds + 1);
                ctxTokens = Math.min(4_800, ctxTokens + 600);
                reasons.add("Câu hỏi phức tạp đa bước: bật Query Decomposition & tăng Top-K=" + topK);
            }
        }

        // Code / exact reference / Vietnamese technical acronym boost for BM25 keyword weight
        String docType = req.documentType() == null ? "" : req.documentType().strip().toUpperCase(Locale.ROOT);
        if (docType.contains("CODE") || docType.contains("EXAM") || docType.contains("SYLLABUS")) {
            semW = clampWeight(semW - 0.10);
            reasons.add("Tài liệu " + docType + ": tăng nhẹ trọng số từ khóa BM25");
        }
        String lang = req.languageCode() == null ? "vi" : req.languageCode().strip().toLowerCase(Locale.ROOT);
        if ("en".equals(lang)) {
            semW = clampWeight(semW + 0.05);
        }

        // Corrective retrieval adjustment if initial evidence was insufficient
        if (!req.evidenceSufficient() && req.previousEvidenceScore() > 0 && req.previousEvidenceScore() < 0.45 && !resourceConstrained) {
            topK = Math.min(policy.getMaxRagTopK(), topK + 2);
            retThresh = Math.max(0.15, retThresh - 0.05);
            extraRounds = Math.min(2, extraRounds + 1);
            reasons.add("Bằng chứng chưa đủ: mở rộng nhẹ ngưỡng truy xuất (Corrective RAG)");
        }

        // Hard resource safety cap for RTX 2050 4GB VRAM / 16GB RAM
        if (resourceConstrained) {
            topK = Math.min(topK, 5);
            ctxTokens = Math.min(ctxTokens, 2_400);
            decompose = false;
            extraRounds = 0;
            reasons.add("Tài nguyên hạn chế: hạ Top-K<=5 và tắt truy xuất bổ sung để bảo vệ chatbot");
        }

        topK = clampTopK(topK);
        semW = round2(clampWeight(semW));
        double kwW = round2(1.0 - semW);

        return new RagStrategySelection(
                base, topK, semW, kwW, round2(retThresh), round2(rerankThresh),
                ctxTokens, decompose, extraRounds, resourceConstrained, String.join("; ", reasons));
    }

    /** Records observed RAG retrieval performance for statistical evaluation &amp; regression checks. */
    public void recordRetrievalOutcome(RagRetrievalOutcome outcome) {
        if (outcome == null) return;
        outcomeHistory.addFirst(outcome);
        while (outcomeHistory.size() > MAX_OUTCOMES) outcomeHistory.pollLast();
    }

    /**
     * Proposes and activates a new versioned RAG strategy ONLY if:
     * 1. All parameters are strictly inside safe bounds (topK <= 10, weights within policy).
     * 2. Sufficient real observations exist (>= minSamplesBeforeAdaptation) unless explicitly forced by Admin.
     * Never mutates system-wide config from a single feedback event (§5)!
     */
    public Optional<RagStrategyProfile> adaptSystemStrategy(
            String strategyName,
            int requestedTopK,
            double requestedSemanticWeight,
            double requestedRetrievalThreshold,
            double requestedRerankThreshold,
            int requestedContextTokens,
            String queryDecompMode,
            int maxExtraRounds,
            String actor,
            boolean adminOverrideMinSamples
    ) {
        if (!adminOverrideMinSamples && outcomeHistory.size() < policy.getMinSamplesBeforeAdaptation()) {
            return Optional.empty(); // Refuse single-feedback global mutation!
        }
        int safeTopK = clampTopK(requestedTopK);
        double safeSem = round2(clampWeight(requestedSemanticWeight));
        double safeKw = round2(1.0 - safeSem);
        double safeRet = round2(Math.max(0.10, Math.min(0.80, requestedRetrievalThreshold)));
        double safeRerank = round2(Math.max(0.10, Math.min(0.85, requestedRerankThreshold)));
        int safeCtx = Math.max(1_200, Math.min(4_800, requestedContextTokens));
        int safeExtra = Math.max(0, Math.min(2, maxExtraRounds));

        RagStrategyProfile prev = activeProfileRef.get();
        String newId = "rag_strat_" + UUID.randomUUID().toString().substring(0, 8);
        RagStrategyProfile next = new RagStrategyProfile(
                newId,
                (strategyName == null || strategyName.isBlank()) ? "Adaptive RAG Candidate" : strategyName.strip(),
                safeTopK, safeRet, safeRerank, safeCtx, safeSem, safeKw,
                (queryDecompMode == null || queryDecompMode.isBlank()) ? "AUTO" : queryDecompMode.strip(),
                safeExtra, "ACTIVE", prev.strategyVersionId(),
                actor == null ? "system" : actor, Instant.now().toString());
        versions.put(newId, next);
        activeProfileRef.set(next);
        return Optional.of(next);
    }

    /**
     * Evaluates whether the active adapted RAG strategy regressed compared to baseline
     * (evidenceScore drop > 0.08 or citation accuracy drop > 0.05 over >= minSamplesBeforeAdaptation)
     * and automatically rolls back to parent/baseline when degraded (§5, §18 #12)!
     */
    public boolean evaluateAndRollbackIfRegressed(String actor) {
        RagStrategyProfile active = activeProfileRef.get();
        if (BASELINE_VERSION_ID.equals(active.strategyVersionId())) return false;

        List<RagRetrievalOutcome> activeOutcomes = outcomeHistory.stream()
                .filter(o -> active.strategyVersionId().equals(o.strategyVersionId())).toList();
        List<RagRetrievalOutcome> baselineOutcomes = outcomeHistory.stream()
                .filter(o -> BASELINE_VERSION_ID.equals(o.strategyVersionId())).toList();

        if (activeOutcomes.size() < policy.getMinSamplesBeforeAdaptation()) return false;

        double activeEv = activeOutcomes.stream().mapToDouble(RagRetrievalOutcome::evidenceScore).average().orElse(0.0);
        double activeCit = activeOutcomes.stream().filter(RagRetrievalOutcome::citationValid).count() / (double) activeOutcomes.size();

        double baseEv = baselineOutcomes.isEmpty() ? 0.70
                : baselineOutcomes.stream().mapToDouble(RagRetrievalOutcome::evidenceScore).average().orElse(0.70);
        double baseCit = baselineOutcomes.isEmpty() ? 0.90
                : baselineOutcomes.stream().filter(RagRetrievalOutcome::citationValid).count() / (double) baselineOutcomes.size();

        boolean degraded = (activeEv + 0.08 < baseEv) || (activeCit + 0.05 < baseCit);
        if (degraded) {
            rollbackToPrevious(actor == null ? "auto-regression-guard" : actor);
            return true;
        }
        return false;
    }

    /** Rolls back active Adaptive RAG profile to its parent version or baseline. */
    public RagStrategyProfile rollbackToPrevious(String actor) {
        RagStrategyProfile cur = activeProfileRef.get();
        if (BASELINE_VERSION_ID.equals(cur.strategyVersionId())) return cur;

        RagStrategyProfile rolledBackCur = new RagStrategyProfile(
                cur.strategyVersionId(), cur.strategyName(), cur.topK(), cur.retrievalThreshold(),
                cur.rerankingThreshold(), cur.contextWindowTokens(), cur.semanticWeight(), cur.keywordWeight(),
                cur.queryDecompositionMode(), cur.maxExtraRetrievalRounds(), "ROLLED_BACK",
                cur.parentVersionId(), cur.createdBy(), cur.createdAtUtc());
        versions.put(cur.strategyVersionId(), rolledBackCur);

        RagStrategyProfile target = (cur.parentVersionId() != null && versions.containsKey(cur.parentVersionId()))
                ? versions.get(cur.parentVersionId())
                : versions.get(BASELINE_VERSION_ID);
        activeProfileRef.set(target);
        return target;
    }

    public RagStrategyProfile getActiveProfile() { return activeProfileRef.get(); }
    public List<RagStrategyProfile> listVersions() { return new ArrayList<>(versions.values()); }

    public Map<String, Object> getPerformanceSummary() {
        Map<String, List<RagRetrievalOutcome>> grouped = new LinkedHashMap<>();
        for (RagRetrievalOutcome o : outcomeHistory) {
            grouped.computeIfAbsent(o.strategyVersionId(), k -> new ArrayList<>()).add(o);
        }
        List<Map<String, Object>> byStrategy = new ArrayList<>();
        for (var e : grouped.entrySet()) {
            List<RagRetrievalOutcome> list = e.getValue();
            double avgEv = round2(list.stream().mapToDouble(RagRetrievalOutcome::evidenceScore).average().orElse(0.0));
            double citRate = round2((list.stream().filter(RagRetrievalOutcome::citationValid).count() * 100.0) / list.size());
            double avgLat = round2(list.stream().mapToDouble(RagRetrievalOutcome::latencyMs).average().orElse(0.0));
            byStrategy.add(Map.of(
                    "strategyVersionId", e.getKey(),
                    "samples", list.size(),
                    "avgEvidenceScore", avgEv,
                    "citationAccuracyPercent", citRate,
                    "avgLatencyMs", avgLat));
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("activeStrategy", activeProfileRef.get());
        m.put("totalVersions", versions.size());
        m.put("totalObservations", outcomeHistory.size());
        m.put("strategyPerformance", byStrategy);
        return m;
    }

    private int clampTopK(int k) {
        return Math.max(policy.getMinRagTopK(), Math.min(Math.min(10, policy.getMaxRagTopK()), k));
    }

    private double clampWeight(double w) {
        return Math.max(policy.getMinSemanticWeight(), Math.min(policy.getMaxSemanticWeight(), w));
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
