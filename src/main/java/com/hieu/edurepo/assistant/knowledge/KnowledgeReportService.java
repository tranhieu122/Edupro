package com.hieu.edurepo.assistant.knowledge;

import com.hieu.edurepo.assistant.knowledge.KnowledgeModels.*;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * Morning Digest &amp; Exportable Knowledge Gap Report Service (§23).
 *
 * <p>Strictly separates verified factual catalog/demand data from AI-proposed recommendations
 * and never fabricates numbers, book titles, authors, or external links.</p>
 */
@Service
public class KnowledgeReportService {

    public Map<String, Object> buildMorningDigest(
            Collection<TopicCluster> topics,
            Collection<KnowledgeGapRecord> gaps,
            Collection<KnowledgeRecommendation> recommendations,
            Map<String, Double> domainCoverage,
            int demand7d,
            int demand30d
    ) {
        Instant cutoff24h = Instant.now().minus(24, ChronoUnit.HOURS);
        long new24h = gaps.stream().filter(g -> isAfter(g.createdAtUtc(), cutoff24h)).count();
        long resolvedCount = gaps.stream().filter(g -> g.status() == GapLifecycleStatus.RESOLVED).count();
        long retrievalGaps = gaps.stream().filter(g -> g.gapType() == KnowledgeGapType.RETRIEVAL_GAP).count();

        List<Map<String, Object>> criticalTopics = gaps.stream()
                .filter(g -> g.status() != GapLifecycleStatus.RESOLVED && g.status() != GapLifecycleStatus.DISMISSED)
                .sorted(Comparator.comparingDouble(KnowledgeGapRecord::priorityScore).reversed())
                .limit(10)
                .map(g -> Map.<String, Object>of(
                        "topicName", g.topicName(),
                        "domain", g.domainName(),
                        "gapType", g.gapType().name(),
                        "priorityScore", g.priorityScore(),
                        "priorityTier", g.priorityTier().name()))
                .toList();

        List<Map<String, Object>> topDemandTopics = topics.stream()
                .sorted(Comparator.comparingDouble(TopicCluster::demandScore).reversed())
                .limit(10)
                .map(t -> Map.<String, Object>of(
                        "topicName", t.topicName(),
                        "domain", t.domainName(),
                        "demandScore", t.demandScore(),
                        "questionCount", t.questionCount()))
                .toList();

        Map<String, Object> verifiedFacts = new LinkedHashMap<>();
        verifiedFacts.put("topicsAnalyzed", topics.size());
        verifiedFacts.put("newGapsLast24h", new24h);
        verifiedFacts.put("totalOpenGaps", gaps.stream().filter(g -> g.status() != GapLifecycleStatus.RESOLVED && g.status() != GapLifecycleStatus.DISMISSED).count());
        verifiedFacts.put("resolvedGapsCount", resolvedCount);
        verifiedFacts.put("retrievalTechnicalGapsCount", retrievalGaps);
        verifiedFacts.put("demandQueries7Days", demand7d);
        verifiedFacts.put("demandQueries30Days", demand30d);
        verifiedFacts.put("domainCoverage", domainCoverage);
        verifiedFacts.put("topDemandTopics", topDemandTopics);

        Map<String, Object> aiProposals = new LinkedHashMap<>();
        aiProposals.put("criticalGapTopics", criticalTopics);
        aiProposals.put("recommendedActions", recommendations.stream().limit(10).toList());

        Map<String, Object> digest = new LinkedHashMap<>();
        digest.put("generatedAtUtc", Instant.now().toString());
        digest.put("disclaimer", "Phân tách rõ: verifiedFacts = số liệu thực tế từ MySQL/RAG/người dùng; aiProposals = đề xuất bổ sung chờ Quản trị viên xem xét (không tự tải hay tự công bố).");
        digest.put("verifiedFacts", verifiedFacts);
        digest.put("aiProposals", aiProposals);
        return digest;
    }

    public String exportMarkdown(Map<String, Object> overview) {
        StringBuilder sb = new StringBuilder();
        sb.append("# Báo cáo Phát hiện Khoảng trống Kiến thức EduRepo (Agent 7.0 – Phase 05)\n\n");
        sb.append("- **Tổng số chủ đề phân tích:** ").append(overview.getOrDefault("totalTopics", 0)).append("\n");
        sb.append("- **Tổng khoảng trống kiến thức:** ").append(overview.getOrDefault("totalGaps", 0))
                .append(" (Nghiêm trọng: ").append(overview.getOrDefault("criticalGaps", 0))
                .append(" · Đã giải quyết: ").append(overview.getOrDefault("resolvedGaps", 0)).append(")\n");
        sb.append("- **Điểm độ bao phủ toàn kho:** ").append(overview.getOrDefault("overallCoverageScore", 0.0)).append("/100\n");
        sb.append("- **Tỷ lệ giải quyết Knowledge Gap:** ").append(overview.getOrDefault("resolutionRatePercent", 0.0)).append("%\n\n");

        sb.append("## Độ bao phủ theo chuyên ngành\n");
        if (overview.get("domainCoverage") instanceof Map<?, ?> dm) {
            dm.forEach((k, v) -> sb.append("- **").append(k).append(":** ").append(v).append("/100\n"));
        }
        sb.append("\n## Top chủ đề cần bổ sung\n");
        if (overview.get("topMissingTopics") instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof KnowledgeGapRecord g) {
                    sb.append("- **").append(g.topicName()).append("** (").append(g.domainName()).append(") — ")
                            .append(g.gapType()).append(" · Ưu tiên: ").append(g.priorityScore())
                            .append("/100 (").append(g.priorityTier()).append(")\n");
                }
            }
        }
        return sb.toString();
    }

    private static boolean isAfter(String iso, Instant cutoff) {
        if (iso == null || iso.isBlank()) return false;
        try { return Instant.parse(iso).isAfter(cutoff); } catch (Exception ex) { return false; }
    }
}
