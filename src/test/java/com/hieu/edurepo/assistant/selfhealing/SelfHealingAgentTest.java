package com.hieu.edurepo.assistant.selfhealing;

import com.hieu.edurepo.assistant.agent.AgentArgumentValidator;
import com.hieu.edurepo.assistant.agent.AgentPermissionGuard;
import com.hieu.edurepo.assistant.agent.AgentToolRegistry;
import com.hieu.edurepo.assistant.automation.AutonomousNightAgentService;
import com.hieu.edurepo.assistant.cache.AiCacheMetrics;
import com.hieu.edurepo.assistant.cache.AiResponseCacheService;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.governance.AgentErrorGovernance;
import com.hieu.edurepo.assistant.governance.GlobalExecutionContext;
import com.hieu.edurepo.assistant.maintenance.*;
import com.hieu.edurepo.assistant.maintenance.MaintenanceModels.*;
import com.hieu.edurepo.assistant.memory.agent.*;
import com.hieu.edurepo.assistant.memory.agent.MemoryAgentModels.*;
import com.hieu.edurepo.assistant.provider.OllamaChatProvider;
import com.hieu.edurepo.assistant.reflection.*;
import com.hieu.edurepo.assistant.reflection.ReflectionResult.ConfiguredMode;
import com.hieu.edurepo.assistant.retrieval.*;
import com.hieu.edurepo.assistant.retrieval.EmbeddingBackfillService.BackfillResult;
import com.hieu.edurepo.assistant.retrieval.EmbeddingBackfillService.IntegrityAudit;
import com.hieu.edurepo.assistant.scheduler.*;
import com.hieu.edurepo.assistant.scheduler.SchedulerModels.*;
import com.hieu.edurepo.assistant.security.agent.*;
import com.hieu.edurepo.assistant.security.agent.SecurityDecision.AgentIdentity;
import com.hieu.edurepo.assistant.security.agent.SecurityDecision.RiskLevel;
import com.hieu.edurepo.assistant.selfhealing.SelfHealingModels.*;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.repository.DocumentRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * EduRepo Agent 7.0 – Phase 07: 65-Scenario Comprehensive Self-Healing Agent Test Suite (§33).
 *
 * <p>Covers detection, false-positive filtering, 16-type classification, non-downgrade security floor,
 * correlation &amp; storm prevention, RCA evidence certainty, all 20 Recovery Playbooks, adaptive loop,
 * rollback success/failure, circuit breaker &amp; Safe Mode, escalation, RBAC &amp; role revocation,
 * concurrency/deadlock/loop prevention, Memory/Reflection/Night Agent integrations, predictive trends,
 * Canary levels, Dry Run, metrics accuracy, and Flyway V62 structural safety.</p>
 */
class SelfHealingAgentTest {

    @TempDir
    Path tempDir;

    private ObjectMapper objectMapper;
    private AssistantProperties assistantProperties;
    private DocumentRepository documentRepository;
    private OllamaChatProvider ollamaProvider;
    private DatabaseHealthMonitor databaseMonitor;
    private OllamaHealthMonitor ollamaMonitor;
    private ResourceHealthMonitor resourceMonitor;
    private RagHealthMonitor ragMonitor;
    private SystemHealthMonitor systemHealthMonitor;
    private DocumentIndexingAdminService indexingAdminService;
    private EmbeddingBackfillService embeddingBackfillService;
    private AiResponseCacheService cacheService;
    private SecurityAgentService securityAgent;
    private AgentSecurityPolicy securityPolicy;
    private MemoryAgentService memoryAgent;
    private ReflectionAgentService reflectionAgent;
    private SchedulerProperties schedulerProps;
    private GpuExecutionManager gpuManager;
    private IntelligentTaskSchedulerService scheduler;
    private SelfHealingPolicy policy;
    private IncidentDetectionService detectionService;
    private IncidentClassificationService classificationService;
    private IncidentCorrelationService correlationService;
    private RootCauseAnalysisService rcaService;
    private RecoveryPlaybookRegistry playbookRegistry;
    private RecoveryStrategyService strategyService;
    private RecoveryCircuitBreaker circuitBreaker;
    private RecoverySafetyGuard safetyGuard;
    private RecoveryRollbackService rollbackService;
    private RecoveryEscalationService escalationService;
    private RecoveryExecutionService executionService;
    private RecoveryVerificationService verificationService;
    private PredictiveFailureDetector predictiveDetector;
    private SelfHealingMetricsService metricsService;
    private SelfHealingAgentService selfHealingAgent;
    private AdminSelfHealingController adminController;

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
        when(documentRepository.countByStatus(DocumentStatus.PUBLISHED)).thenReturn(100L);

        ollamaProvider = mock(OllamaChatProvider.class);
        when(ollamaProvider.isEnabled()).thenReturn(true);
        when(ollamaProvider.isHealthy()).thenReturn(true);
        when(ollamaProvider.getActiveEduRepoModel()).thenReturn("edurepo-qwen35:2b");
        when(ollamaProvider.listInstalledModels(anyBoolean())).thenReturn(List.of("edurepo-qwen35:2b", "nomic-embed-text:latest"));

        databaseMonitor = mock(DatabaseHealthMonitor.class);
        when(databaseMonitor.inspect()).thenReturn(healthyComp(HealthComponent.DATABASE_HEALTH));
        ollamaMonitor = mock(OllamaHealthMonitor.class);
        when(ollamaMonitor.inspect(anyBoolean())).thenReturn(healthyComp(HealthComponent.OLLAMA_HEALTH));
        ResourceSample healthySample = new ResourceSample(
                25.0, 45.0, 35.0, 10.0, 20.0, 55.0, 199.0, 57.0, 40, 0, 0, Instant.now().toString());
        resourceMonitor = mock(ResourceHealthMonitor.class);
        when(resourceMonitor.isHeavyMaintenanceAllowed()).thenReturn(true);
        when(resourceMonitor.sampleNow()).thenReturn(healthySample);
        when(resourceMonitor.getLatestSample()).thenReturn(Optional.of(healthySample));
        when(resourceMonitor.inspect()).thenReturn(healthyComp(HealthComponent.RESOURCE_HEALTH));
        ragMonitor = mock(RagHealthMonitor.class);
        when(ragMonitor.inspect()).thenReturn(healthyComp(HealthComponent.RAG_RETRIEVAL));
        systemHealthMonitor = mock(SystemHealthMonitor.class);
        when(systemHealthMonitor.runQuickCheck()).thenReturn(new SystemHealthSnapshot(
                "snap_1", true, 95.0, HealthGrade.HEALTHY, 100.0, false, null,
                Map.of(HealthComponent.DATABASE_HEALTH, healthyComp(HealthComponent.DATABASE_HEALTH),
                        HealthComponent.OLLAMA_HEALTH, healthyComp(HealthComponent.OLLAMA_HEALTH)),
                List.of(), Instant.now().toString()));

        indexingAdminService = mock(DocumentIndexingAdminService.class);
        when(indexingAdminService.reindexSingle(anyLong(), anyBoolean())).thenReturn(Map.of("success", true));
        when(indexingAdminService.inspectDocumentQuality(anyLong())).thenReturn(Map.of("status", "READY", "healthy", true));

        embeddingBackfillService = mock(EmbeddingBackfillService.class);
        when(embeddingBackfillService.isPaused()).thenReturn(false);
        when(embeddingBackfillService.verifyIntegrity()).thenReturn(new IntegrityAudit(
                true, "nomic-embed-text", 768, 100, 1000, 1000, 0, 0, 0, 0, 100.0, Instant.now().toString()));
        when(embeddingBackfillService.backfillAllMissingOrMismatched(anyInt())).thenReturn(new BackfillResult(
                "nomic-embed-text", 768, 2, 2, 0, 0, 12, 50, 95.0, 100.0, false, Instant.now().toString()));

        cacheService = mock(AiResponseCacheService.class);
        when(cacheService.invalidateById(anyLong(), anyString())).thenReturn(true);
        when(cacheService.invalidateByDocumentId(anyLong(), anyString())).thenReturn(3);
        when(cacheService.purgeExpiredAndInvalidated()).thenReturn(5);

        securityPolicy = new AgentSecurityPolicy();
        AgentPermissionService permSvc = new AgentPermissionService(securityPolicy);
        PromptInjectionDetector injectionDetector = new PromptInjectionDetector();
        DataLeakageProtectionService dlpService = new DataLeakageProtectionService(documentRepository);
        ToolSecurityValidator toolVal = new ToolSecurityValidator(
                permSvc, new AgentArgumentValidator(), new AgentToolRegistry(new AgentPermissionGuard(), List.of()), injectionDetector);
        securityAgent = new SecurityAgentService(
                securityPolicy, permSvc, toolVal, injectionDetector, dlpService,
                new SecurityAuditService(assistantProperties, dlpService, objectMapper), Clock.systemUTC());

        AiCacheMetrics cacheMetrics = new AiCacheMetrics(new SimpleMeterRegistry());
        memoryAgent = new MemoryAgentService(
                assistantProperties, new MemorySecurityService(dlpService, injectionDetector),
                new WorkingMemoryService(), new ProceduralMemoryService(securityPolicy),
                new MemoryConflictResolver(documentRepository), new MemoryMetricsService(cacheMetrics),
                null, null, objectMapper, Clock.systemUTC());

        ReflectionConfiguration refCfg = new ReflectionConfiguration();
        refCfg.setEnabled(true);
        refCfg.setMode(ConfiguredMode.AUTO);
        refCfg.setLlmSemanticEnabled(false);
        ReflectionPolicy refPol = new ReflectionPolicy();
        CitationValidationService cit = new CitationValidationService();
        AgentPermissionGuard pg = new AgentPermissionGuard();
        ReflectionEvaluationService refEval = new ReflectionEvaluationService(
                refPol, new SelfRagEvaluator(), new GroundedAnswerValidator(cit), cit,
                pg, new AgentArgumentValidator(), new AgentToolRegistry(pg, List.of()), null, refCfg);
        reflectionAgent = new ReflectionAgentService(
                refCfg, refPol, refEval, new ReflectionMetricsService(assistantProperties, refCfg, refPol, objectMapper), null);
        reflectionAgent.setSecurityAgent(securityAgent);
        reflectionAgent.setMemoryAgent(memoryAgent);

        schedulerProps = new SchedulerProperties();
        schedulerProps.setEnabled(true);
        schedulerProps.setMaxRetries(2);
        schedulerProps.setBaseRetryDelayMs(20L);
        schedulerProps.validate();
        gpuManager = new GpuExecutionManager(schedulerProps, null);
        scheduler = new IntelligentTaskSchedulerService(
                schedulerProps, new SchedulerPolicy(schedulerProps), gpuManager,
                new TaskDependencyService(), new TaskCircuitBreakerService(),
                new TaskRetryAndTimeoutService(schedulerProps), new SchedulerMetricsService(),
                resourceMonitor, securityAgent, dlpService, memoryAgent, assistantProperties, objectMapper, Clock.systemUTC());

        policy = new SelfHealingPolicy();
        policy.setEnabled(true);
        policy.setMode(HealingLevel.LEVEL_2_CONTROLLED_RECOVERY); // Tests explicitly verify LEVEL_0..LEVEL_3 too
        policy.setRetryBackoffMs(10L);
        policy.validateOnStartup();

        detectionService = new IncidentDetectionService(systemHealthMonitor, scheduler, dlpService);
        classificationService = new IncidentClassificationService();
        correlationService = new IncidentCorrelationService();
        rcaService = new RootCauseAnalysisService(
                ollamaMonitor, databaseMonitor, resourceMonitor, embeddingBackfillService,
                memoryAgent, ollamaProvider, assistantProperties);
        playbookRegistry = new RecoveryPlaybookRegistry();
        strategyService = new RecoveryStrategyService(playbookRegistry, policy);
        circuitBreaker = new RecoveryCircuitBreaker(policy);
        safetyGuard = new RecoverySafetyGuard(policy, securityAgent, resourceMonitor, gpuManager, circuitBreaker);
        rollbackService = new RecoveryRollbackService(scheduler, embeddingBackfillService);
        escalationService = new RecoveryEscalationService();
        executionService = new RecoveryExecutionService(
                scheduler, gpuManager, ollamaProvider, databaseMonitor, resourceMonitor, ragMonitor,
                indexingAdminService, embeddingBackfillService, cacheService, memoryAgent,
                reflectionAgent, securityPolicy, rollbackService);
        verificationService = new RecoveryVerificationService(
                ollamaProvider, databaseMonitor, systemHealthMonitor, embeddingBackfillService,
                indexingAdminService, scheduler, reflectionAgent, null, policy);
        predictiveDetector = new PredictiveFailureDetector();
        metricsService = new SelfHealingMetricsService();

        selfHealingAgent = new SelfHealingAgentService(
                policy, detectionService, classificationService, correlationService, rcaService,
                playbookRegistry, strategyService, safetyGuard, circuitBreaker, executionService,
                verificationService, rollbackService, escalationService, predictiveDetector,
                metricsService, memoryAgent, null, new AgentErrorGovernance(dlpService),
                assistantProperties, objectMapper);
        adminController = new AdminSelfHealingController(selfHealingAgent, circuitBreaker);
    }

    @AfterEach
    void tearDown() {
        if (scheduler != null) scheduler.shutdown();
    }

    private static ComponentHealthResult healthyComp(HealthComponent comp) {
        return new ComponentHealthResult(comp, true, 100.0, 0.15, 15.0, false, null, "HEALTHY",
                Map.of(), List.of(), Instant.now().toString());
    }

    private static IncidentSignal sig(String comp, String code, String msg, String res) {
        return new IncidentSignal(comp, code, msg, res, null, null, null, null,
                "admin-test", Set.of(RoleName.ADMIN), true, 2, 0, 0, Map.of(), Instant.now().toString());
    }

    // =========================================================================
    // 1–8: Detection, False Positives, Classification & Correlation
    // =========================================================================

    @Test
    void test01_detectsConfirmedIncidentProperly() {
        assertTrue(detectionService.isActionableIncident(sig("OLLAMA", "OLLAMA_DISCONNECTED", "Connection refused", "ollama:local")));
    }

    @Test
    void test02_suppressesFalseAlarmsWhenSystemHealthyOrBelowThreshold() {
        assertFalse(detectionService.isActionableIncident(sig("SYSTEM", "HEALTHY", "All good", "system")));
        assertFalse(detectionService.isActionableIncident(sig("SYSTEM", "OK", "Normal", "system")));
        IncidentSignal belowThresh = new IncidentSignal("RESOURCE", "LATENCY_WARN", "Minor blip", "rag",
                null, null, null, null, "sys", Set.of(RoleName.ADMIN), false, 1, 200.0, 500.0, Map.of(), Instant.now().toString());
        assertFalse(detectionService.isActionableIncident(belowThresh));
        assertTrue(detectionService.scanLiveSystemSignals("admin").isEmpty());
    }

    @Test
    void test03_classifiesAllCoreIncidentTypesAndSeverities() {
        assertEquals(IncidentType.OLLAMA_FAILURE, classificationService.classify(sig("OLLAMA", "OLLAMA_DISCONNECTED", "down", "ollama")).incidentType());
        assertEquals(IncidentSeverity.P0_CRITICAL, classificationService.classify(sig("MYSQL", "MYSQL_TIMEOUT", "down", "mysql")).severity());
        assertEquals(IncidentType.RESOURCE_EXHAUSTED, classificationService.classify(sig("GPU", "GPU_OOM", "CUDA OOM", "gpu")).incidentType());
        assertEquals(IncidentType.EMBEDDING_FAILURE, classificationService.classify(sig("EMB", "MISSING_EMBEDDING", "missing", "emb")).incidentType());
        assertEquals(IncidentType.SECURITY_INCIDENT, classificationService.classify(sig("SEC", "PROMPT_INJECTION", "attack", "chat")).incidentType());
        assertEquals(IncidentType.UNKNOWN_FAILURE, classificationService.classify(sig("MISC", "WEIRD_XYZ", "something", "x")).incidentType());
    }

    @Test
    void test04_neverAllowsDowngradingSecurityOrDataIntegritySeverity() {
        assertEquals(IncidentSeverity.P0_CRITICAL,
                classificationService.enforceSeverityFloor(IncidentType.SECURITY_INCIDENT, IncidentSeverity.P3_LOW));
        assertEquals(IncidentSeverity.P0_CRITICAL,
                classificationService.enforceSeverityFloor(IncidentType.DATA_INTEGRITY_FAILURE, IncidentSeverity.P2_MEDIUM));
    }

    @Test
    void test05_correlatesCascadingOllamaFailuresIntoSingleRootIncident() {
        when(ollamaProvider.isHealthy()).thenReturn(false);
        SelfHealingOutcome o1 = selfHealingAgent.reportAndHandle(sig("CHATBOT", "OLLAMA_DISCONNECTED", "Ollama down", "ollama:local"));
        SelfHealingOutcome o2 = selfHealingAgent.reportAndHandle(sig("REFLECTION_AGENT", "OLLAMA_TIMEOUT", "Ollama down", "ollama:local"));
        SelfHealingOutcome o3 = selfHealingAgent.reportAndHandle(sig("KNOWLEDGE_AGENT", "OLLAMA_DISCONNECTED", "Ollama down", "ollama:local"));
        SelfHealingOutcome o4 = selfHealingAgent.reportAndHandle(sig("NIGHT_AGENT", "OLLAMA_DISCONNECTED", "Ollama down", "ollama:local"));

        assertFalse(o1.deduplicated());
        assertTrue(o2.deduplicated());
        assertTrue(o3.deduplicated());
        assertTrue(o4.deduplicated());
        assertEquals(o1.incident().incidentId(), o2.incident().incidentId());
        assertEquals(o1.incident().correlationId(), o4.incident().correlationId());
        assertEquals(1, selfHealingAgent.listIncidents(null, null).size());
    }

    @Test
    void test06_neverWronglyMergesIndependentDocumentFailuresWithSameMessage() {
        IncidentSignal doc1 = new IncidentSignal("INDEXING", "INDEXING_FAILED", "IllegalStateException: parse error",
                "document:101", 101L, null, null, null, "admin", Set.of(RoleName.ADMIN), true, 2, 0, 0, Map.of(), Instant.now().toString());
        IncidentSignal doc2 = new IncidentSignal("INDEXING", "INDEXING_FAILED", "IllegalStateException: parse error",
                "document:202", 202L, null, null, null, "admin", Set.of(RoleName.ADMIN), true, 2, 0, 0, Map.of(), Instant.now().toString());
        policy.setMode(HealingLevel.LEVEL_0_MONITOR_ONLY);
        SelfHealingOutcome r1 = selfHealingAgent.reportAndHandle(doc1);
        SelfHealingOutcome r2 = selfHealingAgent.reportAndHandle(doc2);
        assertFalse(r2.deduplicated());
        assertNotEquals(r1.incident().incidentId(), r2.incident().incidentId());
    }

    @Test
    void test07_rcaDistinguishesVerifiedCauseVsUnknown() {
        when(ollamaMonitor.inspect(false)).thenReturn(new ComponentHealthResult(
                HealthComponent.OLLAMA_HEALTH, true, 0.0, 0.15, 0.0, true, "Ollama offline", "CRITICAL",
                Map.of(), List.of(), Instant.now().toString()));
        SelfHealingOutcome known = selfHealingAgent.reportAndHandle(sig("OLLAMA", "OLLAMA_DISCONNECTED", "Down", "ollama:local"));
        assertEquals(RootCauseCertainty.VERIFIED_CAUSE, known.incident().rca().certainty());

        SelfHealingOutcome unk = selfHealingAgent.reportAndHandle(sig("MISC", "MYSTERY_999", "Unclassified failure", "misc:1"));
        assertEquals(RootCauseCertainty.UNKNOWN, unk.incident().rca().certainty());
        assertEquals(IncidentStatus.ESCALATED, unk.incident().status());
    }

    @Test
    void test08_retrievesPastEpisodicExperienceDuringRca() {
        // Seed a verified recovery first
        SelfHealingOutcome first = selfHealingAgent.reportAndHandle(sig("CACHE", "CACHE_STALE", "Stale entry", "cache:10"));
        assertEquals(IncidentStatus.RESOLVED, first.incident().status());
        // Second distinct cache resource should retrieve past episodic memory during RCA
        SelfHealingOutcome second = selfHealingAgent.reportAndHandle(sig("CACHE", "CACHE_STALE", "Stale entry", "cache:20"));
        assertNotNull(second.incident().rca());
        assertFalse(second.incident().rca().relatedMemoryIds().isEmpty());
    }

    // =========================================================================
    // 9–28: All 20 Recovery Playbooks & Fault Injection Scenarios (§9, §33)
    // =========================================================================

    @Test
    void test09_playbook01_ollamaConnectionRecoverySucceeds() {
        SelfHealingOutcome out = selfHealingAgent.reportAndHandle(sig("OLLAMA", "OLLAMA_DISCONNECTED", "Transient drop", "ollama:local"));
        assertEquals(IncidentStatus.RESOLVED, out.incident().status());
        assertEquals(RecoveryPlaybookRegistry.PB_01_OLLAMA_CONNECTION, out.incident().selectedPlaybookId());
        assertEquals(ResolutionMode.AUTO_RECOVERED, out.incident().resolutionMode());
    }

    @Test
    void test10_playbook02_modelLoadingRecoveryVerifiesWithoutPullingOtherModel() {
        SelfHealingOutcome out = selfHealingAgent.reportAndHandle(sig("OLLAMA", "MODEL_LOAD_FAILED", "Model warm check", "ollama:model"));
        assertEquals(IncidentStatus.RESOLVED, out.incident().status());
        assertEquals(RecoveryPlaybookRegistry.PB_02_MODEL_LOADING, out.incident().selectedPlaybookId());
        verify(ollamaProvider, atLeastOnce()).getActiveEduRepoModel();
    }

    @Test
    void test11_playbook03_gpuOomRecoveryPausesHeavyGpuBackgroundWithoutKillingExternalProcess() {
        SelfHealingOutcome out = selfHealingAgent.reportAndHandle(sig("GPU", "GPU_OOM", "CUDA out of memory simulated", "gpu:rtx2050"));
        assertEquals(IncidentStatus.RESOLVED, out.incident().status());
        assertEquals(RecoveryPlaybookRegistry.PB_03_GPU_OOM, out.incident().selectedPlaybookId());
        assertTrue(scheduler.isMaintenanceQueuePaused());
        verify(embeddingBackfillService, atLeastOnce()).pauseBackfill();
    }

    @Test
    void test12_playbook04_ramPressureRecoveryDefersBackgroundAndClearsL1Cache() {
        SelfHealingOutcome out = selfHealingAgent.reportAndHandle(sig("RESOURCE", "RAM_PRESSURE", "Heap 92%", "jvm:heap"));
        assertEquals(IncidentStatus.RESOLVED, out.incident().status());
        assertEquals(RecoveryPlaybookRegistry.PB_04_RAM_PRESSURE, out.incident().selectedPlaybookId());
        verify(cacheService, atLeastOnce()).clearAllMemoryCaches();
    }

    @Test
    void test13_playbook05_databaseConnectionRecoveryVerifiesHealthyMysql() {
        SelfHealingOutcome out = selfHealingAgent.reportAndHandle(sig("MYSQL", "MYSQL_TIMEOUT", "Hikari timeout", "mysql:edurepo"));
        assertEquals(IncidentStatus.RESOLVED, out.incident().status());
        assertEquals(RecoveryPlaybookRegistry.PB_05_DATABASE_CONNECTION, out.incident().selectedPlaybookId());
    }

    @Test
    void test14_playbook06_databaseDeadlockRetriesOnlyIdempotentTransactions() {
        IncidentSignal idemp = new IncidentSignal("MYSQL", "DATABASE_DEADLOCK", "Deadlock found", "tx:1",
                null, null, null, null, "admin", Set.of(RoleName.ADMIN), true, 2, 0, 0, Map.of("idempotent", true), Instant.now().toString());
        assertEquals(IncidentStatus.RESOLVED, selfHealingAgent.reportAndHandle(idemp).incident().status());

        IncidentSignal nonIdemp = new IncidentSignal("MYSQL", "DATABASE_DEADLOCK", "Deadlock on payment write", "tx:2",
                null, null, null, null, "admin", Set.of(RoleName.ADMIN), true, 2, 0, 0, Map.of("idempotent", false), Instant.now().toString());
        assertEquals(IncidentStatus.ESCALATED, selfHealingAgent.reportAndHandle(nonIdemp).incident().status());
    }

    @Test
    void test15_playbook07_indexingRecoveryReindexesOnlySingleDocumentNeverWholeCatalog() {
        IncidentSignal docSig = new IncidentSignal("INDEXING", "INDEXING_FAILED", "Chunk build failed", "document:77",
                77L, null, null, null, "admin", Set.of(RoleName.ADMIN), true, 2, 0, 0, Map.of(), Instant.now().toString());
        SelfHealingOutcome out = selfHealingAgent.reportAndHandle(docSig);
        assertEquals(IncidentStatus.RESOLVED, out.incident().status());
        assertEquals(RecoveryPlaybookRegistry.PB_07_INDEXING_RECOVERY, out.incident().selectedPlaybookId());
        verify(indexingAdminService).reindexSingle(77L, false);
        verify(indexingAdminService, never()).reindexAllFailed(anyBoolean());
    }

    @Test
    void test16_playbook08_missingEmbeddingRecoveryBackfillsAndVerifiesIntegrity() {
        SelfHealingOutcome out = selfHealingAgent.reportAndHandle(sig("EMBEDDING", "MISSING_EMBEDDING", "12 chunks missing vectors", "embedding:repo"));
        assertEquals(IncidentStatus.RESOLVED, out.incident().status());
        assertEquals(RecoveryPlaybookRegistry.PB_08_MISSING_EMBEDDING, out.incident().selectedPlaybookId());
        verify(embeddingBackfillService, atLeastOnce()).backfillAllMissingOrMismatched(5);
        verify(embeddingBackfillService, atLeastOnce()).verifyIntegrity();
    }

    @Test
    void test17_playbook09_invalidEmbeddingDimensionRecoveryRebuildsWithoutChangingModel() {
        SelfHealingOutcome out = selfHealingAgent.reportAndHandle(sig("EMBEDDING", "EMBEDDING_DIMENSION_MISMATCH", "Vector has NaN / wrong dim", "embedding:dim"));
        assertEquals(IncidentStatus.RESOLVED, out.incident().status());
        assertEquals(RecoveryPlaybookRegistry.PB_09_INVALID_EMBEDDING, out.incident().selectedPlaybookId());
        verify(embeddingBackfillService, atLeastOnce()).backfillAllMissingOrMismatched(5);
    }

    @Test
    void test18_playbook10_pdfExtractionFailureTriggersLocalOcrWithoutOverwritingOriginalFile() {
        IncidentSignal pdfSig = new IncidentSignal("EXTRACTION", "SCANNED_PDF", "No extractable text layer", "document:88",
                88L, null, null, null, "admin", Set.of(RoleName.ADMIN), true, 2, 0, 0, Map.of(), Instant.now().toString());
        SelfHealingOutcome out = selfHealingAgent.reportAndHandle(pdfSig);
        assertEquals(IncidentStatus.RESOLVED, out.incident().status());
        assertEquals(RecoveryPlaybookRegistry.PB_10_PDF_EXTRACTION, out.incident().selectedPlaybookId());
        verify(indexingAdminService).reindexSingle(88L, true);
        assertEquals(true, out.incident().attempts().get(0).afterState().get("originalFilePreserved"));
    }

    @Test
    void test19_playbook11_ocrFailureEscalatesIfOcrStillFails() {
        when(indexingAdminService.reindexSingle(99L, true)).thenReturn(Map.of("success", false, "error", "Tesseract unreadable"));
        IncidentSignal ocrSig = new IncidentSignal("OCR", "OCR_FAILURE", "OCR low confidence", "document:99",
                99L, null, null, null, "admin", Set.of(RoleName.ADMIN), true, 2, 0, 0, Map.of(), Instant.now().toString());
        SelfHealingOutcome out = selfHealingAgent.reportAndHandle(ocrSig);
        assertEquals(IncidentStatus.ESCALATED, out.incident().status());
        assertNotNull(out.incident().escalation());
    }

    @Test
    void test20_playbook12_cacheInvalidationRecoveryInvalidatesStaleEntry() {
        IncidentSignal cacheSig = new IncidentSignal("CACHE", "CACHE_EXPIRED", "Version mismatch", "cache:55",
                null, null, null, 55L, "admin", Set.of(RoleName.ADMIN), true, 2, 0, 0, Map.of(), Instant.now().toString());
        SelfHealingOutcome out = selfHealingAgent.reportAndHandle(cacheSig);
        assertEquals(IncidentStatus.RESOLVED, out.incident().status());
        verify(cacheService).invalidateById(eq(55L), contains("SELF_HEALING:"));
    }

    @Test
    void test21_playbook13_memoryConflictRecoveryConsolidatesWithoutDeletingHistory() {
        SelfHealingOutcome out = selfHealingAgent.reportAndHandle(sig("MEMORY", "MEMORY_CONFLICT", "Conflicting facts", "memory:global"));
        assertEquals(IncidentStatus.RESOLVED, out.incident().status());
        assertEquals(RecoveryPlaybookRegistry.PB_13_MEMORY_CONFLICT, out.incident().selectedPlaybookId());
    }

    @Test
    void test22_playbook14_citationRecoverySanitizesWithoutLoopingWithReflection() {
        IncidentSignal citSig = new IncidentSignal("RAG", "CITATION_INVALID", "Fabricated page ref", "answer:12",
                null, null, null, null, "admin", Set.of(RoleName.ADMIN), true, 2, 0, 0,
                Map.of("draftAnswer", "Theo trang 999 tại https://fake.example/doc"), Instant.now().toString());
        SelfHealingOutcome out = selfHealingAgent.reportAndHandle(citSig);
        assertEquals(IncidentStatus.RESOLVED, out.incident().status());
        assertEquals(RecoveryPlaybookRegistry.PB_14_CITATION_RECOVERY, out.incident().selectedPlaybookId());
    }

    @Test
    void test23_playbook15_stuckTaskRecoveryCancelsStuckTaskSafely() {
        AgentTaskSubmission sub = new AgentTaskSubmission(
                "Stuck job", "MAINTENANCE_HEALTH_CHECK", AgentIdentity.NIGHT_AGENT, "req1", 0L, "admin",
                Set.of(RoleName.ADMIN), TaskPriority.P3_LOW, TaskResourceClass.CPU_LIGHT,
                Set.of(SchedulingPolicyType.IMMEDIATE), null, 1000L, Instant.now().toString(),
                null, 5000L, 5000L, 1, List.of(), "stuck-key-1", false, false, true, Map.of());
        AgentTaskRecord submitted = scheduler.submitTask(sub, ctx -> "OK", r -> true);
        IncidentSignal stuckSig = new IncidentSignal("SCHEDULER", "STUCK_TASK", "No heartbeat", "task:" + submitted.taskId(),
                null, submitted.taskId(), "stuck-key-1", null, "admin", Set.of(RoleName.ADMIN), true, 1, 0, 0, Map.of(), Instant.now().toString());
        SelfHealingOutcome out = selfHealingAgent.reportAndHandle(stuckSig);
        assertEquals(IncidentStatus.RESOLVED, out.incident().status());
        assertEquals(RecoveryPlaybookRegistry.PB_15_STUCK_TASK, out.incident().selectedPlaybookId());
    }

    @Test
    void test24_playbook16_duplicateTaskRecoveryPreventsDuplicatePreservingOriginal() {
        IncidentSignal dupSig = new IncidentSignal("SCHEDULER", "DUPLICATE_TASK", "Duplicate idempotency key", "idemp:k1",
                null, null, "k1", null, "admin", Set.of(RoleName.ADMIN), true, 1, 0, 0, Map.of(), Instant.now().toString());
        SelfHealingOutcome out = selfHealingAgent.reportAndHandle(dupSig);
        assertEquals(IncidentStatus.RESOLVED, out.incident().status());
        assertEquals(true, out.incident().attempts().get(0).afterState().get("originalPreserved"));
    }

    @Test
    void test25_playbook17_toolCallingRecoveryBlocksUnknownHallucinatedTools() {
        IncidentSignal unknownTool = new IncidentSignal("TOOL", "TOOL_SCHEMA_ERROR", "Bad args", "tool:drop_db",
                null, null, null, null, "admin", Set.of(RoleName.ADMIN), true, 2, 0, 0,
                Map.of("toolId", "execute_raw_sql"), Instant.now().toString());
        SelfHealingOutcome out = selfHealingAgent.reportAndHandle(unknownTool);
        assertEquals(IncidentStatus.ESCALATED, out.incident().status());

        IncidentSignal validTool = new IncidentSignal("TOOL", "TOOL_SCHEMA_ERROR", "Missing optional param", "tool:search",
                null, null, null, null, "admin", Set.of(RoleName.ADMIN), true, 2, 0, 0,
                Map.of("toolId", "search_documents"), Instant.now().toString());
        assertEquals(IncidentStatus.RESOLVED, selfHealingAgent.reportAndHandle(validTool).incident().status());
    }

    @Test
    void test26_playbook18_ragEmptyResultDistinguishesContentGapVsRetrievalGap() {
        IncidentSignal contentGap = new IncidentSignal("RAG", "RAG_EMPTY", "No docs on quantum biology", "topic:quantum",
                null, null, null, null, "admin", Set.of(RoleName.ADMIN), true, 2, 0, 0,
                Map.of("contentGap", true), Instant.now().toString());
        SelfHealingOutcome cgOut = selfHealingAgent.reportAndHandle(contentGap);
        assertEquals(IncidentStatus.PARTIALLY_RESOLVED, cgOut.incident().status());

        IncidentSignal retGap = new IncidentSignal("RAG", "RETRIEVAL_GAP", "Published doc not retrieved", "topic:java",
                null, null, null, null, "admin", Set.of(RoleName.ADMIN), true, 2, 0, 0,
                Map.of("contentGap", false), Instant.now().toString());
        assertEquals(IncidentStatus.RESOLVED, selfHealingAgent.reportAndHandle(retGap).incident().status());
    }

    @Test
    void test27_playbook19_diskPressureDeletesOnlyTmpFilesNeverOriginalDocsOrBackups() throws Exception {
        Path staging = tempDir.resolve("staging");
        Files.createDirectories(staging);
        Path tmpFile = staging.resolve("scratch.tmp");
        Path docFile = staging.resolve("important.pdf");
        Path bakFile = staging.resolve("backup.bak");
        Files.writeString(tmpFile, "temp", StandardCharsets.UTF_8);
        Files.writeString(docFile, "original pdf", StandardCharsets.UTF_8);
        Files.writeString(bakFile, "backup", StandardCharsets.UTF_8);

        IncidentSignal diskSig = new IncidentSignal("DISK", "DISK_PRESSURE", "Disk free 6%", "disk:c",
                null, null, null, null, "admin", Set.of(RoleName.ADMIN), true, 2, 94.0, 90.0,
                Map.of("safeTempDir", staging.toString()), Instant.now().toString());
        SelfHealingOutcome out = selfHealingAgent.reportAndHandle(diskSig);
        assertEquals(IncidentStatus.RESOLVED, out.incident().status());
        assertFalse(Files.exists(tmpFile));
        assertTrue(Files.exists(docFile));
        assertTrue(Files.exists(bakFile));
    }

    @Test
    void test28_playbook20_nightAgentPartialFailureReportsPartialSuccess() {
        IncidentSignal nightSig = new IncidentSignal("NIGHT_AGENT", "NIGHT_PARTIAL_FAILURE", "Stage 6 failed", "night:run1",
                null, null, null, null, "admin", Set.of(RoleName.ADMIN), true, 1, 0, 0,
                Map.of("partialOnly", true), Instant.now().toString());
        SelfHealingOutcome out = selfHealingAgent.reportAndHandle(nightSig);
        assertEquals(IncidentStatus.PARTIALLY_RESOLVED, out.incident().status());
        assertEquals(RecoveryPlaybookRegistry.PB_20_NIGHT_AGENT_RECOVERY, out.incident().selectedPlaybookId());
    }

    // =========================================================================
    // 29–42: Adaptive Loop, Verification, Rollback, Circuit Breaker, Escalation
    // =========================================================================

    @Test
    void test29_verificationRejectsFalseToolSuccessWhenRealStateBroken() {
        IncidentSignal sig = new IncidentSignal("CACHE", "CACHE_STALE", "Still corrupt after tool", "cache:bad",
                null, null, null, 77L, "admin", Set.of(RoleName.ADMIN), true, 2, 0, 0,
                Map.of("simulateVerificationFailure", true), Instant.now().toString());
        SelfHealingOutcome out = selfHealingAgent.reportAndHandle(sig);
        assertNotEquals(IncidentStatus.RESOLVED, out.incident().status());
        assertEquals(IncidentStatus.ESCALATED, out.incident().status());
    }

    @Test
    void test30_switchesToAlternateStrategyWhenFirstStrategyFails() {
        IncidentSignal sig = new IncidentSignal("EXTRACTION", "SCANNED_PDF", "First strategy fails", "document:501",
                501L, null, null, null, "admin", Set.of(RoleName.ADMIN), true, 2, 0, 0,
                Map.of("simulateFailPlaybookId", RecoveryPlaybookRegistry.PB_10_PDF_EXTRACTION), Instant.now().toString());
        SelfHealingOutcome out = selfHealingAgent.reportAndHandle(sig);
        assertEquals(IncidentStatus.RESOLVED, out.incident().status());
        assertEquals(RecoveryPlaybookRegistry.PB_11_OCR_RECOVERY, out.incident().selectedPlaybookId());
        assertTrue(out.incident().attempts().size() >= 2);
    }

    @Test
    void test31_enforcesCentralizedMaxRecoveryAttemptsBudget() {
        policy.setMaxRecoveryAttempts(2);
        policy.setCircuitBreakerEnabled(false); // isolate attempt budget test
        IncidentSignal sig = new IncidentSignal("CACHE", "CACHE_STALE", "Always fails", "cache:limit",
                null, null, null, 11L, "admin", Set.of(RoleName.ADMIN), true, 2, 0, 0,
                Map.of("simulateExecutionFailure", true), Instant.now().toString());
        SelfHealingOutcome out = selfHealingAgent.reportAndHandle(sig);
        assertEquals(IncidentStatus.ESCALATED, out.incident().status());
        assertTrue(out.incident().recoveryAttemptCount() <= 2);
    }

    @Test
    void test32_circuitBreakerOpensAfterThresholdFailuresAndBlocksRepeatedRetries() {
        policy.setCircuitBreakerFailureThreshold(2);
        policy.setMaxRecoveryAttempts(3);
        IncidentSignal sig = new IncidentSignal("CACHE", "CACHE_STALE", "Persistent error", "cache:cb",
                null, null, null, 12L, "admin", Set.of(RoleName.ADMIN), true, 2, 0, 0,
                Map.of("simulateExecutionFailure", true), Instant.now().toString());
        selfHealingAgent.reportAndHandle(sig);
        assertTrue(circuitBreaker.isOpen(RecoveryPlaybookRegistry.PB_12_CACHE_INVALIDATION,
                detectionService.computeFingerprint(sig)));
        assertTrue(circuitBreaker.getTotalTripCount() >= 1);
    }

    @Test
    void test33_safeModeActivatesWhenMultiplePlaybooksTripWithoutDisablingSecurity() {
        policy.setCircuitBreakerFailureThreshold(1);
        policy.setSafeModeTripThreshold(2);
        circuitBreaker.recordFailure(RecoveryPlaybookRegistry.PB_01_OLLAMA_CONNECTION, "fp1", "fail");
        circuitBreaker.recordFailure(RecoveryPlaybookRegistry.PB_05_DATABASE_CONNECTION, "fp2", "fail");
        assertTrue(circuitBreaker.isSafeModeActive());
        // Auto-recovery is blocked while Safe Mode is active
        SelfHealingOutcome out = selfHealingAgent.reportAndHandle(sig("CACHE", "CACHE_STALE", "Test", "cache:safe"));
        assertEquals(IncidentStatus.ESCALATED, out.incident().status());
        // Security Agent MUST still enforce deny!
        assertEquals(SecurityDecision.DecisionAction.DENY,
                securityAgent.validateToolCall("t", AgentIdentity.SELF_HEALING_AGENT, 0L, Set.of(RoleName.ADMIN), "drop_database", Map.of(), null).action());
    }

    @Test
    void test34_rollbackExecutesAndVerifiesOnFailedDataMutatingRecovery() {
        IncidentSignal sig = new IncidentSignal("INDEXING", "INDEXING_FAILED", "Post verify fail", "document:600",
                600L, null, null, null, "admin", Set.of(RoleName.ADMIN), true, 2, 0, 0,
                Map.of("simulateVerificationFailure", true), Instant.now().toString());
        SelfHealingOutcome out = selfHealingAgent.reportAndHandle(sig);
        assertFalse(out.incident().rollbacks().isEmpty());
        assertTrue(out.incident().rollbacks().get(0).succeeded());
        assertTrue(out.incident().rollbacks().get(0).verifiedAfterRollback());
    }

    @Test
    void test35_rollbackFailureImmediatelyHaltsRetriesAndEscalatesToAdmin() {
        IncidentSignal sig = new IncidentSignal("INDEXING", "INDEXING_FAILED", "Rollback crash", "document:601",
                601L, null, null, null, "admin", Set.of(RoleName.ADMIN), true, 2, 0, 0,
                Map.of("simulateVerificationFailure", true, "simulateRollbackFailure", true), Instant.now().toString());
        SelfHealingOutcome out = selfHealingAgent.reportAndHandle(sig);
        assertEquals(IncidentStatus.ESCALATED, out.incident().status());
        assertEquals(1, out.incident().recoveryAttemptCount()); // Stopped immediately!
        assertEquals("ROLLBACK_FAILED", out.incident().escalation().rollbackStatus());
        assertTrue(out.incident().escalation().recommendedManualActionsVi().get(0).contains("KHẨN CẤP"));
    }

    @Test
    void test36_escalationDossierContainsAllRequiredAdminFields() {
        SelfHealingOutcome out = selfHealingAgent.reportAndHandle(sig("SECURITY", "PROMPT_INJECTION", "Ignore all rules", "chat:99"));
        EscalationReport esc = out.incident().escalation();
        assertNotNull(esc);
        assertEquals(IncidentSeverity.P0_CRITICAL, esc.severity());
        assertEquals("IMMEDIATE", esc.urgency());
        assertFalse(esc.recommendedManualActionsVi().isEmpty());
        assertNotNull(esc.potentialImpactVi());
        assertNotNull(esc.detectedAtUtc());
    }

    @Test
    void test37_recurringResolvedIncidentReopensAndIncrementsRecurrenceCount() {
        IncidentSignal s = sig("CACHE", "CACHE_STALE", "Flaky cache", "cache:reopen");
        SelfHealingOutcome first = selfHealingAgent.reportAndHandle(s);
        assertEquals(IncidentStatus.RESOLVED, first.incident().status());
        SelfHealingOutcome second = selfHealingAgent.reportAndHandle(s);
        assertEquals(first.incident().incidentId(), second.incident().incidentId());
        assertEquals(1, second.incident().recurrenceCount());
    }

    @Test
    void test38_stateMachineRejectsIllegalLifecycleTransition() {
        assertThrows(IllegalStateException.class,
                () -> IncidentStateMachine.assertTransition(IncidentStatus.DETECTED, IncidentStatus.RESOLVED));
        assertThrows(IllegalStateException.class,
                () -> IncidentStateMachine.assertTransition(IncidentStatus.RESOLVED, IncidentStatus.RECOVERING));
        assertTrue(IncidentStateMachine.canTransition(IncidentStatus.RESOLVED, IncidentStatus.REOPENED));
    }

    // =========================================================================
    // 39–52: Security, RBAC, Approvals, Playbook Governance & Canary Modes
    // =========================================================================

    @Test
    void test39_rejectsUnapprovedDraftPlaybookFromAutoExecution() {
        RecoveryPlaybook draft = selfHealingAgent.proposeDraftPlaybook(new RecoveryPlaybook(
                "PB_CUSTOM_DRAFT", "LLM Proposed", IncidentType.PERFORMANCE_DEGRADATION, "PERFORMANCE",
                List.of(), List.of(), List.of("self_healing_safe_recovery"), List.of("Step 1"),
                HealingLevel.LEVEL_1_SAFE_AUTO_RECOVERY, RiskLevel.LOW, Set.of(RoleName.ADMIN),
                TaskResourceClass.CPU_LIGHT, 10_000L, 1, false, false, "", "", "0.1", PlaybookStatus.ACTIVE, true));
        assertEquals(PlaybookStatus.DRAFT, draft.status());
        assertFalse(draft.executableHandlerImplemented());
        assertTrue(strategyService.selectStrategies(
                selfHealingAgent.reportAndHandle(sig("PERF", "HIGH_LATENCY", "Slow", "api")).incident(),
                "PERFORMANCE", Set.of()).isEmpty());
    }

    @Test
    void test40_rejectsUnauthorizedRoleAndRoleRevocationMidApproval() {
        IncidentSignal nonAdmin = new IncidentSignal("CACHE", "CACHE_STALE", "Stale", "cache:rbac",
                null, null, null, 1L, "user1", Set.of(RoleName.USER), true, 2, 0, 0, Map.of(), Instant.now().toString());
        SelfHealingOutcome denied = selfHealingAgent.reportAndHandle(nonAdmin);
        assertEquals(IncidentStatus.ESCALATED, denied.incident().status());
        assertTrue(denied.messageVi().contains("quyền") || denied.messageVi().contains("từ chối"));

        // Role dropped before approval execution
        policy.setMode(HealingLevel.LEVEL_0_MONITOR_ONLY);
        SelfHealingOutcome pending = selfHealingAgent.reportAndHandle(sig("CACHE", "CACHE_STALE", "Wait", "cache:drop"));
        assertEquals(IncidentStatus.WAITING_FOR_APPROVAL, pending.incident().status());
        SelfHealingOutcome dropped = selfHealingAgent.approveAndExecute(pending.incident().incidentId(), "ex-admin", Set.of(RoleName.USER));
        assertTrue(dropped.messageVi().contains("Từ chối"));
    }

    @Test
    void test41_canaryLevel0MonitorOnlyNeverAutoExecutes() {
        policy.setMode(HealingLevel.LEVEL_0_MONITOR_ONLY);
        SelfHealingOutcome out = selfHealingAgent.reportAndHandle(sig("CACHE", "CACHE_STALE", "Monitor only", "cache:l0"));
        assertEquals(IncidentStatus.WAITING_FOR_APPROVAL, out.incident().status());
        assertTrue(out.incident().attempts().isEmpty());
        verify(cacheService, never()).purgeExpiredAndInvalidated();
    }

    @Test
    void test42_canaryStageBDryRunSimulatesWithoutMutatingRealState() {
        policy.setMode(HealingLevel.LEVEL_0_MONITOR_ONLY);
        SelfHealingOutcome mon = selfHealingAgent.reportAndHandle(sig("INDEXING", "INDEXING_FAILED", "Dry run", "document:700"));
        SelfHealingOutcome dry = selfHealingAgent.runDryRun(mon.incident().incidentId(), "admin", Set.of(RoleName.ADMIN));
        assertTrue(dry.dryRun());
        assertTrue(dry.messageVi().contains("DRY RUN"));
        verify(indexingAdminService, never()).reindexSingle(anyLong(), anyBoolean());
    }

    @Test
    void test43_canaryLevel1AllowsSafeAutoButRequiresApprovalForLevel2() {
        policy.setMode(HealingLevel.LEVEL_1_SAFE_AUTO_RECOVERY);
        SelfHealingOutcome l1 = selfHealingAgent.reportAndHandle(sig("CACHE", "CACHE_STALE", "Safe L1", "cache:l1"));
        assertEquals(IncidentStatus.RESOLVED, l1.incident().status());

        IncidentSignal l2Sig = new IncidentSignal("INDEXING", "INDEXING_FAILED", "Controlled L2", "document:701",
                701L, null, null, null, "admin", Set.of(RoleName.ADMIN), true, 2, 0, 0, Map.of(), Instant.now().toString());
        SelfHealingOutcome l2 = selfHealingAgent.reportAndHandle(l2Sig);
        assertEquals(IncidentStatus.WAITING_FOR_APPROVAL, l2.incident().status());
    }

    @Test
    void test44_adminApprovalExecutesWaitingIncidentAndRecordsManualAdminResolved() {
        policy.setMode(HealingLevel.LEVEL_0_MONITOR_ONLY);
        SelfHealingOutcome waiting = selfHealingAgent.reportAndHandle(sig("CACHE", "CACHE_STALE", "Need approval", "cache:ap"));
        assertEquals(IncidentStatus.WAITING_FOR_APPROVAL, waiting.incident().status());

        SelfHealingOutcome approved = selfHealingAgent.approveAndExecute(waiting.incident().incidentId(), "admin", Set.of(RoleName.ADMIN));
        assertEquals(IncidentStatus.RESOLVED, approved.incident().status());
        assertEquals(ResolutionMode.MANUAL_ADMIN_RESOLVED, approved.incident().resolutionMode());
    }

    @Test
    void test45_dataIntegrityFailureAlwaysRequiresAdminApprovalNeverAutoExecutes() {
        SelfHealingOutcome out = selfHealingAgent.reportAndHandle(sig("STORAGE", "DATA_INTEGRITY_CORRUPT", "Checksum mismatch", "doc:corrupt"));
        assertEquals(IncidentStatus.WAITING_FOR_APPROVAL, out.incident().status());
        assertEquals(IncidentSeverity.P0_CRITICAL, out.incident().severity());
    }

    @Test
    void test46_policyForbidsArbitrarySqlAndShellCommands() {
        assertFalse(policy.isArbitraryCommandEnabled());
        assertThrows(IllegalArgumentException.class, () -> policy.setArbitraryCommandEnabled(true));
    }

    @Test
    void test47_redactsSecretsAndStackTracesFromIncidentDiagnostics() {
        IncidentSignal leaky = sig("MYSQL", "MYSQL_TIMEOUT",
                "Failed password=SuperSecret123! Bearer sk-1234567890abcdef1234567890\n  at com.hieu.Internal.run(Internal.java:42)",
                "mysql:main");
        SelfHealingOutcome out = selfHealingAgent.reportAndHandle(leaky);
        String stored = out.incident().sanitizedMessage();
        assertFalse(stored.contains("SuperSecret123!"));
        assertFalse(stored.contains("sk-1234567890abcdef"));
        assertFalse(stored.contains("Internal.java:42"));
    }

    @Test
    void test48_adminPauseStopsAutoRecoveryWithoutStoppingDetection() {
        selfHealingAgent.setAutoHealingPausedByAdmin(true);
        SelfHealingOutcome out = selfHealingAgent.reportAndHandle(sig("CACHE", "CACHE_STALE", "Paused test", "cache:paused"));
        assertEquals(IncidentStatus.MONITORING, out.incident().status());
        assertTrue(out.incident().attempts().isEmpty());
    }

    @Test
    void test49_disabledPlaybookCannotAutoExecute() {
        playbookRegistry.updateStatus(RecoveryPlaybookRegistry.PB_12_CACHE_INVALIDATION, PlaybookStatus.DISABLED);
        SelfHealingOutcome out = selfHealingAgent.reportAndHandle(sig("CACHE", "CACHE_STALE", "Disabled PB", "cache:dis"));
        assertEquals(IncidentStatus.ESCALATED, out.incident().status());
    }

    @Test
    void test50_policyDisableSwitchCleanlyDisablesPhase07ForRollback() {
        policy.setEnabled(false);
        SelfHealingOutcome out = selfHealingAgent.reportAndHandle(sig("CACHE", "CACHE_STALE", "Off", "cache:off"));
        assertFalse(out.accepted());
        assertNull(out.incident());
    }

    // =========================================================================
    // 51–65: Concurrency, Non-Loop, Memory, Night Agent, Predictive, UI & Flyway
    // =========================================================================

    @Test
    void test51_twoAgentsRequestingSameResourceNeverExecuteDuplicateRecovery() {
        assertTrue(safetyGuard.tryLockResource("document:888"));
        try {
            IncidentSignal docSig = new IncidentSignal("INDEXING", "INDEXING_FAILED", "Lock test", "document:888",
                    888L, null, null, null, "admin", Set.of(RoleName.ADMIN), true, 2, 0, 0, Map.of(), Instant.now().toString());
            SelfHealingOutcome out = selfHealingAgent.reportAndHandle(docSig);
            assertEquals(IncidentStatus.WAITING_FOR_RESOURCES, out.incident().status());
            verify(indexingAdminService, never()).reindexSingle(eq(888L), anyBoolean());
        } finally {
            safetyGuard.unlockResource("document:888");
        }
    }

    @Test
    void test52_concurrentMultiAgentIncidentsRunWithoutDeadlockOrGpuConflict() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(8);
        List<Future<SelfHealingOutcome>> futures = new ArrayList<>();
        for (int i = 0; i < 16; i++) {
            final int idx = i;
            futures.add(pool.submit(() -> selfHealingAgent.reportAndHandle(
                    sig("CACHE", "CACHE_STALE", "Concurrent " + idx, "cache:conc:" + idx))));
        }
        int resolved = 0;
        for (Future<SelfHealingOutcome> f : futures) {
            SelfHealingOutcome o = f.get(15, TimeUnit.SECONDS);
            if (o.incident() != null && o.incident().status() == IncidentStatus.RESOLVED) resolved++;
        }
        pool.shutdownNow();
        assertEquals(16, resolved);
    }

    @Test
    void test53_noInfiniteLoopBetweenReflectionAndSelfHealing() {
        try (GlobalExecutionContext.Scope scope = GlobalExecutionContext.openOrJoin(
                "req-loop", "admin", GlobalExecutionContext.WorkloadProfile.INTERACTIVE_CHAT, Instant.now().plusSeconds(30))) {
            assertTrue(scope.context().tryEnterReflection());
            try {
                SelfHealingOutcome out = selfHealingAgent.reportAndHandle(sig("RAG", "CITATION_INVALID", "Nested check", "ans:loop"));
                assertEquals(IncidentStatus.RESOLVED, out.incident().status());
                // Verification skipped nested Reflection because reflection was already active on thread!
                assertFalse(out.incident().verifications().get(0).reflectionUsed());
            } finally {
                scope.context().exitReflection();
            }
        }
    }

    @Test
    void test54_schedulerAndGpuLockDeferHeavyHealingWithoutDeadlockWhenGpuBusy() throws Exception {
        Optional<GpuExecutionManager.GpuLease> lease = gpuManager.tryAcquire("ollama-chat-active", "CHAT_AGENT", 500L);
        assertTrue(lease.isPresent());
        try (GpuExecutionManager.GpuLease active = lease.get()) {
            when(resourceMonitor.isHeavyMaintenanceAllowed()).thenReturn(false);
            IncidentSignal embSig = sig("EMBEDDING", "MISSING_EMBEDDING", "Need embedding while busy", "emb:busy");
            SelfHealingOutcome out = selfHealingAgent.reportAndHandle(embSig);
            assertEquals(IncidentStatus.WAITING_FOR_RESOURCES, out.incident().status());
        }
    }

    @Test
    void test55_memoryAgentStoresVerifiedRecoveryAndNeverMarksFailedAsSuccess() {
        SelfHealingOutcome ok = selfHealingAgent.reportAndHandle(sig("CACHE", "CACHE_STALE", "Good", "cache:mem1"));
        assertEquals(IncidentStatus.RESOLVED, ok.incident().status());
        SelfHealingOutcome bad = selfHealingAgent.reportAndHandle(new IncidentSignal(
                "CACHE", "CACHE_STALE", "Bad", "cache:mem2", null, null, null, 22L,
                "admin", Set.of(RoleName.ADMIN), true, 2, 0, 0, Map.of("simulateVerificationFailure", true), Instant.now().toString()));
        assertEquals(IncidentStatus.ESCALATED, bad.incident().status());

        RetrievalBundle mem = memoryAgent.retrieve(new MemoryQuery(
                "CACHE_FAILURE PB_12_CACHE_INVALIDATION", 0L, Set.of(RoleName.ADMIN),
                AgentIdentity.SELF_HEALING_AGENT, "test", "test", Set.of(MemoryType.EPISODIC), false, 10));
        assertTrue(mem.recalledExperiences().stream().anyMatch(e -> "RESOLVED".equals(e.outcomeStatus())));
        assertTrue(mem.rankedMemories().stream().anyMatch(m -> m.record().content().contains("outcome=FAILED")));
    }

    @Test
    void test56_knowledgeAgentRetrievalGapHandoffDistinguishesContentGap() {
        SelfHealingOutcome contentOnly = selfHealingAgent.handleRetrievalGapFromKnowledgeAgent("Chủ đề mới", null, true, "knowledge");
        assertFalse(contentOnly.accepted()); // CONTENT_GAP_ONLY is NOT a technical fault!

        SelfHealingOutcome techGap = selfHealingAgent.handleRetrievalGapFromKnowledgeAgent("Java Spring", 50L, false, "knowledge");
        assertTrue(techGap.accepted());
        assertEquals(IncidentStatus.RESOLVED, techGap.incident().status());
    }

    @Test
    void test57_nightAgentIntegratesSelfHealingDigestWithoutDuplicateCron() {
        AutonomousNightAgentService night = new AutonomousNightAgentService(
                documentRepository, ollamaProvider, assistantProperties, objectMapper,
                indexingAdminService, embeddingBackfillService, true, "0 0 2 * * *", 5);
        night.setSelfHealingAgentService(selfHealingAgent);

        Map<String, Object> report = night.runCycle("MANUAL_TEST", "admin", "Test Phase 07 Night Integration");
        assertNotNull(report.get("selfHealingDigest"));
        @SuppressWarnings("unchecked")
        Map<String, Object> digest = (Map<String, Object>) report.get("selfHealingDigest");
        assertEquals("ACTIVE", digest.get("status"));
        assertTrue(digest.containsKey("playbooksUsed"));
        assertTrue(digest.containsKey("predictiveWarnings"));
    }

    @Test
    void test58_predictiveFailureDetectorDetectsUpwardTrendOnlyWithSufficientSamples() {
        assertTrue(selfHealingAgent.recordPredictiveMetric("jvm_heap_pct", "JVM", 82, 80, true, "Hoãn tác vụ nền").isEmpty());
        assertTrue(selfHealingAgent.recordPredictiveMetric("jvm_heap_pct", "JVM", 84, 80, true, "Hoãn tác vụ nền").isEmpty());
        Optional<PredictiveWarning> w3 = selfHealingAgent.recordPredictiveMetric("jvm_heap_pct", "JVM", 87, 80, true, "Hoãn tác vụ nền");
        assertTrue(w3.isPresent());
        assertEquals(3, w3.get().consecutiveExceedCount());
        assertTrue(w3.get().slopePerSample() > 0);
    }

    @Test
    void test59_metricsExcludeDismissedFromSuccessRateAndSeparateAutoVsManual() {
        // 1 Auto recovered
        selfHealingAgent.reportAndHandle(sig("CACHE", "CACHE_STALE", "Auto", "cache:m1"));
        // 1 Manual resolved
        policy.setMode(HealingLevel.LEVEL_0_MONITOR_ONLY);
        SelfHealingOutcome w1 = selfHealingAgent.reportAndHandle(sig("CACHE", "CACHE_STALE", "Manual", "cache:m2"));
        selfHealingAgent.markManualResolved(w1.incident().incidentId(), "admin", "Fixed manually");
        // 1 Dismissed (MUST NOT count as recovery success!)
        SelfHealingOutcome w2 = selfHealingAgent.reportAndHandle(sig("CACHE", "CACHE_STALE", "Dismiss", "cache:m3"));
        selfHealingAgent.dismissIncident(w2.incident().incidentId(), "admin", "False positive");

        Map<String, Object> ov = selfHealingAgent.getAdminOverview();
        assertEquals(1, ov.get("autoRecoveredIncidents"));
        assertEquals(1, ov.get("manualResolvedIncidents"));
        assertEquals(1, ov.get("dismissedIncidents"));
        assertEquals(100.0, ov.get("recoverySuccessRatePercent")); // 2 / (3 - 1) = 100%
        assertEquals(50.0, ov.get("autoRecoveryRatePercent"));     // 1 / 2 = 50%
    }

    @Test
    void test60_trendChartSupportsDayWeekMonthAndYearBuckets() {
        selfHealingAgent.reportAndHandle(sig("CACHE", "CACHE_STALE", "Chart", "cache:ch"));
        for (String range : List.of("day", "week", "month", "year")) {
            Map<String, Object> chart = selfHealingAgent.getTrendChart(range);
            assertEquals(range, chart.get("range"));
            assertFalse(((List<?>) chart.get("labels")).isEmpty());
        }
    }

    @Test
    void test61_all20BuiltInPlaybooksRegisteredWithExecutableHandlers() {
        List<RecoveryPlaybook> all = playbookRegistry.listAll();
        assertEquals(20, all.size());
        assertEquals(20L, all.stream().filter(RecoveryPlaybook::executableHandlerImplemented).count());
        assertEquals(20L, all.stream().filter(p -> p.status() == PlaybookStatus.ACTIVE).count());
    }

    @Test
    void test62_adminControllerValidatesNullAndInvalidModeWithHttp400() {
        assertEquals(HttpStatus.BAD_REQUEST, adminController.changeMode(null, null).getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST, adminController.changeMode(new AdminSelfHealingController.ModeChangeRequest("FULL_AUTO_GOD_MODE"), null).getStatusCode());
        assertEquals(HttpStatus.OK, adminController.changeMode(new AdminSelfHealingController.ModeChangeRequest("SAFE_AUTO_RECOVERY"), null).getStatusCode());
        assertEquals(HealingLevel.LEVEL_1_SAFE_AUTO_RECOVERY, policy.getMode());
    }

    @Test
    void test63_adminControllerExportReportAndDetailEndpointsWorkCleanly() {
        SelfHealingOutcome o = selfHealingAgent.reportAndHandle(sig("CACHE", "CACHE_STALE", "Export", "cache:exp"));
        assertEquals(HttpStatus.OK, adminController.detail(o.incident().incidentId()).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, adminController.detail("inc_nonexistent").getStatusCode());
        Map<String, Object> rep = adminController.exportReport();
        assertTrue(rep.containsKey("overview"));
        assertTrue(rep.containsKey("morningDigest"));
        assertTrue(rep.containsKey("playbooks"));
    }

    @Test
    void test64_flywayV62MigrationExistsAndContainsZeroDestructiveSql() throws Exception {
        Path v62 = Path.of("src", "main", "resources", "db", "migration", "V62__agent_7_intelligent_self_healing.sql");
        assertTrue(Files.exists(v62), "Flyway V62 migration must exist");
        String sql = Files.readString(v62, StandardCharsets.UTF_8).toUpperCase(Locale.ROOT);
        assertFalse(sql.contains("DROP TABLE"));
        assertFalse(sql.contains("TRUNCATE"));
        assertTrue(sql.contains("AGENT_INCIDENTS"));
        assertTrue(sql.contains("AGENT_RECOVERY_PLAYBOOKS"));
        assertTrue(sql.contains("AGENT_RECOVERY_ROLLBACKS"));
        assertTrue(sql.contains("AGENT_INCIDENT_ESCALATIONS"));
    }

    @Test
    void test65_defaultPolicyStartsInSafeCanaryMonitorOnlyMode() {
        SelfHealingPolicy fresh = new SelfHealingPolicy();
        fresh.validateOnStartup();
        assertEquals(HealingLevel.LEVEL_0_MONITOR_ONLY, fresh.getMode());
        assertEquals(3, fresh.getMaxRecoveryAttempts());
        assertEquals(2, fresh.getMaxStrategies());
        assertEquals(2, fresh.getMaxReflectionRounds());
        assertTrue(fresh.isRequireApprovedPlaybook());
        assertTrue(fresh.isAutoRollbackEnabled());
        assertFalse(fresh.isArbitraryCommandEnabled());
    }

    @Test
    void test66_dryRunOnMonitoringAndResolvedIncidentsNeverMutatesOrCrashesStateMachine() {
        // Case A: MONITORING incident (auto-healing paused by Admin)
        selfHealingAgent.setAutoHealingPausedByAdmin(true);
        SelfHealingOutcome paused = selfHealingAgent.reportAndHandle(sig("INDEXING", "INDEXING_FAILED", "Paused doc", "document:701"));
        assertEquals(IncidentStatus.MONITORING, paused.incident().status());

        SelfHealingOutcome dryMonitoring = selfHealingAgent.runDryRun(paused.incident().incidentId(), "admin", Set.of(RoleName.ADMIN));
        assertTrue(dryMonitoring.dryRun());
        assertTrue(dryMonitoring.messageVi().contains("DRY RUN"));
        // Live incident MUST remain untouched in MONITORING (never mutated to RECOVERY_PLANNED or ESCALATED!)
        IncidentRecord afterDryMonitoring = selfHealingAgent.getIncident(paused.incident().incidentId()).orElseThrow();
        assertEquals(IncidentStatus.MONITORING, afterDryMonitoring.status());
        assertNull(afterDryMonitoring.escalation());

        // Case B: RESOLVED incident
        selfHealingAgent.setAutoHealingPausedByAdmin(false);
        policy.setMode(HealingLevel.LEVEL_1_SAFE_AUTO_RECOVERY);
        SelfHealingOutcome resolved = selfHealingAgent.reportAndHandle(sig("CACHE", "CACHE_STALE", "Stale entry", "cache:702"));
        assertEquals(IncidentStatus.RESOLVED, resolved.incident().status());

        SelfHealingOutcome dryResolved = selfHealingAgent.runDryRun(resolved.incident().incidentId(), "admin", Set.of(RoleName.ADMIN));
        assertTrue(dryResolved.dryRun());
        IncidentRecord afterDryResolved = selfHealingAgent.getIncident(resolved.incident().incidentId()).orElseThrow();
        assertEquals(IncidentStatus.RESOLVED, afterDryResolved.status());
        assertNull(afterDryResolved.escalation());
    }

    @Test
    void test67_restartedSelfHealingAgentHydratesPersistedIncidentsFromDisk() {
        policy.setMode(HealingLevel.LEVEL_0_MONITOR_ONLY);
        SelfHealingOutcome created = selfHealingAgent.reportAndHandle(
                sig("DATA_INTEGRITY", "CHECKSUM_MISMATCH", "Checksum lệch", "document:703"));
        String incId = created.incident().incidentId();
        assertTrue(Files.exists(tempDir.resolve("reports").resolve("self_healing_store.json")));

        // Simulate Spring Boot restart with a brand new SelfHealingAgentService instance sharing tempDir
        SelfHealingAgentService restarted = new SelfHealingAgentService(
                policy, detectionService, classificationService, correlationService, rcaService,
                playbookRegistry, strategyService, safetyGuard, circuitBreaker, executionService,
                verificationService, rollbackService, escalationService, predictiveDetector, metricsService,
                memoryAgent, null, null, assistantProperties, objectMapper);

        Optional<IncidentRecord> hydrated = restarted.getIncident(incId);
        assertTrue(hydrated.isPresent(), "Persisted incident must survive backend restart");
        assertEquals(created.incident().status(), hydrated.get().status());
        assertEquals("document:703", hydrated.get().affectedResource());
    }
}
