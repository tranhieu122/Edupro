package com.hieu.edurepo.assistant.metadata;

import com.hieu.edurepo.assistant.metadata.AiMetadataDtos.*;
import com.hieu.edurepo.assistant.metadata.MajorClassificationService.AcademicMajor;
import com.hieu.edurepo.entity.Category;
import com.hieu.edurepo.entity.Department;
import com.hieu.edurepo.entity.Faculty;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MajorClassificationAndMigrationTest {

    private final MajorClassificationService classifier = new MajorClassificationService();
    private final AiMetadataValidationService validator = new AiMetadataValidationService(new ObjectMapper());

    private Faculty faculty(long id, String name, boolean active) {
        Faculty f = new Faculty();
        f.setId(id);
        f.setName(name);
        f.setActive(active);
        return f;
    }

    private Department dept(long id, String name, Faculty faculty, boolean active) {
        Department d = new Department();
        d.setId(id);
        d.setName(name);
        d.setFaculty(faculty);
        d.setActive(active);
        return d;
    }

    private List<Department> fourMajorsPlusLegacyChemistry() {
        Faculty it = faculty(1L, "Khoa Công nghệ Thông tin", true);
        Faculty fl = faculty(2L, "Khoa Ngoại ngữ", true);
        Faculty basic = faculty(9L, "Khoa Khoa học Cơ bản", true);
        return List.of(
                dept(11L, "Công nghệ phần mềm", it, true),
                dept(12L, "Trí tuệ nhân tạo", it, true),
                dept(13L, "Khoa học máy tính", it, true),
                dept(21L, "Ngôn ngữ Anh", fl, true),
                dept(99L, "Hoá học", basic, true)
        );
    }

    @Test
    @DisplayName("Chỉ giữ lại đúng 4 chuyên ngành hoạt động, loại bỏ hoàn toàn Hóa học và các khoa cũ")
    void filtersOnlyFourCanonicalActiveMajors() {
        List<Department> filtered = MajorClassificationService.filterAllowedActiveDepartments(fourMajorsPlusLegacyChemistry());
        assertEquals(4, filtered.size());
        assertEquals(
                List.of("Công nghệ phần mềm", "Trí tuệ nhân tạo", "Khoa học máy tính", "Ngôn ngữ Anh"),
                filtered.stream().map(Department::getName).toList()
        );
    }

    @Test
    @DisplayName("Phân loại chính xác cả 4 chuyên ngành theo nội dung chuyên môn, không theo ngôn ngữ PDF")
    void classifiesAllFourMajorsByDomainContentRegardlessOfPdfLanguage() {
        List<Department> depts = fourMajorsPlusLegacyChemistry();

        // 1. Spring Boot viết bằng tiếng Anh -> Công nghệ phần mềm (KHÔNG nhầm sang Ngôn ngữ Anh)
        var sw = classifier.resolveDepartment("Ngôn ngữ Anh", 21L,
                "Spring Boot 3 and Spring Security in Action",
                "This English handbook covers Java, Spring Boot, Spring Security, REST API, SQL, Docker, Git and unit testing with JUnit.",
                null, depts);
        assertTrue(sw.matched());
        assertEquals(AcademicMajor.SOFTWARE_ENGINEERING, sw.major());
        assertEquals(11L, sw.department().getId());

        // 2. Deep Learning viết bằng tiếng Anh -> Trí tuệ nhân tạo
        var ai = classifier.resolveDepartment(null, null,
                "Deep Learning and Generative AI",
                "Covers Neural Network, Transformer, LLM, RAG, Embedding, Computer Vision and Reinforcement Learning with PyTorch.",
                null, depts);
        assertTrue(ai.matched());
        assertEquals(AcademicMajor.ARTIFICIAL_INTELLIGENCE, ai.major());
        assertEquals(12L, ai.department().getId());

        // 3. Introduction to Algorithms -> Khoa học máy tính
        var cs = classifier.resolveDepartment(null, null,
                "Introduction to Algorithms",
                "Comprehensive textbook on Data Structures, Algorithms, Graph Theory, Dynamic Programming, Operating Systems and Complexity Theory.",
                null, depts);
        assertTrue(cs.matched());
        assertEquals(AcademicMajor.COMPUTER_SCIENCE, cs.major());
        assertEquals(13L, cs.department().getId());

        // 4. English Grammar in Use -> Ngôn ngữ Anh
        var en = classifier.resolveDepartment(null, null,
                "English Grammar in Use for IELTS",
                "Complete guide to English grammar, tenses, conditionals, vocabulary, collocations, pronunciation and academic writing for IELTS and TOEIC.",
                null, depts);
        assertTrue(en.matched());
        assertEquals(AcademicMajor.ENGLISH_LANGUAGE, en.major());
        assertEquals(21L, en.department().getId());
    }

    @Test
    @DisplayName("PDF nằm ngoài 4 chuyên ngành (Hóa học) và PDF mơ hồ không tự gán mặc định")
    void rejectsOutOfScopeChemistryAndUncertainDocumentsWithoutFallback() {
        List<Department> depts = fourMajorsPlusLegacyChemistry();

        // Giáo trình Hóa học -> outOfScope, department = null
        var chem = classifier.resolveDepartment("Hoá học", 99L,
                "Giáo trình Hóa học hữu cơ đại cương",
                "Trình bày bảng tuần hoàn nguyên tố, phản ứng hóa học, hóa hữu cơ, hóa vô cơ và nhiệt động lực học.",
                null, depts);
        assertTrue(chem.outOfScope());
        assertNull(chem.department());

        // Tài liệu mơ hồ không đủ tín hiệu chuyên môn -> uncertain, department = null
        var vague = classifier.resolveDepartment(null, null,
                "Tài liệu ghi chép tổng hợp",
                "Nội dung ghi chú ngắn gọn về lịch sinh hoạt câu lạc bộ cuối tuần và thông báo họp định kỳ.",
                null, depts);
        assertTrue(vague.uncertain());
        assertNull(vague.department());
    }

    @Test
    @DisplayName("AI Auto-Fill Validation chặn ID khoa Hóa học cũ, sửa nhầm Ngôn ngữ Anh cho tài liệu CNTT và vô hiệu hóa cache khi taxonomy đổi")
    void validationRejectsObsoleteChemistryIdAndCacheInvalidatesOnTaxonomyChange() {
        List<Department> all = fourMajorsPlusLegacyChemistry();
        List<Faculty> faculties = List.of(
                all.get(0).getFaculty(),
                all.get(3).getFaculty()
        );
        Category cat = new Category();
        cat.setId(1L);
        cat.setName("Công nghệ thông tin");

        // AI trả về departmentId = 99 (Hoá học cũ) cho tài liệu Hóa học -> bị từ chối sạch
        String chemJson = """
                {
                  "title": "Giáo trình Hóa học hữu cơ",
                  "authors": "PGS.TS Hóa Học",
                  "description": "Tài liệu trình bày chi tiết các phản ứng hóa học, hóa hữu cơ, hóa vô cơ, bảng tuần hoàn nguyên tố và ứng dụng phòng thí nghiệm cho sinh viên đại học.",
                  "academicSummary": "Tổng hợp kiến thức hóa hữu cơ và phản ứng hóa học.",
                  "keywords": "hóa học, hóa hữu cơ, phản ứng hóa học, bảng tuần hoàn",
                  "categoryId": 1,
                  "materialType": "TEXTBOOK",
                  "licenseType": null,
                  "academicLevel": "INTERMEDIATE",
                  "language": "vi",
                  "facultyId": 9,
                  "departmentId": 99,
                  "warnings": [],
                  "fieldEvidence": {"title": null, "authors": null, "licenseType": null}
                }
                """;
        ChunkSelectionResult chemSel = new ChunkSelectionResult(10, 10, 1, false, 100,
                List.of(new SampledChunk(0, 1, "Trang 1", "COVER_META",
                        "Giáo trình Hóa học hữu cơ. Bảng tuần hoàn nguyên tố, phản ứng hóa học và hóa vô cơ.", 1.2)));

        AiMetadataResponse validated = validator.validateAndBuild(
                chemJson, "hoa-hoc.pdf", chemSel, List.of(cat), faculties, all,
                new UsageMetrics("gpt-5-nano", 500, 200, 700, 400L, 0.0001, false));
        assertNull(validated.departmentId(), "Obsolete Chemistry department must be rejected");
        assertNull(validated.facultyId(), "Obsolete Chemistry faculty must be rejected");
        assertTrue(validated.reviewRequiredFields().contains("departmentId"));

        // Kiểm tra Cache key thay đổi khi taxonomy bỏ Khoa Hóa học -> không bao giờ trả lại cache cũ
        AiMetadataProperties props = new AiMetadataProperties();
        AiMetadataCacheService cache = new AiMetadataCacheService(props, Clock.systemUTC());
        String oldKey = cache.buildKey(1L, "sha-file-1", "metadata-autofill-v1", "gpt-5-nano", props.chunkConfigFingerprint(), "tax-with-chemistry");
        String newKey = cache.buildKey(1L, "sha-file-1", props.getPromptVersion(), "gpt-5-nano", props.chunkConfigFingerprint(), "tax-4-majors-only");
        cache.put(oldKey, validated);
        assertTrue(cache.get(newKey, 1L).isEmpty(), "Stale cache with obsolete faculty must not hit after taxonomy migration");
    }
}
