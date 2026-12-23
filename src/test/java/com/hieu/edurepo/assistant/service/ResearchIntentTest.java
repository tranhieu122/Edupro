package com.hieu.edurepo.assistant.service;

import org.junit.jupiter.api.Test;
import com.hieu.edurepo.assistant.dto.AssistantData.Ask;
import com.hieu.edurepo.assistant.mentor.MentorChatOrchestrator;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ResearchIntentTest {
    @Test
    void submittedCourseLookupGoesStraightToWebAndPreservesTheConversation() {
        String question = "Tìm khoa học về AI Engineer.";
        var conversations = mock(ConversationService.class);
        var mentor = mock(MentorChatOrchestrator.class);
        var web = mock(AdminWebResearchService.class);
        var chat = new GlobalChatService(null, null, null, null, null, conversations, null, null, null, null);
        chat.setMentorChatOrchestrator(mentor);
        chat.setWebResearch(web);
        when(conversations.recentGlobalTurns(7L, "session-ai", 4)).thenReturn(List.of(
                new ConversationService.GlobalTurn("Tôi muốn học AI Engineer trong 1 năm và thực hành trên EduRepo.",
                        "Mục tiêu học tập đã được ghi nhận.", "ANSWER")));
        String url = "https://example.edu/courses/ai-engineering";
        String answer = "[AI Engineering](" + url + ")";
        when(web.availableTo(7L)).thenReturn(true);
        when(web.searchStreaming(eq(7L), eq(question), isNull(), eq(ResearchIntent.Depth.QUICK), any(), any()))
                .thenReturn(new AdminWebResearchService.Result(answer, List.of(
                        new AdminWebResearchService.Resource("AI Engineering", url))));
        when(conversations.saveStandaloneGlobal(7L, "session-ai", "find-ai-course", question, answer, "WEB_RESEARCH"))
                .thenReturn("session-ai");

        var response = chat.ask(7L, new Ask(question, "find-ai-course", null, "session-ai"));
        assertEquals("WEB_RESEARCH", response.code());
        assertEquals("session-ai", response.sessionId());
        assertTrue(response.answer().contains(url));
        verify(web).searchStreaming(eq(7L), eq(question), isNull(), eq(ResearchIntent.Depth.QUICK),
                argThat(profile -> profile != null && "AI Engineer".equals(profile.careerTrackLabel())
                        && profile.sessionTaskContext().contains("trong 1 năm")
                        && profile.sessionTaskContext().contains("EduRepo")), any());
        assertEquals(SearchStrategy.FAST_SEARCH,
                AdaptiveWebSearchRouter.route(question, ResearchIntent.Depth.QUICK, false, null).strategy());
        verifyNoInteractions(mentor);
    }

    @Test
    void courseLookupKeepsExplicitRepositoryScopeAndRespectsWebAvailability() {
        assertEquals(ResearchIntent.Scope.INTERNAL, ResearchIntent.classify(
                "Tìm khóa học AI Engineer trong EduRepo", "REPOSITORY").scope());
        assertEquals(ResearchIntent.Scope.WEB, ResearchIntent.classify(
                "Tìm các khóa học AI Engineer mới nhất", "REPOSITORY").scope());
        assertFalse(ResearchIntent.isCourseLookup("Hãy soạn cho tôi một khóa học về AI Engineer"));

        var web = mock(AdminWebResearchService.class);
        var chat = new GlobalChatService(null, null, null, null, null, mock(ConversationService.class),
                null, null, null, null);
        chat.setWebResearch(web);
        var answer = chat.ask(8L, new Ask("Tìm khóa học về AI Engineer", null, null, null));
        assertEquals("COURSE_SEARCH_LINKS", answer.code());
        assertTrue(answer.answer().contains("coursera.org/search?query=AI+Engineer"));
        verify(web).availableTo(8L);
        verifyNoMoreInteractions(web);
    }
    @Test
    void separatesRepositoryWebAndLearningAdvice() {
        assertEquals(ResearchIntent.Scope.INTERNAL, ResearchIntent.classify(
                "Hãy tìm các giáo trình Java trong EduRepo", "REPOSITORY").scope());
        assertEquals(ResearchIntent.Scope.WEB, ResearchIntent.classify(
                "Hãy tìm trên Internet 10 tài liệu học cấu trúc dữ liệu và thuật toán", "REPOSITORY").scope());
        assertEquals(ResearchIntent.Depth.STANDARD, ResearchIntent.classify(
                "Hãy tìm trên Internet 10 tài liệu học cấu trúc dữ liệu và thuật toán", "REPOSITORY").depth());
        assertEquals(ResearchIntent.Scope.HYBRID, ResearchIntent.classify(
                "Tôi muốn học tốt lập trình, hãy gợi ý tài liệu", "REPOSITORY").scope());
        assertEquals(ResearchIntent.Scope.HYBRID, ResearchIntent.classify(
                "Tôi muốn học tốt an toàn thông tin, hãy tìm tài liệu phù hợp", "REPOSITORY").scope());
        assertEquals(ResearchIntent.Depth.STANDARD, ResearchIntent.classify(
                "Tôi muốn học Python để làm AI trong 12 tháng", "REPOSITORY").depth());
        assertEquals(ResearchIntent.Depth.STANDARD, ResearchIntent.classify(
                "Tôi chưa biết gì về lập trình, mỗi ngày có 2 tiếng", "REPOSITORY").depth());
    }

    @Test
    void avoidsDeepResearchForSimpleOrPrivateQuestions() {
        assertEquals(ResearchIntent.Scope.NONE, ResearchIntent.classify("Java là gì?", "REPOSITORY").scope());
        assertEquals(ResearchIntent.Depth.QUICK, ResearchIntent.classify("Java là gì?", "REPOSITORY").depth());
        assertEquals(ResearchIntent.Scope.NONE, ResearchIntent.classify(
                "Tài liệu riêng của tôi đang chờ duyệt?", "WEB").scope());
        assertEquals(ResearchIntent.Scope.NONE, ResearchIntent.classify(
                "Liệt kê 10 tài liệu mới gửi duyệt.", "REPOSITORY").scope());
        assertEquals(ResearchIntent.Depth.DEEP, ResearchIntent.classify(
                "Nghiên cứu sâu tài liệu học mạng máy tính", "REPOSITORY").depth());
        assertEquals(ResearchIntent.Scope.WEB, ResearchIntent.classify(
                "Tìm tài liệu Java", "WEB").scope());
    }

    @Test
    void distinguishesInSiteVersusOutsideSitePhrasing() {
        assertEquals(ResearchIntent.Scope.NONE, ResearchIntent.classify(
                "Java có sẵn những thư viện nào?", "REPOSITORY").scope());
        // Trong phạm vi trang / kho nội bộ -> INTERNAL
        assertEquals(ResearchIntent.Scope.INTERNAL, ResearchIntent.classify(
                "Tìm tài liệu Java trong trang", "REPOSITORY").scope());
        assertEquals(ResearchIntent.Scope.INTERNAL, ResearchIntent.classify(
                "Trang này có giáo trình Python không?", "REPOSITORY").scope());
        assertEquals(ResearchIntent.Scope.INTERNAL, ResearchIntent.classify(
                "Tài liệu Java nào được xem nhiều nhất?", "REPOSITORY").scope());
        assertEquals(ResearchIntent.Scope.INTERNAL, ResearchIntent.classify(
                "Liệt kê tài liệu học máy hiện có ở đây", "REPOSITORY").scope());

        // Ngoài phạm vi trang -> WEB
        assertEquals(ResearchIntent.Scope.WEB, ResearchIntent.classify(
                "Tìm tài liệu Java ngoài trang này", "REPOSITORY").scope());
        assertEquals(ResearchIntent.Scope.WEB, ResearchIntent.classify(
                "Gợi ý khóa học Python bên ngoài hệ thống", "REPOSITORY").scope());
        assertEquals(ResearchIntent.Scope.WEB, ResearchIntent.classify(
                "Tìm tài liệu Spring Boot ngoài kho EduRepo", "REPOSITORY").scope());
        assertEquals(ResearchIntent.Scope.WEB, ResearchIntent.classify(
                "Tìm thêm nguồn ngoài về học sâu trên mạng", "REPOSITORY").scope());

        // Cả trong lẫn ngoài trang -> HYBRID
        assertEquals(ResearchIntent.Scope.HYBRID, ResearchIntent.classify(
                "Tìm tài liệu Java cả trong và ngoài trang", "REPOSITORY").scope());
    }

    @Test
    void doesNotConfuseToiDangCurrentStatusWithToiDangUpload() {
        var internshipPlan = ResearchIntent.classify(
                "Hiện tại tôi đang là sinh viên năm cuối biết mà chưa biết gì cả tôi muốn bạn lên lịch trình chi tiết cho tôi trước tháng 7 để tôi có thể đi thực tập trước thang7/2027",
                "REPOSITORY");
        assertEquals(ResearchIntent.Scope.HYBRID, internshipPlan.scope());
        assertEquals(ResearchIntent.Depth.STANDARD, internshipPlan.depth());

        assertEquals(ResearchIntent.Scope.NONE, ResearchIntent.classify(
                "Liệt kê các tài liệu tôi đăng gần đây", "REPOSITORY").scope());
        assertEquals(ResearchIntent.Scope.NONE, ResearchIntent.classify(
                "Tài liệu tôi đã đăng hôm qua", "REPOSITORY").scope());
    }
}
