package com.hieu.edurepo.controller;

import com.hieu.edurepo.assistant.dto.DocumentSearchRequest;
import com.hieu.edurepo.assistant.model.RoutingResult.CatalogSortType;
import com.hieu.edurepo.assistant.retrieval.CatalogSearchService;
import com.hieu.edurepo.dto.AuditLogFilter;
import com.hieu.edurepo.entity.*;
import com.hieu.edurepo.enums.*;
import com.hieu.edurepo.repository.*;
import com.hieu.edurepo.security.CustomUserPrincipal;
import com.hieu.edurepo.service.AuditLogService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Regression suite verifying all 8 EduRepo data filtering fixes across
 * /repository, /api/search/suggestions, /reviews/pending, /documents, and /admin/audit-logs.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class DataFilteringRegressionTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private DocumentRepository documentRepository;
    @Autowired private DocumentReviewRepository reviewRepository;
    @Autowired private CategoryRepository categoryRepository;
    @Autowired private FacultyRepository facultyRepository;
    @Autowired private DepartmentRepository departmentRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private RoleRepository roleRepository;
    @Autowired private AuditLogRepository auditLogRepository;
    @Autowired private AuditLogService auditLogService;
    @Autowired private CatalogSearchService catalogSearchService;
    @Autowired private PasswordEncoder passwordEncoder;

    private User author;
    private CustomUserPrincipal submitterPrincipal;
    private CustomUserPrincipal reviewerPrincipal;
    private Faculty facultyIt;
    private Department deptSe;
    private Category category;

    @BeforeEach
    void setUp() {
        Role submitterRole = roleRepository.findByName(RoleName.SUBMITTER).orElseGet(() -> roleRepository.save(new Role(RoleName.SUBMITTER)));
        Role reviewerRole = roleRepository.findByName(RoleName.REVIEWER).orElseGet(() -> roleRepository.save(new Role(RoleName.REVIEWER)));

        author = new User();
        author.setUsername("flt_author");
        author.setFullName("Tác giả Lọc Dữ Liệu");
        author.setEmail("flt.author@edurepo.local");
        author.setPassword(passwordEncoder.encode("StrongPass123!"));
        author.setEnabled(true);
        author.setRoles(Set.of(submitterRole));
        author = userRepository.save(author);
        submitterPrincipal = CustomUserPrincipal.from(author);

        User reviewer = new User();
        reviewer.setUsername("flt_reviewer");
        reviewer.setFullName("Kiểm duyệt Lọc");
        reviewer.setEmail("flt.reviewer@edurepo.local");
        reviewer.setPassword(passwordEncoder.encode("StrongPass123!"));
        reviewer.setEnabled(true);
        reviewer.setRoles(Set.of(reviewerRole));
        reviewer = userRepository.save(reviewer);
        reviewerPrincipal = CustomUserPrincipal.from(reviewer);

        facultyIt = new Faculty();
        facultyIt.setName("Khoa Công nghệ Filter");
        facultyIt.setActive(true);
        facultyIt = facultyRepository.save(facultyIt);

        deptSe = new Department();
        deptSe.setName("Bộ môn Kỹ thuật Filter");
        deptSe.setFaculty(facultyIt);
        deptSe.setActive(true);
        deptSe = departmentRepository.save(deptSe);

        category = new Category();
        category.setName("Danh mục Filter");
        category.setActive(true);
        category = categoryRepository.save(category);
    }

    private Document createDoc(String title, DocumentStatus status, String lang, Department dept, long views) {
        Document doc = new Document();
        doc.setTitle(title);
        doc.setDescription("Mô tả tài liệu " + title);
        doc.setStatus(status);
        doc.setLanguageCode(lang);
        doc.setCategory(category);
        doc.setDepartment(dept);
        doc.setCreatedBy(author);
        doc.setAuthorName(author.getFullName());
        doc.setFileName("sample.pdf");
        doc.setFilePath("sample.pdf");
        doc.setFileType("application/pdf");
        doc.setFileSize(2048L);
        doc.setViewCount(views);
        doc.setPublishedAt(LocalDateTime.now());
        doc.setSubmittedAt(LocalDateTime.now());
        return documentRepository.save(doc);
    }

    private void addReview(Document doc, int rating) {
        DocumentReview r = new DocumentReview();
        r.setDocument(doc);
        r.setUser(author);
        r.setRating(rating);
        r.setComment("Đánh giá " + rating + " sao");
        r.setHidden(false);
        r.setModerationStatus("PUBLISHED");
        reviewRepository.save(r);
    }

    @Test
    void repositoryEscapesLikeWildcardsInKeywordAndAutocomplete() throws Exception {
        createDoc("Báo cáo đạt 100% hiệu năng", DocumentStatus.PUBLISHED, "vi", deptSe, 50);
        createDoc("Hướng dẫn user_profile cơ bản", DocumentStatus.PUBLISHED, "vi", deptSe, 40);
        createDoc("Giáo trình Java thuần túy", DocumentStatus.PUBLISHED, "vi", deptSe, 100);

        mockMvc.perform(get("/repository").param("keyword", "100%"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Báo cáo đạt 100% hiệu năng")))
                .andExpect(content().string(not(containsString("Giáo trình Java thuần túy"))));

        mockMvc.perform(get("/repository").param("keyword", "user_profile"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Hướng dẫn user_profile cơ bản")))
                .andExpect(content().string(not(containsString("Giáo trình Java thuần túy"))));

        mockMvc.perform(get("/api/search/suggestions").param("keyword", "%"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.documents[*].title", hasItem("Báo cáo đạt 100% hiệu năng")))
                .andExpect(jsonPath("$.documents[*].title", not(hasItem("Giáo trình Java thuần túy"))));
    }

    @Test
    void repositoryPreservesFacultyFilterAndSupportsTopRatedWithFaculty() throws Exception {
        Document lowRated = createDoc("Tài liệu Filter Sao Thấp", DocumentStatus.PUBLISHED, "vi", deptSe, 500);
        Document highRated = createDoc("Tài liệu Filter Sao Cao", DocumentStatus.PUBLISHED, "vi", deptSe, 10);
        addReview(lowRated, 2);
        addReview(highRated, 5);

        String html = mockMvc.perform(get("/repository")
                        .param("facultyId", String.valueOf(facultyIt.getId()))
                        .param("sort", "top-rated"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Khoa Công nghệ Filter")))
                .andExpect(content().string(containsString("name=\"facultyId\" value=\"" + facultyIt.getId() + "\"")))
                .andExpect(content().string(containsString("Đang lọc theo tiêu chí đã chọn")))
                .andReturn().getResponse().getContentAsString();

        int idxHigh = html.indexOf("Tài liệu Filter Sao Cao");
        int idxLow = html.indexOf("Tài liệu Filter Sao Thấp");
        assertTrue(idxHigh > 0 && idxLow > 0 && idxHigh < idxLow,
                "top-rated sort with facultyId MUST order 5-star doc before 2-star doc");
    }

    @Test
    void repositoryLanguageOtherFiltersNonViEnFrLanguagesAndRejectsInvalidEducationLevel() throws Exception {
        createDoc("Tài liệu tiếng Nhật", DocumentStatus.PUBLISHED, "ja", deptSe, 20);
        createDoc("Tài liệu tiếng Việt", DocumentStatus.PUBLISHED, "vi", deptSe, 20);
        createDoc("English Textbook", DocumentStatus.PUBLISHED, "en", deptSe, 20);

        mockMvc.perform(get("/repository").param("languageCode", "other"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Tài liệu tiếng Nhật")))
                .andExpect(content().string(not(containsString("Tài liệu tiếng Việt"))))
                .andExpect(content().string(not(containsString("English Textbook"))));

        mockMvc.perform(get("/repository").param("educationLevel", "NOT_A_VALID_LEVEL"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void reviewQueueWaitingFilterIncludesBothSubmittedAndResubmittedAndClampsOutOfRangePage() throws Exception {
        createDoc("Hồ sơ Mới gửi Alpha", DocumentStatus.SUBMITTED, "vi", deptSe, 0);
        createDoc("Hồ sơ Gửi lại Beta", DocumentStatus.RESUBMITTED, "vi", deptSe, 0);
        createDoc("Hồ sơ Đang duyệt Gamma", DocumentStatus.UNDER_REVIEW, "vi", deptSe, 0);

        mockMvc.perform(get("/reviews/pending").param("status", "WAITING").param("page", "99")
                        .with(user(reviewerPrincipal)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Hồ sơ Mới gửi Alpha")))
                .andExpect(content().string(containsString("Hồ sơ Gửi lại Beta")))
                .andExpect(content().string(not(containsString("Hồ sơ Đang duyệt Gamma"))));
    }

    @Test
    void myDocumentsClampsPagePreservesFacultyAndShowsFilteredEmptyMessage() throws Exception {
        createDoc("Tài liệu cá nhân 1", DocumentStatus.DRAFT, "vi", deptSe, 0);

        mockMvc.perform(get("/documents")
                        .param("facultyId", String.valueOf(facultyIt.getId()))
                        .param("page", "50")
                        .with(user(submitterPrincipal)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Tài liệu cá nhân 1")))
                .andExpect(content().string(containsString("name=\"facultyId\" value=\"" + facultyIt.getId() + "\"")));

        mockMvc.perform(get("/documents")
                        .param("keyword", "khong-ton-tai-xyz")
                        .with(user(submitterPrincipal)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Không tìm thấy tài liệu phù hợp bộ lọc")));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void auditLogKeywordMatchesActorAndTargetAndEscapesWildcards() {
        AuditLog log1 = new AuditLog();
        log1.setAction(AuditAction.DOCUMENT_PUBLISHED);
        log1.setTargetType(AuditTargetType.DOCUMENT);
        log1.setTargetName("Giáo trình 100% Đặc Biệt");
        log1.setActorName("Nguyễn Văn Kiểm Tra");
        log1.setActorIdentifier("kiemtra@edurepo.local");
        log1.setActorRoles("ADMIN");
        log1.setDescription("Xuất bản tài liệu");
        log1.setResult(AuditResult.SUCCESS);
        auditLogRepository.save(log1);

        AuditLog log2 = new AuditLog();
        log2.setAction(AuditAction.HOME_VIEWED);
        log2.setTargetType(AuditTargetType.PAGE);
        log2.setTargetName("Trang chủ");
        log2.setActorName("Khách");
        log2.setActorRoles("GUEST");
        log2.setDescription("Xem trang chủ");
        log2.setResult(AuditResult.SUCCESS);
        auditLogRepository.save(log2);

        AuditLogFilter byActor = new AuditLogFilter();
        byActor.setKeyword("Nguyễn Văn Kiểm Tra");
        List<AuditLog> actorHits = auditLogService.search(byActor, PageRequest.of(0, 20)).getContent();
        assertEquals(1, actorHits.size());
        assertEquals("Giáo trình 100% Đặc Biệt", actorHits.getFirst().getTargetName());

        AuditLogFilter byPercent = new AuditLogFilter();
        byPercent.setKeyword("100%");
        List<AuditLog> percentHits = auditLogService.search(byPercent, PageRequest.of(0, 20)).getContent();
        assertTrue(percentHits.stream().anyMatch(l -> "Giáo trình 100% Đặc Biệt".equals(l.getTargetName())));
        assertTrue(percentHits.stream().noneMatch(l -> "Trang chủ".equals(l.getTargetName())),
                "Escaped LIKE wildcard '%' MUST NOT match unrelated audit logs");
    }

    @Test
    void repositoryAndSuggestionsSupportMultiWordWhitespaceDdAndAccentInsensitiveCategories() throws Exception {
        Document springJava = createDoc("Giáo trình Spring Boot 3 và Java 21 Enterprise", DocumentStatus.PUBLISHED, "vi", deptSe, 200);
        createDoc("Bài giảng Lập trình hướng đối tượng", DocumentStatus.PUBLISHED, "vi", deptSe, 150);

        // Multi-word tokens in different order ("java spring") & extra whitespace ("spring   boot")
        mockMvc.perform(get("/repository").param("keyword", "java spring"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(springJava.getTitle())));

        mockMvc.perform(get("/repository").param("keyword", "spring   boot"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(springJava.getTitle())));

        // đ -> d normalization ("dối tượng" matches "đối tượng" even on H2)
        mockMvc.perform(get("/repository").param("keyword", "dối tượng"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Bài giảng Lập trình hướng đối tượng")));

        // Autocomplete: multi-word doc + accent-insensitive category ("danh muc" -> "Danh mục Filter")
        mockMvc.perform(get("/api/search/suggestions").param("keyword", "java spring"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.documents[*].title", hasItem(springJava.getTitle())));

        mockMvc.perform(get("/api/search/suggestions").param("keyword", "danh muc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.categories[*].name", hasItem("Danh mục Filter")));
    }

    @Test
    void myDocumentsSearchMatchesAuthorNameAndFileName() throws Exception {
        Document doc = createDoc("Tài liệu Nghiên cứu Riêng", DocumentStatus.DRAFT, "vi", deptSe, 0);
        doc.setAuthorName("GS. Nguyễn Tác Giả");
        doc.setFileName("kientruc_he_thong_2026.pdf");
        documentRepository.save(doc);

        mockMvc.perform(get("/documents").param("keyword", "kientruc_he_thong").with(user(submitterPrincipal)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Tài liệu Nghiên cứu Riêng")));

        mockMvc.perform(get("/documents").param("keyword", "Nguyễn Tác Giả").with(user(submitterPrincipal)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Tài liệu Nghiên cứu Riêng")));
    }

    @Test
    void catalogSearchMatchesAuthorAndPreservesAscendingAndRecentlyUpdatedSorts() {
        Document docLow = createDoc("Tài liệu Catalog A", DocumentStatus.PUBLISHED, "vi", deptSe, 5);
        docLow.setAuthorName("Charles Severance");
        docLow.setDownloadCount(2);
        docLow.setUpdatedAt(LocalDateTime.now().minusDays(10));
        docLow = documentRepository.save(docLow);
        addReview(docLow, 2);

        Document docHigh = createDoc("Tài liệu Catalog B", DocumentStatus.PUBLISHED, "vi", deptSe, 900);
        docHigh.setAuthorName("Martin Fowler");
        docHigh.setDownloadCount(400);
        docHigh.setUpdatedAt(LocalDateTime.now());
        docHigh = documentRepository.save(docHigh);
        addReview(docHigh, 5);

        // 1. Author search must NOT be wiped out by post-filter
        var byAuthor = catalogSearchService.search(
                new DocumentSearchRequest("Charles Severance", CatalogSortType.SEARCH, 5, null, null),
                "CATALOG_SEARCH", "test-author");
        assertTrue(byAuthor.documents().stream().anyMatch(d -> "Tài liệu Catalog A".equals(d.title())),
                "CatalogSearchService MUST preserve author matches");

        // 2. LEAST_VIEWED must put 5-view doc BEFORE 900-view doc
        var leastViewed = catalogSearchService.search(
                new DocumentSearchRequest("Tài liệu Catalog", CatalogSortType.LEAST_VIEWED, 5, null, null),
                "CATALOG_LEAST_VIEWED", "test-least-viewed");
        assertEquals("Tài liệu Catalog A", leastViewed.documents().getFirst().title());

        // 3. LEAST_DOWNLOADED must put 2-download doc BEFORE 400-download doc
        var leastDownloaded = catalogSearchService.search(
                new DocumentSearchRequest("Tài liệu Catalog", CatalogSortType.LEAST_DOWNLOADED, 5, null, null),
                "CATALOG_LEAST_DOWNLOADED", "test-least-dl");
        assertEquals("Tài liệu Catalog A", leastDownloaded.documents().getFirst().title());

        // 4. LOWEST_RATED must put 2-star doc BEFORE 5-star doc
        var lowestRated = catalogSearchService.search(
                new DocumentSearchRequest("Tài liệu Catalog", CatalogSortType.LOWEST_RATED, 5, null, null),
                "CATALOG_LOWEST_RATED", "test-lowest-rated");
        assertEquals("Tài liệu Catalog A", lowestRated.documents().getFirst().title());
    }
}
