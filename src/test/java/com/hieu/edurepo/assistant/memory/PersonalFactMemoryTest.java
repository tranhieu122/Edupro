package com.hieu.edurepo.assistant.memory;

import com.hieu.edurepo.assistant.cache.QuestionNormalizer;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PersonalFactMemoryTest {
    final LocalMemoryIntelligenceService extractor = new LocalMemoryIntelligenceService();

    @Test void recallIgnoresUnrelatedPreferencesAndPurgesDerivedTextOnlyForOwner() {
        var items = mock(UserMemoryItemRepository.class);
        var settings = mock(UserMemorySettingsRepository.class);
        var summaries = mock(MemorySummaryRepository.class);
        var indexes = mock(AiMemoryIndexRepository.class);
        var service = new MemoryConsolidationService(settings, items, summaries, indexes,
                new QuestionNormalizer(), mock(HybridMemoryRetrievalEngine.class));
        when(settings.findById(42L)).thenReturn(Optional.of(new UserMemorySettingsEntity(42L)));
        var preference = new UserMemoryItemEntity();
        preference.setContent("Tôi thích học Java");
        preference.setCategory(UserMemoryItemEntity.CAT_PREFERENCE);
        var item = new UserMemoryItemEntity();
        item.setContent("Nhãn kiểm tra của tôi là QA_VERIFY_BLUE");
        item.setCategory(UserMemoryItemEntity.CAT_INTEREST_TOPIC);
        when(items.findByUserIdAndStatusOrderByUpdatedAtDesc(42L, UserMemoryItemEntity.STATUS_ACTIVE))
                .thenReturn(List.of(item, preference));
        String recalled = service.answerPersonalRecall(42, "Bạn còn nhớ nhãn kiểm tra của tôi không?").orElseThrow();
        assertTrue(recalled.contains("QA_VERIFY_BLUE"));
        assertFalse(recalled.contains("Java"));
        assertTrue(service.answerPersonalRecall(42, "Bạn có nhớ Java là gì?").isEmpty());
        assertTrue(service.answerPersonalRecall(42, "Bạn nhớ gì về tôi?").orElseThrow().contains("Java"));
        var index = new AiMemoryIndexEntity();
        index.setOriginalQuestion("Hãy nhớ rằng " + item.getContent());
        var summary = new MemorySummaryEntity();
        summary.setSummaryText("Ghi chú " + item.getContent());
        when(indexes.findByUserIdAndIndexingStatusOrderBySourceCreatedAtDesc(42L, AiMemoryIndexEntity.STATUS_INDEXED))
                .thenReturn(List.of(index));
        when(summaries.findByUserIdOrderByUpdatedAtDesc(42L)).thenReturn(List.of(summary));
        when(items.findByIdAndUserId(2L, 42L)).thenReturn(Optional.of(item));
        assertFalse(service.deleteUserMemoryItem(7, 2));
        verifyNoInteractions(indexes, summaries);
        assertTrue(service.deleteUserMemoryItem(42, 2));
        verify(indexes).delete(index);
        verify(summaries).delete(summary);
    }

    @Test void extractsOnlyUserStatements() {
        assertTrue(extractor.extractPersonalFacts("Java có hỗ trợ Spring không?").isEmpty());
        assertTrue(extractor.extractPersonalFacts("Giả sử tôi muốn làm Java Backend").isEmpty());
        assertTrue(extractor.extractPersonalFacts("Bạn tôi biết Java").isEmpty());
        var facts = extractor.extractPersonalFacts("Tôi muốn làm Java Backend. Tôi biết Spring Boot và MySQL. Tôi thích học qua ví dụ.");
        assertTrue(facts.stream().anyMatch(f -> f.factKey().equals("career_goal") && f.factValue().equals("Java Backend")));
        assertTrue(facts.stream().anyMatch(f -> f.factKey().equals("skills")));
        assertTrue(facts.stream().anyMatch(f -> f.factKey().equals("learning_preference")));
        assertTrue(extractor.extractPersonalFacts("Hãy nhớ rằng tôi chỉ rảnh buổi tối").stream()
                .anyMatch(f -> f.factKey().equals("explicit_memory")));
    }

    @Test void careerQuestionRecallsOwnedGoalAndSkillAcrossSessions() {
        var settings = mock(UserMemorySettingsRepository.class);
        var items = mock(UserMemoryItemRepository.class);
        var service = new MemoryConsolidationService(settings,items,mock(MemorySummaryRepository.class),
                mock(AiMemoryIndexRepository.class),new QuestionNormalizer(),mock(HybridMemoryRetrievalEngine.class));
        when(settings.findById(42L)).thenReturn(Optional.of(new UserMemorySettingsEntity(42L)));
        var goal = new UserMemoryItemEntity();
        goal.setUserId(42L); goal.setMemoryKey("career_goal"); goal.setContent("Java Backend");
        goal.setCategory(UserMemoryItemEntity.CAT_LEARNING_GOAL);
        when(items.findByUserIdAndStatusOrderByUpdatedAtDesc(42L,UserMemoryItemEntity.STATUS_ACTIVE)).thenReturn(List.of(goal));
        assertEquals(List.of(goal),service.selectRelevantCrossConversationMemories(42,"Tìm việc cho tôi",5));
        verify(items,never()).findByUserIdAndStatusOrderByUpdatedAtDesc(43L,UserMemoryItemEntity.STATUS_ACTIVE);
    }

    @Test void persistsUserFactsAndHonorsPersonalizationSwitch() {
        var settings = mock(UserMemorySettingsRepository.class);
        var items = mock(UserMemoryItemRepository.class);
        var service = new MemoryConsolidationService(settings,items,mock(MemorySummaryRepository.class),
                mock(AiMemoryIndexRepository.class),new QuestionNormalizer(),mock(HybridMemoryRetrievalEngine.class));
        var options = new UserMemorySettingsEntity(42L);
        when(settings.findById(42L)).thenReturn(Optional.of(options));
        when(items.save(any())).thenAnswer(call -> call.getArgument(0));
        service.extractPersonalProfileFromExchange(42,"session-A","Tôi muốn làm Java Backend.","Tôi biết Python");
        verify(items).save(argThat(m -> m.getUserId() == 42 && m.getMemoryKey().equals("career_goal")
                && m.getContent().equals("Java Backend") && m.getSourceSessionId().equals("session-A")));
        verify(items,never()).save(argThat(m -> m.getContent().contains("Python")));
        clearInvocations(items);
        options.setPersonalizationEnabled(false);
        service.extractPersonalProfileFromExchange(42,"session-B","Tôi biết Spring Boot.","ok");
        verifyNoInteractions(items);
    }

    @Test void recallsSavedFactsWithoutDocumentCitationAndImmediatelyUsesEditsAndDeletion() {
        var settings = mock(UserMemorySettingsRepository.class);
        var items = mock(UserMemoryItemRepository.class);
        var service = new MemoryConsolidationService(settings,items,mock(MemorySummaryRepository.class),
                mock(AiMemoryIndexRepository.class),new QuestionNormalizer(),mock(HybridMemoryRetrievalEngine.class));
        when(settings.findById(42L)).thenReturn(Optional.of(new UserMemorySettingsEntity(42L)));
        var fact = new UserMemoryItemEntity();
        fact.setUserId(42L); fact.setCategory(UserMemoryItemEntity.CAT_INTEREST_TOPIC); fact.setMemoryKey("explicit:test");
        fact.setContent("Mã bài thực hành kiểm thử bộ nhớ của tôi là MEM-1612-XANH.");
        when(items.findByUserIdAndStatusOrderByUpdatedAtDesc(42L,UserMemoryItemEntity.STATUS_ACTIVE)).thenReturn(List.of(fact));
        String question = "Bạn có nhớ mã bài thực hành kiểm thử bộ nhớ của tôi là gì không?";
        assertTrue(service.answerPersonalRecall(42,question).orElseThrow().contains("MEM-1612-XANH"));
        fact.setContent("Mã bài thực hành kiểm thử bộ nhớ của tôi là MEM-1612-TIM.");
        assertFalse(service.answerPersonalRecall(42,question).orElseThrow().contains("MEM-1612-XANH"));
        when(items.findByUserIdAndStatusOrderByUpdatedAtDesc(42L,UserMemoryItemEntity.STATUS_ACTIVE)).thenReturn(List.of());
        assertTrue(service.answerPersonalRecall(42,question).orElseThrow().contains("chưa tìm thấy"));
        assertTrue(service.answerPersonalRecall(42,"Java có tính đa hình không?").isEmpty());
    }

    @Test void recallsEditedAndDeletedTagWithHienTaiLaGiPhrasing() {
        var settings = mock(UserMemorySettingsRepository.class);
        var items = mock(UserMemoryItemRepository.class);
        var service = new MemoryConsolidationService(settings, items, mock(MemorySummaryRepository.class),
                mock(AiMemoryIndexRepository.class), new QuestionNormalizer(), mock(HybridMemoryRetrievalEngine.class));
        when(settings.findById(42L)).thenReturn(Optional.of(new UserMemorySettingsEntity(42L)));

        var edited = new UserMemoryItemEntity();
        edited.setUserId(42L);
        edited.setCategory(UserMemoryItemEntity.CAT_INTEREST_TOPIC);
        edited.setMemoryKey("explicit:qa");
        edited.setContent("QA_VERIFY_MEM2C: ôn Spring Security 6 giờ cuối tuần");
        when(items.findByUserIdAndStatusOrderByUpdatedAtDesc(42L, UserMemoryItemEntity.STATUS_ACTIVE))
                .thenReturn(List.of(edited));

        String q = "Nhãn QA_VERIFY_MEM2C của tôi hiện tại là gì?";
        String afterEdit = service.answerPersonalRecall(42, q).orElseThrow();
        assertTrue(afterEdit.contains("Spring Security 6 giờ cuối tuần"), "Expected edited fact, got: " + afterEdit);

        when(items.findByUserIdAndStatusOrderByUpdatedAtDesc(42L, UserMemoryItemEntity.STATUS_ACTIVE))
                .thenReturn(List.of());
        String afterDelete = service.answerPersonalRecall(42, q).orElseThrow();
        assertTrue(afterDelete.contains("chưa tìm thấy"), "Expected not-found after delete, got: " + afterDelete);
        assertFalse(afterDelete.contains("Spring Security"));
    }
}
