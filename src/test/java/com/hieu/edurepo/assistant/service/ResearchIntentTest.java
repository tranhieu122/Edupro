package com.hieu.edurepo.assistant.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ResearchIntentTest {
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
