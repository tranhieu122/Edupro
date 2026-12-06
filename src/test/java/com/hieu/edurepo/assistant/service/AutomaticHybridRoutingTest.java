package com.hieu.edurepo.assistant.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AutomaticHybridRoutingTest {
    @Test
    void publicLearningQuestionsUseBothSources() {
        assertTrue(GlobalChatService.shouldAutoResearch("Tôi muốn học tốt lập trình, hãy gợi ý tài liệu"));
        assertTrue(GlobalChatService.shouldAutoResearch("Tìm khóa học Java cho người mới"));
        assertFalse(GlobalChatService.shouldAutoResearch("Spring Boot là gì?"));
        assertFalse(GlobalChatService.shouldAutoResearch("Tìm tài liệu Java trong kho"));
        assertTrue(GlobalChatService.shouldAutoResearch("Tìm trên Internet tài liệu Java"));
        assertTrue(GlobalChatService.shouldAutoResearch("Tôi muốn học tốt an toàn thông tin, hãy tìm tài liệu"));
        assertEquals("lập trình", GlobalChatService.publicStudyKeyword(
                "Tôi muốn học tốt lập trình, hãy gợi ý tài liệu", null));
        assertEquals("Spring Boot", GlobalChatService.publicStudyKeyword(
                "Tìm khóa học Spring Boot", null));
        assertEquals("an toàn thông tin", GlobalChatService.publicStudyKeyword(
                "Tôi muốn học tốt an toàn thông tin, hãy tìm tài liệu phù hợp", null));
    }

    @Test
    void greetingsAndInternalQuestionsStayInRepositoryFlow() {
        assertFalse(GlobalChatService.shouldAutoResearch("Xin chào"));
        assertFalse(GlobalChatService.shouldAutoResearch("EduRepo có bao nhiêu tài liệu?"));
        assertFalse(GlobalChatService.shouldAutoResearch("Tài liệu của tôi đang chờ duyệt?"));
        assertFalse(GlobalChatService.shouldAutoResearch("Tìm tài liệu riêng trong kho"));
    }
}
