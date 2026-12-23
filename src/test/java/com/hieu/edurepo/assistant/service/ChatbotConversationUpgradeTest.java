package com.hieu.edurepo.assistant.service;

import com.hieu.edurepo.assistant.dto.AssistantData.Ask;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.MethodSource;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Labeled offline acceptance fixtures: no model, network, or production data. */
class ChatbotConversationUpgradeTest {
    final ConversationalQueryResolver resolver = new ConversationalQueryResolver();
    final StudyPlanClarifier clarifier = new StudyPlanClarifier();

    @ParameterizedTest
    @ValueSource(strings = {"Giải thích sâu hơn", "giai thich ki hon", "Cho ví dụ Java",
            "ví dụ bằng Python", "vi du voi C++", "viết lại bằng tiếng Anh",
            "trình bày sang tiếng Việt", "explain more simply", "show an example in Java"})
    void contextualTransformKeepsLatestTopic(String question) {
        var answer = resolver.resolve(question, List.of("cho ví dụ đi", "Dependency Injection là gì?", "SQL là gì?"));
        assertTrue(answer.followUp());
        assertNull(answer.clarification());
        assertTrue(answer.question().contains("Dependency Injection"));
        assertFalse(answer.question().contains("SQL"));
        assertTrue(answer.question().startsWith(question));
        assertNotNull(resolver.resolve(question, List.of()).clarification());
    }

    @ParameterizedTest
    @ValueSource(strings = {"Cho ví dụ về Python", "Java là gì?", "Giải thích Java là gì?", "So sánh Java và Python"})
    void explicitTopicDoesNotInheritOldSubject(String question) {
        assertEquals(question, resolver.resolve(question, List.of("SQL là gì?")).question());
    }

    @Test void previousComparisonRequiresTwoKnownSubjects() {
        assertNotNull(resolver.resolve("So với cái trước?", List.of("Java là gì?")).clarification());
        assertEquals("So sánh Java và Python", resolver.resolve("So với cái trước?",
                List.of("So sánh Java và Python")).question());
        assertNotNull(resolver.resolve("So với cái trước?",
                List.of("SQL là gì?", "So sánh Java và Python")).clarification());
    }

    static Stream<String> incompletePlans() {
        return Stream.of("Lập kế hoạch ôn thi", "lap lich on thi", "Tạo lộ trình ôn thi môn Java",
                "Lên kế hoạch ôn thi môn Java, còn 2 tuần", "Lập lịch ôn thi môn SQL, mỗi ngày 1 giờ");
    }

    @ParameterizedTest @MethodSource("incompletePlans")
    void missingConstraintsClarifyBeforePlanning(String question) {
        assertTrue(clarifier.resolve(question, List.of()).clarification().startsWith(StudyPlanClarifier.PREFIX));
    }

    @Test void collectsOnlyMissingSlotsAcrossPersistedTurns() {
        var first = pending("Lập kế hoạch ôn thi", List.of());
        var second = pending("môn Java", List.of(first));
        assertFalse(second.assistantAnswer().contains("- môn hoặc"));
        var third = pending("còn 2 tuần", List.of(first, second));
        assertFalse(third.assistantAnswer().contains("- ngày thi"));
        var complete = clarifier.resolve("mỗi ngày 1 giờ", List.of(first, second, third));
        assertNull(complete.clarification());
        assertEquals("Lập kế hoạch ôn thi môn java, con 2 tuan, moi ngay 1 gio.", complete.question());
    }

    @Test void completeRequestAndUnrelatedQuestionPassThrough() {
        String complete = "Lập kế hoạch ôn thi môn Java, còn 2 tuần, mỗi ngày 1 giờ, chỉ dùng tài liệu trong kho";
        assertEquals(complete, clarifier.resolve(complete, List.of()).question());
        assertNull(clarifier.resolve(complete, List.of()).clarification());
        var pending = pending("Lập kế hoạch ôn thi", List.of());
        for (String q : List.of("Python là gì?", "Hủy", "Tìm tài liệu Java", "Tạo lịch học Java", "xóa tài liệu")) {
            assertEquals(q, clarifier.resolve(q, List.of(pending)).question());
            assertNull(clarifier.resolve(q, List.of(pending)).clarification());
        }
        assertEquals("mỗi ngày 1 giờ", clarifier.resolve("mỗi ngày 1 giờ", List.of()).question());
    }

    @Test void retainsInternalSourceConstraintAndDoesNotReuseAnAnsweredPlan() {
        var pending = pending("Lập kế hoạch ôn thi môn Java, còn 2 tuần, chỉ dùng học liệu trong kho", List.of());
        assertTrue(clarifier.resolve("mỗi ngày 1 giờ", List.of(pending)).question().contains("Chỉ dùng học liệu trong kho"));
        var answered = new ConversationService.GlobalTurn("SQL là gì?", "SQL ...", "ANSWER");
        assertEquals("mỗi ngày 1 giờ", clarifier.resolve("mỗi ngày 1 giờ", List.of(pending, answered)).question());
    }

    @Test void chatPersistsClarificationWithoutCallingAgent() {
        var fixture = new SessionReferenceRegressionTest();
        var answer = fixture.chat().ask(7, new Ask("Lập kế hoạch ôn thi", "upgrade_1", null, "upgrade_session"));
        assertEquals("CLARIFY", answer.status());
        assertTrue(answer.answer().startsWith(StudyPlanClarifier.PREFIX));
        verifyNoInteractions(fixture.agent);
        verify(fixture.conversations).saveStandaloneGlobalWithContext(eq(7L), eq("upgrade_session"),
                eq("upgrade_1"), eq("Lập kế hoạch ôn thi"), eq(answer.answer()), eq("CLARIFY"), any());
    }

    @Test void chatResumesPlanningWithCollectedConstraints() {
        var fixture = new SessionReferenceRegressionTest();
        when(fixture.conversations.recentGlobalTurns(7L, "upgrade_session", 4)).thenReturn(List.of(
                pending("Lập kế hoạch ôn thi môn Java, còn 2 tuần", List.of())));
        fixture.chat().ask(7, new Ask("mỗi ngày 1 giờ", "upgrade_2", null, "upgrade_session"));
        verify(fixture.agent).execute(eq(7L), anySet(), anyBoolean(), eq("upgrade_session"), nullable(String.class),
                eq("upgrade_2"), argThat(q -> q.contains("java") && q.contains("2 tuan") && q.contains("1 gio")),
                nullable(Long.class), anyList(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"90 phút/ngày", "rảnh 90 phút / ngày", "1,5 giờ mỗi ngày", "2gio/ngay", "mỗi tuần 120 phút"})
    void naturalTimeRepliesResumePlanning(String reply) {
        var previous = pending("Lập kế hoạch ôn thi môn Java, 2 tuần nữa thi", List.of());
        var result = clarifier.resolve(reply, List.of(previous));
        assertNull(result.clarification());
        assertTrue(result.question().contains("2 tuan nua thi"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"mỗi ngày 0 giờ", "25 giờ/ngày", "10081 phút/tuần", "99999gio/ngay"})
    void impossibleStudyTimeAsksAgain(String reply) {
        var previous = pending("Lập kế hoạch ôn thi môn Java, còn 2 tuần", List.of());
        assertTrue(clarifier.resolve(reply, List.of(previous)).clarification().contains("- thời gian có thể học"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"thi ngày 31/02", "thi ngày 29/02/2027", "còn 0 ngày"})
    void invalidDeadlineAsksAgain(String deadline) {
        var result = clarifier.resolve("Lập kế hoạch ôn thi môn Java, " + deadline + ", mỗi ngày 1 giờ", List.of());
        assertTrue(result.clarification().contains("- ngày thi"));
    }

    @Test void lastCorrectionWinsAndInvalidCorrectionClearsOldValue() {
        var previous = pending("Lập kế hoạch ôn thi môn Java, còn 2 tuần", List.of());
        var result = clarifier.resolve("còn 3 tuần, mỗi ngày 1 giờ, mỗi ngày 2 giờ", List.of(previous));
        assertNull(result.clarification());
        assertTrue(result.question().contains("3 tuan"));
        assertTrue(result.question().contains("2 gio"));
        assertFalse(result.question().contains("1 gio"));
        var invalid = clarifier.resolve("còn 3 tuần, còn 0 ngày, mỗi ngày 1 giờ", List.of(previous));
        assertNotNull(invalid.clarification());
    }

    private ConversationService.GlobalTurn pending(String q, List<ConversationService.GlobalTurn> history) {
        String answer = clarifier.resolve(q, history).clarification();
        assertNotNull(answer);
        return new ConversationService.GlobalTurn(q, answer, "CLARIFY");
    }
}
