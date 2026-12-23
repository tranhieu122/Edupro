package com.hieu.edurepo.assistant.service;

import com.hieu.edurepo.assistant.dto.DocumentCardDto;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class GlobalChatSessionDocumentContextTest {

    @Test
    void priorDocumentsStayWithinTheExactUserAndConversation() {
        GlobalChatService chat = new GlobalChatService(null, null, null, null, null,
                null, null, null, null, null);
        DocumentCardDto java = new DocumentCardDto(331L, "Think Java", "Java cơ bản",
                "Lập trình", "Downey", 4.4, 120L, 858L, 232L,
                "2026-01-01", "/view/331", "/download/331");

        chat.rememberSessionDocuments(7L, "session-java", List.of(java));

        assertEquals(List.of(java), chat.recallSessionDocuments(7L, "session-java"));
        assertTrue(chat.recallSessionDocuments(7L, "session-python").isEmpty());
        assertTrue(chat.recallSessionDocuments(8L, "session-java").isEmpty());
        assertTrue(chat.recallSessionDocuments(7L, null).isEmpty());
        assertTrue(chat.recallSessionDocuments(7L, " ").isEmpty());

        chat.rememberSessionDocuments(7L, "session-python", List.of(java));
        chat.clearSessionDocuments(7L, "session-python");
        assertTrue(chat.recallSessionDocuments(7L, "session-python").isEmpty());
        assertEquals(List.of(java), chat.recallSessionDocuments(7L, "session-java"));
    }
}
