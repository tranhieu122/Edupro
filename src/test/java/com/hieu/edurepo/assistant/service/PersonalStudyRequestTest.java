package com.hieu.edurepo.assistant.service;

import com.hieu.edurepo.assistant.dto.*;
import com.hieu.edurepo.assistant.dto.AssistantData.Ask;
import com.hieu.edurepo.assistant.retrieval.CatalogSearchService;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.repository.UserRepository;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;

class PersonalStudyRequestTest {
    final Ask request = new Ask("Hiện tại tôi muốn học về ngành của tôi  bạn gợi ý cho tôi khóa học với giáo trình hiện có hiện nay xem khoang 7 tháng từ người mới bắt đầu", "msg-123456");
    final CatalogSearchService catalog = mock(CatalogSearchService.class);
    final UserRepository users = mock(UserRepository.class);
    final AdminWebResearchService web = mock(AdminWebResearchService.class);
    final GlobalChatService chat = new GlobalChatService(null,null,null,null,null,
            mock(ConversationService.class),null,null,catalog,null);

    PersonalStudyRequestTest() {
        chat.setUserRepository(users);
        chat.setWebResearch(web);
    }

    @Test void resolvesOwnerBeforeSearchAndFiltersPopularButUnrelatedResults() {
        var user = new User();
        user.setEnabled(true);
        user.setCareerTrack("JAVA_ENGINEER");
        when(users.findById(8L)).thenReturn(Optional.of(user));
        var docs = List.of(card(241,"Văn học dân gian"), card(242,"Ngữ pháp tiếng Việt"),
                card(147,"Thiết kế giao diện người dùng"),card(1,"Giáo trình Java cơ bản"),card(2,"JavaScript"));
        when(catalog.search(any(),anyString(),isNull())).thenReturn(
                new DocumentSearchResponse(true,"SEARCH","DATABASE","",docs,docs.size()));
        when(web.availableTo(8L)).thenReturn(true);
        when(web.searchStreaming(eq(8L),anyString(),any(),any(),any(),any())).thenReturn(
                new AdminWebResearchService.Result(
                        "Lộ trình 7 tháng từ người mới bắt đầu với Khóa Java [1]",
                        List.of(new AdminWebResearchService.Resource("Java","https://example.org"))));
        var answer = chat.ask(8L,request);
        assertEquals("PERSONAL_STUDY",answer.code());
        assertTrue(answer.answer().contains("7 tháng"));
        assertTrue(answer.answer().contains("người mới bắt đầu"));
        assertTrue(answer.answer().contains("Khóa Java"));
        assertFalse(answer.answer().contains("### Java Engineer trong 7 tháng"),
                "Must not prepend static outline when Gemini synthesis succeeds");
        assertEquals(List.of(1L),answer.documents().stream().map(DocumentCardDto::id).toList());
        verify(web).searchStreaming(
                eq(8L),
                argThat(q -> q.contains("Java Engineer") && q.contains("7 tháng") && !q.contains("của tôi")),
                any(),
                any(),
                argThat(ctx -> ctx != null && "Java Engineer".equals(ctx.careerTrackLabel())
                        && Integer.valueOf(7).equals(ctx.months()) && ctx.beginner()),
                any());
    }

    @Test void fallsBackToStreamingRoadmapForAdminWhenWebSearchHasNoResultAndRoutesNormalUsers() {
        var admin = new User();
        admin.setEnabled(true);
        admin.setCareerTrack("BACKEND_DEVELOPER");
        when(users.findById(10L)).thenReturn(Optional.of(admin));
        var docs = List.of(card(11,"Giáo trình Java và Spring Boot"));
        when(catalog.search(any(),anyString(),isNull())).thenReturn(
                new DocumentSearchResponse(true,"SEARCH","DATABASE","",docs,docs.size()));
        when(web.availableTo(10L)).thenReturn(true);
        when(web.availableInternalTo(10L)).thenReturn(true);
        when(web.searchStreaming(eq(10L),anyString(),any(),any(),any(),any())).thenReturn(
                new AdminWebResearchService.Result("Chưa tìm thấy nguồn Internet có thể xác minh cho câu hỏi này.", List.of()));
        when(web.adviseRoadmapStreaming(eq(10L),anyString(),anyList(),anyList(),any(),any())).thenReturn(
                new AdminWebResearchService.Result("## 1. Tổng quan lộ trình 7 tháng\n```roadmap\n{\"title\":\"Backend 7 tháng\",\"steps\":[]}\n```", List.of()));

        var adminAnswer = chat.ask(10L, request);
        assertEquals("PERSONAL_STUDY", adminAnswer.code());
        assertTrue(adminAnswer.answer().contains("```roadmap"));
        verify(web).adviseRoadmapStreaming(eq(10L), eq(request.question()), anyList(), eq(List.of()),
                argThat(ctx -> ctx != null && "Backend Developer".equals(ctx.careerTrackLabel())
                        && Integer.valueOf(7).equals(ctx.months()) && ctx.beginner()),
                any());
    }

    @Test void asksForMissingTrackBeforeAnySearch() {
        var answer = chat.ask(9L,request);
        assertEquals("STUDY_TRACK_REQUIRED",answer.code());
        assertTrue(answer.answer().contains("7 tháng"));
        verifyNoInteractions(web,catalog);
    }

    @Test void keepsOrdinaryCatalogAndScopedQuestionsSeparate() {
        assertNull(PersonalStudyRequest.parse(new Ask("Gợi ý tài liệu Java","message-123")));
        assertNull(PersonalStudyRequest.parse(new Ask(request.question(),"message-123",5L,null)));
        assertTrue(PersonalStudyRequest.parse(new Ask(request.question()+" chỉ trong kho","message-123")).internalOnly());
    }

    private DocumentCardDto card(long id,String title) {
        return new DocumentCardDto(id,title,"","","",4.9,30L,900L,500L,"","/view/"+id,"");
    }
}
