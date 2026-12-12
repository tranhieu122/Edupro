package com.hieu.edurepo.assistant.knowledge;

import com.hieu.edurepo.assistant.knowledge.KnowledgeModels.*;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentLinkedDeque;

/**
 * Real-time telemetry &amp; chart data builder for Intelligent Knowledge Agent 7.0 (§22).
 * Zero mock data: every metric and chart point is derived strictly from observed state.
 */
@Service
public class KnowledgeMetricsService {

    public record CoverageTrendPoint(String timestampUtc, double overallCoverage, int totalGaps, int resolvedGaps) {}

    private static final int MAX_TREND_POINTS = 90;
    private final Deque<CoverageTrendPoint> coverageTrend = new ConcurrentLinkedDeque<>();

    public void recordCoverageSnapshot(double overallCoverage, int totalGaps, int resolvedGaps) {
        coverageTrend.addFirst(new CoverageTrendPoint(Instant.now().toString(), overallCoverage, totalGaps, resolvedGaps));
        while (coverageTrend.size() > MAX_TREND_POINTS) coverageTrend.pollLast();
    }

    public List<CoverageTrendPoint> getCoverageTrend(int limit) {
        List<CoverageTrendPoint> list = new ArrayList<>(coverageTrend.stream().limit(Math.max(1, limit)).toList());
        Collections.reverse(list);
        return list;
    }

    public Map<String, Integer> countByPriority(Collection<KnowledgeGapRecord> gaps) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (PriorityTier t : PriorityTier.values()) out.put(t.name(), 0);
        for (KnowledgeGapRecord g : gaps) {
            if (g.status() != GapLifecycleStatus.RESOLVED && g.status() != GapLifecycleStatus.DISMISSED) {
                out.merge(g.priorityTier().name(), 1, Integer::sum);
            }
        }
        return out;
    }

    public Map<String, Integer> countByGapType(Collection<KnowledgeGapRecord> gaps) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (KnowledgeGapType t : KnowledgeGapType.values()) out.put(t.name(), 0);
        for (KnowledgeGapRecord g : gaps) {
            out.merge(g.gapType().name(), 1, Integer::sum);
        }
        return out;
    }

    /** Builds Domain × Topic heatmap matrix cells for Admin visualization (§22). */
    public List<Map<String, Object>> buildHeatmap(Collection<TopicCluster> topics) {
        List<Map<String, Object>> cells = new ArrayList<>();
        for (TopicCluster tc : topics) {
            Map<String, Object> cell = new LinkedHashMap<>();
            cell.put("domain", tc.domainName());
            cell.put("topic", tc.topicName());
            cell.put("coverage", tc.coverageScore());
            cell.put("demand", tc.demandScore());
            cell.put("gapScore", tc.gapScore());
            cell.put("level", tc.coverageLevel().name());
            cells.add(cell);
        }
        return cells;
    }
}
