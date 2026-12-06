package com.hieu.edurepo.controller;

import com.hieu.edurepo.entity.Bookmark;
import com.hieu.edurepo.entity.Category;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.DocumentCollection;
import com.hieu.edurepo.entity.DocumentReview;
import com.hieu.edurepo.entity.Role;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.repository.BookmarkRepository;
import com.hieu.edurepo.repository.CategoryRepository;
import com.hieu.edurepo.repository.DocumentCollectionRepository;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.DocumentReviewRepository;
import com.hieu.edurepo.repository.RoleRepository;
import com.hieu.edurepo.repository.UserRepository;
import com.hieu.edurepo.security.CustomUserPrincipal;
import com.hieu.edurepo.service.UserActivityService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.Set;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class UserDashboardIntegrationTest {

    @Autowired MockMvc mockMvc;
    @Autowired UserRepository userRepository;
    @Autowired RoleRepository roleRepository;
    @Autowired CategoryRepository categoryRepository;
    @Autowired DocumentRepository documentRepository;
    @Autowired BookmarkRepository bookmarkRepository;
    @Autowired DocumentCollectionRepository collectionRepository;
    @Autowired DocumentReviewRepository reviewRepository;
    @Autowired UserActivityService userActivityService;
    @Autowired JdbcTemplate jdbcTemplate;
    @Autowired EntityManager entityManager;

    @Test
    @DisplayName("Người dùng chưa đăng nhập bị chuyển sang /login, USER đăng nhập vào /dashboard chuyển tới /user/dashboard")
    void redirectsAnonymousToLoginAndUserToPersonalDashboard() throws Exception {
        mockMvc.perform(get("/user/dashboard"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login"));

        User learner = saveUser("learner-redirect@example.test", "Sinh viên A", RoleName.USER);
        mockMvc.perform(get("/dashboard").with(user(CustomUserPrincipal.from(learner))))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/user/dashboard"));
    }

    @Test
    @DisplayName("User Dashboard và API /user/dashboard/metrics hiển thị đúng dữ liệu cá nhân, cô lập với người dùng khác")
    void userDashboardAndMetricsIsolatePersonalActivity() throws Exception {
        User submitter = saveUser("sub-ud@example.test", "Giảng viên", RoleName.SUBMITTER);
        User learnerA = saveUser("learner-a@example.test", "Nguyễn Văn Học", RoleName.USER);
        User learnerB = saveUser("learner-b@example.test", "Trần Thị Khác", RoleName.USER);
        Category javaCat = saveCategory("Java Spring");

        LocalDateTime now = LocalDateTime.now();
        Document doc = saveDocument("Spring Boot Thực Chiến", submitter, javaCat, now);

        // Hoạt động của learnerA hôm nay
        userActivityService.recordView(learnerA.getId(), doc.getId());
        userActivityService.recordDownload(learnerA.getId(), doc.getId());
        jdbcTemplate.update(
                "INSERT INTO document_view_events(document_id, user_id, actor_fingerprint, occurred_at) VALUES (?, ?, ?, ?)",
                doc.getId(), learnerA.getId(), "fp-a-view", Timestamp.valueOf(now));
        jdbcTemplate.update(
                "INSERT INTO document_download_events(document_id, user_id, actor_fingerprint, occurred_at) VALUES (?, ?, ?, ?)",
                doc.getId(), learnerA.getId(), "fp-a-dl", Timestamp.valueOf(now));

        Bookmark bm = new Bookmark();
        bm.setUser(learnerA);
        bm.setDocument(doc);
        bookmarkRepository.saveAndFlush(bm);

        DocumentCollection col = new DocumentCollection();
        col.setOwner(learnerA);
        col.setName("Ôn thi Java");
        collectionRepository.saveAndFlush(col);

        DocumentReview rev = new DocumentReview();
        rev.setUser(learnerA);
        rev.setDocument(doc);
        rev.setRating(5);
        rev.setComment("Tài liệu rất dễ hiểu");
        rev.setCreatedAt(now);
        rev.setUpdatedAt(now);
        reviewRepository.saveAndFlush(rev);

        // Hoạt động của learnerB (không được lẫn vào learnerA)
        jdbcTemplate.update(
                "INSERT INTO document_view_events(document_id, user_id, actor_fingerprint, occurred_at) VALUES (?, ?, ?, ?)",
                doc.getId(), learnerB.getId(), "fp-b-view", Timestamp.valueOf(now));
        entityManager.flush();

        // Render trang HTML /user/dashboard
        mockMvc.perform(get("/user/dashboard").with(user(CustomUserPrincipal.from(learnerA))))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("data-user-dashboard")))
                .andExpect(content().string(containsString("Spring Boot Thực Chiến")));

        // API metrics ALL của learnerA
        MvcResult allRes = mockMvc.perform(get("/user/dashboard/metrics").param("period", "ALL")
                        .with(user(CustomUserPrincipal.from(learnerA))))
                .andExpect(status().isOk())
                .andReturn();
        var allJson = new tools.jackson.databind.ObjectMapper().readTree(allRes.getResponse().getContentAsString());
        assertEquals("ALL", allJson.path("period").asString());
        assertEquals(1L, allJson.path("viewsCount").asLong());
        assertEquals(1L, allJson.path("downloadsCount").asLong());
        assertEquals(1L, allJson.path("bookmarksCount").asLong());
        assertEquals(1L, allJson.path("collectionsCount").asLong());
        assertEquals(1L, allJson.path("reviewsCount").asLong());
        assertEquals(5.0, allJson.path("averageRatingGiven").asDouble(), 0.01);
        assertEquals(7, allJson.path("activityTrend").size());
        assertTrue(allJson.path("weeklyInteractions").asLong() >= 2L);
        assertEquals(1, allJson.path("topCategories").size());

        // API metrics DAY của learnerB chỉ thấy 1 lượt xem của riêng learnerB, 0 tải/bookmark/review
        MvcResult bRes = mockMvc.perform(get("/user/dashboard/metrics").param("period", "DAY")
                        .with(user(CustomUserPrincipal.from(learnerB))))
                .andExpect(status().isOk())
                .andReturn();
        var bJson = new tools.jackson.databind.ObjectMapper().readTree(bRes.getResponse().getContentAsString());
        assertEquals(1L, bJson.path("viewsCount").asLong());
        assertEquals(0L, bJson.path("downloadsCount").asLong());
        assertEquals(0L, bJson.path("bookmarksCount").asLong());
        assertEquals(0L, bJson.path("reviewsCount").asLong());

        // Period không hợp lệ -> 400
        mockMvc.perform(get("/user/dashboard/metrics").param("period", "BAD_PERIOD")
                        .with(user(CustomUserPrincipal.from(learnerA))))
                .andExpect(status().isBadRequest());
    }

    private User saveUser(String email, String fullName, RoleName roleName) {
        Role role = roleRepository.findByName(roleName).orElseGet(() -> {
            Role created = new Role();
            created.setName(roleName);
            return roleRepository.saveAndFlush(created);
        });
        User user = new User();
        user.setUsername("u_" + UUID.randomUUID().toString().substring(0, 8));
        user.setEmail(email);
        user.setFullName(fullName);
        user.setPassword("encoded-password");
        user.setEnabled(true);
        user.setRoles(Set.of(role));
        return userRepository.saveAndFlush(user);
    }

    private Category saveCategory(String name) {
        Category category = new Category();
        category.setName(name + " " + UUID.randomUUID().toString().substring(0, 6));
        category.setActive(true);
        return categoryRepository.saveAndFlush(category);
    }

    private Document saveDocument(String title, User creator, Category category, LocalDateTime now) {
        Document doc = new Document();
        doc.setTitle(title);
        doc.setDescription("Mô tả " + title);
        doc.setAuthorName(creator.getFullName());
        doc.setFileName("sample.pdf");
        doc.setFilePath("sample-" + UUID.randomUUID() + ".pdf");
        doc.setFileType("application/pdf");
        doc.setFileSize(2048L);
        doc.setStatus(DocumentStatus.PUBLISHED);
        doc.setCreatedBy(creator);
        doc.setCategory(category);
        doc.setSubmittedAt(now);
        doc.setPublishedAt(now);
        return documentRepository.saveAndFlush(doc);
    }
}
