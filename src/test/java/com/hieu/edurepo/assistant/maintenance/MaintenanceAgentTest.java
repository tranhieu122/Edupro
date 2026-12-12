package com.hieu.edurepo.assistant.maintenance;

import com.hieu.edurepo.assistant.automation.AutonomousNightAgentService;
import com.hieu.edurepo.assistant.cache.AiCacheMetrics;
import com.hieu.edurepo.assistant.cache.AiResponseCacheService;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.maintenance.ChunkHealthMonitor.ChunkSample;
import com.hieu.edurepo.assistant.maintenance.DatabaseHealthMonitor.DatabaseProbeInput;
import com.hieu.edurepo.assistant.maintenance.DocumentHealthMonitor.DocumentProbeItem;
import com.hieu.edurepo.assistant.maintenance.EmbeddingHealthMonitor.EmbeddingSample;
import com.hieu.edurepo.assistant.maintenance.MaintenanceModels.*;
import com.hieu.edurepo.assistant.maintenance.MemoryHealthMonitor.MemoryProbeInput;
import com.hieu.edurepo.assistant.maintenance.OllamaHealthMonitor.OllamaProbeInput;
import com.hieu.edurepo.assistant.maintenance.RagHealthMonitor.RagDiagnosticsInput;
import com.hieu.edurepo.assistant.maintenance.CacheHealthMonitor.CacheProbeInput;
import com.hieu.edurepo.assistant.memory.agent.*;
import com.hieu.edurepo.assistant.provider.OllamaChatProvider;
import com.hieu.edurepo.assistant.security.agent.*;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.repository.DocumentRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * 52-scenario automated test suite for EduRepo Agent 7.0 – Phase 04: Intelligent Maintenance Agent (§26).
 */
class MaintenanceAgentTest {

    @TempDir
    Path tempDir;

    private MaintenancePolicy policy;
    private RagHealthMonitor ragMonitor;
    private DocumentHealthMonitor docMonitor;
    private ChunkHealthMonitor chunkMonitor;
    private EmbeddingHealthMonitor embMonitor;
    private DatabaseHealthMonitor dbMonitor;
    private MemoryHealthMonitor memMonitor;
    private CacheHealthMonitor cacheMonitor;
    private OllamaHealthMonitor ollamaMonitor;
    private ResourceHealthMonitor resourceMonitor;
    private SystemHealthMonitor systemHealthMonitor;
    private IntelligentLogAnalyzer logAnalyzer;
    private MaintenanceTaskService taskService;
    private MaintenanceMetricsService metricsService;
    private MaintenanceReportService reportService;
    private MaintenanceAgentService maintenanceAgent;
    private MemoryAgentService memoryAgent;
    private SecurityAgentService securityAgent;
    private AiResponseCacheService cacheService;
    private DocumentRepository documentRepository;
    private OllamaChatProvider ollamaProvider;
    private ObjectMapper objectMapper;
    private AssistantProperties assistantProperties;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        assistantProperties = new AssistantProperties();
        assistantProperties.setLocalTrainerDir(tempDir.toString());
        assistantProperties.setOllamaEduRepoModel("edurepo-qwen35:2b");

        policy = new MaintenancePolicy();
        documentRepository = mock(DocumentRepository.class);
        when(documentRepository.findByStatus(DocumentStatus.PUBLISHED)).thenReturn(List.of());
        when(documentRepository.findByStatusInOrderBySubmittedAtAsc(any())).thenReturn(List.of());
        when(documentRepository.findTopViewedByCumulativeCount(any(), any())).thenReturn(List.of());
        when(documentRepository.countByStatus(DocumentStatus.PUBLISHED)).thenReturn(10L);

        ollamaProvider = mock(OllamaChatProvider.class);
        when(ollamaProvider.isEnabled()).thenReturn(true);
        when(ollamaProvider.isHealthy()).thenReturn(true);
        when(ollamaProvider.getActiveEduRepoModel()).thenReturn("edurepo-qwen35:2b");
        when(ollamaProvider.listInstalledModels(anyBoolean())).thenReturn(List.of("edurepo-qwen35:2b", "nomic-embed-text:latest"));

        cacheService = mock(AiResponseCacheService.class);
        when(cacheService.purgeExpiredAndInvalidated()).thenReturn(2);
        AiCacheMetrics aiCacheMetrics = new AiCacheMetrics(new SimpleMeterRegistry());

        AgentSecurityPolicy secPolicy = new AgentSecurityPolicy();
        AgentPermissionService permSvc = new AgentPermissionService(secPolicy);
        PromptInjectionDetector injDet = new PromptInjectionDetector();
        DataLeakageProtectionService dlpSvc = new DataLeakageProtectionService(documentRepository);
        ToolSecurityValidator toolVal = new ToolSecurityValidator(
                permSvc, new com.hieu.edurepo.assistant.agent.AgentArgumentValidator(),
                new com.hieu.edurepo.assistant.agent.AgentToolRegistry(new com.hieu.edurepo.assistant.agent.AgentPermissionGuard(), List.of()), injDet);
        securityAgent = new SecurityAgentService(
                secPolicy, permSvc, toolVal, injDet, dlpSvc,
                new SecurityAuditService(assistantProperties, dlpSvc, objectMapper), Clock.systemUTC());

        memoryAgent = new MemoryAgentService(
                assistantProperties, new MemorySecurityService(dlpSvc, injDet),
                new WorkingMemoryService(), new ProceduralMemoryService(secPolicy),
                new MemoryConflictResolver(documentRepository), new MemoryMetricsService(aiCacheMetrics),
                null, cacheService, objectMapper, Clock.systemUTC());

        ragMonitor = new RagHealthMonitor(null, null, null, policy);
        docMonitor = new DocumentHealthMonitor(documentRepository, policy);
        chunkMonitor = new ChunkHealthMonitor(null, policy);
        embMonitor = new EmbeddingHealthMonitor(null, null, policy);
        dbMonitor = new DatabaseHealthMonitor(null, null, policy);
        memMonitor = new MemoryHealthMonitor(memoryAgent, policy);
        cacheMonitor = new CacheHealthMonitor(aiCacheMetrics, null, policy);
        ollamaMonitor = new OllamaHealthMonitor(ollamaProvider, policy);
        resourceMonitor = new ResourceHealthMonitor(policy);
        // Seed one clean sample so heavy tasks are allowed by default in unit tests
        resourceMonitor.recordSample(new ResourceSample(25.0, 40.0, 35.0, 10.0, 20.0, 45.0, 120.0, 50.0, 32, 0, 0, Instant.now().toString()));

        systemHealthMonitor = new SystemHealthMonitor(
                policy, ragMonitor, docMonitor, chunkMonitor, embMonitor,
                dbMonitor, memMonitor, cacheMonitor, ollamaMonitor, resourceMonitor);

        logAnalyzer = new IntelligentLogAnalyzer(dlpSvc);
        taskService = new MaintenanceTaskService(policy, securityAgent, memoryAgent, cacheService, null, resourceMonitor);
        metricsService = new MaintenanceMetricsService();
        reportService = new MaintenanceReportService(null, memoryAgent);
        maintenanceAgent = new MaintenanceAgentService(
                policy, systemHealthMonitor, resourceMonitor, dbMonitor, ollamaMonitor,
                cacheMonitor, ragMonitor, taskService, logAnalyzer, metricsService, reportService,
                assistantProperties, false);
    }

    // -------------------------------------------------------------------------
    // §5 Document Health Monitor Tests (m01–m05)
    // -------------------------------------------------------------------------

    @Test
    void m01_documentMissingSourceFileTriggersCriticalFinding() {
        var res = docMonitor.evaluateDocuments(List.of(
                new DocumentProbeItem(1L, "Giáo trình AI", DocumentStatus.PUBLISHED, "missing.pdf", "application/pdf",
                        "cover1", "Tóm tắt", "ai", "Tác giả", null, null, true)
        ), tempDir);
        assertTrue(res.criticalCondition());
        assertTrue(res.findings().stream().anyMatch(f -> "MISSING_SOURCE_FILE".equals(f.category())));
    }

    @Test
    void m02_documentCorruptPdfBadMagicHeaderAndZeroBytesDetected() throws Exception {
        Path badPdf = tempDir.resolve("bad.pdf");
        Files.writeString(badPdf, "NOT_A_PDF_HEADER", StandardCharsets.UTF_8);
        Path emptyPdf = tempDir.resolve("empty.pdf");
        Files.write(emptyPdf, new byte[0]);

        var res = docMonitor.evaluateDocuments(List.of(
                new DocumentProbeItem(2L, "PDF Hỏng", DocumentStatus.PUBLISHED, "bad.pdf", "application/pdf",
                        "c", "sum", "kw", "au", null, null, true),
                new DocumentProbeItem(3L, "PDF Rỗng", DocumentStatus.PUBLISHED, "empty.pdf", "application/pdf",
                        "c", "sum", "kw", "au", null, null, true)
        ), tempDir);

        assertEquals(2, res.metrics().get("corruptFiles"));
        assertTrue(res.findings().stream().anyMatch(f -> "CORRUPT_OR_UNREADABLE_FILE".equals(f.category())));
    }

    @Test
    void m03_documentScannedPdfNeedingOcrDetectedWithoutModifyingApproval() throws Exception {
        Path pdf = tempDir.resolve("scan.pdf");
        Files.writeString(pdf, "%PDF-1.7\nscan-body", StandardCharsets.UTF_8);
        var res = docMonitor.evaluateDocuments(List.of(
                new DocumentProbeItem(4L, "Tài liệu Scan", DocumentStatus.PUBLISHED, "scan.pdf", "application/pdf",
                        "c", "sum", "kw", "au", null, "SCANNED_PDF", false)
        ), tempDir);

        assertEquals(1, res.metrics().get("scannedOcrNeeded"));
        assertTrue(res.findings().stream().anyMatch(f -> "SCANNED_PDF_NEEDS_OCR".equals(f.category())));
        verify(documentRepository, never()).save(any());
        verify(documentRepository, never()).delete(any());
    }

    @Test
    void m04_documentMissingMetadataSummaryKeywordsCoverAndDuplicatesDetected() throws Exception {
        Path pdf = tempDir.resolve("ok.pdf");
        Files.writeString(pdf, "%PDF-1.7\nok", StandardCharsets.UTF_8);
        var res = docMonitor.evaluateDocuments(List.of(
                new DocumentProbeItem(5L, "Lập trình Java", DocumentStatus.PUBLISHED, "ok.pdf", "application/pdf",
                        null, null, null, null, null, null, true),
                new DocumentProbeItem(6L, "Lap trinh Java", DocumentStatus.PUBLISHED, "ok.pdf", "application/pdf",
                        null, "Tóm tắt", "java", "Tác giả", null, null, true)
        ), tempDir);

        assertEquals(1, res.metrics().get("missingSummary"));
        assertEquals(1, res.metrics().get("missingKeywords"));
        assertEquals(2, res.metrics().get("missingCover"));
        assertEquals(1, res.metrics().get("suspectedDuplicates"));
    }

    @Test
    void m05_documentChecksumDriftAndPathTraversalDetectedReadOnly() throws Exception {
        Path pdf = tempDir.resolve("changed.pdf");
        Files.writeString(pdf, "%PDF-1.7\nnew-content", StandardCharsets.UTF_8);
        var res = docMonitor.evaluateDocuments(List.of(
                new DocumentProbeItem(7L, "Checksum Drift", DocumentStatus.PUBLISHED, "changed.pdf", "application/pdf",
                        "c", "sum", "kw", "au", "0000deadbeef", null, true),
                new DocumentProbeItem(8L, "Traversal", DocumentStatus.PUBLISHED, "../../etc/passwd", "application/pdf",
                        "c", "sum", "kw", "au", null, null, true)
        ), tempDir);

        assertEquals(1, res.metrics().get("checksumChanged"));
        assertEquals(1, res.metrics().get("invalidPaths"));
        assertTrue(res.findings().stream().anyMatch(f -> "PATH_TRAVERSAL_STORAGE_PATH".equals(f.category())));
    }

    // -------------------------------------------------------------------------
    // §4 RAG Health Monitor Tests (m06–m11)
    // -------------------------------------------------------------------------

    @Test
    void m06_ragPublishedUnindexedDocumentsDetected() {
        var res = ragMonitor.evaluateDiagnostics(new RagDiagnosticsInput(
                20, 4, 0, 0, 0, 0, 0, true, true, true, true, true, 3, 3, List.of()));
        assertTrue(res.scorePercent() < 100.0);
        assertTrue(res.findings().stream().anyMatch(f -> "PUBLISHED_UNINDEXED".equals(f.category())));
    }

    @Test
    void m07_ragReadyIndexWithZeroChunksDetected() {
        var res = ragMonitor.evaluateDiagnostics(new RagDiagnosticsInput(
                10, 0, 2, 0, 0, 0, 0, true, true, true, true, true, 3, 3, List.of()));
        assertTrue(res.findings().stream().anyMatch(f -> "READY_ZERO_CHUNKS".equals(f.category())));
    }

    @Test
    void m08_ragStuckQueuedAndFailedIndexesDetected() {
        var res = ragMonitor.evaluateDiagnostics(new RagDiagnosticsInput(
                10, 0, 0, 3, 2, 0, 0, true, true, true, true, true, 3, 3, List.of()));
        assertTrue(res.findings().stream().anyMatch(f -> "STUCK_INDEX_JOBS".equals(f.category())));
        assertTrue(res.findings().stream().anyMatch(f -> "FAILED_INDEXES".equals(f.category())));
    }

    @Test
    void m09_ragSingleQueryMissNeverFalselyFlagsDocumentBroken() {
        // §4: Do NOT conclude a doc is broken from only 1 single query!
        var res = ragMonitor.evaluateDiagnostics(new RagDiagnosticsInput(
                10, 0, 0, 0, 0, 0, 0, true, true, true, true, true, 1, 0, List.of(99L)));
        assertTrue(res.findings().stream().noneMatch(f -> "MYSQL_DOC_ABSENT_FROM_RAG".equals(f.category())));
        assertEquals(100.0, res.scorePercent());
    }

    @Test
    void m10_ragMultiQueryVerificationDetectsMysqlDocAbsentFromRetrieval() {
        var res = ragMonitor.evaluateDiagnostics(new RagDiagnosticsInput(
                10, 0, 0, 0, 0, 0, 0, true, true, true, true, true, 5, 3, List.of(42L)));
        assertTrue(res.findings().stream().anyMatch(f -> "MYSQL_DOC_ABSENT_FROM_RAG".equals(f.category())));
        assertTrue(res.findings().stream().anyMatch(f -> "VERIFICATION_QUERY_RECALL_DROP".equals(f.category())));
    }

    @Test
    void m11_ragHybridPipelineUnavailableElevatesCriticalAlert() {
        var res = ragMonitor.evaluateDiagnostics(new RagDiagnosticsInput(
                10, 0, 0, 0, 0, 0, 0, false, true, true, false, false, 3, 3, List.of()));
        assertTrue(res.criticalCondition());
        assertTrue(res.findings().stream().anyMatch(f -> "HYBRID_PIPELINE_DEGRADED".equals(f.category())));
    }

    // -------------------------------------------------------------------------
    // §6 Chunk Health Monitor Tests (m12–m17)
    // -------------------------------------------------------------------------

    @Test
    void m12_chunkEmptyContentDetected() {
        var res = chunkMonitor.evaluateChunks(List.of(
                new ChunkSample("c1", 10L, true, 1, 10, "   ", "h1", null, true, 1, 1)));
        assertEquals(1, res.metrics().get("emptyChunks"));
        assertTrue(res.findings().stream().anyMatch(f -> "EMPTY_CHUNKS".equals(f.category())));
    }

    @Test
    void m13_chunkGarbageAndUnicodeReplacementDetected() {
        var res = chunkMonitor.evaluateChunks(List.of(
                new ChunkSample("c2", 10L, true, 1, 10, "@@@###$$$%%%^^^&&&***((()))", "h2", null, true, 1, 1),
                new ChunkSample("c3", 10L, true, 2, 10, "Văn bản bị lỗi ký tự \uFFFD nghiêm trọng trong PDF.", "h3", null, true, 1, 1)));
        assertEquals(1, res.metrics().get("garbageChunks"));
        assertEquals(1, res.metrics().get("unicodeBrokenChunks"));
    }

    @Test
    void m14_chunkAbnormalDuplicateWithinSameDocumentDetected() {
        var res = chunkMonitor.evaluateChunks(List.of(
                new ChunkSample("c1", 10L, true, 1, 10, "Nội dung hoàn toàn giống hệt nhau trong cùng tài liệu học thuật.", "sameHash", null, true, 1, 1),
                new ChunkSample("c2", 10L, true, 2, 10, "Nội dung hoàn toàn giống hệt nhau trong cùng tài liệu học thuật.", "sameHash", null, true, 1, 1)));
        assertEquals(1, res.metrics().get("duplicateChunks"));
        assertTrue(res.findings().stream().anyMatch(f -> "DUPLICATE_CHUNKS".equals(f.category())));
    }

    @Test
    void m15_chunkMissingOrOutOfRangePageNumberDetected() {
        var res = chunkMonitor.evaluateChunks(List.of(
                new ChunkSample("c1", 10L, true, null, 10, "Đoạn văn hợp lệ nhưng thiếu metadata số trang PDF.", "h1", null, true, 1, 1),
                new ChunkSample("c2", 10L, true, 99, 10, "Đoạn văn hợp lệ nhưng vượt quá tổng số trang 10.", "h2", null, true, 1, 1)));
        assertEquals(2, res.metrics().get("missingOrInvalidPageChunks"));
    }

    @Test
    void m16_chunkOrphanAndVersionMismatchDetected() {
        var res = chunkMonitor.evaluateChunks(List.of(
                new ChunkSample("c1", null, false, 1, 10, "Chunk mồ côi mất liên kết tài liệu gốc.", "h1", null, true, 1, 1),
                new ChunkSample("c2", 12L, true, 1, 10, "Chunk tham chiếu phiên bản cũ hơn phiên bản hiện hành.", "h2", null, true, 1, 3)));
        assertEquals(1, res.metrics().get("orphanChunks"));
        assertEquals(1, res.metrics().get("versionMismatchChunks"));
    }

    @Test
    void m17_chunkParentChildDesyncDetectedAndRecommendsRechunk() {
        var res = chunkMonitor.evaluateChunks(List.of(
                new ChunkSample("child1", 15L, true, 2, 10, "Child chunk hợp lệ nhưng parent chunk không tồn tại.", "h1", "parent-missing", false, 1, 1)));
        assertEquals(1, res.metrics().get("parentChildDesyncChunks"));
        assertTrue(res.findings().stream().anyMatch(f -> "PARENT_CHILD_DESYNC".equals(f.category())));
        @SuppressWarnings("unchecked")
        List<Long> rechunkDocs = (List<Long>) res.metrics().get("recommendedRechunkDocIds");
        assertTrue(rechunkDocs.contains(15L));
    }

    // -------------------------------------------------------------------------
    // §7 Embedding Health Monitor Tests (m18–m23)
    // -------------------------------------------------------------------------

    @Test
    void m18_embeddingMissingVectorDetected() {
        var res = embMonitor.evaluateVectors(List.of(
                new EmbeddingSample("c1", true, null, "local-384", "h1", "h1")), 384, "local-384");
        assertEquals(1L, res.metrics().get("missingEmbeddings"));
        assertTrue(res.findings().stream().anyMatch(f -> "MISSING_EMBEDDINGS".equals(f.category())));
    }

    @Test
    void m19_embeddingWrongDimension384Vs768TriggersCritical() {
        float[] wrong768 = new float[768];
        Arrays.fill(wrong768, 0.1f);
        var res = embMonitor.evaluateVectors(List.of(
                new EmbeddingSample("c1", true, wrong768, "local-384", "h1", "h1")), 384, "local-384");
        assertTrue(res.criticalCondition());
        assertEquals(1L, res.metrics().get("wrongDimensionVectors"));
        assertTrue(res.findings().stream().anyMatch(f -> "EMBEDDING_DIMENSION_MISMATCH".equals(f.category())));
    }

    @Test
    void m20_embeddingNaNAndInfinityTriggersCritical() {
        float[] nanVec = new float[384];
        Arrays.fill(nanVec, 0.1f);
        nanVec[5] = Float.NaN;
        float[] infVec = new float[384];
        Arrays.fill(infVec, 0.1f);
        infVec[10] = Float.POSITIVE_INFINITY;

        var res = embMonitor.evaluateVectors(List.of(
                new EmbeddingSample("c1", true, nanVec, "local-384", "h1", "h1"),
                new EmbeddingSample("c2", true, infVec, "local-384", "h2", "h2")), 384, "local-384");
        assertTrue(res.criticalCondition());
        assertEquals(2L, res.metrics().get("nanOrEmptyVectors"));
    }

    @Test
    void m21_embeddingAbnormalZeroNormDetected() {
        float[] zeros = new float[384];
        var res = embMonitor.evaluateVectors(List.of(
                new EmbeddingSample("c1", true, zeros, "local-384", "h1", "h1")), 384, "local-384");
        assertEquals(1L, res.metrics().get("abnormalNormVectors"));
    }

    @Test
    void m22_embeddingOutdatedModelVersionOrContentHashDetected() {
        float[] ok = new float[384];
        Arrays.fill(ok, 0.05f);
        var res = embMonitor.evaluateVectors(List.of(
                new EmbeddingSample("c1", true, ok, "old-model-v1", "h1", "h1"),
                new EmbeddingSample("c2", true, ok, "local-384", "hash-new", "hash-old")), 384, "local-384");
        assertEquals(2L, res.metrics().get("outdatedEmbeddings"));
        assertTrue(res.findings().stream().anyMatch(f -> "OUTDATED_EMBEDDINGS".equals(f.category())));
    }

    @Test
    void m23_embeddingOrphanAndDuplicateVectorsDetected() {
        float[] ok = new float[384];
        Arrays.fill(ok, 0.05f);
        var res = embMonitor.evaluateVectors(List.of(
                new EmbeddingSample("cOrphan", false, ok, "local-384", "h0", "h0"),
                new EmbeddingSample("c1", true, ok, "local-384", "h1", "h1"),
                new EmbeddingSample("c2", true, ok, "local-384", "h2", "h2")), 384, "local-384");
        assertEquals(1L, res.metrics().get("orphanEmbeddings"));
        assertEquals(1L, res.metrics().get("duplicateEmbeddings"));
    }

    // -------------------------------------------------------------------------
    // §9, §10 Cache & Memory Health Monitor Tests (m24–m28)
    // -------------------------------------------------------------------------

    @Test
    void m24_cacheExpiredRecordsDetectedForTargetedInvalidation() {
        var res = cacheMonitor.evaluateProbe(new CacheProbeInput(40.0, 20.0, 40.0, 50, 8, 0, 0, 0, 12.0));
        assertTrue(res.findings().stream().anyMatch(f -> "CACHE_EXPIRED_RECORDS".equals(f.category()) && f.autoSafeFixAvailable()));
    }

    @Test
    void m25_cacheInvalidDocReferenceAndIncompletePayloadDetected() {
        var res = cacheMonitor.evaluateProbe(new CacheProbeInput(30.0, 10.0, 60.0, 50, 0, 3, 2, 0, 15.0));
        assertTrue(res.findings().stream().anyMatch(f -> "CACHE_INVALID_DOC_REF".equals(f.category())));
        assertTrue(res.findings().stream().anyMatch(f -> "CACHE_INCOMPLETE_PAYLOAD".equals(f.category())));
    }

    @Test
    void m26_cacheModelVersionMismatchAndSlowLookupDetected() {
        var res = cacheMonitor.evaluateProbe(new CacheProbeInput(20.0, 10.0, 70.0, 40, 0, 0, 0, 5, 340.0));
        assertTrue(res.findings().stream().anyMatch(f -> "CACHE_MODEL_MISMATCH".equals(f.category())));
        assertTrue(res.findings().stream().anyMatch(f -> "CACHE_SLOW_LOOKUP".equals(f.category())));
    }

    @Test
    void m27_memoryConflictedAndStaleRecordsDetected() {
        var res = memMonitor.evaluateProbe(new MemoryProbeInput(40, 120.0, 5, 2, 1, 3, 4, 0, Map.of("LONG_TERM", 20)));
        assertTrue(res.findings().stream().anyMatch(f -> "MEMORY_CONFLICTS".equals(f.category())));
        assertTrue(res.findings().stream().anyMatch(f -> "MEMORY_STALE_OR_EXPIRED".equals(f.category())));
        assertTrue(res.findings().stream().anyMatch(f -> "MEMORY_MISSING_PROVENANCE".equals(f.category())));
    }

    @Test
    void m28_memoryInvalidAccessScopeTriggersCriticalFinding() {
        var res = memMonitor.evaluateProbe(new MemoryProbeInput(20, 50.0, 0, 0, 0, 0, 0, 1, Map.of()));
        assertTrue(res.criticalCondition());
        assertTrue(res.findings().stream().anyMatch(f -> "MEMORY_INVALID_ACCESS_SCOPE".equals(f.category())));
    }

    // -------------------------------------------------------------------------
    // §8, §11 Database & Ollama Health Monitor Tests (m29–m33)
    // -------------------------------------------------------------------------

    @Test
    void m29_databaseDisconnectedTriggersCriticalAndZeroScore() {
        var res = dbMonitor.evaluateProbe(new DatabaseProbeInput(false, 5000, 0, 0, 10, 0, 0, 0, 0, 0, 0, "Connection refused"));
        assertTrue(res.criticalCondition());
        assertEquals(0.0, res.scorePercent());
        assertTrue(res.findings().stream().anyMatch(f -> "DATABASE_DISCONNECTED".equals(f.category())));
    }

    @Test
    void m30_databaseHighLatencyPoolSaturationFailedFlywayAndOrphansDetected() {
        var res = dbMonitor.evaluateProbe(new DatabaseProbeInput(true, 750, 9, 10, 10, 4, 1, 59, 6, 3, 1, null));
        assertTrue(res.criticalCondition());
        assertTrue(res.findings().stream().anyMatch(f -> "FLYWAY_MIGRATION_FAILED".equals(f.category())));
        assertTrue(res.findings().stream().anyMatch(f -> "POOL_SATURATION".equals(f.category())));
        assertTrue(res.findings().stream().anyMatch(f -> "DATABASE_ORPHAN_RECORDS".equals(f.category())));
    }

    @Test
    void m31_ollamaDisconnectedTriggersCriticalAndGracefulDegradation() {
        var res = ollamaMonitor.evaluateProbe(new OllamaProbeInput(false, "edurepo-qwen35:2b", false, 0, 0, 0, 0, 0, 1, 0, false, false, false, false));
        assertTrue(res.criticalCondition());
        assertEquals(0.0, res.scorePercent());
        assertTrue(res.findings().stream().anyMatch(f -> "OLLAMA_DISCONNECTED".equals(f.category())));
    }

    @Test
    void m32_ollamaMissingActiveModelTriggersCritical() {
        var res = ollamaMonitor.evaluateProbe(new OllamaProbeInput(true, "edurepo-qwen35:2b", false, 0, 0, 100, 0, 0, 0, 0, true, true, true, true));
        assertTrue(res.criticalCondition());
        assertTrue(res.findings().stream().anyMatch(f -> "OLLAMA_MODEL_MISSING".equals(f.category())));
    }

    @Test
    void m33_ollamaOomAndFailedFourCapabilitySmokeDetected() {
        var res = ollamaMonitor.evaluateProbe(new OllamaProbeInput(true, "edurepo-qwen35:2b", true, 400, 35.0, 90.0, 2, 1, 0, 1, true, false, false, true));
        assertTrue(res.criticalCondition());
        assertTrue(res.findings().stream().anyMatch(f -> "OLLAMA_OOM_DETECTED".equals(f.category())));
        assertTrue(res.findings().stream().anyMatch(f -> "OLLAMA_CAPABILITY_SMOKE_FAILED".equals(f.category())));
    }

    // -------------------------------------------------------------------------
    // §12, §13 Resource Monitor & System Health Score Tests (m34–m42)
    // -------------------------------------------------------------------------

    @Test
    void m34_resourceSingleCpuSpikeDoesNotTriggerFalseCriticalAlert() {
        // Only 1 transient spike out of 3 samples -> must be WARNING, NOT CRITICAL (§12)
        String now = Instant.now().toString();
        var res = resourceMonitor.evaluateHistory(List.of(
                new ResourceSample(98.0, 50.0, 40.0, 20.0, 30.0, 50.0, 100.0, 60.0, 40, 0, 0, now),
                new ResourceSample(30.0, 50.0, 40.0, 20.0, 30.0, 50.0, 100.0, 58.0, 40, 0, 0, now),
                new ResourceSample(28.0, 50.0, 40.0, 20.0, 30.0, 50.0, 100.0, 57.0, 40, 0, 0, now)
        ));
        assertFalse(res.criticalCondition(), "Single transient CPU spike must NOT trigger CRITICAL alert");
        assertTrue(res.findings().stream().anyMatch(f -> f.severity() == FindingSeverity.WARNING));
    }

    @Test
    void m35_resourceSustainedCpuOverloadTriggersCriticalAndDefersHeavyTasks() {
        String now = Instant.now().toString();
        ResourceSample highCpu = new ResourceSample(97.0, 50.0, 40.0, 20.0, 30.0, 50.0, 100.0, 65.0, 50, 0, 0, now);
        var res = resourceMonitor.evaluateHistory(List.of(highCpu, highCpu, highCpu));
        assertTrue(res.criticalCondition());
        assertEquals(Boolean.FALSE, res.metrics().get("heavyMaintenanceAllowed"));
    }

    @Test
    void m36_resourceSustainedRamAndJvmHeapOverThresholdTriggersCritical() {
        String now = Instant.now().toString();
        ResourceSample highMem = new ResourceSample(40.0, 93.0, 96.0, 10.0, 20.0, 50.0, 100.0, 55.0, 60, 0, 0, now);
        var res = resourceMonitor.evaluateHistory(List.of(highMem, highMem, highMem));
        assertTrue(res.criticalCondition());
        assertTrue(res.criticalReason().contains("RAM"));
        assertTrue(res.criticalReason().contains("JVM Heap"));
    }

    @Test
    void m37_resourceSustainedVramOverThresholdTriggersCritical() {
        String now = Instant.now().toString();
        ResourceSample highVram = new ResourceSample(30.0, 50.0, 40.0, 90.0, 97.0, 50.0, 100.0, 78.0, 40, 0, 0, now);
        var res = resourceMonitor.evaluateHistory(List.of(highVram, highVram, highVram));
        assertTrue(res.criticalCondition());
        assertTrue(res.criticalReason().contains("VRAM"));
    }

    @Test
    void m38_resourceDiskNearlyFullTriggersCritical() {
        String now = Instant.now().toString();
        ResourceSample fullDisk = new ResourceSample(20.0, 40.0, 30.0, 10.0, 20.0, 94.0, 2.5, 50.0, 30, 0, 0, now);
        var res = resourceMonitor.evaluateHistory(List.of(fullDisk));
        assertTrue(res.criticalCondition());
        assertTrue(res.criticalReason().contains("Disk Usage"));
    }

    @Test
    void m39_resourceUnavailableSensorsReportedAsUnavailableNeverFabricated() {
        ResourceSample partial = new ResourceSample(null, null, 32.0, null, null, null, null, null, 20, 0, 0, Instant.now().toString());
        Map<String, Object> disp = partial.toDisplayMap();
        assertEquals("UNAVAILABLE", disp.get("cpuPercent"));
        assertEquals("UNAVAILABLE", disp.get("gpuPercent"));
        assertEquals("UNAVAILABLE", disp.get("vramPercent"));
        assertEquals(32.0, disp.get("jvmHeapPercent"));
    }

    @Test
    void m40_systemHealthNeverShowsHealthyBeforeDataCollected() {
        SystemHealthSnapshot initial = systemHealthMonitor.getLatestOrNotCollected();
        assertFalse(initial.dataCollected());
        assertEquals(HealthGrade.NOT_COLLECTED, initial.grade());
        assertEquals(0.0, initial.coveragePercent());
    }

    @Test
    void m41_systemHealthCoverageExcludesUnmeasuredComponentsFrom100Percent() {
        ComponentHealthResult dbOk = dbMonitor.evaluateProbe(new DatabaseProbeInput(true, 5, 1, 2, 10, 0, 0, 59, 0, 0, 0, null));
        ComponentHealthResult ollOk = ollamaMonitor.evaluateProbe(new OllamaProbeInput(true, "edurepo-qwen35:2b", true, 50, 60, 100, 0, 0, 0, 0, true, true, true, true));
        SystemHealthSnapshot snap = systemHealthMonitor.aggregate(List.of(dbOk, ollOk));

        assertTrue(snap.dataCollected());
        assertEquals(20.0, snap.coveragePercent(), "Only DB (10) + Ollama (10) measured -> 20% coverage");
        assertEquals(-1.0, snap.components().get(HealthComponent.RAG_RETRIEVAL).scorePercent());
    }

    @Test
    void m42_systemHealthCriticalOverrideForcesCriticalGradeDespiteHighRawScore() {
        ComponentHealthResult ragOk = ragMonitor.evaluateDiagnostics(new RagDiagnosticsInput(10, 0, 0, 0, 0, 0, 0, true, true, true, true, true, 3, 3, List.of()));
        ComponentHealthResult dbDown = dbMonitor.evaluateProbe(new DatabaseProbeInput(false, 1000, 0, 0, 10, 0, 0, 0, 0, 0, 0, "DB Down"));
        ComponentHealthResult docOk = docMonitor.evaluateDocuments(List.of(), tempDir);
        ComponentHealthResult embOk = embMonitor.evaluateAggregateAudit("local", 384, 10, 10, 0, 0, 0, 0, 0, 0, 0);
        ComponentHealthResult ollOk = ollamaMonitor.evaluateProbe(new OllamaProbeInput(true, "edurepo-qwen35:2b", true, 50, 60, 100, 0, 0, 0, 0, true, true, true, true));

        SystemHealthSnapshot snap = systemHealthMonitor.aggregate(List.of(ragOk, dbDown, docOk, embOk, ollOk));
        assertTrue(snap.overallScore() > 75.0, "Weighted score across other components is still high");
        assertTrue(snap.criticalOverride());
        assertEquals(HealthGrade.CRITICAL, snap.grade(), "Critical failure MUST elevate overall grade to CRITICAL");
    }

    // -------------------------------------------------------------------------
    // §14, §16, §17, §18, §19, §20, §24 Engine, Concurrency, Rollback & Integration (m43–m52)
    // -------------------------------------------------------------------------

    @Test
    void m43_twoConcurrentMaintenanceCyclesBlockedBySingleFlightLock() throws Exception {
        assertTrue(taskService.acquireHeavyLock());
        try {
            assertThrows(IllegalStateException.class, () ->
                    maintenanceAgent.runMaintenanceCycle("CONCURRENT_TEST", "admin", false, false, Set.of(RoleName.ADMIN), 1L));
        } finally {
            taskService.releaseHeavyLock();
        }
    }

    @Test
    void m44_maintenanceTaskTimeoutCancelsSafelyWithoutHanging() {
        MaintenanceTaskResult res = taskService.executeTask(
                new MaintenanceTaskRequest("slow_check", "Tác vụ mô phỏng treo", MaintenanceTaskTier.READ_ONLY,
                        "test:slow", false, false, "admin", 120L, Map.of()),
                Set.of(RoleName.ADMIN), 1L,
                () -> { Thread.sleep(2000L); return Map.of("done", true); },
                null);
        assertEquals(MaintenanceTaskStatus.TIMED_OUT, res.status());
        assertEquals("TASK_TIMEOUT", res.errorMessage());
    }

    @Test
    void m45_maintenanceTaskCancellationPreservesDataIntegrity() throws Exception {
        AtomicInteger state = new AtomicInteger(100);
        CountDownLatch started = new CountDownLatch(1);
        ExecutorService bg = Executors.newSingleThreadExecutor();
        Future<MaintenanceTaskResult> f = bg.submit(() -> taskService.executeTask(
                new MaintenanceTaskRequest("cancellable_task", "Tác vụ có thể hủy", MaintenanceTaskTier.SAFE_MAINTENANCE,
                        "test:cancel", false, false, "admin", 5000L, Map.of()),
                Set.of(RoleName.ADMIN), 1L,
                () -> {
                    started.countDown();
                    Thread.sleep(3000L);
                    state.set(999); // Must NOT execute when interrupted!
                    return Map.of("mutated", true);
                },
                null));
        assertTrue(started.await(2, TimeUnit.SECONDS));
        f.cancel(true);
        bg.shutdownNow();
        assertEquals(100, state.get(), "Interrupted task must preserve pre-existing state");
    }

    @Test
    void m46_dryRunProducesPreviewWithZeroRealDataModification() {
        AtomicBoolean mutated = new AtomicBoolean(false);
        MaintenanceTaskResult res = taskService.executeTask(
                new MaintenanceTaskRequest("consolidate_memory", "Dry Run củng cố bộ nhớ",
                        MaintenanceTaskTier.SAFE_MAINTENANCE, "memory:all", true, false, "admin", 3000L, Map.of()),
                Set.of(RoleName.ADMIN), 1L,
                () -> { mutated.set(true); return Map.of("mutated", true); },
                null);
        assertEquals(MaintenanceTaskStatus.DRY_RUN_PREVIEW, res.status());
        assertFalse(res.dataModified());
        assertFalse(mutated.get(), "Dry Run MUST NEVER execute real write logic");
        assertFalse(res.previewActions().isEmpty());
    }

    @Test
    void m47_securityBlocksForbiddenTasksAndNonAdminWriteTasks() {
        MaintenanceTaskResult forbidden = taskService.executeTask(
                new MaintenanceTaskRequest("delete_source_document", "Xóa tài liệu gốc",
                        MaintenanceTaskTier.SAFE_MAINTENANCE, "doc:1", false, true, "admin", 3000L, Map.of()),
                Set.of(RoleName.ADMIN), 1L, () -> Map.of(), null);
        assertEquals(MaintenanceTaskStatus.BLOCKED_SECURITY, forbidden.status());

        MaintenanceTaskResult nonAdmin = taskService.executeTask(
                new MaintenanceTaskRequest("invalidate_expired_cache", "Dọn cache",
                        MaintenanceTaskTier.SAFE_MAINTENANCE, "cache:all", false, false, "user", 3000L, Map.of()),
                Set.of(RoleName.USER), 25L, () -> Map.of(), null);
        assertEquals(MaintenanceTaskStatus.BLOCKED_SECURITY, nonAdmin.status());
    }

    @Test
    void m48_requiresApprovalTaskQueuedAsPendingNeverAutoExecuted() {
        AtomicBoolean ran = new AtomicBoolean(false);
        MaintenanceTaskResult res = taskService.executeTask(
                new MaintenanceTaskRequest("rebuild_embeddings_bulk", "Tái tạo embedding phạm vi lớn",
                        MaintenanceTaskTier.REQUIRES_APPROVAL, "embeddings:all", false, false, "night", 3000L, Map.of()),
                Set.of(RoleName.ADMIN), 1L, () -> { ran.set(true); return Map.of(); }, null);
        assertEquals(MaintenanceTaskStatus.PENDING_APPROVAL, res.status());
        assertFalse(ran.get(), "Unapproved REQUIRES_APPROVAL task MUST NOT execute");
    }

    @Test
    void m49_maintenanceRollbackRestoresPreChangeStateCleanly() {
        AtomicInteger setting = new AtomicInteger(10);
        MaintenanceTaskResult done = taskService.executeTask(
                new MaintenanceTaskRequest("update_cache_policy", "Cập nhật thông số an toàn",
                        MaintenanceTaskTier.SAFE_MAINTENANCE, "policy:batch", false, false, "admin", 3000L, Map.of()),
                Set.of(RoleName.ADMIN), 1L,
                () -> { setting.set(25); return Map.of("value", 25); },
                () -> setting.set(10));
        assertEquals(MaintenanceTaskStatus.COMPLETED, done.status());
        assertEquals(25, setting.get());
        assertTrue(done.rollbackSupported());

        MaintenanceTaskResult rolled = taskService.rollbackTask(done.taskId()).orElseThrow();
        assertEquals(MaintenanceTaskStatus.ROLLED_BACK, rolled.status());
        assertTrue(rolled.rolledBack());
        assertEquals(10, setting.get(), "Rollback handler must restore exact pre-change state");
    }

    @Test
    void m50_intermediateCleanupProtectsRollbackAdaptersAndActiveTrainingJobs() throws Exception {
        Path adapterDir = tempDir.resolve("local-trainer/models/adapters/v3");
        Files.createDirectories(adapterDir);
        Path adapterFile = adapterDir.resolve("adapter_model.safetensors");
        Files.writeString(adapterFile, "ADAPTER_WEIGHTS", StandardCharsets.UTF_8);

        Path ggufDir = tempDir.resolve("local-trainer/models/gguf");
        Files.createDirectories(ggufDir);
        Path ggufFile = ggufDir.resolve("temp_model.gguf");
        Files.writeString(ggufFile, "GGUF_TMP", StandardCharsets.UTF_8);

        // 1. Must NEVER delete rollback adapters
        Map<String, Object> blockedAdapter = taskService.cleanIntermediateArtifactsSafely(tempDir, adapterDir, false, true, false);
        assertEquals("BLOCKED_PROTECTED_OR_OUTSIDE_SCOPE", blockedAdapter.get("status"));
        assertTrue(Files.exists(adapterFile));

        // 2. Must skip when training job is active or Ollama model isn't confirmed
        Map<String, Object> activeSkip = taskService.cleanIntermediateArtifactsSafely(tempDir, ggufDir, true, true, false);
        assertEquals("SKIPPED_TRAINING_ACTIVE", activeSkip.get("status"));
        assertTrue(Files.exists(ggufFile));

        // 3. Safe cleanup works on declared intermediate dir once training done & model registered
        Map<String, Object> cleaned = taskService.cleanIntermediateArtifactsSafely(tempDir, ggufDir, false, true, false);
        assertEquals("CLEANED", cleaned.get("status"));
        assertEquals(1, cleaned.get("deletedFiles"));
        assertFalse(Files.exists(ggufFile));
        assertTrue(Files.exists(adapterFile), "Rollback adapter MUST remain intact");
    }

    @Test
    void m51_intelligentLogAnalyzerGroupsTenErrorCategoriesAndStripsSecrets() {
        List<String> logs = List.of(
                "2026-12-09 ERROR HikariPool-1 - MySQL connection timeout user=admin password=SuperSecret123!",
                "2026-12-09 ERROR HikariPool-2 - MySQL connection timeout id=991234",
                "2026-12-09 ERROR Ollama connection refused on 127.0.0.1:11434",
                "2026-12-09 FATAL CUDA out of memory during inference",
                "2026-12-09 WARN Prompt injection blocked for token sk-proj-1234567890abcdefghijklmnop"
        );
        List<GroupedLogAnomaly> grouped = logAnalyzer.analyzeBatch(logs);
        assertFalse(grouped.isEmpty());
        for (GroupedLogAnomaly a : grouped) {
            assertFalse(a.sampleMessageSanitized().contains("SuperSecret123!"), "Passwords must be stripped from log anomalies");
            assertFalse(a.sampleMessageSanitized().contains("sk-proj-1234567890"), "API keys must be stripped from log anomalies");
        }
        Map<String, Integer> counts = logAnalyzer.countByCategory();
        assertEquals(2, counts.get(LogErrorCategory.DATABASE_CONNECTION_ERROR.name()));
        assertEquals(1, counts.get(LogErrorCategory.OLLAMA_CONNECTION_ERROR.name()));
        assertEquals(1, counts.get(LogErrorCategory.OUT_OF_MEMORY.name()));
        assertEquals(1, counts.get(LogErrorCategory.SECURITY_VIOLATION.name()));
    }

    @Test
    void m52_nightAgentMaintenanceCycleReflectionVerificationMemoryAndAdminController() {
        // Run via AutonomousNightAgentService (02:00 integration)
        AutonomousNightAgentService nightAgent = new AutonomousNightAgentService(
                documentRepository, ollamaProvider, assistantProperties, objectMapper,
                null, null, true, "0 0 2 * * *", 10);
        nightAgent.setMemoryAgentService(memoryAgent);
        nightAgent.setMaintenanceAgentService(maintenanceAgent);

        Map<String, Object> nightReport = nightAgent.runCycle("SCHEDULED_NIGHT", "system-scheduler", "Kiểm tra bảo trì định kỳ");
        assertEquals("COMPLETED", nightReport.get("status"));
        @SuppressWarnings("unchecked")
        Map<String, Object> maintDigest = (Map<String, Object>) nightReport.get("maintenanceAgentDigest");
        assertNotNull(maintDigest);
        assertTrue(Boolean.TRUE.equals(maintDigest.get("reflectionVerified")));
        assertNotNull(maintDigest.get("morningDigest"));

        // Verify Memory Agent received the verified maintenance episodic experience (§19)
        @SuppressWarnings("unchecked")
        List<MemoryAgentModels.EpisodicEvent> episodes = (List<MemoryAgentModels.EpisodicEvent>) memoryAgent.buildAdminOverview().get("recentEpisodes");
        assertTrue(episodes.stream().anyMatch(e -> "MAINTENANCE_CYCLE".equals(e.taskType()) && e.reusable()));

        // Verify AdminMaintenanceController endpoints (§21)
        AdminMaintenanceController ctrl = new AdminMaintenanceController(maintenanceAgent);
        Map<String, Object> ov = ctrl.overview();
        assertEquals(Boolean.TRUE, ov.get("dataCollected"));
        assertEquals(200, ctrl.dryRun(null).getStatusCode().value());
        assertEquals("week", ctrl.taskChart("week").get("range"));
        assertTrue(ctrl.exportReport().getBody().contains("Báo cáo Bảo trì Hệ thống AI EduRepo"));
    }
}
