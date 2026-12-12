package com.hieu.edurepo.assistant.knowledge;

import com.hieu.edurepo.assistant.knowledge.KnowledgeModels.*;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * Configurable governance policy for Intelligent Knowledge Agent 7.0 – Phase 05 (§6, §9, §10, §13, §17).
 *
 * <p>Manages configurable 6-factor Priority weights (default sum = 100), anti-spam rate caps per user/topic,
 * out-of-scope &amp; gibberish query filtering, strict no-auto-internet-search &amp; no-auto-publish guards,
 * and coverage/priority classification thresholds.</p>
 */
@Component
public class KnowledgeAgentPolicy {

    /** Configurable 6-factor Priority Weights (§10, default sum = 100). */
    public record PriorityWeights(
            double userDemand,        // 25
            double knowledgeDeficit,  // 25
            double affectedUsers,     // 15
            double existingQualityGap,// 15 (higher = existing doc quality is POORER -> higher need to supplement!)
            double growthTrend,       // 10
            double academicImportance // 10
    ) {
        public static PriorityWeights defaults() {
            return new PriorityWeights(25.0, 25.0, 15.0, 15.0, 10.0, 10.0);
        }
        public double total() {
            return userDemand + knowledgeDeficit + affectedUsers + existingQualityGap + growthTrend + academicImportance;
        }
    }

    private static final Set<String> OUT_OF_SCOPE_KEYWORDS = Set.of(
            "thoi tiet", "xo so", "ty so bong da", "gia vang", "chung khoan hom nay",
            "nau an", "tra sua", "xem boi", "tu vi", "phim chieu rap", "ca nhac", "weather", "lottery"
    );

    private volatile PriorityWeights priorityWeights = PriorityWeights.defaults();
    private volatile int maxCountedQueriesPerUserPerTopicPerHour = 3; // anti-spam cap (§9)
    private volatile double topicClusterCosineThreshold = 0.80;
    private volatile double fastGrowthThresholdPercent = 50.0;
    private volatile boolean allowAutoInternetSearch = false; // MUST stay false (§2, §17)
    private volatile boolean allowAutoPublishDocuments = false; // MUST stay false (§2, §17)

    public PriorityWeights getPriorityWeights() { return priorityWeights; }

    public void setPriorityWeights(PriorityWeights weights) {
        if (weights != null && weights.total() > 0.0) this.priorityWeights = weights;
    }

    public PriorityTier classifyPriority(double score) {
        if (score >= 90.0) return PriorityTier.CRITICAL;
        if (score >= 75.0) return PriorityTier.HIGH;
        if (score >= 50.0) return PriorityTier.MEDIUM;
        if (score >= 25.0) return PriorityTier.LOW;
        return PriorityTier.MONITORING;
    }

    public CoverageLevel classifyCoverage(double score, boolean hasEnoughEvidence) {
        if (!hasEnoughEvidence) return CoverageLevel.INSUFFICIENT_EVIDENCE;
        if (score >= 90.0) return CoverageLevel.WELL_COVERED;
        if (score >= 75.0) return CoverageLevel.GOOD_COVERAGE;
        if (score >= 50.0) return CoverageLevel.PARTIAL_COVERAGE;
        if (score >= 25.0) return CoverageLevel.LOW_COVERAGE;
        return CoverageLevel.KNOWLEDGE_GAP;
    }

    /** Filters out gibberish, too-short, or clearly non-academic out-of-scope queries (§4, §6). */
    public Optional<String> checkQueryValidity(String foldedQuery) {
        if (foldedQuery == null || foldedQuery.isBlank() || foldedQuery.length() < 6) {
            return Optional.of("UNCLEAR_OR_TOO_SHORT_QUERY");
        }
        String[] tokens = foldedQuery.split("[^a-z0-9]+");
        long meaningful = Arrays.stream(tokens).filter(t -> t.length() >= 2).count();
        if (meaningful < 2) {
            return Optional.of("UNCLEAR_SINGLE_TOKEN_QUERY");
        }
        for (String oos : OUT_OF_SCOPE_KEYWORDS) {
            if (foldedQuery.contains(oos)) {
                return Optional.of("OUT_OF_ACADEMIC_SCOPE");
            }
        }
        return Optional.empty();
    }

    public int getMaxCountedQueriesPerUserPerTopicPerHour() { return maxCountedQueriesPerUserPerTopicPerHour; }
    public void setMaxCountedQueriesPerUserPerTopicPerHour(int cap) { this.maxCountedQueriesPerUserPerTopicPerHour = Math.max(1, cap); }
    public double getTopicClusterCosineThreshold() { return topicClusterCosineThreshold; }
    public double getFastGrowthThresholdPercent() { return fastGrowthThresholdPercent; }
    public boolean isAllowAutoInternetSearch() { return allowAutoInternetSearch; }
    public boolean isAllowAutoPublishDocuments() { return allowAutoPublishDocuments; }
}
