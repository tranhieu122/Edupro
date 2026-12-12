package com.hieu.edurepo.assistant.knowledge;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.knowledge.KnowledgeGapVerificationService.VerificationInput;
import com.hieu.edurepo.assistant.knowledge.KnowledgeModels.*;
import com.hieu.edurepo.assistant.maintenance.ResourceHealthMonitor;
import com.hieu.edurepo.assistant.reflection.ReflectionResult.*;
import com.hieu.edurepo.enums.RoleName;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Unified Intelligent Knowledge Agent Service (§3, §14–§20).
 *
 * <p>Coordinates Gap Detection, Topic Clustering, Demand Analysis, 6-Factor Priority,
 * Multi-Factor Coverage, Relational Knowledge Map, Recommendations, Automatic Verification,
 * Restart Persistence ({@code local-trainer/reports/knowledge_gap_store.json}), Reflection
 * signal ingestion, Maintenance technical handoff, Security enforcement, and Night Agent digests.
 * Strictly NEVER auto-searches Internet, NEVER auto-downloads/publishes documents, and NEVER
 * mutates MySQL categories.</p>
 */
@Service
public class KnowledgeAgentService {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeAgentService.class);

    private final AssistantProperties assistantProperties;
    private final KnowledgeAgentPolicy policy;
    private final KnowledgeTopicClusteringService clusteringService;
    private final KnowledgeDemandAnalysisService demandService;
    private final KnowledgeCoverageService coverageService;
    private final KnowledgePriorityService priorityService;
    private final KnowledgeRecommendationService recommendationService;
    private final KnowledgeGapDetectionService gapDetectionService;
    private final KnowledgeGapVerificationService verificationService;
    private final KnowledgeMapService mapService;
    private final KnowledgeMetricsService metricsService;
    private final KnowledgeReportService reportService;
    private final ResourceHealthMonitor resourceMonitor;
    private final ObjectMapper objectMapper;

    private final ConcurrentHashMap<String, KnowledgeGapRecord> gapsByKey = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, KnowledgeRecommendation> recommendationsByGapId = new ConcurrentHashMap<>();
    private final List<KnowledgeVerificationResult> verificationHistory = Collections.synchronizedList(new ArrayList<>());
    private final AtomicBoolean analysisRunning = new AtomicBoolean(false);
    private volatile String lastVerifiedAtUtc = null;
    private volatile boolean catalogEvaluatedOnce = false;
    private volatile boolean enabled = true;

    @org.springframework.beans.factory.annotation.Value("${app.assistant.knowledge-gap.enabled:true}")
    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isEnabled() { return enabled; }

    @Autowired
    public KnowledgeAgentService(
            AssistantProperties assistantProperties,
            KnowledgeAgentPolicy policy,
            KnowledgeTopicClusteringService clusteringService,
            KnowledgeDemandAnalysisService demandService,
            KnowledgeCoverageService coverageService,
            KnowledgePriorityService priorityService,
            KnowledgeRecommendationService recommendationService,
            KnowledgeGapDetectionService gapDetectionService,
            KnowledgeGapVerificationService verificationService,
            KnowledgeMapService mapService,
            KnowledgeMetricsService metricsService,
            KnowledgeReportService reportService,
            @Autowired(required = false) ResourceHealthMonitor resourceMonitor,
            ObjectMapper objectMapper
    ) {
        this.assistantProperties = assistantProperties;
        this.policy = policy;
        this.clusteringService = clusteringService;
        this.demandService = demandService;
        this.coverageService = coverageService;
        this.priorityService = priorityService;
        this.recommendationService = recommendationService;
        this.gapDetectionService = gapDetectionService;
        this.verificationService = verificationService;
        this.mapService = mapService;
        this.metricsService = metricsService;
        this.reportService = reportService;
        this.resourceMonitor = resourceMonitor;
        this.objectMapper = objectMapper;
        loadPersistedState();
    }

    /** Processes any incoming user/RAG/search/feedback signal into Knowledge Gap Detection (§4, §6). */
    public GapDetectionOutcome ingestSignal(KnowledgeSignal signal) {
        if (!enabled) {
            return new GapDetectionOutcome(false, true, "KNOWLEDGE_AGENT_DISABLED", false, null, null);
        }
        Map<String, Integer> docCounts = buildDocCountMap();
        GapDetectionOutcome outcome = gapDetectionService.processSignal(signal, gapsByKey, docCounts);
        if (outcome.gapRecorded() && outcome.gap() != null && outcome.recommendation() != null) {
            recommendationsByGapId.put(outcome.gap().gapId(), outcome.recommendation());
            persistStateSafely();
        }
        return outcome;
    }

    /** Phase 01 Reflection Agent -> Phase 05 Knowledge Agent signal hook (§16). */
    public Optional<GapDetectionOutcome> ingestReflectionSignal(ReflectionInput input, ReflectionOutput output) {
        if (input == null || output == null || output.securityBlocked()) return Optional.empty();
        boolean hasInsufficient = output.detectedIssues().stream().anyMatch(i ->
                i.contains("EVIDENCE") || i.contains("INSUFFICIENT") || i.contains("CITATION") || i.contains("HALLUCINATION"));
        if (!hasInsufficient && output.verdict() != ReflectionVerdict.FAILED) return Optional.empty();

        int evidenceChunks = input.evidenceChunks() == null ? 0 : input.evidenceChunks().size();
        double eq = Math.max(0.0, Math.min(1.0, output.finalScore().totalScore() / 100.0));
        KnowledgeSignal sig = new KnowledgeSignal(
                "refsig_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10),
                "REFLECTION",
                0L,
                input.question(),
                "vi",
                SkillLevel.GENERAL,
                false,
                null,
                null,
                evidenceChunks > 0 ? 1 : 0,
                0,
                eq,
                output.detectedIssues().stream().anyMatch(i -> i.contains("CONFLICT")),
                true, true, true, true,
                true, true, false, false, false,
                Instant.now().toString());
        return Optional.of(ingestSignal(sig));
    }

    /**
     * Runs incremental catalog coverage + learning-path gap analysis (guarded by resource pressure &amp; concurrency lock, §20, §24).
     */
    public Map<String, Object> runKnowledgeAnalysis(String trigger, boolean respectResourceGuard) {
        if (!enabled) {
            return Map.of("status", "DISABLED", "trigger", trigger);
        }
        if (!analysisRunning.compareAndSet(false, true)) {
            throw new IllegalStateException("Đang có đợt phân tích khoảng trống kiến thức khác đang chạy.");
        }
        try {
            if (respectResourceGuard && resourceMonitor != null && !resourceMonitor.isHeavyMaintenanceAllowed()) {
                return Map.of("status", "DEFERRED_HIGH_RESOURCE", "trigger", trigger);
            }
            var covMap = coverageService.evaluateLiveCatalogCoverage();
            catalogEvaluatedOnce = !covMap.isEmpty();

            // Refresh demand, gap scores & detect LEARNING_PATH_GAP for prerequisites with 0 docs
            Map<String, Integer> docCounts = buildDocCountMap();
            Instant now = Instant.now();
            for (TopicCluster tc : clusteringService.listAllTopics()) {
                TopicDemandStats dem = demandService.computeTopicDemand(tc, now);
                var ev = covMap.get(tc.topicId());
                double covScore = ev != null ? ev.coverageScore() : tc.coverageScore();
                CoverageLevel covLvl = ev != null ? ev.level() : tc.coverageLevel();
                int dCount = ev != null ? ev.publishedDocCount() : tc.existingDocumentCount();
                clusteringService.updateClusterScores(tc.topicId(), dCount, covScore, covLvl, dem.normalizedDemandScore());

                if (dCount > 0) {
                    List<String> missingPrereqs = mapService.findMissingPrerequisites(tc.topicId(), docCounts);
                    for (String prereqId : missingPrereqs) {
                        clusteringService.findById(prereqId).ifPresent(prereq -> {
                            String key = prereq.topicId() + "|" + KnowledgeGapType.LEARNING_PATH_GAP.name();
                            if (!gapsByKey.containsKey(key)) {
                                var prio = priorityService.score(
                                        Math.max(30.0, dem.normalizedDemandScore()), 0.0, Math.max(1, dem.uniqueUsers()),
                                        0.0, dem.growthRatePercent(), mapService.academicImportanceOf(prereq.topicId()));
                                KnowledgeGapRecord lpGap = new KnowledgeGapRecord(
                                        "gap_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12),
                                        prereq.topicId(), prereq.topicName(), prereq.domainName(),
                                        KnowledgeGapType.LEARNING_PATH_GAP, GapLifecycleStatus.CONFIRMED,
                                        prio.tier() == PriorityTier.CRITICAL ? "CRITICAL" : "HIGH",
                                        prio.tier(), prio.totalScore(), dem.normalizedDemandScore(), 0.0, 0.88,
                                        Math.max(1, dem.totalQueries()), Math.max(1, dem.uniqueUsers()), 0,
                                        prereq.relatedKeywords(), "knowledge_map:" + prereqId + "->" + tc.topicId(),
                                        "Thiếu kiến thức tiên quyết " + prereq.topicName() + " trong lộ trình tới " + tc.topicName() + ".",
                                        false, now.toString(), now.toString(), now.toString(), null);
                                gapsByKey.put(key, lpGap);
                                recommendationsByGapId.put(lpGap.gapId(),
                                        recommendationService.generateRecommendation(lpGap, SkillLevel.BEGINNER, "vi"));
                            }
                        });
                    }
                }
            }

            double overallCov = computeOverallCoverage();
            int resolved = (int) gapsByKey.values().stream().filter(g -> g.status() == GapLifecycleStatus.RESOLVED).count();
            metricsService.recordCoverageSnapshot(overallCov, gapsByKey.size(), resolved);
            lastVerifiedAtUtc = now.toString();
            persistStateSafely();

            Map<String, Object> digest = buildMorningDigest();
            return Map.of("status", "COMPLETED", "trigger", trigger, "overallCoverage", overallCov,
                    "topicsAnalyzed", clusteringService.listAllTopics().size(),
                    "gapsTracked", gapsByKey.size(), "morningDigest", digest);
        } finally {
            analysisRunning.set(false);
        }
    }

    /** Verifies whether a specific gap is resolved after a document is published &amp; indexed (§14, §15). */
    public Optional<KnowledgeVerificationResult> verifyGapResolution(
            String gapId, Long documentId, boolean published, boolean indexedReady,
            boolean chunksAndEmbeddingsValid, double coverageAfter,
            int queriesTested, int queriesPassed, boolean reflectionConfirmed) {
        Map.Entry<String, KnowledgeGapRecord> entry = findGapEntryById(gapId);
        if (entry == null) return Optional.empty();
        KnowledgeGapRecord gap = entry.getValue();

        KnowledgeVerificationResult res = verificationService.verifyAfterDocumentUpdate(
                new VerificationInput(gap, documentId, published, indexedReady, chunksAndEmbeddingsValid,
                        coverageAfter, queriesTested, queriesPassed, reflectionConfirmed));
        verificationHistory.add(res);
        lastVerifiedAtUtc = res.verifiedAtUtc();

        String now = res.verifiedAtUtc();
        KnowledgeGapRecord updated = new KnowledgeGapRecord(
                gap.gapId(), gap.topicId(), gap.topicName(), gap.domainName(), gap.gapType(),
                res.newStatus(), gap.severity(), gap.priorityTier(), gap.priorityScore(),
                gap.demandScore(), res.coverageAfter(), gap.confidenceScore(),
                gap.questionCount(), gap.uniqueUserCount(),
                published ? Math.max(1, gap.relatedDocumentCount() + 1) : gap.relatedDocumentCount(),
                gap.relatedKeywords(), gap.evidenceReference(), res.note(), gap.routedToMaintenance(),
                gap.createdAtUtc(), now, gap.lastDetectedAtUtc(),
                res.newStatus() == GapLifecycleStatus.RESOLVED ? now : null);
        gapsByKey.put(entry.getKey(), updated);
        if (res.newStatus() == GapLifecycleStatus.RESOLVED) {
            updateRecommendationStatus(gapId, "COMPLETED");
        }
        persistStateSafely();
        return Optional.of(res);
    }

    /** Reopens a previously RESOLVED gap when its backing document is removed or unpublished (§14). */
    public Optional<KnowledgeGapRecord> reopenGapOnDocumentRemoval(String gapId, String reason) {
        Map.Entry<String, KnowledgeGapRecord> entry = findGapEntryById(gapId);
        if (entry == null) return Optional.empty();
        KnowledgeGapRecord reopened = verificationService.reopenGap(entry.getValue(), reason);
        gapsByKey.put(entry.getKey(), reopened);
        persistStateSafely();
        return Optional.of(reopened);
    }

    /** Marks a recommendation/gap as IN_PROGRESS by Admin (§22). */
    public boolean markRecommendationInProgress(String gapId) {
        Map.Entry<String, KnowledgeGapRecord> entry = findGapEntryById(gapId);
        if (entry == null) return false;
        KnowledgeGapRecord g = entry.getValue();
        gapsByKey.put(entry.getKey(), new KnowledgeGapRecord(
                g.gapId(), g.topicId(), g.topicName(), g.domainName(), g.gapType(),
                GapLifecycleStatus.IN_PROGRESS, g.severity(), g.priorityTier(), g.priorityScore(),
                g.demandScore(), g.coverageScore(), g.confidenceScore(), g.questionCount(), g.uniqueUserCount(),
                g.relatedDocumentCount(), g.relatedKeywords(), g.evidenceReference(), g.rootCauseSummary(),
                g.routedToMaintenance(), g.createdAtUtc(), Instant.now().toString(), g.lastDetectedAtUtc(), null));
        updateRecommendationStatus(gapId, "IN_PROGRESS");
        persistStateSafely();
        return true;
    }

    /** Strict security guard confirming Knowledge Agent NEVER runs Internet search autonomously (§2, §17). */
    public boolean canTriggerExternalInternetSearch(Set<RoleName> roles, boolean explicitAdminRequest) {
        if (!explicitAdminRequest) return false;
        return roles != null && roles.contains(RoleName.ADMIN);
    }

    public Map<String, Object> buildMorningDigest() {
        List<TopicCluster> topics = clusteringService.listAllTopics();
        Map<String, Double> domainCov = coverageService.computeDomainCoverageSummary(topics);
        return reportService.buildMorningDigest(
                topics, gapsByKey.values(), recommendationsByGapId.values(), domainCov,
                demandService.countRecentWindowEvents(7, Instant.now()),
                demandService.countRecentWindowEvents(30, Instant.now()));
    }

    public Map<String, Object> getAdminOverview(String domainFilter, String priorityFilter, String statusFilter) {
        List<TopicCluster> allTopics = clusteringService.listAllTopics();
        Collection<KnowledgeGapRecord> allGaps = gapsByKey.values();
        List<KnowledgeGapRecord> filteredGaps = allGaps.stream()
                .filter(g -> domainFilter == null || domainFilter.isBlank() || g.domainName().equalsIgnoreCase(domainFilter))
                .filter(g -> priorityFilter == null || priorityFilter.isBlank() || g.priorityTier().name().equalsIgnoreCase(priorityFilter))
                .filter(g -> statusFilter == null || statusFilter.isBlank() || g.status().name().equalsIgnoreCase(statusFilter))
                .sorted(Comparator.comparingDouble(KnowledgeGapRecord::priorityScore).reversed())
                .toList();

        long resolved = allGaps.stream().filter(g -> g.status() == GapLifecycleStatus.RESOLVED).count();
        long critical = allGaps.stream().filter(g -> g.priorityTier() == PriorityTier.CRITICAL && g.status() != GapLifecycleStatus.RESOLVED).count();
        Instant cutoff24h = Instant.now().minusSeconds(86_400L);
        long newGaps = allGaps.stream().filter(g -> isAfter(g.createdAtUtc(), cutoff24h)).count();
        double resRate = allGaps.isEmpty() ? 0.0 : Math.round((resolved * 1000.0) / allGaps.size()) / 10.0;

        List<TopicDemandStats> demandStats = allTopics.stream()
                .map(t -> demandService.computeTopicDemand(t, Instant.now()))
                .toList();
        List<TopicDemandStats> topDemand = demandStats.stream()
                .sorted(Comparator.comparingDouble(TopicDemandStats::normalizedDemandScore).reversed())
                .limit(10).toList();
        List<TopicDemandStats> topGrowing = demandStats.stream()
                .filter(d -> d.growthRatePercent() > 0.0)
                .sorted(Comparator.comparingDouble(TopicDemandStats::growthRatePercent).reversed())
                .limit(10).toList();

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("catalogEvaluated", catalogEvaluatedOnce);
        out.put("activeCatalogCategories", coverageService.listActiveCatalogCategories());
        out.put("totalTopics", allTopics.size());
        out.put("totalGaps", allGaps.size());
        out.put("newGaps", newGaps);
        out.put("criticalGaps", critical);
        out.put("resolvedGaps", resolved);
        out.put("overallCoverageScore", computeOverallCoverage());
        out.put("resolutionRatePercent", resRate);
        out.put("recommendationsCount", recommendationsByGapId.size());
        out.put("spamFilteredQueries", demandService.totalSpamFiltered());
        out.put("lastVerifiedAtUtc", lastVerifiedAtUtc);
        out.put("domainCoverage", coverageService.computeDomainCoverageSummary(allTopics));
        out.put("topMissingTopics", filteredGaps.stream().limit(10).toList());
        out.put("topDemandTopics", topDemand);
        out.put("topGrowingTopics", topGrowing);
        out.put("gaps", filteredGaps);
        out.put("recommendations", List.copyOf(recommendationsByGapId.values()));
        out.put("priorityDistribution", metricsService.countByPriority(allGaps));
        out.put("gapTypeDistribution", metricsService.countByGapType(allGaps));
        out.put("demandSeriesWeek", demandService.buildDemandTimeSeries("week", Instant.now()));
        out.put("coverageTrend", metricsService.getCoverageTrend(24));
        out.put("heatmap", metricsService.buildHeatmap(allTopics));
        out.put("knowledgeMap", mapService.buildGraphPayload(allTopics));
        return out;
    }

    public Map<String, Object> getDemandChart(String range) {
        return demandService.buildDemandTimeSeries(range, Instant.now());
    }

    public String exportMarkdownReport() {
        return reportService.exportMarkdown(getAdminOverview(null, null, null));
    }

    public List<KnowledgeGapRecord> listAllGaps() { return List.copyOf(gapsByKey.values()); }
    public KnowledgeTopicClusteringService clusteringService() { return clusteringService; }
    public KnowledgeDemandAnalysisService demandService() { return demandService; }
    public KnowledgeMapService mapService() { return mapService; }

    private double computeOverallCoverage() {
        List<TopicCluster> measured = clusteringService.listAllTopics().stream()
                .filter(t -> t.coverageLevel() != CoverageLevel.INSUFFICIENT_EVIDENCE)
                .toList();
        if (measured.isEmpty()) return 0.0;
        double avg = measured.stream().mapToDouble(TopicCluster::coverageScore).average().orElse(0.0);
        return Math.round(avg * 10.0) / 10.0;
    }

    private Map<String, Integer> buildDocCountMap() {
        Map<String, Integer> map = new HashMap<>();
        for (TopicCluster tc : clusteringService.listAllTopics()) {
            map.put(tc.topicId(), tc.existingDocumentCount());
        }
        return map;
    }

    private Map.Entry<String, KnowledgeGapRecord> findGapEntryById(String gapId) {
        if (gapId == null) return null;
        for (Map.Entry<String, KnowledgeGapRecord> e : gapsByKey.entrySet()) {
            if (gapId.equals(e.getValue().gapId())) return e;
        }
        return null;
    }

    private void updateRecommendationStatus(String gapId, String newStatus) {
        recommendationsByGapId.computeIfPresent(gapId, (k, r) -> new KnowledgeRecommendation(
                r.recommendationId(), r.gapId(), r.topicId(), r.topicName(), r.domainName(),
                r.actionType(), r.targetSkillLevel(), r.targetLanguage(), r.priorityTier(),
                r.rationale(), r.currentDocumentsSummary(), r.missingContentOutline(),
                r.expectedImpact(), r.verificationPlan(), newStatus, r.createdAtUtc()));
    }

    private synchronized void persistStateSafely() {
        try {
            Path file = resolveStoreFile();
            Files.createDirectories(file.getParent());
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("savedAtUtc", Instant.now().toString());
            payload.put("gaps", new ArrayList<>(gapsByKey.values()));
            payload.put("recommendations", new ArrayList<>(recommendationsByGapId.values()));
            Files.writeString(file, objectMapper.writeValueAsString(payload), StandardCharsets.UTF_8);
        } catch (Exception ex) {
            log.debug("Could not persist knowledge gap store: {}", ex.getMessage());
        }
    }

    private void loadPersistedState() {
        Path file = resolveStoreFile();
        if (!Files.exists(file)) return;
        try {
            var root = objectMapper.readTree(Files.readString(file, StandardCharsets.UTF_8));
            if (root.has("gaps") && root.get("gaps").isArray()) {
                for (var n : root.get("gaps")) {
                    KnowledgeGapRecord g = objectMapper.treeToValue(n, KnowledgeGapRecord.class);
                    if (g != null && g.topicId() != null && g.gapType() != null) {
                        gapsByKey.put(g.topicId() + "|" + g.gapType().name(), g);
                    }
                }
            }
            if (root.has("recommendations") && root.get("recommendations").isArray()) {
                for (var n : root.get("recommendations")) {
                    KnowledgeRecommendation r = objectMapper.treeToValue(n, KnowledgeRecommendation.class);
                    if (r != null && r.gapId() != null) recommendationsByGapId.put(r.gapId(), r);
                }
            }
        } catch (Exception ex) {
            log.debug("Could not hydrate knowledge gap store: {}", ex.getMessage());
        }
    }

    private Path resolveStoreFile() {
        String dir = assistantProperties != null ? assistantProperties.getLocalTrainerDir() : "local-trainer";
        Path base = (dir == null || dir.isBlank()) ? Path.of("local-trainer") : Path.of(dir);
        return base.resolve("reports").resolve("knowledge_gap_store.json").toAbsolutePath().normalize();
    }

    private static boolean isAfter(String iso, Instant cutoff) {
        if (iso == null || iso.isBlank()) return false;
        try { return Instant.parse(iso).isAfter(cutoff); } catch (Exception ex) { return false; }
    }
}
