package com.hieu.edurepo.assistant.memory;

import com.hieu.edurepo.assistant.cache.QuestionNormalizer;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.LocalDateTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class HramMemoryV4Test {

    @Test
    void importanceScorerRejectsTrivialChitchatAndScoresDurableFactsHigh() {
        MemoryImportanceScorer scorer = new MemoryImportanceScorer();

        assertFalse(scorer.shouldPersist("ok", MemoryLayer.SEMANTIC, UserMemoryItemEntity.SRC_INFERRED));
        assertFalse(scorer.shouldPersist("cảm ơn", MemoryLayer.SHORT_TERM, UserMemoryItemEntity.SRC_INFERRED));
        assertTrue(scorer.shouldPersist("Mục tiêu học Java Spring Boot & MySQL trong 90 ngày", MemoryLayer.GOAL, UserMemoryItemEntity.SRC_USER_CONFIRMED));
        assertTrue(scorer.scoreImportance("Dự án tốt nghiệp xây dựng hệ thống RAG học liệu", MemoryLayer.PROJECT, UserMemoryItemEntity.SRC_USER_CONFIRMED) >= 0.90);
    }

    @Test
    void inferredMemoryCannotOverwriteUserConfirmedFact() {
        UserMemorySettingsRepository settingsRepo = mock(UserMemorySettingsRepository.class);
        UserMemoryItemRepository itemRepo = mock(UserMemoryItemRepository.class);
        MemorySummaryRepository summaryRepo = mock(MemorySummaryRepository.class);
        AiMemoryIndexRepository indexRepo = mock(AiMemoryIndexRepository.class);
        HybridMemoryRetrievalEngine hybrid = mock(HybridMemoryRetrievalEngine.class);

        MemoryConsolidationService service = new MemoryConsolidationService(
                settingsRepo, itemRepo, summaryRepo, indexRepo, new QuestionNormalizer(), hybrid);

        UserMemoryItemEntity confirmed = new UserMemoryItemEntity();
        confirmed.setId(10L);
        confirmed.setUserId(42L);
        confirmed.setMemoryKey("career_goal");
        confirmed.setCategory(UserMemoryItemEntity.CAT_LEARNING_GOAL);
        confirmed.setMemoryLayer(MemoryLayer.GOAL.name());
        confirmed.setContent("Mục tiêu trở thành Java Backend Engineer");
        confirmed.setSourceType(UserMemoryItemEntity.SRC_USER_CONFIRMED);
        confirmed.setConfidence(1.0);
        confirmed.setStatus(UserMemoryItemEntity.STATUS_ACTIVE);

        when(itemRepo.findTopByUserIdAndMemoryKeyAndStatusOrderByVersionDesc(42L, "career_goal", UserMemoryItemEntity.STATUS_ACTIVE))
                .thenReturn(Optional.of(confirmed));

        UserMemoryItemEntity result = service.upsertUserMemoryV4(
                42L, "career_goal", UserMemoryItemEntity.CAT_LEARNING_GOAL, MemoryLayer.GOAL,
                "Người dùng có thể thích thiết kế đồ họa 3D", null, 0.70, UserMemoryItemEntity.SRC_INFERRED, null);

        assertSame(confirmed, result);
        assertEquals("Mục tiêu trở thành Java Backend Engineer", result.getContent());
        verify(itemRepo, never()).save(any());
    }

    @Test
    void topicDeletionAndCrossConversationRetrievalIsolatePerUserAndRespectHistoryToggle() {
        UserMemorySettingsRepository settingsRepo = mock(UserMemorySettingsRepository.class);
        UserMemoryItemRepository itemRepo = mock(UserMemoryItemRepository.class);
        MemorySummaryRepository summaryRepo = mock(MemorySummaryRepository.class);
        AiMemoryIndexRepository indexRepo = mock(AiMemoryIndexRepository.class);
        HybridMemoryRetrievalEngine hybrid = mock(HybridMemoryRetrievalEngine.class);

        MemoryConsolidationService service = new MemoryConsolidationService(
                settingsRepo, itemRepo, summaryRepo, indexRepo, new QuestionNormalizer(), hybrid);

        UserMemoryItemEntity phpItem = new UserMemoryItemEntity();
        phpItem.setId(1L);
        phpItem.setUserId(100L);
        phpItem.setMemoryKey("lang:php");
        phpItem.setCategory(UserMemoryItemEntity.CAT_PROGRAMMING_LANGUAGE);
        phpItem.setMemoryLayer(MemoryLayer.SEMANTIC.name());
        phpItem.setContent("Đang học PHP Laravel và MySQL Backend");
        phpItem.setImportanceScore(0.88);
        phpItem.setConfidence(0.95);
        phpItem.setSourceType(UserMemoryItemEntity.SRC_USER_CONFIRMED);
        phpItem.setUpdatedAt(LocalDateTime.now());

        UserMemoryItemEntity javaItem = new UserMemoryItemEntity();
        javaItem.setId(2L);
        javaItem.setUserId(100L);
        javaItem.setMemoryKey("lang:java");
        javaItem.setCategory(UserMemoryItemEntity.CAT_PROGRAMMING_LANGUAGE);
        javaItem.setMemoryLayer(MemoryLayer.SEMANTIC.name());
        javaItem.setContent("Đã nắm cơ bản Java Spring Security");
        javaItem.setImportanceScore(0.82);
        javaItem.setConfidence(0.90);
        javaItem.setUpdatedAt(LocalDateTime.now());

        UserMemorySettingsEntity settings = new UserMemorySettingsEntity(100L);
        settings.setLongTermMemoryEnabled(true);
        settings.setConversationHistoryEnabled(true);
        when(settingsRepo.findById(100L)).thenReturn(Optional.of(settings));
        when(itemRepo.findByUserIdAndStatusOrderByUpdatedAtDesc(100L, UserMemoryItemEntity.STATUS_ACTIVE))
                .thenReturn(List.of(phpItem, javaItem));
        when(itemRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));

        // Cross-conversation query about Laravel retrieves ONLY PHP/Laravel memory, not unrelated Java memory
        var relevant = service.selectRelevantCrossConversationMemories(100L, "Tiếp tục học Laravel và MySQL như thế nào?", 3);
        assertEquals(1, relevant.size());
        assertEquals(1L, relevant.getFirst().getId());
        assertNotNull(relevant.getFirst().getLastAccessedAt());

        // Disabling conversation history toggle blocks cross-conversation memory retrieval
        settings.setConversationHistoryEnabled(false);
        var blocked = service.selectRelevantCrossConversationMemories(100L, "Laravel", 3);
        assertTrue(blocked.isEmpty());

        // Topic deletion deletes ONLY matching items/summaries for user 100
        when(summaryRepo.findByUserIdOrderByUpdatedAtDesc(100L)).thenReturn(List.of());
        when(indexRepo.findByUserIdAndIndexingStatusOrderBySourceCreatedAtDesc(100L, AiMemoryIndexEntity.STATUS_INDEXED))
                .thenReturn(List.of());
        Map<String, Integer> deleted = service.deleteUserMemoryByTopic(100L, "Laravel");
        assertEquals(1, deleted.get("deletedItems"));
        verify(itemRepo).delete(phpItem);
        verify(itemRepo, never()).delete(javaItem);
    }
}
