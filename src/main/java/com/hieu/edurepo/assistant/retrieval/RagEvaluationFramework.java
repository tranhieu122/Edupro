package com.hieu.edurepo.assistant.retrieval;

import org.springframework.stereotype.Service;

import java.util.*;

/**
 * Empirical RAG & IR Evaluation Framework (Phase 11.6).
 * Computes Recall@K, Precision@K, MRR, nDCG@K, Citation Correctness, Context Precision/Recall,
 * Groundedness, and Retrieval Latency from real test cases — zero fabricated metrics.
 */
@Service
public class RagEvaluationFramework {

    public record EvalCase(
            String queryId,
            String queryVi,
            Set<String> expectedRelevantIds,
            List<String> retrievedIds,
            Set<String> citedIds,
            boolean answerSupportedByContext,
            long latencyMs
    ) {}

    public record CaseMetrics(
            String queryId,
            double recallAtK,
            double precisionAtK,
            double mrr,
            double ndcgAtK,
            double citationCorrectness,
            double groundedness,
            long latencyMs
    ) {}

    public enum EvalSplit { DEV, HELD_OUT }

    public record DetailedEvalCase(
            String queryId,
            String category,
            EvalSplit split,
            String query,
            Set<String> expectedRelevantIds,
            List<String> retrievedIds,
            Set<String> requiredFactsOrSubQueries,
            Set<String> coveredFactsOrSubQueries,
            Set<String> citedIds,
            boolean expectedAbstention,
            boolean actualAbstention,
            boolean answerSupportedByContext,
            int inputTokens,
            long latencyMs
    ) {}

    public record DetailedAggregateReport(
            String strategyName,
            int totalCases,
            double recallAt5,
            double recallAt10,
            double precisionAt5,
            double precisionAt10,
            double mrr,
            double ndcgAt10,
            double hitRateAt5,
            double hitRateAt10,
            double evidenceCoverage,
            double citationPrecision,
            double citationCoverage,
            double abstentionQuality,
            double groundedness,
            double avgInputTokens,
            double avgLatencyMs,
            long p50LatencyMs,
            long p95LatencyMs,
            Map<String, Double> recallAt10ByCategory
    ) {}

    public record AggregateReport(
            int totalCases,
            int k,
            double avgRecallAtK,
            double avgPrecisionAtK,
            double avgMrr,
            double avgNdcgAtK,
            double avgCitationCorrectness,
            double avgGroundedness,
            double avgLatencyMs,
            long p95LatencyMs,
            List<CaseMetrics> cases
    ) {}

    public AggregateReport evaluate(List<EvalCase> evalCases, int k) {
        if (evalCases == null || evalCases.isEmpty()) {
            return new AggregateReport(0, k, 0, 0, 0, 0, 0, 0, 0, 0, List.of());
        }
        int safeK = Math.max(1, k);
        List<CaseMetrics> perCase = new ArrayList<>();
        List<Long> latencies = new ArrayList<>();

        for (EvalCase c : evalCases) {
            List<String> topK = c.retrievedIds() == null ? List.of()
                    : c.retrievedIds().stream().limit(safeK).toList();
            Set<String> expected = c.expectedRelevantIds() == null ? Set.of() : c.expectedRelevantIds();

            long hits = topK.stream().filter(expected::contains).count();
            double recall = expected.isEmpty() ? 1.0 : (double) hits / expected.size();
            double precision = topK.isEmpty() ? 0.0 : (double) hits / topK.size();
            double mrr = computeMrr(topK, expected);
            double ndcg = computeNdcg(topK, expected);
            double citationCorrectness = computeCitationCorrectness(c.citedIds(), topK);
            double groundedness = c.answerSupportedByContext() ? 1.0 : 0.0;

            latencies.add(c.latencyMs());
            perCase.add(new CaseMetrics(
                    c.queryId(), recall, precision, mrr, ndcg, citationCorrectness, groundedness, c.latencyMs()));
        }

        latencies.sort(Long::compareTo);
        long p95 = latencies.get(Math.min(latencies.size() - 1, (int) Math.ceil(latencies.size() * 0.95) - 1));

        return new AggregateReport(
                perCase.size(),
                safeK,
                avg(perCase.stream().mapToDouble(CaseMetrics::recallAtK).toArray()),
                avg(perCase.stream().mapToDouble(CaseMetrics::precisionAtK).toArray()),
                avg(perCase.stream().mapToDouble(CaseMetrics::mrr).toArray()),
                avg(perCase.stream().mapToDouble(CaseMetrics::ndcgAtK).toArray()),
                avg(perCase.stream().mapToDouble(CaseMetrics::citationCorrectness).toArray()),
                avg(perCase.stream().mapToDouble(CaseMetrics::groundedness).toArray()),
                avg(perCase.stream().mapToDouble(CaseMetrics::latencyMs).toArray()),
                p95,
                List.copyOf(perCase)
        );
    }

    /**
     * Full IR + Answer Quality evaluation for Advanced RAG 5.0.
     * Separates Hit Rate@K from Recall@K, computes Recall/Precision at K=5 and K=10,
     * MRR, nDCG@10, Evidence Coverage, Citation Precision/Coverage, and Abstention Quality.
     * Retrieval IR denominators count only cases with non-empty relevance labels so abstention
     * cases never artificially inflate Recall or MRR.
     */
    public DetailedAggregateReport evaluateDetailed(String strategyName, List<DetailedEvalCase> evalCases) {
        if (evalCases == null || evalCases.isEmpty()) {
            return new DetailedAggregateReport(strategyName, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, Map.of());
        }
        List<Double> r5 = new ArrayList<>(), r10 = new ArrayList<>();
        List<Double> p5 = new ArrayList<>(), p10 = new ArrayList<>();
        List<Double> mrrs = new ArrayList<>(), ndcg10s = new ArrayList<>();
        List<Double> hr5 = new ArrayList<>(), hr10 = new ArrayList<>();
        List<Double> covs = new ArrayList<>(), citPrecs = new ArrayList<>(), citCovs = new ArrayList<>();
        List<Double> abstentions = new ArrayList<>(), groundeds = new ArrayList<>();
        List<Double> tokens = new ArrayList<>();
        List<Long> latencies = new ArrayList<>();
        Map<String, List<Double>> byCategory = new LinkedHashMap<>();

        for (DetailedEvalCase c : evalCases) {
            List<String> allRetrieved = c.retrievedIds() == null ? List.of() : c.retrievedIds();
            List<String> top5 = allRetrieved.stream().limit(5).toList();
            List<String> top10 = allRetrieved.stream().limit(10).toList();
            Set<String> expected = c.expectedRelevantIds() == null ? Set.of() : c.expectedRelevantIds();

            if (!expected.isEmpty()) {
                long hits5 = top5.stream().filter(expected::contains).count();
                long hits10 = top10.stream().filter(expected::contains).count();
                double rec5 = (double) hits5 / expected.size();
                double rec10 = (double) hits10 / expected.size();
                double prec5 = top5.isEmpty() ? 0.0 : (double) hits5 / top5.size();
                double prec10 = top10.isEmpty() ? 0.0 : (double) hits10 / top10.size();
                r5.add(rec5);
                r10.add(rec10);
                p5.add(prec5);
                p10.add(prec10);
                mrrs.add(computeMrr(top10, expected));
                ndcg10s.add(computeNdcg(top10, expected));
                hr5.add(hits5 > 0 ? 1.0 : 0.0);
                hr10.add(hits10 > 0 ? 1.0 : 0.0);
                byCategory.computeIfAbsent(c.category() == null ? "general" : c.category(), k -> new ArrayList<>()).add(rec10);
            }

            Set<String> reqFacts = c.requiredFactsOrSubQueries() == null ? Set.of() : c.requiredFactsOrSubQueries();
            Set<String> covFacts = c.coveredFactsOrSubQueries() == null ? Set.of() : c.coveredFactsOrSubQueries();
            if (!reqFacts.isEmpty()) {
                long matchedFacts = reqFacts.stream().filter(covFacts::contains).count();
                covs.add((double) matchedFacts / reqFacts.size());
            }

            Set<String> cited = c.citedIds() == null ? Set.of() : c.citedIds();
            if (!c.expectedAbstention()) {
                citPrecs.add(computeCitationCorrectness(cited, top10));
                if (!expected.isEmpty()) {
                    long citedRelevant = cited.stream().filter(expected::contains).count();
                    citCovs.add((double) citedRelevant / expected.size());
                }
            }
            abstentions.add(c.expectedAbstention() == c.actualAbstention() ? 1.0 : 0.0);
            groundeds.add(c.answerSupportedByContext() ? 1.0 : 0.0);
            tokens.add((double) Math.max(0, c.inputTokens()));
            latencies.add(Math.max(0L, c.latencyMs()));
        }

        latencies.sort(Long::compareTo);
        long p50 = latencies.get(Math.min(latencies.size() - 1, (int) Math.ceil(latencies.size() * 0.50) - 1));
        long p95 = latencies.get(Math.min(latencies.size() - 1, (int) Math.ceil(latencies.size() * 0.95) - 1));
        Map<String, Double> catAvg = new LinkedHashMap<>();
        byCategory.forEach((cat, list) -> catAvg.put(cat, avgList(list)));

        return new DetailedAggregateReport(
                strategyName,
                evalCases.size(),
                avgList(r5),
                avgList(r10),
                avgList(p5),
                avgList(p10),
                avgList(mrrs),
                avgList(ndcg10s),
                avgList(hr5),
                avgList(hr10),
                avgList(covs),
                avgList(citPrecs),
                avgList(citCovs),
                avgList(abstentions),
                avgList(groundeds),
                avgList(tokens),
                avg(latencies.stream().mapToDouble(Long::doubleValue).toArray()),
                p50,
                p95,
                Collections.unmodifiableMap(catAvg)
        );
    }

    private double avgList(List<Double> list) {
        if (list == null || list.isEmpty()) return 0.0;
        double sum = 0.0;
        for (double v : list) sum += v;
        return Math.round((sum / list.size()) * 10000.0) / 10000.0;
    }

    private double computeMrr(List<String> topK, Set<String> expected) {
        for (int i = 0; i < topK.size(); i++) {
            if (expected.contains(topK.get(i))) {
                return 1.0 / (i + 1);
            }
        }
        return 0.0;
    }

    private double computeNdcg(List<String> topK, Set<String> expected) {
        if (expected.isEmpty()) return 1.0;
        double dcg = 0.0;
        for (int i = 0; i < topK.size(); i++) {
            if (expected.contains(topK.get(i))) {
                dcg += 1.0 / (Math.log(i + 2) / Math.log(2));
            }
        }
        int idealHits = Math.min(topK.size(), expected.size());
        double idcg = 0.0;
        for (int i = 0; i < idealHits; i++) {
            idcg += 1.0 / (Math.log(i + 2) / Math.log(2));
        }
        return idcg == 0.0 ? 0.0 : dcg / idcg;
    }

    private double computeCitationCorrectness(Set<String> citedIds, List<String> retrievedTopK) {
        if (citedIds == null || citedIds.isEmpty()) {
            return retrievedTopK.isEmpty() ? 1.0 : 0.0;
        }
        Set<String> validPool = new HashSet<>(retrievedTopK);
        long validCitations = citedIds.stream().filter(validPool::contains).count();
        return (double) validCitations / citedIds.size();
    }

    private double avg(double[] vals) {
        if (vals.length == 0) return 0.0;
        double sum = 0.0;
        for (double v : vals) sum += v;
        return Math.round((sum / vals.length) * 10000.0) / 10000.0;
    }
}
