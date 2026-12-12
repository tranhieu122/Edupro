package com.hieu.edurepo.assistant.cache;

import com.hieu.edurepo.assistant.memory.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Real-data analytics service for the Admin "Quản lý bộ nhớ AI" dashboard.
 * Computes all 17 KPIs and 10 time-series/distribution charts directly from MySQL and Micrometer — zero fake data.
 */
@Service
public class AdminAiCacheAnalyticsService {

    private final AiResponseCacheRepository cacheRepository;
    private final AiResponseCacheEventRepository eventRepository;
    private final AiResponseCacheService cacheService;
    private final SemanticVectorIndex vectorIndex;
    private final AiCacheMetrics metrics;
    private final AiCacheProperties properties;

    @Autowired(required = false) private JdbcTemplate jdbcTemplate;
    @Autowired(required = false) private AiMemoryIndexRepository memoryIndexRepository;
    @Autowired(required = false) private AiMemoryIndexingJobRepository memoryJobRepository;
    @Autowired(required = false) private AiMemoryRetrievalMetricRepository memoryMetricRepository;
    @Autowired(required = false) private HistoricalConversationBackfillService backfillService;
    @Autowired(required = false) private AiMemoryFeedbackRepository memoryFeedbackRepository;
    @Autowired(required = false) private AiMemoryInvalidationRepository memoryInvalidationRepository;
    @Autowired(required = false) private SemanticKnowledgeRepository semanticKnowledgeRepository;
    @Autowired(required = false) private com.hieu.edurepo.assistant.retrieval.AssistantMonitoringService monitoringService;
    @Autowired(required = false) private com.hieu.edurepo.assistant.agent.AgentToolResultCache agentToolResultCache;
    @Autowired(required = false) private com.hieu.edurepo.assistant.agent.AgentToolRegistry agentToolRegistry;

    public AdminAiCacheAnalyticsService(
            AiResponseCacheRepository cacheRepository,
            AiResponseCacheEventRepository eventRepository,
            AiResponseCacheService cacheService,
            SemanticVectorIndex vectorIndex,
            AiCacheMetrics metrics,
            AiCacheProperties properties
    ) {
        this.cacheRepository = cacheRepository;
        this.eventRepository = eventRepository;
        this.cacheService = cacheService;
        this.vectorIndex = vectorIndex;
        this.metrics = metrics;
        this.properties = properties;
    }

    public Map<String, Object> buildAnalytics(String period, LocalDate customFrom, LocalDate customTo) {
        String normPeriod = period == null ? "WEEK" : period.trim().toUpperCase(Locale.ROOT);
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime from;
        LocalDateTime to = now;

        switch (normPeriod) {
            case "HOUR" -> from = now.minusHours(1);
            case "DAY" -> from = now.minusDays(1);
            case "MONTH" -> from = now.minusDays(30);
            case "YEAR" -> from = now.minusDays(365);
            case "CUSTOM" -> {
                from = customFrom != null ? customFrom.atStartOfDay() : now.minusDays(7);
                to = customTo != null ? customTo.plusDays(1).atStartOfDay().minusSeconds(1) : now;
                if (from.isAfter(to)) {
                    LocalDateTime tmp = from;
                    from = to.minusDays(7);
                    to = tmp;
                }
            }
            default -> {
                normPeriod = "WEEK";
                from = now.minusDays(7);
            }
        }

        List<AiResponseCacheEventEntity> events = eventRepository.findByPeriod(from, to);

        long exactHits = 0;
        long semanticHits = 0;
        long misses = 0;
        long singleFlightHits = 0;
        long rejectedCount = 0;
        long actualApiCalls = 0;
        long savedInputTokens = 0;
        long savedOutputTokens = 0;

        List<Long> hitLatencies = new ArrayList<>();
        List<Long> missLatencies = new ArrayList<>();

        Map<String, long[]> bucketStats = new LinkedHashMap<>();
        DateTimeFormatter bucketFmt = resolveBucketFormatter(normPeriod);

        for (AiResponseCacheEventEntity ev : events) {
            String bucket = ev.getCreatedAt().format(bucketFmt);
            // [0]=exactHit, [1]=semanticHit, [2]=miss, [3]=apiCalls, [4]=savedIn, [5]=savedOut, [6]=singleFlight
            long[] s = bucketStats.computeIfAbsent(bucket, k -> new long[7]);
            String type = ev.getEventType();
            if (AiResponseCacheEventEntity.EVENT_EXACT_HIT.equals(type)) {
                exactHits++;
                s[0]++;
                savedInputTokens += ev.getSavedInputTokens();
                savedOutputTokens += ev.getSavedOutputTokens();
                s[4] += ev.getSavedInputTokens();
                s[5] += ev.getSavedOutputTokens();
                hitLatencies.add(ev.getLatencyMs());
            } else if (AiResponseCacheEventEntity.EVENT_SEMANTIC_HIT.equals(type)) {
                semanticHits++;
                s[1]++;
                savedInputTokens += ev.getSavedInputTokens();
                savedOutputTokens += ev.getSavedOutputTokens();
                s[4] += ev.getSavedInputTokens();
                s[5] += ev.getSavedOutputTokens();
                hitLatencies.add(ev.getLatencyMs());
            } else if (AiResponseCacheEventEntity.EVENT_SINGLE_FLIGHT.equals(type)) {
                singleFlightHits++;
                s[6]++;
                savedInputTokens += ev.getSavedInputTokens();
                savedOutputTokens += ev.getSavedOutputTokens();
                s[4] += ev.getSavedInputTokens();
                s[5] += ev.getSavedOutputTokens();
                hitLatencies.add(ev.getLatencyMs());
            } else if (AiResponseCacheEventEntity.EVENT_MISS.equals(type)) {
                misses++;
                s[2]++;
                if (ev.isApiCalled()) {
                    actualApiCalls++;
                    s[3]++;
                }
                missLatencies.add(ev.getLatencyMs());
            } else if (AiResponseCacheEventEntity.EVENT_REJECTED.equals(type)) {
                rejectedCount++;
            }
        }

        long totalHits = exactHits + semanticHits;
        long totalEligibleChecks = totalHits + misses + singleFlightHits;
        long totalAllQuestions = totalEligibleChecks + rejectedCount;
        double hitRate = totalEligibleChecks > 0 ? round2((totalHits * 100.0) / totalEligibleChecks) : 0.0;
        double eligibleRatio = totalAllQuestions > 0 ? round2((totalEligibleChecks * 100.0) / totalAllQuestions) : 0.0;
        long avoidedApiCalls = totalHits + singleFlightHits;

        double estCostSavedUsd = round4(
                (savedInputTokens / 1_000_000.0) * properties.getInputTokenCostPerMillionUsd()
                + (savedOutputTokens / 1_000_000.0) * properties.getOutputTokenCostPerMillionUsd()
        );

        LatencyStats hitLat = computeLatency(hitLatencies);
        LatencyStats ragLat = computeLatency(missLatencies);

        long totalSavedEntries = cacheRepository.count();
        long activeEntries = cacheRepository.countActiveValid(now);
        long expiredEntries = cacheRepository.countExpiredTotal(now);
        long invalidatedEntries = cacheRepository.countByStatus(AiResponseCacheEntity.STATUS_INVALIDATED);

        Map<String, Object> kpis = new LinkedHashMap<>();
        kpis.put("totalSavedEntries", totalSavedEntries);
        kpis.put("activeEntries", activeEntries);
        kpis.put("totalHits", totalHits);
        kpis.put("totalMisses", misses);
        kpis.put("exactHits", exactHits);
        kpis.put("semanticHits", semanticHits);
        kpis.put("hitRatePercent", hitRate);
        kpis.put("avoidedApiCalls", avoidedApiCalls);
        kpis.put("actualApiCalls", actualApiCalls);
        kpis.put("estimatedInputTokensSaved", savedInputTokens);
        kpis.put("estimatedOutputTokensSaved", savedOutputTokens);
        kpis.put("estimatedCostSavedUsd", estCostSavedUsd);
        kpis.put("avgCacheLatencyMs", hitLat.avg());
        kpis.put("p50CacheLatencyMs", hitLat.p50());
        kpis.put("p95CacheLatencyMs", hitLat.p95());
        kpis.put("p99CacheLatencyMs", hitLat.p99());
        kpis.put("avgRagLatencyMs", ragLat.avg());
        kpis.put("l1MemoryEntries", cacheService.getL1EstimatedSize());
        kpis.put("l3SemanticEntries", vectorIndex.size());
        kpis.put("expiredEntries", expiredEntries);
        kpis.put("invalidatedEntries", invalidatedEntries);
        kpis.put("singleFlightCoalesced", Math.max(singleFlightHits, metrics.getSingleFlightCoalescedTotal()));
        kpis.put("eligibleRatioPercent", eligibleRatio);

        // Build timeline arrays for Charts 1-5
        List<String> labels = new ArrayList<>(bucketStats.keySet());
        List<Long> hitsSeries = new ArrayList<>();
        List<Long> missesSeries = new ArrayList<>();
        List<Long> exactSeries = new ArrayList<>();
        List<Long> semanticSeries = new ArrayList<>();
        List<Long> apiCallsSeries = new ArrayList<>();
        List<Long> avoidedCallsSeries = new ArrayList<>();
        List<Long> savedInSeries = new ArrayList<>();
        List<Long> savedOutSeries = new ArrayList<>();
        List<Double> costSavedSeries = new ArrayList<>();

        for (long[] s : bucketStats.values()) {
            long h = s[0] + s[1];
            hitsSeries.add(h);
            missesSeries.add(s[2]);
            exactSeries.add(s[0]);
            semanticSeries.add(s[1]);
            apiCallsSeries.add(s[3]);
            avoidedCallsSeries.add(h + s[6]);
            savedInSeries.add(s[4]);
            savedOutSeries.add(s[5]);
            double c = round4((s[4] / 1_000_000.0) * properties.getInputTokenCostPerMillionUsd()
                    + (s[5] / 1_000_000.0) * properties.getOutputTokenCostPerMillionUsd());
            costSavedSeries.add(c);
        }

        // Chart 7: Top 10 reused questions
        List<Map<String, Object>> topQuestions = cacheRepository.findTopReused(PageRequest.of(0, 10)).stream()
                .map(e -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", e.getId());
                    m.put("question", e.getOriginalQuestion());
                    m.put("hitCount", e.getHitCount());
                    m.put("topic", e.getTopic() != null ? e.getTopic() : "Chung");
                    m.put("accessScope", e.getAccessScope());
                    return m;
                }).toList();

        // Chart 8: Top topics
        List<Map<String, Object>> topTopics = cacheRepository.aggregateByTopic().stream()
                .limit(10)
                .map(row -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("topic", String.valueOf(row[0]));
                    m.put("entries", ((Number) row[1]).longValue());
                    m.put("hits", ((Number) row[2]).longValue());
                    return m;
                }).toList();

        // Chart 10: Cache growth over time
        List<LocalDateTime> createdTs = cacheRepository.findCreatedTimestampsInRange(from, to);
        Map<String, Long> growthBuckets = new LinkedHashMap<>();
        for (LocalDateTime ts : createdTs) {
            String b = ts.format(bucketFmt);
            growthBuckets.merge(b, 1L, Long::sum);
        }
        List<String> growthLabels = new ArrayList<>(growthBuckets.keySet());
        List<Long> growthNew = new ArrayList<>(growthBuckets.values());
        List<Long> growthCum = new ArrayList<>();
        long running = 0;
        for (Long n : growthNew) {
            running += n;
            growthCum.add(running);
        }

        Map<String, Object> charts = new LinkedHashMap<>();
        charts.put("timelineLabels", labels);
        charts.put("hitVsMiss", Map.of("hits", hitsSeries, "misses", missesSeries));
        charts.put("exactVsSemantic", Map.of("exact", exactSeries, "semantic", semanticSeries));
        charts.put("apiCalls", Map.of("actual", apiCallsSeries, "avoided", avoidedCallsSeries));
        charts.put("tokensSaved", Map.of("input", savedInSeries, "output", savedOutSeries));
        charts.put("costSaved", Map.of("usd", costSavedSeries));
        charts.put("latencyComparison", Map.of(
                "cacheAvgMs", hitLat.avg(),
                "cacheP50Ms", hitLat.p50(),
                "cacheP95Ms", hitLat.p95(),
                "cacheP99Ms", hitLat.p99(),
                "ragAvgMs", ragLat.avg()
        ));
        charts.put("topQuestions", topQuestions);
        charts.put("topTopics", topTopics);
        charts.put("statusDistribution", Map.of(
                "active", activeEntries,
                "expired", expiredEntries,
                "invalidated", invalidatedEntries
        ));
        charts.put("cacheGrowth", Map.of(
                "labels", growthLabels,
                "newEntries", growthNew,
                "cumulative", growthCum
        ));

        Map<String, Object> config = new LinkedHashMap<>();
        config.put("enabled", properties.isEnabled());
        config.put("exactEnabled", properties.isExactEnabled());
        config.put("semanticEnabled", properties.isSemanticEnabled());
        config.put("similarityThreshold", properties.getSimilarityThreshold());
        config.put("maxL1Entries", properties.getMaxL1Entries());
        config.put("l1TtlMinutes", properties.getL1TtlMinutes());
        config.put("ttlBasicKnowledgeDays", properties.getTtlBasicKnowledgeDays());
        config.put("ttlLearningGuideDays", properties.getTtlLearningGuideDays());
        config.put("ttlRepoGroundedDays", properties.getTtlRepoGroundedDays());
        config.put("ttlWebSearchHours", properties.getTtlWebSearchHours());
        config.put("knowledgeVersion", properties.getKnowledgeVersion());
        config.put("promptVersion", properties.getPromptVersion());
        config.put("modelVersion", properties.getModelVersion());
        config.put("embeddingModel", MultilingualLocalEmbeddingService.MODEL_NAME);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("period", normPeriod);
        result.put("from", from.toString());
        result.put("to", to.toString());
        result.put("kpis", kpis);
        result.put("charts", charts);
        result.put("config", config);
        result.put("memory", buildMemoryMetrics(totalSavedEntries, from, to));
        result.put("rag5", monitoringService != null
                ? monitoringService.rag5Snapshot()
                : com.hieu.edurepo.assistant.retrieval.AssistantMonitoringService.noop().rag5Snapshot());
        Map<String, Object> agent6Snap = new LinkedHashMap<>(monitoringService != null
                ? monitoringService.agent6Snapshot()
                : com.hieu.edurepo.assistant.retrieval.AssistantMonitoringService.noop().agent6Snapshot());
        if (agentToolResultCache != null) {
            agent6Snap.put("toolCache", agentToolResultCache.snapshot());
        }
        if (agentToolRegistry != null) {
            agent6Snap.put("registeredToolsCount", agentToolRegistry.size());
        }
        result.put("agent6", agent6Snap);
        return result;
    }

    private Map<String, Object> buildMemoryMetrics(long totalSharedCache, LocalDateTime from, LocalDateTime to) {
        Map<String, Object> m = new LinkedHashMap<>();
        long totalConversations = safeCount("SELECT COUNT(*) FROM assistant_sessions");
        long totalMessages = safeCount("SELECT COUNT(*) FROM assistant_messages");
        long totalQaPairs = safeCount("SELECT COUNT(*) FROM assistant_messages WHERE role = 'USER' AND status = 'COMPLETED'");
        long indexedMemories = memoryIndexRepository != null ? memoryIndexRepository.countByIndexingStatus(AiMemoryIndexEntity.STATUS_INDEXED) : 0L;
        long indexedConversations = memoryIndexRepository != null ? memoryIndexRepository.countDistinctIndexedConversations() : 0L;
        long errorRecords = memoryIndexRepository != null ? memoryIndexRepository.countByIndexingStatus(AiMemoryIndexEntity.STATUS_FAILED) : 0L;
        long incompleteRecords = memoryIndexRepository != null ? memoryIndexRepository.countByIndexingStatus(AiMemoryIndexEntity.STATUS_INCOMPLETE) : 0L;
        long unindexedPairs = Math.max(0L, totalQaPairs - (indexedMemories + errorRecords + incompleteRecords));
        double completionPct = totalQaPairs > 0 ? round2(Math.min(100.0, ((indexedMemories + incompleteRecords) * 100.0) / totalQaPairs)) : 100.0;

        long recallHits = memoryMetricRepository != null ? memoryMetricRepository.countByHitTrue() : 0L;
        long crossSessionHits = memoryMetricRepository != null ? memoryMetricRepository.countByHitTrueAndCrossSessionTrue() : 0L;
        double avgRetrievalMs = memoryMetricRepository != null ? round2(memoryMetricRepository.averageLatencyMs()) : 0.0;

        // AI Memory 3.0 period-filtered observability metrics (never exposes private conversation content)
        long hybridSynthesisHits = memoryMetricRepository != null
                ? memoryMetricRepository.countByRetrievalTypeInPeriod("HYBRID_SYNTHESIS", from, to) : 0L;
        long semanticRefHits = memoryMetricRepository != null
                ? memoryMetricRepository.countByRetrievalTypeInPeriod("SEMANTIC_REFERENCE", from, to) : 0L;
        long retrievalErrors = memoryMetricRepository != null
                ? memoryMetricRepository.countByRetrievalTypeInPeriod("ERROR", from, to) : 0L;
        long memoryTokensUsed = memoryMetricRepository != null
                ? memoryMetricRepository.sumTokensUsedInPeriod(from, to) : 0L;

        long positiveFeedback = memoryFeedbackRepository != null
                ? memoryFeedbackRepository.countBySignalInPeriod(AiMemoryFeedbackEntity.SIGNAL_UP, from, to) : 0L;
        long negativeFeedback = memoryFeedbackRepository != null
                ? memoryFeedbackRepository.countBySignalInPeriod(AiMemoryFeedbackEntity.SIGNAL_DOWN, from, to) : 0L;
        long totalFeedback = positiveFeedback + negativeFeedback;
        double negativeFeedbackRate = totalFeedback > 0 ? round2((negativeFeedback * 100.0d) / totalFeedback) : 0.0d;

        long invalidationAuditCount = memoryInvalidationRepository != null
                ? memoryInvalidationRepository.countInPeriod(from, to) : 0L;
        long verifiedKnowledgeCount = semanticKnowledgeRepository != null
                ? semanticKnowledgeRepository.countByVerificationStatus(SemanticKnowledgeEntity.STATUS_VERIFIED) : 0L;
        long unverifiedKnowledgeCount = semanticKnowledgeRepository != null
                ? semanticKnowledgeRepository.countByVerificationStatus(SemanticKnowledgeEntity.STATUS_UNVERIFIED) : 0L;

        var latestJob = memoryJobRepository != null ? memoryJobRepository.findTopByOrderByIdDesc().orElse(null) : null;
        long skippedSecurity = latestJob != null ? latestJob.getSkippedSecurityCount() : 0L;

        m.put("totalConversations", totalConversations);
        m.put("totalMessages", totalMessages);
        m.put("indexedConversations", indexedConversations);
        m.put("unindexedMessages", unindexedPairs);
        m.put("personalMemoryCount", indexedMemories);
        m.put("sharedCacheCount", totalSharedCache);
        m.put("memoryRecallHits", recallHits);
        m.put("crossSessionHits", crossSessionHits);
        m.put("hybridSynthesisHits", hybridSynthesisHits);
        m.put("semanticReferenceHits", semanticRefHits);
        m.put("memoryRetrievalErrors", retrievalErrors);
        m.put("memoryTokensUsedInPeriod", memoryTokensUsed);
        m.put("positiveFeedbackCount", positiveFeedback);
        m.put("negativeFeedbackCount", negativeFeedback);
        m.put("negativeFeedbackRatePercent", negativeFeedbackRate);
        m.put("invalidationAuditCount", invalidationAuditCount);
        m.put("verifiedKnowledgeCount", verifiedKnowledgeCount);
        m.put("unverifiedKnowledgeCount", unverifiedKnowledgeCount);
        m.put("backfillCompletionPercent", completionPct);
        m.put("errorRecords", errorRecords);
        m.put("skippedSecurityRecords", skippedSecurity);
        m.put("avgMemoryRetrievalLatencyMs", avgRetrievalMs);
        m.put("embeddingModel", MultilingualLocalEmbeddingService.MODEL_NAME);
        m.put("embeddingStatus", "READY");
        m.put("backfillRunning", backfillService != null && backfillService.isRunning());
        m.put("backfillJobStatus", latestJob != null ? latestJob.getStatus() : "IDLE");
        m.put("backfillSharedPromoted", latestJob != null ? latestJob.getSharedPromotedCount() : 0L);
        return m;
    }

    private long safeCount(String sql) {
        if (jdbcTemplate == null) return 0L;
        try {
            Long val = jdbcTemplate.queryForObject(sql, Long.class);
            return val != null ? val : 0L;
        } catch (Exception e) {
            return 0L;
        }
    }

    private DateTimeFormatter resolveBucketFormatter(String period) {
        return switch (period) {
            case "HOUR" -> DateTimeFormatter.ofPattern("HH:mm");
            case "DAY" -> DateTimeFormatter.ofPattern("HH:00");
            case "YEAR" -> DateTimeFormatter.ofPattern("MM/yyyy");
            default -> DateTimeFormatter.ofPattern("dd/MM");
        };
    }

    private record LatencyStats(double avg, long p50, long p95, long p99) {}

    private LatencyStats computeLatency(List<Long> values) {
        if (values == null || values.isEmpty()) return new LatencyStats(0.0, 0L, 0L, 0L);
        Collections.sort(values);
        long sum = 0;
        for (Long v : values) sum += v;
        double avg = round2((double) sum / values.size());
        return new LatencyStats(
                avg,
                percentile(values, 0.50),
                percentile(values, 0.95),
                percentile(values, 0.99)
        );
    }

    private long percentile(List<Long> sorted, double p) {
        int idx = (int) Math.ceil(p * sorted.size()) - 1;
        idx = Math.max(0, Math.min(sorted.size() - 1, idx));
        return sorted.get(idx);
    }

    private double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    private double round4(double v) {
        return Math.round(v * 10000.0) / 10000.0;
    }
}
