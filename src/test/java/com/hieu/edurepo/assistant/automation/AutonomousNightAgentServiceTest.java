package com.hieu.edurepo.assistant.automation;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.provider.OllamaChatProvider;
import com.hieu.edurepo.assistant.retrieval.DocumentIndexingAdminService;
import com.hieu.edurepo.assistant.retrieval.EmbeddingBackfillService;
import com.hieu.edurepo.dto.DocumentEventRankingProjection;
import com.hieu.edurepo.entity.Category;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.repository.DocumentRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;
import org.springframework.data.domain.Pageable;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AutonomousNightAgentServiceTest {

    @TempDir
    Path tempDir;

    @Test
    @SuppressWarnings("unchecked")
    void executesFullEightStageAutonomousLoopWithStrategySwitchEmbeddingBackfillAndLessons() {
        DocumentRepository repo = Mockito.mock(DocumentRepository.class);
        OllamaChatProvider ollama = Mockito.mock(OllamaChatProvider.class);
        DocumentIndexingAdminService indexing = Mockito.mock(DocumentIndexingAdminService.class);
        EmbeddingBackfillService backfill = Mockito.mock(EmbeddingBackfillService.class);

        when(ollama.isEnabled()).thenReturn(false);
        when(ollama.getActiveEduRepoModel()).thenReturn("edurepo-qwen35:2b");

        when(indexing.getSummary()).thenReturn(Map.of(
                "readyDocs", 18,
                "failedDocs", 2,
                "notIndexedDocs", 1,
                "readyRatePercent", 85.7,
                "totalReadyChunks", 420,
                "missingOrMismatchedEmbeddings", 5,
                "embeddingCoveragePercent", 98.8
        ));
        when(indexing.listDocuments(eq("FAILED"), anyString(), anyString(), eq(0), anyInt())).thenReturn(Map.of(
                "items", List.of(
                        Map.of("documentId", 101L, "title", "PDF Scan Bài giảng AI", "status", "FAILED", "errorCode", "EMPTY_TEXT"),
                        Map.of("documentId", 102L, "title", "Tài liệu mất file", "status", "FAILED", "errorCode", "FILE_NOT_FOUND")
                )
        ));
        when(indexing.listDocuments(eq("NOT_INDEXED"), anyString(), anyString(), eq(0), anyInt())).thenReturn(Map.of(
                "items", List.of(
                        Map.of("documentId", 103L, "title", "Giáo trình mới chưa index", "status", "NOT_INDEXED")
                )
        ));
        when(indexing.reindexSingle(anyLong(), anyBoolean())).thenReturn(Map.of("status", "QUEUED"));

        when(backfill.isPaused()).thenReturn(false);
        when(backfill.verifyIntegrity()).thenReturn(
                new EmbeddingBackfillService.IntegrityAudit(false, "nomic-embed-text:latest", 768, 18, 420, 415, 5, 0, 0, 0, 98.8, Instant.now().toString()),
                new EmbeddingBackfillService.IntegrityAudit(true, "nomic-embed-text:latest", 768, 18, 420, 420, 0, 0, 0, 0, 100.0, Instant.now().toString())
        );
        when(backfill.backfillAllMissingOrMismatched(anyInt())).thenReturn(
                new EmbeddingBackfillService.BackfillResult("nomic-embed-text:latest", 768, 2, 2, 0, 0, 5, 120, 98.8, 100.0, false, Instant.now().toString())
        );

        Category cs = new Category();
        cs.setName("Khoa học máy tính");

        Document pub1 = new Document();
        pub1.setId(10L);
        pub1.setTitle("Lập trình Python cơ bản");
        pub1.setDescription("Giáo trình nhập môn Python cho sinh viên công nghệ thông tin.");
        pub1.setCategory(cs);
        pub1.setStatus(DocumentStatus.PUBLISHED);
        pub1.setViewCount(520L);

        Document pendGood = new Document();
        pendGood.setId(21L);
        pendGood.setTitle("Cấu trúc dữ liệu và Giải thuật nâng cao");
        pendGood.setDescription("Tài liệu ôn thi cấu trúc dữ liệu, cây AVL, đồ thị.");
        pendGood.setCategory(cs);
        pendGood.setKeywords("DSA, AVL, đồ thị");
        pendGood.setStatus(DocumentStatus.SUBMITTED);

        Document pendDup = new Document();
        pendDup.setId(22L);
        pendDup.setTitle("Lập trình Python cơ bản");
        pendDup.setStatus(DocumentStatus.SUBMITTED);

        when(repo.findByStatus(DocumentStatus.PUBLISHED)).thenReturn(List.of(pub1));
        when(repo.findByStatusInOrderBySubmittedAtAsc(any())).thenReturn(List.of(pendGood, pendDup));
        when(repo.save(any(Document.class))).thenAnswer(inv -> inv.getArgument(0));
        when(repo.findTopViewedByCumulativeCount(eq(DocumentStatus.PUBLISHED), any(Pageable.class)))
                .thenReturn(List.of(new DocumentEventRankingProjection(
                        10L, "Lập trình Python cơ bản", "Khoa học máy tính", "Tác giả", "Admin", LocalDateTime.now(), 520L)));

        AssistantProperties props = new AssistantProperties();
        props.setLocalTrainerDir(tempDir.toString());

        AutonomousNightAgentService service = new AutonomousNightAgentService(
                repo, ollama, props, new ObjectMapper(), indexing, backfill, true, "0 0 2 * * *", 10);

        // Night 1: Full 8-stage execution
        Map<String, Object> run1 = service.runCycle("MANUAL_ADMIN", "admin@edurepo.local");
        assertEquals("COMPLETED", run1.get("status"));

        List<Map<String, Object>> stages = (List<Map<String, Object>>) run1.get("stages");
        assertEquals(8, stages.size());
        assertTrue(stages.stream().allMatch(s -> "COMPLETED".equals(s.get("status"))));

        // Stage 3: Tool calls traced
        List<Map<String, Object>> toolCalls = (List<Map<String, Object>>) run1.get("toolCalls");
        assertTrue(toolCalls.size() >= 6);

        // Stage 4: Observations detected all 4 categories of issues
        Map<String, Object> obs = (Map<String, Object>) run1.get("observations");
        assertEquals(3, obs.get("brokenOrUnindexedCount"));
        assertEquals(5L, obs.get("missingEmbeddingsCount"));
        assertEquals(1, obs.get("missingSummaryCount"));
        assertEquals(1, obs.get("suspectedDuplicateCount"));

        // Stage 5: Action — Force OCR on 101, Normal Reindex on 103, Flag Admin on 102, Backfill 5 vectors
        assertEquals(2, run1.get("healedCount"));
        assertEquals(1, run1.get("flaggedUnrecoverableCount"));
        assertEquals(5L, run1.get("backfilledVectorsCount"));
        verify(indexing, times(1)).reindexSingle(101L, true);
        verify(indexing, times(1)).reindexSingle(103L, false);
        verify(indexing, never()).reindexSingle(eq(102L), anyBoolean());
        verify(backfill, times(1)).backfillAllMissingOrMismatched(10);

        // Stage 6: Reflection + Stage 8: Structured Admin Report
        Map<String, Object> reflection = (Map<String, Object>) run1.get("reflection");
        assertEquals("NEEDS_ADMIN_ACTION", reflection.get("status"));
        Map<String, Object> adminReport = (Map<String, Object>) run1.get("adminReport");
        assertFalse(((List<?>) adminReport.get("completedActions")).isEmpty());
        assertFalse(((List<?>) adminReport.get("unresolvedIssues")).isEmpty());
        assertFalse(((List<?>) adminReport.get("adminRecommendations")).isEmpty());

        // Night 2: Adaptive strategy switch — doc 103 failed REINDEX_RETRY on Night 1 -> switches to Force OCR!
        Map<String, Object> run2 = service.runCycle("SCHEDULED_NIGHT", "system");
        assertEquals(1, run2.get("strategySwitchedCount"));
        verify(indexing, times(1)).reindexSingle(103L, true);

        // Night 3 & Night 4: Recurring retry cap stops endless retries after 3 attempts
        service.runCycle("SCHEDULED_NIGHT", "system");
        Map<String, Object> run4 = service.runCycle("SCHEDULED_NIGHT", "system");
        assertEquals(0, run4.get("healedCount"));
        assertEquals(3, run4.get("flaggedUnrecoverableCount"));

        // Stage 7: Persistent memory & lessons saved
        Map<String, Object> status = service.getStatus();
        assertFalse(((Map<?, ?>) status.get("incidentMemory")).isEmpty());
        assertFalse(((List<?>) status.get("lessonsLearned")).isEmpty());
        assertTrue(Files.exists(tempDir.resolve("reports").resolve("autonomous_night_agent.json")));
    }

    @Test
    @SuppressWarnings("unchecked")
    void customFocusedGoalLimitsPlanToRequestedScope() {
        DocumentRepository repo = Mockito.mock(DocumentRepository.class);
        OllamaChatProvider ollama = Mockito.mock(OllamaChatProvider.class);
        EmbeddingBackfillService backfill = Mockito.mock(EmbeddingBackfillService.class);

        when(ollama.isEnabled()).thenReturn(false);
        when(ollama.getActiveEduRepoModel()).thenReturn("edurepo-qwen35:2b");
        when(repo.findByStatus(DocumentStatus.PUBLISHED)).thenReturn(List.of());
        when(repo.findByStatusInOrderBySubmittedAtAsc(any())).thenReturn(List.of());
        when(repo.findTopViewedByCumulativeCount(eq(DocumentStatus.PUBLISHED), any(Pageable.class))).thenReturn(List.of());
        when(backfill.isPaused()).thenReturn(false);
        when(backfill.verifyIntegrity()).thenReturn(
                new EmbeddingBackfillService.IntegrityAudit(true, "nomic-embed-text:latest", 768, 0, 0, 0, 0, 0, 0, 0, 100.0, Instant.now().toString())
        );

        AssistantProperties props = new AssistantProperties();
        props.setLocalTrainerDir(tempDir.toString());

        AutonomousNightAgentService service = new AutonomousNightAgentService(
                repo, ollama, props, new ObjectMapper(), null, backfill, true, "0 0 2 * * *", 10);

        Map<String, Object> run = service.runCycle("MANUAL_ADMIN", "admin", "Chỉ kiểm tra embedding");
        assertEquals("Chỉ kiểm tra embedding", run.get("goal"));
        List<Map<String, Object>> plan = (List<Map<String, Object>>) run.get("plan");
        assertEquals(2, plan.size()); // step_embedding_backfill + step_reflect_report only
        assertEquals("step_embedding_backfill", plan.get(0).get("id"));
    }

    @Test
    void nightCycleReportsPartialSuccessWhenPhase07OrPhase08Degraded() {
        DocumentRepository repo = Mockito.mock(DocumentRepository.class);
        OllamaChatProvider ollama = Mockito.mock(OllamaChatProvider.class);
        EmbeddingBackfillService backfill = Mockito.mock(EmbeddingBackfillService.class);
        com.hieu.edurepo.assistant.selfhealing.SelfHealingAgentService selfHealing =
                Mockito.mock(com.hieu.edurepo.assistant.selfhealing.SelfHealingAgentService.class);
        com.hieu.edurepo.assistant.learning.AdaptiveLearningOrchestratorService adaptiveLearning =
                Mockito.mock(com.hieu.edurepo.assistant.learning.AdaptiveLearningOrchestratorService.class);

        when(ollama.isEnabled()).thenReturn(false);
        when(ollama.getActiveEduRepoModel()).thenReturn("edurepo-qwen35:2b");
        when(repo.findByStatus(DocumentStatus.PUBLISHED)).thenReturn(List.of());
        when(repo.findByStatusInOrderBySubmittedAtAsc(any())).thenReturn(List.of());
        when(repo.findTopViewedByCumulativeCount(eq(DocumentStatus.PUBLISHED), any(Pageable.class))).thenReturn(List.of());
        when(backfill.isPaused()).thenReturn(false);
        when(backfill.verifyIntegrity()).thenReturn(
                new EmbeddingBackfillService.IntegrityAudit(true, "nomic-embed-text:latest", 768, 0, 0, 0, 0, 0, 0, 0, 100.0, Instant.now().toString())
        );
        // Simulate Phase 07 busy/skipped and Phase 08 interrupted mid-checkpoint
        when(selfHealing.runNightlySelfHealingCycle(any())).thenReturn(Map.of());
        when(adaptiveLearning.runAdaptiveNightCycle(any(), any(), any())).thenReturn(
                new com.hieu.edurepo.assistant.learning.AdaptiveLearningModels.LearningJobRecord(
                        "job_1", "ADAPTIVE_NIGHT_CYCLE", "k1", "CHECKPOINTED", "STEP_2",
                        2, 5, "admin", Map.of(), Instant.now().toString(), null));

        AssistantProperties props = new AssistantProperties();
        props.setLocalTrainerDir(tempDir.toString());

        AutonomousNightAgentService service = new AutonomousNightAgentService(
                repo, ollama, props, new ObjectMapper(), null, backfill, true, "0 0 2 * * *", 10);
        service.setSelfHealingAgentService(selfHealing);
        service.setAdaptiveLearningService(adaptiveLearning);

        Map<String, Object> run = service.runCycle("MANUAL_ADMIN", "admin");
        assertEquals("PARTIAL_SUCCESS", run.get("status"));
    }
}
