package com.hieu.edurepo.assistant.metadata;

import com.hieu.edurepo.assistant.metadata.AiMetadataDtos.*;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.entity.Category;
import com.hieu.edurepo.entity.Department;
import com.hieu.edurepo.entity.Faculty;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AiMetadataValidationServiceTest {

    private final AiMetadataValidationService service = new AiMetadataValidationService(new ObjectMapper());

    private Category category(long id, String name) {
        Category c = new Category();
        c.setId(id);
        c.setName(name);
        return c;
    }

    private Faculty faculty(long id, String name) {
        Faculty f = new Faculty();
        f.setId(id);
        f.setName(name);
        return f;
    }

    private Department department(long id, String name, Faculty faculty) {
        Department d = new Department();
        d.setId(id);
        d.setName(name);
        d.setFaculty(faculty);
        return d;
    }

    private ChunkSelectionResult sampleSelection(String content) {
        SampledChunk chunk = new SampledChunk(0, 1, "Trang 1", "COVER_META", content, 1.5);
        return new ChunkSelectionResult(10, 10, 1, false, 120, List.of(chunk));
    }

    private UsageMetrics sampleUsage() {
        return new UsageMetrics("gpt-5-nano", 1200, 450, 1650, 1500L, 0.0003, false);
    }

    @Test
    @DisplayName("PDF tiếng Việt đầy đủ metadata hợp lệ & bằng chứng giấy phép CC BY")
    void validatesVietnameseMetadataWithVerifiedLicenseEvidence() {
        Faculty fit = faculty(10L, "Khoa Công nghệ thông tin");
        Department se = department(101L, "Bộ môn Kỹ thuật phần mềm", fit);
        Category web = category(1L, "Lập trình Web");

        String rawJson = """
                {
                  "title": "Giáo trình Lập trình Web PHP hiện đại",
                  "authors": "TS. Nguyễn Minh Tuấn",
                  "description": "Tài liệu trình bày toàn diện kiến thức lập trình web phía máy chủ bằng PHP 8 và MySQL, từ cú pháp nền tảng, lập trình hướng đối tượng, xử lý biểu mẫu, phiên làm việc đến kiến trúc MVC và bảo mật ứng dụng. Nội dung phù hợp cho sinh viên ngành Công nghệ thông tin và lập trình viên web muốn xây dựng hệ thống thực tế an toàn, dễ bảo trì và có khả năng mở rộng cao trong môi trường doanh nghiệp.",
                  "academicSummary": "Tổng hợp các nguyên lý hoạt động của PHP 8, lập trình hướng đối tượng, PDO và bảo mật web cơ bản.",
                  "keywords": "PHP 8, MySQL, PDO, MVC, PHP 8, bảo mật web, lập trình web, SQL Injection, Composer, OOP",
                  "categoryId": 1,
                  "materialType": "TEXTBOOK",
                  "licenseType": "CC_BY",
                  "academicLevel": "INTERMEDIATE",
                  "language": "vi",
                  "facultyId": 10,
                  "departmentId": 101,
                  "warnings": [],
                  "fieldEvidence": {
                    "title": {"pageNumber": 1, "chunkIndex": 0, "sectionTitle": "Trang 1", "quote": "Giáo trình Lập trình Web PHP hiện đại"},
                    "authors": {"pageNumber": 1, "chunkIndex": 0, "sectionTitle": "Trang 1", "quote": "Tác giả: TS. Nguyễn Minh Tuấn"},
                    "licenseType": {"pageNumber": 1, "chunkIndex": 0, "sectionTitle": "Trang 1", "quote": "Licensed under Creative Commons BY 4.0"}
                  }
                }
                """;

        AiMetadataResponse res = service.validateAndBuild(
                rawJson, "php.pdf",
                sampleSelection("Giáo trình Lập trình Web PHP hiện đại. Tác giả: TS. Nguyễn Minh Tuấn. Licensed under Creative Commons BY 4.0."),
                List.of(web), List.of(fit), List.of(se), sampleUsage());

        assertEquals("Giáo trình Lập trình Web PHP hiện đại", res.title());
        assertEquals("TS. Nguyễn Minh Tuấn", res.authors());
        assertEquals(1L, res.categoryId());
        assertEquals(10L, res.facultyId());
        assertEquals(101L, res.departmentId());
        assertEquals("TEXTBOOK", res.materialType());
        assertEquals("CC_BY", res.licenseType());
        assertEquals("INTERMEDIATE", res.academicLevel());
        assertEquals("vi", res.language());
        // Dedup từ khóa "PHP 8"
        assertEquals(1, res.keywords().split("PHP 8", -1).length - 1);
    }

    @Test
    @DisplayName("PDF không có tác giả và không có bằng chứng giấy phép: chặn suy đoán giấy phép và yêu cầu kiểm tra")
    void rejectsHallucinatedLicenseAndFlagsMissingAuthor() {
        Faculty fit = faculty(10L, "Khoa Công nghệ thông tin");
        Department se = department(101L, "Bộ môn Kỹ thuật phần mềm", fit);
        Category cat = category(1L, "Lập trình Web");

        String rawJson = """
                {
                  "title": "PHP Programming Notes",
                  "authors": "Unknown",
                  "description": "Comprehensive English reference covering PHP syntax, arrays, OOP, sessions, PDO database access and error handling for university students and web developers building reliable backend applications.",
                  "academicSummary": "Covers PHP language core, OOP patterns and database integration.",
                  "keywords": "PHP, OOP, PDO, Web Development, MySQL, Sessions, Backend, Scripting",
                  "categoryId": 1,
                  "materialType": "GUIDE",
                  "licenseType": "CC_BY_SA",
                  "academicLevel": "BEGINNER",
                  "language": "en",
                  "facultyId": 10,
                  "departmentId": 101,
                  "warnings": [],
                  "fieldEvidence": {
                    "title": {"pageNumber": 1, "chunkIndex": 0, "sectionTitle": "Page 1", "quote": "PHP Programming Notes"},
                    "authors": null,
                    "licenseType": {"pageNumber": 1, "chunkIndex": 0, "sectionTitle": "Page 1", "quote": "Free for students"}
                  }
                }
                """;

        AiMetadataResponse res = service.validateAndBuild(
                rawJson, "php-notes.pdf",
                sampleSelection("PHP Programming Notes. Chapter 1: Variables, arrays, functions and database queries."),
                List.of(cat), List.of(fit), List.of(se), sampleUsage());

        assertNull(res.authors(), "Placeholder 'Unknown' author must become null");
        assertNull(res.licenseType(), "Hallucinated license without PDF evidence must be rejected");
        assertEquals("en", res.language());
        assertTrue(res.reviewRequiredFields().contains("authors"));
        assertTrue(res.reviewRequiredFields().contains("licenseType"));
    }

    @Test
    @DisplayName("AI đề xuất ID khoa/danh mục không tồn tại và bộ môn không thuộc khoa: Backend tự loại bỏ và cảnh báo")
    void rejectsNonExistentIdsAndMismatchedDepartment() {
        Faculty fit = faculty(10L, "Khoa CNTT");
        Faculty econ = faculty(20L, "Khoa Kinh tế");
        Department marketing = department(201L, "Bộ môn Marketing", econ);
        Category cat = category(1L, "CNTT");

        String rawJson = """
                {
                  "title": "Bilingual AI & Economics Paper",
                  "authors": "Le Van B",
                  "description": "Tài liệu song ngữ Anh - Việt nghiên cứu ứng dụng trí tuệ nhân tạo trong phân tích dữ liệu kinh tế và hệ thống khuyến nghị cho sinh viên sau đại học và nhà nghiên cứu.",
                  "academicSummary": "Nghiên cứu liên ngành giữa học máy và kinh tế lượng.",
                  "keywords": "AI, Machine Learning, Kinh tế lượng, Bilingual",
                  "categoryId": 999,
                  "materialType": "RESEARCH_PAPER",
                  "licenseType": null,
                  "academicLevel": "ADVANCED",
                  "language": "bilingual",
                  "facultyId": 10,
                  "departmentId": 201,
                  "warnings": [],
                  "fieldEvidence": {"title": null, "authors": null, "licenseType": null}
                }
                """;

        AiMetadataResponse res = service.validateAndBuild(
                rawJson, "multi.pdf",
                sampleSelection("Bilingual AI & Economics Paper by Le Van B"),
                List.of(cat), List.of(fit, econ), List.of(marketing), sampleUsage());

        assertNull(res.categoryId(), "Non-existent category ID must be rejected");
        assertEquals(10L, res.facultyId());
        assertNull(res.departmentId(), "Department belonging to another faculty must be rejected");
        assertEquals("other", res.language(), "Multilingual maps safely to 'other'");
        assertTrue(res.reviewRequiredFields().contains("categoryId"));
        assertTrue(res.reviewRequiredFields().contains("departmentId"));
    }

    @Test
    @DisplayName("Chống chèn HTML từ AI và từ chối JSON không hợp lệ")
    void stripsHtmlAndRejectsInvalidJson() {
        Faculty fit = faculty(10L, "Khoa CNTT");
        Department se = department(101L, "KTPM", fit);
        Category cat = category(1L, "CNTT");

        String htmlJson = """
                {
                  "title": "<script>alert('xss')</script><b>Lập trình Java</b>",
                  "authors": "<img src=x onerror=alert(1)>Nguyễn A",
                  "description": "<p>Mô tả <strong>an toàn</strong> cho sinh viên học lập trình Java hướng đối tượng và xây dựng ứng dụng Spring Boot theo chuẩn kiến trúc phân lớp.</p>",
                  "academicSummary": "<div>Tóm tắt học thuật sạch HTML</div>",
                  "keywords": "<b>Java</b>, Spring Boot",
                  "categoryId": 1,
                  "materialType": "LECTURE_NOTES",
                  "licenseType": null,
                  "academicLevel": "ALL_LEVELS",
                  "language": "vi",
                  "facultyId": 10,
                  "departmentId": 101,
                  "warnings": [],
                  "fieldEvidence": {"title": null, "authors": null, "licenseType": null}
                }
                """;

        AiMetadataResponse res = service.validateAndBuild(
                htmlJson, "java.pdf", sampleSelection("Lập trình Java"),
                List.of(cat), List.of(fit), List.of(se), sampleUsage());

        assertFalse(res.title().contains("<script>"));
        assertFalse(res.title().contains("<b>"));
        assertFalse(res.description().contains("<p>"));
        assertFalse(res.academicSummary().contains("<div>"));

        AssistantFailure ex = assertThrows(AssistantFailure.class, () -> service.validateAndBuild(
                "{ invalid json !!!", "broken.pdf", sampleSelection("text"),
                List.of(cat), List.of(fit), List.of(se), sampleUsage()));
        assertEquals("INVALID_AI_JSON", ex.code);
    }
}
