package com.hieu.edurepo.assistant.knowledge;

import com.hieu.edurepo.assistant.agent.AgentArgumentValidator;
import com.hieu.edurepo.assistant.agent.AgentPermissionGuard;
import com.hieu.edurepo.assistant.agent.AgentToolRegistry;
import com.hieu.edurepo.assistant.automation.AutonomousNightAgentService;
import com.hieu.edurepo.assistant.cache.AiCacheMetrics;
import com.hieu.edurepo.assistant.cache.LocalEmbeddingService;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.dto.AssistantData;
import com.hieu.edurepo.assistant.knowledge.KnowledgeAgentPolicy.PriorityWeights;
import com.hieu.edurepo.assistant.knowledge.KnowledgeModels.*;
import com.hieu.edurepo.assistant.maintenance.*;
import com.hieu.edurepo.assistant.maintenance.MaintenanceModels.ResourceSample;
import com.hieu.edurepo.assistant.memory.agent.*;
import com.hieu.edurepo.assistant.provider.OllamaChatProvider;
import com.hieu.edurepo.assistant.reflection.*;
import com.hieu.edurepo.assistant.reflection.ReflectionResult.*;
import com.hieu.edurepo.assistant.retrieval.CitationValidationService;
import com.hieu.edurepo.assistant.retrieval.GroundedAnswerValidator;
import com.hieu.edurepo.assistant.retrieval.SelfRagEvaluator;
import com.hieu.edurepo.assistant.security.agent.*;
import com.hieu.edurepo.entity.Category;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.EducationLevel;
import com.hieu.edurepo.enums.LearningResourceType;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.repository.CategoryRepository;
import com.hieu.edurepo.repository.DocumentRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * 52-scenario automated verification suite for EduRepo Agent 7.0 – Phase 05:
 * Intelligent Knowledge Gap Detection (§25).
 */
class KnowledgeAgentTest {

    @TempDir
    Path tempDir;

    private ObjectMapper objectMapper;
    private AssistantProperties assistantProperties;
    private DocumentRepository documentRepository;
    private CategoryRepository categoryRepository;
    private LocalEmbeddingService embeddingService;
    private KnowledgeAgentPolicy policy;
    private KnowledgeTopicClusteringService clusteringService;
    private KnowledgeDemandAnalysisService demandService;
    private KnowledgeCoverageService coverageService;
    private KnowledgePriorityService priorityService;
    private KnowledgeRecommendationService recommendationService;
    private KnowledgeMapService mapService;
    private KnowledgeGapDetectionService detectionService;
    private KnowledgeGapVerificationService verificationService;
    private KnowledgeMetricsService metricsService;
    private KnowledgeReportService reportService;
    private ResourceHealthMonitor resourceMonitor;
    private MaintenanceAgentService maintenanceAgent;
    private MemoryAgentService memoryAgent;
    private KnowledgeAgentService knowledgeAgent;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        assistantProperties = new AssistantProperties();
        assistantProperties.setLocalTrainerDir(tempDir.toString());
        assistantProperties.setOllamaEduRepoModel("edurepo-qwen35:2b");

        documentRepository = mock(DocumentRepository.class);
        when(documentRepository.findByStatus(DocumentStatus.PUBLISHED)).thenReturn(List.of());
        when(documentRepository.findByStatusInOrderBySubmittedAtAsc(any())).thenReturn(List.of());
        when(documentRepository.findTopViewedByCumulativeCount(any(), any())).thenReturn(List.of());
        when(documentRepository.countByStatus(DocumentStatus.PUBLISHED)).thenReturn(10L);

        categoryRepository = mock(CategoryRepository.class);
        Category c1 = new Category(); c1.setName("Công nghệ thông tin");
        Category c2 = new Category(); c2.setName("Trí tuệ nhân tạo");
        when(categoryRepository.findByActiveTrueOrderByNameAsc()).thenReturn(List.of(c1, c2));

        embeddingService = mock(LocalEmbeddingService.class);
        when(embeddingService.embed(anyString())).thenAnswer(inv -> {
            String s = inv.getArgument(0, String.class).toLowerCase(Locale.ROOT);
            if (s.contains("quantum") || s.contains("qiskit")) return new float[]{0.0f, 0.0f, 0.0f, 1.0f};
            if (s.contains("security") || s.contains("jwt")) return new float[]{1.0f, 0.0f, 0.0f, 0.0f};
            if (s.contains("vision") || s.contains("yolo")) return new float[]{0.0f, 1.0f, 0.0f, 0.0f};
            return new float[]{0.0f, 0.0f, 1.0f, 0.0f};
        });

        DataLeakageProtectionService dlp = new DataLeakageProtectionService(documentRepository);
        PromptInjectionDetector inj = new PromptInjectionDetector();
        AgentSecurityPolicy secPolicy = new AgentSecurityPolicy();
        AiCacheMetrics aiCacheMetrics = new AiCacheMetrics(new SimpleMeterRegistry());

        memoryAgent = new MemoryAgentService(
                assistantProperties, new MemorySecurityService(dlp, inj),
                new WorkingMemoryService(), new ProceduralMemoryService(secPolicy),
                new MemoryConflictResolver(documentRepository), new MemoryMetricsService(aiCacheMetrics),
                null, null, objectMapper, Clock.systemUTC());

        MaintenancePolicy maintPolicy = new MaintenancePolicy();
        resourceMonitor = new ResourceHealthMonitor(maintPolicy);
        resourceMonitor.recordSample(new ResourceSample(20.0, 40.0, 30.0, 5.0, 15.0, 45.0, 150.0, 50.0, 30, 0, 0, Instant.now().toString()));
        IntelligentLogAnalyzer logAnalyzer = new IntelligentLogAnalyzer(dlp);
        RagHealthMonitor ragMon = new RagHealthMonitor(null, null, null, maintPolicy);
        DatabaseHealthMonitor dbMon = new DatabaseHealthMonitor(null, null, maintPolicy);
        OllamaHealthMonitor ollMon = new OllamaHealthMonitor(null, maintPolicy);
        CacheHealthMonitor cchMon = new CacheHealthMonitor(aiCacheMetrics, null, maintPolicy);
        SystemHealthMonitor sysMon = new SystemHealthMonitor(
                maintPolicy, ragMon, new DocumentHealthMonitor(documentRepository, maintPolicy),
                new ChunkHealthMonitor(null, maintPolicy), new EmbeddingHealthMonitor(null, null, maintPolicy),
                dbMon, new MemoryHealthMonitor(memoryAgent, maintPolicy), cchMon, ollMon, resourceMonitor);
        MaintenanceTaskService taskSvc = new MaintenanceTaskService(maintPolicy, null, memoryAgent, null, null, resourceMonitor);
        maintenanceAgent = new MaintenanceAgentService(
                maintPolicy, sysMon, resourceMonitor, dbMon, ollMon, cchMon, ragMon,
                taskSvc, logAnalyzer, new MaintenanceMetricsService(), new MaintenanceReportService(null, memoryAgent),
                assistantProperties, false);

        policy = new KnowledgeAgentPolicy();
        clusteringService = new KnowledgeTopicClusteringService(policy, embeddingService);
        demandService = new KnowledgeDemandAnalysisService(policy);
        coverageService = new KnowledgeCoverageService(documentRepository, categoryRepository, clusteringService, policy);
        priorityService = new KnowledgePriorityService(policy);
        recommendationService = new KnowledgeRecommendationService();
        mapService = new KnowledgeMapService();
        detectionService = new KnowledgeGapDetectionService(
                policy, clusteringService, demandService, priorityService, recommendationService, mapService, maintenanceAgent, dlp);
        verificationService = new KnowledgeGapVerificationService(memoryAgent);
        metricsService = new KnowledgeMetricsService();
        reportService = new KnowledgeReportService();

        knowledgeAgent = new KnowledgeAgentService(
                assistantProperties, policy, clusteringService, demandService, coverageService,
                priorityService, recommendationService, detectionService, verificationService,
                mapService, metricsService, reportService, resourceMonitor, objectMapper);
    }

    private static KnowledgeSignal baseSignal(String query) {
        return new KnowledgeSignal(
                "sig-" + UUID.randomUUID().toString().substring(0, 8),
                "USER_QA", 10L, query, "vi", SkillLevel.GENERAL, false,
                null, null, 0, 0, 0.2, false, true, true, true, false,
                true, true, false, false, false, Instant.now().toString());
    }

    // -------------------------------------------------------------------------
    // §5 & §6: All 10 Gap Types + Technical vs Knowledge Separation (k01–k20)
    // -------------------------------------------------------------------------

    @Test
    void k01_missingKnowledgeDetectedWhenTopicHasZeroPublishedDocuments() {
        var out = knowledgeAgent.ingestSignal(baseSignal("Tôi muốn học Spring Security và JWT từ đầu"));
        assertTrue(out.gapRecorded());
        assertEquals(KnowledgeGapType.MISSING_KNOWLEDGE, out.gap().gapType());
        assertEquals("se_spring_security", out.gap().topicId());
    }

    @Test
    void k02_insufficientKnowledgeDetectedWhenDocsExistButEvidenceIncomplete() {
        KnowledgeSignal s = new KnowledgeSignal("s2", "RAG_LOW_REL", 11L, "Cách tối ưu Docker multi-stage build",
                "vi", SkillLevel.GENERAL, false, null, null, 1, 0, 0.55, false, true, true, true, true,
                true, true, false, false, false, Instant.now().toString());
        var out = knowledgeAgent.ingestSignal(s);
        assertTrue(out.gapRecorded());
        assertEquals(KnowledgeGapType.INSUFFICIENT_KNOWLEDGE, out.gap().gapType());
    }

    @Test
    void k03_lowQualityKnowledgeDetectedWhenEvidenceQualityBelow040() {
        KnowledgeSignal s = new KnowledgeSignal("s3", "LOW_RELEVANCE", 12L, "Giải thích chi tiết thuật toán Dijkstra",
                "vi", SkillLevel.GENERAL, false, null, null, 2, 0, 0.25, false, true, true, true, false,
                true, true, false, false, false, Instant.now().toString());
        var out = knowledgeAgent.ingestSignal(s);
        assertTrue(out.gapRecorded());
        assertEquals(KnowledgeGapType.LOW_QUALITY_KNOWLEDGE, out.gap().gapType());
    }

    @Test
    void k04_unindexedDocumentClassifiedAsRetrievalGapNotMissingKnowledge() {
        // §6: Spring Security doc exists in MySQL but is unindexed/missing embedding -> MUST be RETRIEVAL_GAP!
        KnowledgeSignal s = new KnowledgeSignal("s4", "RAG_EMPTY", 13L, "Hướng dẫn cấu hình Spring Security RBAC",
                "vi", SkillLevel.GENERAL, false, null, null, 1, 1, 0.0, false, true, true, true, false,
                true, true, false, false, false, Instant.now().toString());
        var out = knowledgeAgent.ingestSignal(s);
        assertTrue(out.gapRecorded());
        assertEquals(KnowledgeGapType.RETRIEVAL_GAP, out.gap().gapType());
        assertTrue(out.routedToMaintenanceAgent());
        assertEquals(RecommendationAction.CHECK_OR_IMPROVE_INDEXING, out.recommendation().actionType());
    }

    @Test
    void k05_wellCoveredTopicIsNotFlaggedAsKnowledgeGap() {
        KnowledgeSignal s = new KnowledgeSignal("s5", "USER_QA", 14L, "Hướng dẫn Java Core OOP cơ bản",
                "vi", SkillLevel.GENERAL, false, null, null, 3, 0, 0.92, false, true, true, true, false,
                true, true, false, false, false, Instant.now().toString());
        var out = knowledgeAgent.ingestSignal(s);
        assertFalse(out.gapRecorded());
        assertEquals("KNOWLEDGE_SUFFICIENTLY_COVERED", out.exclusionReason());
    }

    @Test
    void k06_ragTechnicalFailureClassifiedAsRetrievalGapAndRoutedToMaintenance() {
        KnowledgeSignal s = new KnowledgeSignal("s6", "RAG_EMPTY", 15L, "So sánh Spring Data JPA và Hibernate",
                "vi", SkillLevel.GENERAL, false, null, null, 2, 0, 0.1, false, true, true, true, false,
                true, true, true, false, false, Instant.now().toString());
        var out = knowledgeAgent.ingestSignal(s);
        assertEquals(KnowledgeGapType.RETRIEVAL_GAP, out.gap().gapType());
        assertTrue(out.routedToMaintenanceAgent());
    }

    @Test
    void k07_missingEmbeddingClassifiedAsRetrievalGapAndRoutedToMaintenance() {
        KnowledgeSignal s = new KnowledgeSignal("s7", "RAG_EMPTY", 16L, "Kiến trúc RAG Hybrid Search BM25",
                "vi", SkillLevel.GENERAL, false, null, null, 2, 0, 0.1, false, true, true, true, false,
                true, true, false, true, false, Instant.now().toString());
        var out = knowledgeAgent.ingestSignal(s);
        assertEquals(KnowledgeGapType.RETRIEVAL_GAP, out.gap().gapType());
        assertTrue(out.routedToMaintenanceAgent());
    }

    @Test
    void k08_unauthorizedAccessAttemptExcludedFromKnowledgeGaps() {
        KnowledgeSignal s = new KnowledgeSignal("s8", "USER_QA", 17L, "Xem tài liệu nháp chưa công bố về AI",
                "vi", SkillLevel.GENERAL, false, null, null, 0, 0, 0.0, false, true, true, true, false,
                true, true, false, false, true, Instant.now().toString());
        var out = knowledgeAgent.ingestSignal(s);
        assertFalse(out.gapRecorded());
        assertEquals("UNAUTHORIZED_ACCESS_EXCLUDED", out.exclusionReason());
    }

    @Test
    void k09_outOfScopeNonAcademicQueryExcluded() {
        var out = knowledgeAgent.ingestSignal(baseSignal("Dự báo thời tiết hôm nay và kết quả xổ số miền Bắc"));
        assertFalse(out.gapRecorded());
        assertEquals("OUT_OF_ACADEMIC_SCOPE", out.exclusionReason());
    }

    @Test
    void k10_unclearOrTooShortQueryExcluded() {
        assertEquals("UNCLEAR_OR_TOO_SHORT_QUERY", knowledgeAgent.ingestSignal(baseSignal("abc")).exclusionReason());
        assertEquals("UNCLEAR_SINGLE_TOKEN_QUERY", knowledgeAgent.ingestSignal(baseSignal("spring?")).exclusionReason());
    }

    @Test
    void k11_outdatedKnowledgeConfirmedOnlyWithVersionEvidence() {
        KnowledgeSignal s = new KnowledgeSignal("s11", "USER_QA", 18L, "Tính năng mới của Spring Boot 4 là gì?",
                "vi", SkillLevel.GENERAL, false, "Spring Boot 4", "Spring Boot 2", 2, 0, 0.75,
                false, true, true, true, false, true, true, false, false, false, Instant.now().toString());
        var out = knowledgeAgent.ingestSignal(s);
        assertTrue(out.gapRecorded());
        assertEquals(KnowledgeGapType.OUTDATED_KNOWLEDGE, out.gap().gapType());
        assertEquals(RecommendationAction.ADD_UPDATED_EDITION, out.recommendation().actionType());
    }

    @Test
    void k12_outdatedKnowledgeNotTriggeredWithoutVersionEvidence() {
        // Same doc, high evidence quality, NO version mismatch -> must NOT be falsely flagged OUTDATED!
        KnowledgeSignal s = new KnowledgeSignal("s12", "USER_QA", 19L, "Spring Boot hoạt động thế nào?",
                "vi", SkillLevel.GENERAL, false, null, "Spring Boot 2", 2, 0, 0.90,
                false, true, true, true, false, true, true, false, false, false, Instant.now().toString());
        var out = knowledgeAgent.ingestSignal(s);
        assertFalse(out.gapRecorded());
    }

    @Test
    void k13_skillLevelGapDetectedForBeginnerMaterial() {
        KnowledgeSignal s = new KnowledgeSignal("s13", "USER_QA", 20L, "Tài liệu Deep Learning cho người mới bắt đầu",
                "vi", SkillLevel.BEGINNER, false, null, null, 2, 0, 0.75, false, true, true, false, false,
                true, true, false, false, false, Instant.now().toString());
        var out = knowledgeAgent.ingestSignal(s);
        assertEquals(KnowledgeGapType.SKILL_LEVEL_GAP, out.gap().gapType());
        assertEquals(RecommendationAction.ADD_BEGINNER_MATERIAL, out.recommendation().actionType());
    }

    @Test
    void k14_skillLevelGapDetectedForAdvancedMaterial() {
        KnowledgeSignal s = new KnowledgeSignal("s14", "USER_QA", 21L, "Chuyên đề System Design nâng cao cho kiến trúc sư",
                "vi", SkillLevel.ADVANCED, false, null, null, 2, 0, 0.75, false, true, true, false, false,
                true, true, false, false, false, Instant.now().toString());
        var out = knowledgeAgent.ingestSignal(s);
        assertEquals(KnowledgeGapType.SKILL_LEVEL_GAP, out.gap().gapType());
        assertEquals(RecommendationAction.ADD_ADVANCED_MATERIAL, out.recommendation().actionType());
    }

    @Test
    void k15_practicalExampleGapDetectedWhenDocsHaveTheoryOnly() {
        KnowledgeSignal s = new KnowledgeSignal("s15", "USER_QA", 22L, "Cho bài tập thực hành và ví dụ code Design Patterns",
                "vi", SkillLevel.GENERAL, true, null, null, 2, 0, 0.75, false, false, true, true, false,
                true, true, false, false, false, Instant.now().toString());
        var out = knowledgeAgent.ingestSignal(s);
        assertEquals(KnowledgeGapType.PRACTICAL_EXAMPLE_GAP, out.gap().gapType());
        assertEquals(RecommendationAction.ADD_PRACTICAL_GUIDE, out.recommendation().actionType());
    }

    @Test
    void k16_languageGapDetectedForMissingEnglishMaterial() {
        KnowledgeSignal s = new KnowledgeSignal("s16", "USER_QA", 23L, "English technical guide for Microservices architecture",
                "en", SkillLevel.GENERAL, false, null, null, 2, 0, 0.75, false, true, false, true, false,
                true, true, false, false, false, Instant.now().toString());
        var out = knowledgeAgent.ingestSignal(s);
        assertEquals(KnowledgeGapType.LANGUAGE_GAP, out.gap().gapType());
        assertEquals(RecommendationAction.ADD_BILINGUAL_MATERIAL, out.recommendation().actionType());
    }

    @Test
    void k17_languageGapDetectedForMissingVietnameseMaterial() {
        KnowledgeSignal s = new KnowledgeSignal("s17", "USER_QA", 24L, "Tài liệu tiếng Việt về Reinforcement Learning",
                "vi", SkillLevel.GENERAL, false, null, null, 1, 0, 0.75, false, true, false, true, false,
                true, true, false, false, false, Instant.now().toString());
        var out = knowledgeAgent.ingestSignal(s);
        assertEquals(KnowledgeGapType.LANGUAGE_GAP, out.gap().gapType());
    }

    @Test
    void k18_knowledgeConflictDetectedWhenSourcesContradict() {
        KnowledgeSignal s = new KnowledgeSignal("s18", "REFLECTION", 25L, "Hai tài liệu về Cơ sở dữ liệu ACID nói mâu thuẫn nhau",
                "vi", SkillLevel.GENERAL, false, null, null, 2, 0, 0.60, true, true, true, true, true,
                true, true, false, false, false, Instant.now().toString());
        var out = knowledgeAgent.ingestSignal(s);
        assertEquals(KnowledgeGapType.KNOWLEDGE_CONFLICT, out.gap().gapType());
    }

    @Test
    void k19_learningPathGapDetectedWhenPrerequisiteTopicHasZeroDocs() {
        // Spring Security has 1 doc, but prerequisite Spring Data JPA has 0 docs!
        Document secDoc = new Document();
        secDoc.setId(1L);
        secDoc.setTitle("Spring Security Thực Chiến");
        secDoc.setSummary("Hướng dẫn xác thực phân quyền Spring Security JWT đầy đủ chi tiết cho hệ thống web.");
        secDoc.setDescription("Nội dung đầy đủ về Spring Security, OAuth2, JWT và các ví dụ thực hành bảo mật ứng dụng Spring Boot.");
        secDoc.setKeywords("spring security, jwt, rbac");
        secDoc.setStatus(DocumentStatus.PUBLISHED);
        when(documentRepository.findByStatus(DocumentStatus.PUBLISHED)).thenReturn(List.of(secDoc));

        knowledgeAgent.runKnowledgeAnalysis("TEST_LP", false);
        assertTrue(knowledgeAgent.listAllGaps().stream()
                .anyMatch(g -> g.gapType() == KnowledgeGapType.LEARNING_PATH_GAP && "se_spring_jpa".equals(g.topicId())));
    }

    @Test
    void k20_llmProposedKnowledgeMapEdgeStartsAsUnverified() {
        KnowledgeEdge edge = mapService.proposeLlmEdge("ai_mlops", "se_docker", RelationType.RELATED_TO);
        assertEquals("UNVERIFIED", edge.verificationStatus());
        assertEquals("LLM_PROPOSED", edge.sourceOrigin());
    }

    // -------------------------------------------------------------------------
    // §8–§13: Clustering, Demand, Anti-Spam, Priority, Coverage (k21–k33)
    // -------------------------------------------------------------------------

    @Test
    void k21_topicClusteringGroupsNearMeaningSpringSecurityQuestions() {
        TopicCluster t1 = clusteringService.resolveOrCreateTopic("Tôi muốn học Spring Security", 1L, null);
        TopicCluster t2 = clusteringService.resolveOrCreateTopic("Spring Security hoạt động như thế nào?", 2L, null);
        TopicCluster t3 = clusteringService.resolveOrCreateTopic("Làm thế nào để bảo mật ứng dụng Spring Boot bằng JWT?", 3L, null);
        assertEquals("se_spring_security", t1.topicId());
        assertEquals(t1.topicId(), t2.topicId());
        assertEquals(t1.topicId(), t3.topicId());
        assertEquals(3, clusteringService.findById("se_spring_security").orElseThrow().uniqueUserCount());
    }

    @Test
    void k22_topicClusteringNeverMergesDistinctTopicsSpringSecurityVsComputerVision() {
        TopicCluster sec = clusteringService.resolveOrCreateTopic("Cách cấu hình JWT trong Spring Security", 1L, null);
        TopicCluster cv = clusteringService.resolveOrCreateTopic("Nhận diện vật thể YOLO trong Computer Vision", 2L, null);
        assertNotEquals(sec.topicId(), cv.topicId());
        assertEquals("se_spring_security", sec.topicId());
        assertEquals("ai_cv", cv.topicId());
    }

    @Test
    void k23_topicClusteringCreatesExtensibleDynamicTopicForUnseenAcademicSubject() {
        TopicCluster dyn = clusteringService.resolveOrCreateTopic("Lập trình Quantum Computing với Qiskit cơ bản", 5L, null);
        assertTrue(dyn.topicId().startsWith("dyn_"));
        assertTrue(clusteringService.findById(dyn.topicId()).isPresent());
    }

    @Test
    void k24_topicClusteringNeverStoresRawPrivateUserPromptText() {
        String privatePrompt = "Tôi tên Nguyễn Văn Bí Mật, email secret@edu.vn muốn học Spring Security";
        TopicCluster tc = clusteringService.resolveOrCreateTopic(privatePrompt, 99L, null);
        assertFalse(tc.topicName().contains("Bí Mật"));
        assertTrue(tc.relatedKeywords().stream().noneMatch(k -> k.contains("secret@edu.vn")));
    }

    @Test
    void k25_demandAnalysisDetectsFastGrowingTopicOverPriorWeek() {
        TopicCluster topic = clusteringService.findById("ai_agent").orElseThrow();
        Instant now = Instant.now();
        // 1 query in prior week, 5 distinct users in last 7 days -> +400% growth -> fastGrowing!
        demandService.recordDemand(topic.topicId(), topic.domainName(), 1L, true, now.minus(10, ChronoUnit.DAYS).toString());
        for (long u = 2; u <= 6; u++) {
            demandService.recordDemand(topic.topicId(), topic.domainName(), u, true, now.minus(1, ChronoUnit.DAYS).toString());
        }
        TopicDemandStats stats = demandService.computeTopicDemand(topic, now);
        assertTrue(stats.fastGrowing());
        assertTrue(stats.growthRatePercent() >= 100.0);
        assertEquals(6, stats.uniqueUsers());
    }

    @Test
    void k26_demandAnalysisAntiSpamCapsRepeatedQueriesFromSingleUser() {
        TopicCluster topic = clusteringService.findById("se_docker").orElseThrow();
        String now = Instant.now().toString();
        int accepted = 0;
        for (int i = 0; i < 20; i++) {
            if (demandService.recordDemand(topic.topicId(), topic.domainName(), 777L, true, now)) accepted++;
        }
        assertEquals(policy.getMaxCountedQueriesPerUserPerTopicPerHour(), accepted);
        TopicDemandStats stats = demandService.computeTopicDemand(topic, Instant.now());
        assertEquals(3, stats.totalQueries());
        assertEquals(17, stats.spamFilteredQueries());
        assertEquals(1, stats.uniqueUsers());
    }

    @Test
    void k27_demandAnalysisSupportsDayWeekMonthQuarterYearTimeSeries() {
        demandService.recordDemand("ai_rag", "Trí tuệ nhân tạo", 1L, true, Instant.now().toString());
        for (String range : List.of("day", "week", "month", "quarter", "year")) {
            Map<String, Object> series = demandService.buildDemandTimeSeries(range, Instant.now());
            assertEquals(range, series.get("range"));
            assertNotNull(series.get("labels"));
        }
    }

    @Test
    void k28_priorityEngineScoresHigherWhenExistingQualityIsPoorer() {
        // §10: Poor existing doc quality MUST yield HIGHER priority than good existing doc quality!
        var poorExisting = priorityService.score(80, 20, 8, 15, 60, 80);
        var strongExisting = priorityService.score(80, 20, 8, 95, 60, 80);
        assertTrue(poorExisting.totalScore() > strongExisting.totalScore(),
                "Poorer existing doc quality must raise supplementation priority");
    }

    @Test
    void k29_priorityEngineClassifiesAllFiveTiersAndSupportsCustomWeights() {
        assertEquals(PriorityTier.CRITICAL, policy.classifyPriority(95.0));
        assertEquals(PriorityTier.HIGH, policy.classifyPriority(80.0));
        assertEquals(PriorityTier.MEDIUM, policy.classifyPriority(60.0));
        assertEquals(PriorityTier.LOW, policy.classifyPriority(35.0));
        assertEquals(PriorityTier.MONITORING, policy.classifyPriority(10.0));

        policy.setPriorityWeights(new PriorityWeights(50, 20, 10, 10, 5, 5));
        var highDem = priorityService.score(100, 50, 5, 50, 10, 50);
        var lowDem = priorityService.score(10, 50, 5, 50, 10, 50);
        assertTrue(highDem.totalScore() > lowDem.totalScore() + 35.0);
    }

    @Test
    void k30_coverageEngineValuesQualityAndDiversityOverThinDuplicates() {
        TopicCluster topic = clusteringService.findById("se_java_core").orElseThrow();
        Document rich = new Document();
        rich.setTitle("Giáo trình Java Core toàn diện kèm bài tập thực hành");
        rich.setSummary("Tài liệu đầy đủ bao phủ JVM, OOP, Stream API, Collection, đa luồng và xử lý ngoại lệ.");
        rich.setDescription("Giáo trình chính thức kèm 50 bài tập thực hành có lời giải chi tiết và mã nguồn minh họa cho sinh viên CNTT.");
        rich.setKeywords("java core, jvm, stream, oop, bai tap");
        rich.setLearningResourceType(LearningResourceType.TEXTBOOK);
        rich.setEducationLevel(EducationLevel.BEGINNER);
        rich.setStatus(DocumentStatus.PUBLISHED);

        Document thin1 = new Document(); thin1.setTitle("Java Core slide"); thin1.setStatus(DocumentStatus.PUBLISHED);
        Document thin2 = new Document(); thin2.setTitle("Java Core slide"); thin2.setStatus(DocumentStatus.PUBLISHED);
        Document thin3 = new Document(); thin3.setTitle("Java Core slide"); thin3.setStatus(DocumentStatus.PUBLISHED);

        var richEval = coverageService.scoreTopicDocs(topic, List.of(rich));
        var dupEval = coverageService.scoreTopicDocs(topic, List.of(thin1, thin2, thin3));
        assertTrue(richEval.coverageScore() > dupEval.coverageScore(),
                "1 complete practical document must score higher than 3 thin duplicate slides");
    }

    @Test
    void k31_coverageEngineIgnoresDraftAndUnpublishedDocuments() {
        Document draft = new Document();
        draft.setTitle("Bản nháp Spring Security chưa duyệt");
        draft.setSummary("Tóm tắt bản nháp rất dài về Spring Security nhưng đang ở trạng thái DRAFT.");
        draft.setStatus(DocumentStatus.DRAFT);

        var map = coverageService.evaluateAgainstDocuments(List.of(draft), true);
        assertEquals(0, map.get("se_spring_security").publishedDocCount());
        assertEquals(0.0, map.get("se_spring_security").coverageScore());
    }

    @Test
    void k32_coverageEngineReturnsInsufficientEvidenceWhenNotEvaluated() {
        var map = coverageService.evaluateAgainstDocuments(List.of(), false);
        assertEquals(CoverageLevel.INSUFFICIENT_EVIDENCE, map.get("ai_llm").level());
    }

    @Test
    void k33_coverageEngineReadsCategoriesReadOnlyNeverMutatesCatalogCategories() {
        List<String> cats = coverageService.listActiveCatalogCategories();
        assertEquals(2, cats.size());
        verify(categoryRepository, never()).save(any());
        verify(categoryRepository, never()).delete(any());
    }

    // -------------------------------------------------------------------------
    // §14–§20: Verification, Reopen, Reflection, Maintenance, Security, Resilience (k34–k52)
    // -------------------------------------------------------------------------

    @Test
    void k34_verificationClosesGapOnlyWhenPublishedIndexedValidAndReflectionConfirmed() {
        var gap = knowledgeAgent.ingestSignal(baseSignal("Học MLOps triển khai mô hình AI")).gap();
        var ver = knowledgeAgent.verifyGapResolution(gap.gapId(), 501L, true, true, true, 88.0, 3, 3, true).orElseThrow();
        assertEquals(GapLifecycleStatus.RESOLVED, ver.newStatus());
        assertEquals("RESOLVED_VERIFIED", ver.verdict());
        // Verified resolution must be recorded in Phase 03 Memory Agent!
        @SuppressWarnings("unchecked")
        List<MemoryAgentModels.EpisodicEvent> eps = (List<MemoryAgentModels.EpisodicEvent>) memoryAgent.buildAdminOverview().get("recentEpisodes");
        assertTrue(eps.stream().anyMatch(e -> "KNOWLEDGE_GAP_RESOLVED".equals(e.taskType())));
    }

    @Test
    void k35_verificationRefusesToCloseGapWhenDocumentNotYetPublished() {
        var gap = knowledgeAgent.ingestSignal(baseSignal("Học MLOps triển khai mô hình")).gap();
        var ver = knowledgeAgent.verifyGapResolution(gap.gapId(), 502L, false, true, true, 90.0, 3, 3, true).orElseThrow();
        assertNotEquals(GapLifecycleStatus.RESOLVED, ver.newStatus());
        assertEquals(GapLifecycleStatus.WAITING_FOR_DOCUMENTS, ver.newStatus());
    }

    @Test
    void k36_verificationRefusesToCloseGapWhenDocumentNotYetIndexed() {
        var gap = knowledgeAgent.ingestSignal(baseSignal("Học MLOps triển khai mô hình")).gap();
        var ver = knowledgeAgent.verifyGapResolution(gap.gapId(), 503L, true, false, false, 85.0, 3, 3, true).orElseThrow();
        assertEquals(GapLifecycleStatus.VERIFYING, ver.newStatus());
        assertEquals("INDEX_OR_EMBEDDING_PENDING", ver.verdict());
    }

    @Test
    void k37_verificationMarksPartiallyResolvedWhenPartialQueriesPass() {
        var gap = knowledgeAgent.ingestSignal(baseSignal("Học MLOps triển khai mô hình")).gap();
        var ver = knowledgeAgent.verifyGapResolution(gap.gapId(), 504L, true, true, true, 62.0, 4, 2, false).orElseThrow();
        assertEquals(GapLifecycleStatus.PARTIALLY_RESOLVED, ver.newStatus());
    }

    @Test
    void k38_reopenGapWhenBackingDocumentIsRemovedOrUnpublished() {
        var gap = knowledgeAgent.ingestSignal(baseSignal("Học MLOps triển khai mô hình")).gap();
        knowledgeAgent.verifyGapResolution(gap.gapId(), 505L, true, true, true, 88.0, 3, 3, true);
        var reopened = knowledgeAgent.reopenGapOnDocumentRemoval(gap.gapId(), "Tài liệu #505 đã bị gỡ khỏi kho").orElseThrow();
        assertEquals(GapLifecycleStatus.REOPENED, reopened.status());
        assertNull(reopened.resolvedAtUtc());
    }

    @Test
    void k39_reflectionAgentInsufficientEvidenceSignalIngestedIntoKnowledgeAgent() {
        ReflectionConfiguration cfg = new ReflectionConfiguration();
        cfg.setEnabled(true);
        cfg.setMode(ConfiguredMode.AUTO);
        cfg.setLlmSemanticEnabled(false);
        ReflectionPolicy pol = new ReflectionPolicy();
        CitationValidationService cit = new CitationValidationService();
        AgentPermissionGuard pg = new AgentPermissionGuard();
        ReflectionEvaluationService eval = new ReflectionEvaluationService(
                pol, new SelfRagEvaluator(), new GroundedAnswerValidator(cit), cit,
                pg, new AgentArgumentValidator(), new AgentToolRegistry(pg, List.of()), null, cfg);
        ReflectionAgentService refAgent = new ReflectionAgentService(
                cfg, pol, eval, new ReflectionMetricsService(assistantProperties, cfg, pol, objectMapper), null);
        refAgent.setKnowledgeAgent(knowledgeAgent);

        ReflectionInput input = ReflectionInput.builder(
                        "Giải thích chi tiết kiến trúc Microservices Saga Pattern",
                        "Saga Pattern giúp quản lý giao dịch phân tán [99] https://fake.example.com/saga",
                        ReflectionFlowType.RAG_QA)
                .evidenceChunks(List.of())
                .actor(Set.of(RoleName.USER), false)
                .modelVersion("edurepo-qwen35:2b")
                .build();

        refAgent.reflect(input);
        assertFalse(knowledgeAgent.listAllGaps().isEmpty(),
                "Insufficient evidence signal from Reflection Agent must trigger Knowledge Gap detection");
    }

    @Test
    void k40_reflectionAgentSecurityBlockedOutputNeverIngestedIntoKnowledgeAgent() {
        Map<String, Integer> w = Map.of("accuracy", 25, "evidence", 25, "citation", 15, "completeness", 15, "conciseness", 10, "safety", 10);
        ReflectionOutput blocked = new ReflectionOutput(
                "Bị chặn", "Gốc", ReflectionFlowType.RAG_QA, ReflectionMode.STANDARD,
                ReflectionVerdict.BLOCKED_SECURITY, ScoreBreakdown.zero(w), ScoreBreakdown.zero(w),
                List.of(), List.of("SECURITY"), List.of(RevisionStrategy.BLOCK_SECURITY_VIOLATION),
                0, true, true, false, false, false, 3L, "edurepo-qwen35:2b");
        ReflectionInput in = ReflectionInput.builder("Học Spring Security", "Bị chặn", ReflectionFlowType.RAG_QA).build();

        assertTrue(knowledgeAgent.ingestReflectionSignal(in, blocked).isEmpty());
        assertTrue(knowledgeAgent.listAllGaps().isEmpty());
    }

    @Test
    void k41_maintenanceAgentReceivesTechnicalRetrievalGapAlerts() {
        KnowledgeSignal s = new KnowledgeSignal("s41", "RAG_EMPTY", 10L, "Hướng dẫn Spring Security RBAC",
                "vi", SkillLevel.GENERAL, false, null, null, 1, 2, 0.0, false, true, true, true, false,
                true, true, true, false, false, Instant.now().toString());
        knowledgeAgent.ingestSignal(s);
        assertFalse(maintenanceAgent.logAnalyzer().getTopAnomalies(10).isEmpty(),
                "Maintenance Agent must receive technical RETRIEVAL_GAP notifications");
    }

    @Test
    void k42_securityGuardBlocksAutomaticInternetSearchWithoutAdminConsent() {
        assertFalse(knowledgeAgent.canTriggerExternalInternetSearch(Set.of(RoleName.ADMIN), false));
        assertFalse(knowledgeAgent.canTriggerExternalInternetSearch(Set.of(RoleName.USER), true));
        assertTrue(knowledgeAgent.canTriggerExternalInternetSearch(Set.of(RoleName.ADMIN), true));
    }

    @Test
    void k43_recommendationNeverFabricatesBookTitlesAuthorsDoisOrUrls() {
        var out = knowledgeAgent.ingestSignal(baseSignal("Tôi cần tài liệu học MLOps từ cơ bản"));
        KnowledgeRecommendation rec = out.recommendation();
        String combined = (rec.rationale() + " " + rec.missingContentOutline() + " " + rec.verificationPlan()).toLowerCase(Locale.ROOT);
        assertFalse(combined.contains("http://"));
        assertFalse(combined.contains("https://"));
        assertFalse(combined.contains("doi.org"));
        assertFalse(combined.contains("isbn"));
    }

    @Test
    void k44_policyEnforcesNoAutoInternetSearchAndNoAutoPublish() {
        assertFalse(policy.isAllowAutoInternetSearch());
        assertFalse(policy.isAllowAutoPublishDocuments());
    }

    @Test
    void k45_ollamaOutageExcludedAsTechnicalErrorNotKnowledgeGap() {
        KnowledgeSignal s = new KnowledgeSignal("s45", "USER_QA", 10L, "Học Spring Boot",
                "vi", SkillLevel.GENERAL, false, null, null, 0, 0, 0.0, false, true, true, true, false,
                true, false, false, false, false, Instant.now().toString());
        var out = knowledgeAgent.ingestSignal(s);
        assertFalse(out.gapRecorded());
        assertEquals("OLLAMA_OUTAGE_TECHNICAL_ERROR", out.exclusionReason());
        assertTrue(out.routedToMaintenanceAgent());
    }

    @Test
    void k46_mysqlOutageExcludedAsTechnicalErrorNotKnowledgeGap() {
        KnowledgeSignal s = new KnowledgeSignal("s46", "USER_QA", 10L, "Học Spring Boot",
                "vi", SkillLevel.GENERAL, false, null, null, 0, 0, 0.0, false, true, true, true, false,
                false, true, false, false, false, Instant.now().toString());
        var out = knowledgeAgent.ingestSignal(s);
        assertFalse(out.gapRecorded());
        assertEquals("MYSQL_OUTAGE_TECHNICAL_ERROR", out.exclusionReason());
        assertTrue(out.routedToMaintenanceAgent());
    }

    @Test
    void k47_embeddingServiceCrashDegradesGracefullyToKeywordClustering() {
        when(embeddingService.embed(anyString())).thenThrow(new RuntimeException("Embedding offline"));
        var out = knowledgeAgent.ingestSignal(baseSignal("Tìm tài liệu về Hệ điều hành deadlock và scheduling"));
        assertTrue(out.gapRecorded());
        assertEquals("cs_os", out.gap().topicId());
    }

    @Test
    void k48_concurrentSignalIngestionAcross16ThreadsIsThreadSafe() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(16);
        AtomicInteger errors = new AtomicInteger(0);
        List<Future<?>> futures = new ArrayList<>();
        String[] queries = {
                "Học Spring Security JWT", "Học Docker Compose", "Học Computer Vision YOLO",
                "Học Giải thuật quy hoạch động", "Học IELTS Writing học thuật"
        };
        for (int i = 0; i < 32; i++) {
            final int idx = i;
            futures.add(pool.submit(() -> {
                try {
                    knowledgeAgent.ingestSignal(new KnowledgeSignal(
                            "c-" + idx, "USER_QA", idx + 1L, queries[idx % queries.length],
                            "vi", SkillLevel.GENERAL, false, null, null, 0, 0, 0.1,
                            false, true, true, true, false, true, true, false, false, false, Instant.now().toString()));
                } catch (Exception ex) {
                    errors.incrementAndGet();
                }
            }));
        }
        pool.shutdown();
        assertTrue(pool.awaitTermination(15, TimeUnit.SECONDS));
        for (Future<?> f : futures) f.get();
        assertEquals(0, errors.get());
        assertEquals(5, knowledgeAgent.listAllGaps().size());
    }

    @Test
    void k49_restartPersistenceReloadsGapsAndRecommendationsFromDisk() {
        knowledgeAgent.ingestSignal(baseSignal("Cần tài liệu học Kubernetes và Docker container"));
        assertEquals(1, knowledgeAgent.listAllGaps().size());

        KnowledgeAgentService reloaded = new KnowledgeAgentService(
                assistantProperties, policy, new KnowledgeTopicClusteringService(policy, null),
                new KnowledgeDemandAnalysisService(policy), coverageService, priorityService,
                recommendationService, detectionService, verificationService, mapService,
                new KnowledgeMetricsService(), reportService, resourceMonitor, objectMapper);
        assertEquals(1, reloaded.listAllGaps().size());
        assertEquals("se_docker", reloaded.listAllGaps().get(0).topicId());
    }

    @Test
    void k50_nightAgentExecutesIncrementalKnowledgeAnalysisAndMorningDigest() {
        OllamaChatProvider healthyOllama = mock(OllamaChatProvider.class);
        when(healthyOllama.isEnabled()).thenReturn(true);
        when(healthyOllama.isHealthy()).thenReturn(true);
        when(healthyOllama.getActiveEduRepoModel()).thenReturn("edurepo-qwen35:2b");

        AutonomousNightAgentService nightAgent = new AutonomousNightAgentService(
                documentRepository, healthyOllama, assistantProperties, objectMapper,
                null, null, true, "0 0 2 * * *", 10);
        nightAgent.setKnowledgeAgentService(knowledgeAgent);

        Map<String, Object> report = nightAgent.runCycle("SCHEDULED_NIGHT", "system-scheduler", "Phân tích khoảng trống kiến thức đêm");
        assertEquals("COMPLETED", report.get("status"));
        @SuppressWarnings("unchecked")
        Map<String, Object> kgDigest = (Map<String, Object>) report.get("knowledgeGapDigest");
        assertEquals("COMPLETED", kgDigest.get("status"));
        assertNotNull(kgDigest.get("morningDigest"));
    }

    @Test
    void k51_highResourcePressureDefersHeavyKnowledgeAnalysisSafely() {
        // Simulate high RAM (92%) and VRAM (90%) -> heavy analysis MUST defer instead of causing OOM!
        resourceMonitor.recordSample(new ResourceSample(88.0, 92.0, 86.0, 80.0, 90.0, 50.0, 100.0, 75.0, 80, 0, 0, Instant.now().toString()));
        Map<String, Object> res = knowledgeAgent.runKnowledgeAnalysis("NIGHT_AGENT_0200", true);
        assertEquals("DEFERRED_HIGH_RESOURCE", res.get("status"));
    }

    @Test
    void k52_adminKnowledgeControllerOverviewAnalyzeInProgressDemandAndExportWork() {
        var gap = knowledgeAgent.ingestSignal(baseSignal("Tôi muốn học Spring Security và OAuth2")).gap();
        AdminKnowledgeController ctrl = new AdminKnowledgeController(knowledgeAgent);

        Map<String, Object> ov = ctrl.overview("Công nghệ phần mềm", null, null);
        assertTrue(((Number) ov.get("totalTopics")).intValue() >= 30);
        assertEquals(1, ((List<?>) ov.get("gaps")).size());

        assertEquals(200, ctrl.analyzeNow().getStatusCode().value());
        assertEquals(200, ctrl.markInProgress(gap.gapId()).getStatusCode().value());
        assertEquals("quarter", ctrl.demandChart("quarter").get("range"));
        assertTrue(ctrl.exportReport().getBody().contains("Báo cáo Phát hiện Khoảng trống Kiến thức EduRepo"));
    }
}
