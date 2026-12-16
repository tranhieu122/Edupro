package com.hieu.edurepo.publicweb;

import com.hieu.edurepo.dto.DiscoveryDtos.CategoryCard;
import com.hieu.edurepo.dto.DiscoveryDtos.DocumentCard;
import com.hieu.edurepo.dto.DiscoveryDtos.ExplorePageData;
import com.hieu.edurepo.dto.DiscoveryDtos.FacultyCard;
import com.hieu.edurepo.dto.DiscoveryDtos.FacultyDetailData;
import com.hieu.edurepo.dto.DiscoveryDtos.TopicItem;
import com.hieu.edurepo.dto.DiscoveryDtos.TrendingPeriod;
import com.hieu.edurepo.entity.Category;
import com.hieu.edurepo.entity.Department;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.Faculty;
import com.hieu.edurepo.entity.Role;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.repository.CategoryRepository;
import com.hieu.edurepo.repository.DepartmentRepository;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.FacultyRepository;
import com.hieu.edurepo.repository.RoleRepository;
import com.hieu.edurepo.repository.UserRepository;
import com.hieu.edurepo.security.CustomUserPrincipal;
import com.hieu.edurepo.service.DiscoveryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:explore_discovery_test;MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000",
        "app.upload.dir=target/explore-discovery-test-uploads"
})
@AutoConfigureMockMvc
class ExploreDiscoveryIntegrationTest {

    @Autowired private MockMvc mvc;
    @Autowired private DiscoveryService discoveryService;
    @Autowired private FacultyRepository facultyRepository;
    @Autowired private DepartmentRepository departmentRepository;
    @Autowired private CategoryRepository categoryRepository;
    @Autowired private DocumentRepository documentRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private RoleRepository roleRepository;
    @Autowired private PasswordEncoder passwordEncoder;

    private String suffix;
    private Faculty itFaculty;
    private Faculty emptyFaculty;
    private Faculty inactiveFaculty;
    private Department seDepartment;
    private Category textbookCategory;
    private Category emptyCategory;
    private Document publishedDoc;
    private Document draftDoc;
    private Document pendingDoc;
    private Document rejectedDoc;
    private User javaLearner;

    @BeforeEach
    void setUp() {
        suffix = UUID.randomUUID().toString().substring(0, 6);

        Role userRole = roleRepository.findByName(RoleName.USER).orElseGet(() -> {
            Role r = new Role();
            r.setName(RoleName.USER);
            return roleRepository.save(r);
        });

        javaLearner = new User();
        javaLearner.setUsername("learner_" + suffix);
        javaLearner.setFullName("Nguyen Java Learner");
        javaLearner.setEmail("learner_" + suffix + "@edurepo.test");
        javaLearner.setPassword(passwordEncoder.encode("StrongPass123!"));
        javaLearner.setEnabled(true);
        javaLearner.setCareerTrack("JAVA_ENGINEER");
        javaLearner.setRoles(Set.of(userRole));
        javaLearner = userRepository.save(javaLearner);

        itFaculty = new Faculty();
        itFaculty.setName("Khoa Công nghệ Thông tin " + suffix);
        itFaculty.setDescription("Đào tạo kỹ sư CNTT và phần mềm");
        itFaculty.setActive(true);
        itFaculty = facultyRepository.save(itFaculty);

        emptyFaculty = new Faculty();
        emptyFaculty.setName("Khoa Ngôn ngữ Anh " + suffix);
        emptyFaculty.setDescription("Khoa chưa có tài liệu công bố");
        emptyFaculty.setActive(true);
        emptyFaculty = facultyRepository.save(emptyFaculty);

        inactiveFaculty = new Faculty();
        inactiveFaculty.setName("Khoa Tạm Ngưng " + suffix);
        inactiveFaculty.setDescription("Không còn hoạt động");
        inactiveFaculty.setActive(false);
        inactiveFaculty = facultyRepository.save(inactiveFaculty);

        seDepartment = new Department();
        seDepartment.setName("Kỹ thuật Phần mềm " + suffix);
        seDepartment.setDescription("Bộ môn phát triển phần mềm");
        seDepartment.setFaculty(itFaculty);
        seDepartment.setActive(true);
        seDepartment = departmentRepository.save(seDepartment);

        textbookCategory = new Category();
        textbookCategory.setName("Giáo trình " + suffix);
        textbookCategory.setDescription("Giáo trình chính quy");
        textbookCategory.setActive(true);
        textbookCategory = categoryRepository.save(textbookCategory);

        emptyCategory = new Category();
        emptyCategory.setName("Luận văn " + suffix);
        emptyCategory.setDescription("Danh mục trống");
        emptyCategory.setActive(true);
        emptyCategory = categoryRepository.save(emptyCategory);

        publishedDoc = createDocument(
                "Spring Boot Architecture " + suffix,
                DocumentStatus.PUBLISHED,
                "Java, Spring Boot, Microservices",
                45,
                12,
                LocalDateTime.now().minusDays(2)
        );
        draftDoc = createDocument(
                "Secret Draft Document " + suffix,
                DocumentStatus.DRAFT,
                "SecretDraftTag_" + suffix,
                999,
                999,
                null
        );
        pendingDoc = createDocument(
                "Pending Review Document " + suffix,
                DocumentStatus.SUBMITTED,
                "PendingOnlyTag_" + suffix,
                888,
                888,
                null
        );
        rejectedDoc = createDocument(
                "Rejected Document " + suffix,
                DocumentStatus.REJECTED,
                "RejectedOnlyTag_" + suffix,
                777,
                777,
                null
        );
    }

    private Document createDocument(String title, DocumentStatus status, String keywords,
                                    long views, long downloads, LocalDateTime publishedAt) {
        Document doc = new Document();
        doc.setTitle(title);
        doc.setDescription("Mô tả cho " + title);
        doc.setKeywords(keywords);
        doc.setAuthorName("TS. Nguyễn Văn A");
        doc.setFileName("sample.pdf");
        doc.setFilePath("sample-" + UUID.randomUUID() + ".pdf");
        doc.setFileType("application/pdf");
        doc.setFileSize(2048L);
        doc.setStatus(status);
        doc.setCategory(textbookCategory);
        doc.setDepartment(seDepartment);
        doc.setCreatedBy(javaLearner);
        doc.setViewCount(views);
        doc.setDownloadCount(downloads);
        doc.setPublishedAt(publishedAt);
        return documentRepository.save(doc);
    }

    @Test
    @DisplayName("GET /explore returns 200 for guest, sets activeNav=explore, and enforces PUBLISHED-only RBAC isolation")
    void explorePageReturns200AndEnforcesRbacIsolation() throws Exception {
        MvcResult result = mvc.perform(get("/explore").param("period", "DAY"))
                .andExpect(status().isOk())
                .andExpect(view().name("public/explore"))
                .andExpect(model().attribute("activeNav", is("explore")))
                .andExpect(model().attribute("selectedPeriod", is(TrendingPeriod.DAY)))
                .andExpect(model().attribute("discovery", notNullValue()))
                .andExpect(model().attribute("personalized", is(false)))
                .andReturn();

        ExplorePageData data = (ExplorePageData) result.getModelAndView().getModel().get("discovery");
        assertNotNull(data);

        // Faculty counts MUST reflect ONLY PUBLISHED docs (1, not 4)
        FacultyCard itCard = data.faculties().stream()
                .filter(f -> f.id().equals(itFaculty.getId()))
                .findFirst()
                .orElseThrow();
        assertEquals(1L, itCard.publishedDocCount());
        assertEquals(1L, itCard.departmentCount());
        assertEquals(DiscoveryService.COVER_FACULTY_IT, itCard.coverImage());

        // Empty faculty and empty category are handled gracefully with 0 count
        FacultyCard emptyFacCard = data.faculties().stream()
                .filter(f -> f.id().equals(emptyFaculty.getId()))
                .findFirst()
                .orElseThrow();
        assertEquals(0L, emptyFacCard.publishedDocCount());
        assertEquals(DiscoveryService.COVER_FACULTY_ENGLISH, emptyFacCard.coverImage());

        // Inactive faculty MUST NOT appear
        assertTrue(data.faculties().stream().noneMatch(f -> f.id().equals(inactiveFaculty.getId())));

        CategoryCard textbookCard = data.categories().stream()
                .filter(c -> c.id().equals(textbookCategory.getId()))
                .findFirst()
                .orElseThrow();
        assertEquals(1L, textbookCard.publishedDocCount());
        assertEquals("book", textbookCard.iconKey());

        CategoryCard emptyCatCard = data.categories().stream()
                .filter(c -> c.id().equals(emptyCategory.getId()))
                .findFirst()
                .orElseThrow();
        assertEquals(0L, emptyCatCard.publishedDocCount());
        assertEquals("thesis", emptyCatCard.iconKey());

        // Unpublished docs MUST NEVER appear in any section
        Set<Long> forbiddenIds = Set.of(draftDoc.getId(), pendingDoc.getId(), rejectedDoc.getId());
        assertNoForbiddenDocs(data.trendingDocuments(), forbiddenIds);
        assertNoForbiddenDocs(data.recentDocuments(), forbiddenIds);
        assertNoForbiddenDocs(data.personalizedDocuments(), forbiddenIds);

        // Unpublished doc keywords MUST NEVER leak into topics
        List<String> topicLabels = data.topics().stream().map(TopicItem::label).toList();
        assertTrue(topicLabels.stream().noneMatch(t -> t.contains("SecretDraftTag_" + suffix)));
        assertTrue(topicLabels.stream().noneMatch(t -> t.contains("PendingOnlyTag_" + suffix)));
        assertTrue(topicLabels.stream().noneMatch(t -> t.contains("RejectedOnlyTag_" + suffix)));
    }

    @Test
    @DisplayName("GET /explore personalizes recommendations for authenticated user with careerTrack without LLM calls")
    void explorePagePersonalizesForAuthenticatedUser() throws Exception {
        CustomUserPrincipal principal = CustomUserPrincipal.from(javaLearner);

        MvcResult result = mvc.perform(get("/explore").with(user(principal)))
                .andExpect(status().isOk())
                .andExpect(view().name("public/explore"))
                .andExpect(model().attribute("activeNav", is("explore")))
                .andExpect(model().attribute("personalized", is(true)))
                .andReturn();

        ExplorePageData data = (ExplorePageData) result.getModelAndView().getModel().get("discovery");
        assertTrue(data.personalized());
        assertTrue(data.personalizedDocuments().stream().anyMatch(d -> d.id().equals(publishedDoc.getId())));
    }

    @Test
    @DisplayName("GET /explore/faculty/{id} returns 200 for active faculty (including empty) and 404 for unknown/inactive")
    void exploreFacultyDetailAnd404Handling() throws Exception {
        // Active faculty with published doc
        MvcResult okResult = mvc.perform(get("/explore/faculty/" + itFaculty.getId()))
                .andExpect(status().isOk())
                .andExpect(view().name("public/explore-faculty"))
                .andExpect(model().attribute("activeNav", is("explore")))
                .andReturn();

        FacultyDetailData detail = (FacultyDetailData) okResult.getModelAndView().getModel().get("facultyDetail");
        assertNotNull(detail);
        assertEquals(1L, detail.faculty().publishedDocCount());
        assertEquals(1, detail.departments().size());
        assertEquals(1L, detail.departments().get(0).publishedDocCount());
        assertTrue(detail.popularDocuments().stream().anyMatch(d -> d.id().equals(publishedDoc.getId())));
        Set<Long> forbiddenIds = Set.of(draftDoc.getId(), pendingDoc.getId(), rejectedDoc.getId());
        assertNoForbiddenDocs(detail.popularDocuments(), forbiddenIds);
        assertNoForbiddenDocs(detail.recentDocuments(), forbiddenIds);

        // Active empty faculty returns 200 gracefully
        MvcResult emptyResult = mvc.perform(get("/explore/faculty/" + emptyFaculty.getId()))
                .andExpect(status().isOk())
                .andExpect(view().name("public/explore-faculty"))
                .andReturn();
        FacultyDetailData emptyDetail = (FacultyDetailData) emptyResult.getModelAndView().getModel().get("facultyDetail");
        assertEquals(0L, emptyDetail.faculty().publishedDocCount());
        assertTrue(emptyDetail.popularDocuments().isEmpty());

        // Inactive faculty returns 404
        mvc.perform(get("/explore/faculty/" + inactiveFaculty.getId()))
                .andExpect(status().isNotFound());

        // Unknown faculty ID returns 404
        mvc.perform(get("/explore/faculty/999999999"))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("GET /repository keeps working with 200, activeNav=repository, and supports facultyId/departmentId filters")
    void repositoryRouteStillWorksWithOrgFilters() throws Exception {
        mvc.perform(get("/repository"))
                .andExpect(status().isOk())
                .andExpect(view().name("public/repository"))
                .andExpect(model().attribute("activeNav", is("repository")));

        mvc.perform(get("/repository")
                        .param("facultyId", String.valueOf(itFaculty.getId()))
                        .param("departmentId", String.valueOf(seDepartment.getId())))
                .andExpect(status().isOk())
                .andExpect(view().name("public/repository"))
                .andExpect(model().attribute("activeNav", is("repository")))
                .andExpect(model().attribute("selectedFacultyId", is(itFaculty.getId())))
                .andExpect(model().attribute("selectedDepartmentId", is(seDepartment.getId())));
    }

    @Test
    @DisplayName("DiscoveryService resolves local SVG assets and semantic category icons cleanly")
    void resolvesVisualAssetAndIconKeys() {
        assertEquals(DiscoveryService.COVER_FACULTY_IT, discoveryService.resolveFacultyCoverImage("Khoa Công nghệ Thông tin"));
        assertEquals(DiscoveryService.COVER_FACULTY_CS, discoveryService.resolveFacultyCoverImage("Khoa Khoa học Máy tính"));
        assertEquals(DiscoveryService.COVER_FACULTY_AI, discoveryService.resolveFacultyCoverImage("Khoa Trí tuệ Nhân tạo"));
        assertEquals(DiscoveryService.COVER_FACULTY_ENGLISH, discoveryService.resolveFacultyCoverImage("Khoa Ngôn ngữ Anh"));
        assertEquals(DiscoveryService.COVER_FACULTY_DEFAULT, discoveryService.resolveFacultyCoverImage("Khoa Kinh tế"));

        assertEquals("slides", discoveryService.resolveCategoryIconKey("Slide bài giảng"));
        assertEquals("book", discoveryService.resolveCategoryIconKey("Giáo trình"));
        assertEquals("project", discoveryService.resolveCategoryIconKey("Đồ án tốt nghiệp"));
        assertEquals("thesis", discoveryService.resolveCategoryIconKey("Luận văn thạc sĩ"));
        assertEquals("research", discoveryService.resolveCategoryIconKey("Bài báo nghiên cứu"));
        assertEquals("reference", discoveryService.resolveCategoryIconKey("Tài liệu tham khảo"));
        assertEquals("exercise", discoveryService.resolveCategoryIconKey("Bài tập & Đề thi"));
        assertEquals("folder", discoveryService.resolveCategoryIconKey("Khác"));
    }

    private void assertNoForbiddenDocs(List<DocumentCard> cards, Set<Long> forbiddenIds) {
        for (DocumentCard card : cards) {
            assertFalse(forbiddenIds.contains(card.id()),
                    "Unpublished document leaked into Discovery results: " + card.id());
        }
    }
}
