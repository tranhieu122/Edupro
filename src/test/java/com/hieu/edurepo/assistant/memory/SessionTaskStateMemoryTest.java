package com.hieu.edurepo.assistant.memory;

import com.hieu.edurepo.assistant.dto.DocumentCardDto;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Verifies multi-turn session task-state memory, rolling conversation summaries,
 * goal-shift detection, returning to prior topics, ambiguous concept disambiguation,
 * page-reload persistence, and strict per-owner isolation.
 */
class SessionTaskStateMemoryTest {

    private static SessionTaskStateRepository inMemoryRepo(Map<String, SessionTaskStateEntity> backingDb) {
        SessionTaskStateRepository repo = mock(SessionTaskStateRepository.class);
        when(repo.findByOwnerIdAndSessionId(anyLong(), anyString())).thenAnswer(inv -> {
            Long owner = inv.getArgument(0);
            String sid = inv.getArgument(1);
            return Optional.ofNullable(backingDb.get(owner + "::" + sid));
        });
        when(repo.save(any(SessionTaskStateEntity.class))).thenAnswer(inv -> {
            SessionTaskStateEntity entity = inv.getArgument(0);
            if (entity.getId() == null) {
                entity.setId((long) (backingDb.size() + 1));
            }
            backingDb.put(entity.getOwnerId() + "::" + entity.getSessionId(), entity);
            return entity;
        });
        return repo;
    }

    @Test
    void preservesGoalRoadmapWeekAndRollingSummaryAcrossLongMultiTurnConversation() {
        Map<String, SessionTaskStateEntity> db = new ConcurrentHashMap<>();
        var service = new SessionTaskStateService(inMemoryRepo(db));

        var javaDoc = new DocumentCardDto(42L, "Giáo trình Java Core & OOP", "Nền tảng Java",
                "CNTT", "TS. Nguyễn A", 4.9, 20L, 500L, 120L, "2026-01-01", "/view/42", "/download/42");

        String roadmapReply = """
                Chào bạn! Dưới đây là lộ trình Java Backend 7 tháng cho người mới.
                ```roadmap
                {"title":"Lộ trình Java Backend 7 tháng","steps":[
                  {"period":"Tháng 1","title":"Nền tảng Java","subtitle":"Biến, vòng lặp, hàm","color":"slate"},
                  {"period":"Tháng 2","title":"Java Core & OOP","subtitle":"Class, Interface, Collections","color":"teal"}
                ]}
                ```
                ```resources
                {"items":[{"title":"Java Programming I – University of Helsinki","url":"https://java-programming.mooc.fi/"}]}
                ```
                """;

        // Turn 1: Initial 7-month Java Backend roadmap
        service.updateAfterTurn(10L, "sess-java-1",
                "Tôi muốn học Java Backend trong 7 tháng từ người mới bắt đầu",
                roadmapReply, "PERSONAL_STUDY", List.of(javaDoc), "Backend Developer");

        // Turn 2: Drill down into Week 1
        String week1Reply = """
                ## Tuần 1 – Làm quen với lập trình Java
                ```week-plan
                {"title":"Lịch học tuần 1","days":[
                  {"day":"Ngày 1","duration":"4 giờ","title":"Cài đặt JDK và Hello World","theory":["JDK/JVM"],"practice":"Viết 3 chương trình console"},
                  {"day":"Ngày 2","duration":"4 giờ","title":"Biến và kiểu dữ liệu","theory":["int, double, String"],"practice":"Giải 6 bài tập"}
                ]}
                ```
                """;
        service.updateAfterTurn(10L, "sess-java-1",
                "Lộ trình tuần 1", week1Reply, "WEEKLY_STUDY_PLAN", List.of(), "Backend Developer");

        // Turns 3..8: 6 additional follow-up turns (pushing Turn 1 past a 4-turn sliding window!)
        for (int i = 3; i <= 8; i++) {
            service.updateAfterTurn(10L, "sess-java-1",
                    "Giải thích thêm chi tiết câu hỏi phụ số " + i + " về kiểu dữ liệu và vòng lặp",
                    "Đây là phần giải thích chi tiết cho câu hỏi phụ số " + i + " giúp bạn nắm chắc cú pháp Java cơ bản và tránh lỗi biên dịch.",
                    "ANSWER", List.of(), "Backend Developer");
        }

        // Turn 9: User asks "cho bài tập tuần này" after 8 turns
        var loaded = service.load(10L, "sess-java-1").orElseThrow();
        assertEquals("Java Backend Developer", loaded.getLearningGoal());
        assertEquals("Java", loaded.getPrimaryLanguage());
        assertEquals("7 tháng", loaded.getDurationPlan());
        assertEquals("Người mới bắt đầu", loaded.getLearnerLevel());
        assertEquals("Tuần 1", loaded.getCurrentStage());
        assertEquals(8, loaded.getTurnCount());
        assertTrue(loaded.getRollingSummary().split("\\R").length <= 6, "Rolling summary stays bounded");

        var shift = service.detectGoalShift(loaded, "cho bài tập tuần này");
        assertEquals(SessionTaskStateService.GoalShiftKind.NONE, shift.kind());

        String enriched = service.enrichAmbiguousQuestion(loaded, "cho bài tập tuần này", shift);
        assertTrue(enriched.contains("Tuần 1"), "Must anchor to Week 1: " + enriched);
        assertTrue(enriched.contains("Java Backend Developer"), "Must anchor to Java Backend: " + enriched);

        String promptCtx = service.formatPromptContext(loaded, shift);
        assertTrue(promptCtx.contains("Java Backend Developer"));
        assertTrue(promptCtx.contains("Tuần 1"));
        assertTrue(promptCtx.contains("Giáo trình Java Core & OOP"));
        assertTrue(promptCtx.contains("Java Programming I"));
    }

    @Test
    void disambiguatesShortProgrammingConceptUsingSessionLanguageInsteadOfDrifting() {
        Map<String, SessionTaskStateEntity> db = new ConcurrentHashMap<>();
        var service = new SessionTaskStateService(inMemoryRepo(db));

        service.updateAfterTurn(7L, "sess-fn",
                "Lộ trình tháng 1 học Java Backend cho người mới",
                "## Tháng 1 – Nền tảng Java\n```roadmap\n{\"steps\":[{\"period\":\"Tuần 1\",\"title\":\"Cú pháp và Hàm\"}]}\n```",
                "INTERNAL_ADVICE", List.of(), "Backend Developer");

        var state = service.load(7L, "sess-fn").orElseThrow();
        var shift = service.detectGoalShift(state, "giới thiệu về Hàm đi");
        String enriched = service.enrichAmbiguousQuestion(state, "giới thiệu về Hàm đi", shift);

        assertTrue(enriched.contains("lập trình Java"), "Must disambiguate 'Hàm' to Java: " + enriched);
        assertTrue(enriched.contains("Tháng 1"), "Must keep current stage: " + enriched);
    }

    @Test
    void detectsGoalShiftAndSupportsReturningToPreviousGoal() {
        Map<String, SessionTaskStateEntity> db = new ConcurrentHashMap<>();
        var service = new SessionTaskStateService(inMemoryRepo(db));

        // Start studying Java Backend
        service.updateAfterTurn(12L, "sess-shift",
                "Tôi muốn học Java Backend trong 7 tháng",
                "Lộ trình Java Backend 7 tháng bắt đầu từ Java Core và Spring Boot.",
                "PERSONAL_STUDY", List.of(), "Backend Developer");

        // User switches to Python Data Science
        var beforeShift = service.load(12L, "sess-shift").orElseThrow();
        var shift = service.detectGoalShift(beforeShift, "Giờ tôi muốn chuyển sang học Python Data Science");
        assertEquals(SessionTaskStateService.GoalShiftKind.SHIFTED, shift.kind());
        assertEquals("Java Backend Developer", shift.oldGoal());
        assertEquals("Python / Data & AI", shift.newGoal());
        assertEquals("Python", shift.newLanguage());
        assertNotNull(shift.promptNote());

        service.updateAfterTurn(12L, "sess-shift",
                "Giờ tôi muốn chuyển sang học Python Data Science",
                "Đã cập nhật sang lộ trình Python Data Science với NumPy và Pandas.",
                "HYBRID_RESEARCH", List.of(), "Backend Developer");

        var afterShift = service.load(12L, "sess-shift").orElseThrow();
        assertEquals("Python / Data & AI", afterShift.getLearningGoal());
        assertEquals("Python", afterShift.getPrimaryLanguage());
        assertNull(afterShift.getDurationPlan(), "The old deadline must not silently apply to the new goal");
        assertEquals("Java Backend Developer", afterShift.getPreviousGoal());

        // User later returns to the previous Java Backend roadmap
        var returnShift = service.detectGoalShift(afterShift, "Quay lại lộ trình Java Backend cũ nhé");
        assertEquals(SessionTaskStateService.GoalShiftKind.RETURNED_TO_PREVIOUS, returnShift.kind());
        assertEquals("Java Backend Developer", returnShift.newGoal());
        assertEquals("Java", returnShift.newLanguage());

        service.updateAfterTurn(12L, "sess-shift",
                "Quay lại lộ trình Java Backend cũ nhé",
                "Chào mừng bạn quay lại lộ trình Java Backend.",
                "HYBRID_RESEARCH", List.of(), "Backend Developer");

        var restored = service.load(12L, "sess-shift").orElseThrow();
        assertEquals("Java Backend Developer", restored.getLearningGoal());
        assertEquals("Java", restored.getPrimaryLanguage());
        assertEquals("Python / Data & AI", restored.getPreviousGoal());
    }

    @Test
    void survivesSessionReloadAndEnforcesStrictOwnerIsolation() {
        Map<String, SessionTaskStateEntity> sharedDb = new ConcurrentHashMap<>();
        var serviceBeforeReload = new SessionTaskStateService(inMemoryRepo(sharedDb));

        serviceBeforeReload.updateAfterTurn(10L, "sess-reload",
                "Tôi muốn học Java Backend trong 7 tháng từ người mới",
                "Đề xuất lộ trình 7 tháng Java Backend.",
                "PERSONAL_STUDY", List.of(), "Backend Developer");

        // Fresh service instance simulates browser F5 reload / stateless request
        var serviceAfterReload = new SessionTaskStateService(inMemoryRepo(sharedDb));

        var ownerState = serviceAfterReload.load(10L, "sess-reload");
        assertTrue(ownerState.isPresent());
        assertEquals("Java Backend Developer", ownerState.get().getLearningGoal());
        assertEquals("7 tháng", ownerState.get().getDurationPlan());

        // Different user with same sessionId must NEVER access owner 10's state
        var otherUserState = serviceAfterReload.load(99L, "sess-reload");
        assertTrue(otherUserState.isEmpty(), "Strict per-owner isolation must prevent cross-user reads");
    }

    @Test
    void mentorIntentDoesNotHijackSyntaxClarificationsReferencingRoadmap() {
        var detector = new com.hieu.edurepo.assistant.mentor.ContextAwareLearningIntent(
                new com.hieu.edurepo.assistant.cache.QuestionNormalizer());

        var syntaxClarify = detector.detect(
                "ý tôi là hàm trong lộ trình học ấy cú pháp lập trình ấy", true, false);
        assertNotEquals(com.hieu.edurepo.assistant.mentor.ContextAwareLearningIntent.Intent.CREATE_LEARNING_ROADMAP,
                syntaxClarify.intent(),
                "Syntax clarification referencing 'trong lộ trình học' must never hijack into roadmap creation");

        var explicitCreate = detector.detect("tạo lộ trình học Java Backend", false, false);
        assertEquals(com.hieu.edurepo.assistant.mentor.ContextAwareLearningIntent.Intent.CREATE_LEARNING_ROADMAP,
                explicitCreate.intent());
    }

    @Test
    void contextualTutorUsesDirectChatProviderWithCodeAndSkipsGenericSectionHeadings() {
        Map<String, SessionTaskStateEntity> db = new ConcurrentHashMap<>();
        var taskStateSvc = new SessionTaskStateService(inMemoryRepo(db));
        String roadmapMsg = """
                ## 1. Tổng quan lộ trình theo từng giai đoạn
                ```roadmap
                {"title":"Lộ trình Java Backend 7 tháng","steps":[{"period":"Tuần 1","title":"Java cơ bản, Hàm & Mảng","subtitle":"Biến, vòng lặp, hàm, mảng"}]}
                ```
                """;
        taskStateSvc.updateAfterTurn(15L, "sess-code",
                "Lộ trình học Java Backend 7 tháng", roadmapMsg, "PERSONAL_STUDY", List.of(), "Backend Developer");

        var chatProvider = mock(com.hieu.edurepo.assistant.provider.OpenAiChatProvider.class);
        when(chatProvider.generateWithSystemPrompt(anyString(), anyString(), anyInt()))
                .thenReturn("## 1. Hàm trong Java\n```java\nint cong(int a, int b) { return a + b; }\n```\n## 2. Mảng trong Java\n```java\nint[] nums = {1, 2, 3};\n```");

        var tutor = new com.hieu.edurepo.assistant.mentor.ContextualTutorService(
                new com.hieu.edurepo.assistant.mentor.ContextAwareLearningIntent(new com.hieu.edurepo.assistant.cache.QuestionNormalizer()),
                mock(com.hieu.edurepo.assistant.mentor.LearningRoadmapService.class),
                mock(com.hieu.edurepo.assistant.mentor.LearningResourceService.class),
                null
        );
        tutor.setChatProvider(chatProvider);
        tutor.setSessionTaskStateService(taskStateSvc);

        var recent = List.of(new com.hieu.edurepo.assistant.service.ConversationService.GlobalTurn(
                "Lộ trình học Java Backend 7 tháng", roadmapMsg, "PERSONAL_STUDY"));
        var out = tutor.tryHandle(15L, "sess-code",
                "tôi không hiểu về hàm trong cú pháp lập trình lắm và mảng nữa giúp tôi", recent);

        assertTrue(out.handled());
        assertTrue(out.result().answerMarkdown().contains("```java"), "Must return real runnable code example");
        assertFalse(out.result().answerMarkdown().contains("viên gạch nền"), "Must never fall back to canned boilerplate");
        assertFalse(out.result().answerMarkdown().contains("1. Tổng quan lộ trình"), "Must not parrot generic TOC heading");
        verify(chatProvider).generateWithSystemPrompt(
                anyString(),
                argThat(p -> p.contains("Lộ trình Java Backend 7 tháng")
                        && p.contains("hàm trong cú pháp lập trình")
                        && p.contains("Java")),
                anyInt());
    }
}
