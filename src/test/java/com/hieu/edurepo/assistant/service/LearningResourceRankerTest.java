package com.hieu.edurepo.assistant.service;

import com.hieu.edurepo.assistant.dto.DocumentCardDto;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class LearningResourceRankerTest {
    @Test
    void beginnerResourcePrecedesAdvancedResourceDespiteOriginalOrder() {
        var advanced = card(11L, "Python nâng cao", "Kỹ thuật chuyên sâu");
        var beginner = card(12L, "Python cơ bản", "Bài tập thực hành nhập môn");
        var ranked = LearningResourceRanker.rank(List.of(advanced, beginner),
                "Tôi chưa biết gì về Python, muốn học từ đầu", List.of("Python cơ bản", "Python nâng cao"), 2);
        assertEquals(List.of(12L, 11L), ranked.stream().map(DocumentCardDto::id).toList());
    }

    @Test
    void excludesMissingOrUnsafeDocumentLinks() {
        var unsafe = new DocumentCardDto(5L, "Nguồn giả", "Python", null, null, null,
                null, 0L, 0L, null, "https://evil.example", "/download/5");
        assertTrue(LearningResourceRanker.rank(List.of(unsafe), "Python", List.of("Python"), 5).isEmpty());
    }

    @Test
    void excludesDocumentsWithNoMatchToQuestionOrPlannedTopics() {
        var unrelated = card(31L, "NIST SP 800-115", "Kiểm thử an ninh hệ thống");
        var relevant = card(32L, "Think Python", "Lập trình Python cơ bản");
        var ranked = LearningResourceRanker.rank(List.of(unrelated, relevant),
                "Học Python từ đầu", List.of("Python cơ bản"), 10);
        assertEquals(List.of(32L), ranked.stream().map(DocumentCardDto::id).toList());
    }

    @Test
    void broadProgrammingAdviceRejectsIncidentalStudyAndDepartmentMatches() {
        var literature = card(41L, "Thi pháp thơ Tố Hữu", "Tài liệu học tập về cơ sở lý luận");
        var security = card(42L, "NIST SP 800-115", "Hướng dẫn kiểm thử phần mềm");
        var python = card(43L, "Think Python", "Tư duy lập trình và bài tập Python");
        var java = card(44L, "Introduction to Programming Using Java", "Bài tập Java cơ bản");
        var ranked = LearningResourceRanker.rank(List.of(literature, security, python, java),
                "Tôi muốn học lập trình, gợi ý cho tôi một số tài liệu", List.of("tư duy", "cơ sở", "Python"), 10);
        assertEquals(List.of(43L, 44L), ranked.stream().map(DocumentCardDto::id).sorted().toList());
    }

    private static DocumentCardDto card(long id, String title, String summary) {
        return new DocumentCardDto(id, title, summary, "Lập trình", "Giảng viên", null,
                0L, 0L, 0L, "2026-01-01", "/view/" + id, "/download/" + id);
    }
}
