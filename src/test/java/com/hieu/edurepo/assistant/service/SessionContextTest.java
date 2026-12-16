package com.hieu.edurepo.assistant.service;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import com.hieu.edurepo.assistant.service.ConversationService.GlobalTurn;

class SessionContextTest {
    private final ConversationalQueryResolver resolver = new ConversationalQueryResolver();

    @Test void recentTurnsWinWhenHistoryIsLong() {
        var old = new GlobalTurn("x".repeat(2000), "y".repeat(3000), "ANSWER");
        var goal = new GlobalTurn("Học Java trong 7 tháng", "Tháng 1 học Java cơ bản", "PERSONAL_STUDY");
        var latest = new GlobalTurn("Tuần 1", "Học biến và kiểu dữ liệu", "ANSWER");
        var turns = List.of(old, old, old, old, goal, latest);
        String history = GlobalChatService.compactHistory(turns);
        assertTrue(history.length() <= 4000);
        assertTrue(history.contains("7 tháng"));
        assertTrue(history.indexOf("7 tháng") < history.indexOf("Tuần 1"));
        assertTrue(history.endsWith(latest.assistantAnswer()));
        assertTrue(GlobalChatService.recentRoadmap(turns).contains("Học Java trong 7 tháng"));
        assertEquals("", GlobalChatService.recentRoadmap(List.of()));
    }

    @Test void documentRetrievalKeepsSubjectOverSeveralQuestions() {
        var previous = List.of("cho ví dụ đi", "Nó có lợi ích gì?", "SQL là gì?");
        assertEquals("SQL là gì?", ConversationService.documentTopic("tại sao vậy?", previous));
        assertEquals("", ConversationService.documentTopic("Java là gì?", previous));
        String history = ConversationService.documentHistory(previous, 60);
        assertTrue(history.contains("cho ví dụ đi"));
        assertFalse(history.contains("SQL"));
    }

    @Test void shortPromptsKeepTopicUntilItChanges() {
        for (String prompt : List.of("tại sao vậy?", "cho ví dụ đi", "nói tiếp đi", "chi tiet hon", "có ứng dụng gì?")) {
            var result = resolver.resolve(prompt, List.of("giải thích thêm", "Spring Boot là gì?"));
            assertTrue(result.followUp(), prompt);
            assertTrue(result.question().contains("Spring Boot"));
        }
        assertEquals("Java là gì?", resolver.resolve("Java là gì?", List.of("KNN là gì?")).question());
        assertFalse(resolver.isFollowUp("Cho ví dụ về Python"));
        assertTrue(resolver.resolve("Nó là gì?", List.of("cảm ơn", "SQL là gì?")).question().contains("SQL"));
    }

    @Test void weeklyRequestsAreContextualEvenWithoutAccents() {
        for (String prompt : List.of("lộ trinh tuân 1", "Tuần 1 học gì?", "tuan 2", "ngày thứ 3 thì sao?")) {
            assertTrue(resolver.isFollowUp(prompt), prompt);
        }
        assertFalse(resolver.isFollowUp("Lộ trình học Python 7 tháng"));
    }
}
