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

    @Test
    void aiEngineer2027RoadmapExcludesPhpAndKeepsMathAndPython() {
        var php = card(357L, "PHP Programming eBook – RIPTutorial",
                "Tài liệu giới thiệu lập trình PHP từ cơ bản đến nâng cao, cú pháp, biến, CLI và Composer.");
        var mathMl = card(328L, "Giáo trình Toán học cho Học máy Mathematics for Machine Learning",
                "Nền tảng toán học cốt lõi cho kỹ sư AI và Học máy: Đại số tuyến tính, Giải tích vector, Xác suất thống kê.");
        var python = card(332L, "Khóa học Python Developer: Python for Everybody Exploring Data in Python 3",
                "Khóa học Python Developer toàn diện: biến, hàm, tệp tin, cấu trúc dữ liệu, Web API và SQLite.");
        var ranked = LearningResourceRanker.rank(List.of(php, mathMl, python),
                "Dự kiến sẽ nâng cấp bản thân mình thành một AI Engineer và tôi sẽ có một công việc tốt vào năm 2027. Bạn có thể lên lộ trình cho tôi được không?",
                List.of(), 10);
        List<Long> ids = ranked.stream().map(DocumentCardDto::id).toList();
        assertFalse(ids.contains(357L), "PHP eBook must be excluded for AI Engineer roadmap");
        assertTrue(ids.contains(328L), "Mathematics for Machine Learning must be retained");
        assertTrue(ids.contains(332L), "Python for Everybody must be retained");
        assertEquals(328L, ids.get(0), "AI/ML math book should rank first");
    }

    private static DocumentCardDto card(long id, String title, String summary) {
        return new DocumentCardDto(id, title, summary, "Lập trình", "Giảng viên", null,
                0L, 0L, 0L, "2026-01-01", "/view/" + id, "/download/" + id);
    }
}
