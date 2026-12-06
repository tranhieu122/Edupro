package com.hieu.edurepo.controller;

import com.hieu.edurepo.dto.AdminAttentionDocumentRow;
import com.hieu.edurepo.dto.AdminPendingDocumentRow;
import com.hieu.edurepo.dto.AdminRecentAuditRow;
import com.hieu.edurepo.dto.AdminTopDownloadedDocumentRow;
import com.hieu.edurepo.entity.ApprovalHistory;
import com.hieu.edurepo.entity.AuditLog;
import com.hieu.edurepo.entity.Category;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.Role;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.AuditAction;
import com.hieu.edurepo.enums.AuditResult;
import com.hieu.edurepo.enums.AuditTargetType;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.ReviewAction;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.repository.ApprovalHistoryRepository;
import com.hieu.edurepo.repository.AuditLogRepository;
import com.hieu.edurepo.repository.CategoryRepository;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.RoleRepository;
import com.hieu.edurepo.repository.UserRepository;
import com.hieu.edurepo.security.CustomUserPrincipal;
import com.hieu.edurepo.service.AuditLogService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.transaction.AfterTransaction;
import org.springframework.test.context.transaction.BeforeTransaction;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@TestPropertySource(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
class AdminDashboardIntegrationTest {

    @Autowired MockMvc mockMvc;
    @Autowired DocumentRepository documentRepository;
    @Autowired ApprovalHistoryRepository approvalHistoryRepository;
    @Autowired AuditLogRepository auditLogRepository;
    @Autowired AuditLogService auditLogService;
    @Autowired CategoryRepository categoryRepository;
    @Autowired UserRepository userRepository;
    @Autowired RoleRepository roleRepository;
    @Autowired JdbcTemplate jdbcTemplate;
    @Autowired EntityManager entityManager;
    @Autowired EntityManagerFactory entityManagerFactory;

    @BeforeTransaction
    @AfterTransaction
    void clearCommittedAuditLogs() {
        auditLogRepository.deleteAll();
    }

    @Test
    @DisplayName("Admin Dashboard hiển thị trạng thái rỗng rõ ràng khi chưa có dữ liệu tài liệu và audit log")
    void emptyDashboardShowsClearEmptyStatesAndNoDisallowedSections() throws Exception {
        approvalHistoryRepository.deleteAll();
        documentRepository.deleteAll();
        auditLogRepository.deleteAll();
        entityManager.flush();

        User admin = saveUser("dash-empty-admin@example.test", "Quản trị viên rỗng", RoleName.ADMIN);

        mockMvc.perform(get("/admin/dashboard").with(user(CustomUserPrincipal.from(admin))))
                .andExpect(status().isOk())
                .andExpect(view().name("admin/dashboard"))
                .andExpect(content().string(containsString("data-document-rankings")))
                .andExpect(content().string(containsString("Tài liệu đang chờ duyệt")))
                .andExpect(content().string(containsString("Chưa có tài liệu nào đang chờ duyệt.")))
                .andExpect(content().string(containsString("Tài liệu có lượt tải cao nhất")))
                .andExpect(content().string(containsString("Chưa có tài liệu công bố nào có dữ liệu lượt tải.")))
                .andExpect(content().string(containsString("Hoạt động quản trị gần đây")))
                .andExpect(content().string(containsString("Hành động được ghi nhận nhiều nhất")))
                .andExpect(content().string(containsString("Chưa có hoạt động quản trị nào được ghi nhận.")))
                .andExpect(content().string(containsString("Tài liệu cần chỉnh sửa hoặc bị từ chối")))
                .andExpect(content().string(containsString("Không có tài liệu nào đang cần chỉnh sửa hoặc bị từ chối.")))
                .andExpect(content().string(not(containsString("Người dùng mới đăng ký"))));
    }

    @Test
    @DisplayName("Dashboard render biểu đồ nhật ký khi có hơn 8 loại hành động và nhóm còn lại")
    void dashboardRendersAuditChartWithAggregatedOtherActions() throws Exception {
        auditLogRepository.deleteAll();
        entityManager.flush();
        User admin = saveUser("dash-chart-admin@example.test", "Quản trị biểu đồ", RoleName.ADMIN);
        LocalDateTime occurredAt = LocalDateTime.of(2026, 12, 4, 9, 0);
        for (int i = 0; i < 10; i++) {
            saveAuditLog(admin, AuditAction.values()[i], AuditTargetType.SYSTEM, null,
                    "Sự kiện " + i, AuditResult.SUCCESS, occurredAt.plusMinutes(i));
        }

        var response = mockMvc.perform(get("/admin/dashboard").with(user(CustomUserPrincipal.from(admin))))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Các hành động khác")))
                .andExpect(content().string(containsString("Từ ít lượt đến nhiều lượt")))
                .andReturn();
        @SuppressWarnings("unchecked")
        var rows = (List<com.hieu.edurepo.dto.AuditActionCount>) response.getModelAndView()
                .getModel().get("actionCounts");
        assertEquals(9, rows.size());
        assertTrue(rows.stream().anyMatch(com.hieu.edurepo.dto.AuditActionCount::aggregate));
    }

    @Test
    @DisplayName("Bảng Tài liệu đang chờ duyệt lọc đúng trạng thái, giới hạn 10, xếp gửi lâu nhất trước và link tới trang duyệt")
    @SuppressWarnings("unchecked")
    void pendingReviewTableFiltersLimitsOrdersOldestFirstAndLinksToReviewPage() throws Exception {
        approvalHistoryRepository.deleteAll();
        documentRepository.deleteAll();
        entityManager.flush();

        User admin = saveUser("dash-pending-admin@example.test", "Quản trị duyệt", RoleName.ADMIN);
        User submitter = saveUser("dash-pending-submitter@example.test", "Nguyễn Văn Nộp", RoleName.SUBMITTER);
        Category category = saveCategory("Danh mục chờ duyệt");

        LocalDateTime base = LocalDateTime.of(2026, 10, 1, 8, 0);
        Document[] pendingDocs = new Document[12];
        DocumentStatus[] cycle = {
                DocumentStatus.SUBMITTED,
                DocumentStatus.RESUBMITTED,
                DocumentStatus.UNDER_REVIEW
        };
        for (int i = 0; i < 12; i++) {
            pendingDocs[i] = saveDocument(
                    "Pending Doc #" + String.format("%02d", i + 1),
                    cycle[i % cycle.length],
                    submitter,
                    category,
                    base.plusHours(i),
                    null,
                    0,
                    0
            );
        }
        Document excludedDraft = saveDocument("Excluded Draft", DocumentStatus.DRAFT, submitter, category, base.minusDays(5), null, 0, 0);
        Document excludedApproved = saveDocument("Excluded Approved", DocumentStatus.APPROVED, submitter, category, base.minusDays(4), null, 0, 0);
        Document excludedPublished = saveDocument("Excluded Published", DocumentStatus.PUBLISHED, submitter, category, base.minusDays(3), base, 10, 5);
        entityManager.flush();

        MvcResult result = mockMvc.perform(get("/admin/dashboard").with(user(CustomUserPrincipal.from(admin))))
                .andExpect(status().isOk())
                .andReturn();

        String pendingSection = extractSection(result.getResponse().getContentAsString(), "pending-review");
        assertTrue(pendingSection.contains("/reviews/" + pendingDocs[0].getId()));
        assertFalse(pendingSection.contains(excludedDraft.getTitle()));
        assertFalse(pendingSection.contains(excludedApproved.getTitle()));
        assertFalse(pendingSection.contains(excludedPublished.getTitle()));

        List<AdminPendingDocumentRow> rows = (List<AdminPendingDocumentRow>) result.getModelAndView()
                .getModel().get("pendingReviewDocuments");
        assertEquals(10, rows.size());
        assertEquals(pendingDocs[0].getId(), rows.get(0).id());
        assertEquals(pendingDocs[9].getId(), rows.get(9).id());
        assertTrue(rows.stream().noneMatch(r -> r.id().equals(pendingDocs[10].getId()) || r.id().equals(pendingDocs[11].getId())));
        assertTrue(rows.stream().noneMatch(r -> r.id().equals(excludedPublished.getId())));

        mockMvc.perform(get("/reviews/{id}", pendingDocs[0].getId()).with(user(CustomUserPrincipal.from(admin))))
                .andExpect(status().isOk())
                .andExpect(view().name("reviews/detail"));
    }

    @Test
    @DisplayName("Bảng Tài liệu có lượt tải cao nhất chỉ lấy PUBLISHED, giới hạn 10, sắp xếp theo lượt tải rồi lượt xem và link tới chi tiết công khai")
    @SuppressWarnings("unchecked")
    void topDownloadedTableShowsTop10PublishedSortedByDownloadsThenViewsAndLinksToPublicDetail() throws Exception {
        approvalHistoryRepository.deleteAll();
        documentRepository.deleteAll();
        entityManager.flush();

        User admin = saveUser("dash-top-admin@example.test", "Quản trị lượt tải", RoleName.ADMIN);
        User submitter = saveUser("dash-top-submitter@example.test", "Tác giả công bố", RoleName.SUBMITTER);
        Category category = saveCategory("Khoa học dữ liệu");

        LocalDateTime publishedBase = LocalDateTime.of(2026, 9, 10, 9, 0);
        Document tiedHigherViews = saveDocument("Top Tied Higher Views", DocumentStatus.PUBLISHED, submitter, category, publishedBase, publishedBase.plusDays(1), 500, 100);
        Document tiedLowerViews = saveDocument("Top Tied Lower Views", DocumentStatus.PUBLISHED, submitter, category, publishedBase, publishedBase.plusDays(2), 120, 100);
        Document topFirst = saveDocument("Top #1 Most Downloaded", DocumentStatus.PUBLISHED, submitter, category, publishedBase, publishedBase.plusDays(3), 50, 250);
        for (int i = 0; i < 9; i++) {
            saveDocument("Published Filler #" + i, DocumentStatus.PUBLISHED, submitter, category, publishedBase, publishedBase.plusDays(i), 10 + i, 10 + i);
        }
        Document unpublishedHighDownloads = saveDocument("Draft With Huge Downloads", DocumentStatus.DRAFT, submitter, category, publishedBase, null, 9999, 9999);
        entityManager.flush();

        MvcResult result = mockMvc.perform(get("/admin/dashboard").with(user(CustomUserPrincipal.from(admin))))
                .andExpect(status().isOk())
                .andReturn();

        String topSection = extractSection(result.getResponse().getContentAsString(), "top-downloaded");
        assertTrue(topSection.contains("/repository/" + topFirst.getId()));
        assertTrue(topSection.contains("#1"));
        assertTrue(topSection.contains("#10"));
        assertFalse(topSection.contains(unpublishedHighDownloads.getTitle()));

        List<AdminTopDownloadedDocumentRow> rows = (List<AdminTopDownloadedDocumentRow>) result.getModelAndView()
                .getModel().get("topDownloadedDocuments");
        assertEquals(10, rows.size());
        assertEquals(topFirst.getId(), rows.get(0).id());
        assertEquals(tiedHigherViews.getId(), rows.get(1).id());
        assertEquals(tiedLowerViews.getId(), rows.get(2).id());

        mockMvc.perform(get("/repository/{id}", topFirst.getId()).with(user(CustomUserPrincipal.from(admin))))
                .andExpect(status().isOk())
                .andExpect(view().name("public/document-detail"));
    }

    @Test
    @DisplayName("Bảng Tài liệu cần chỉnh sửa hoặc bị từ chối hiển thị badge vàng/đỏ, người xử lý gần nhất, sắp xếp updatedAt giảm dần và link chi tiết hoạt động")
    @SuppressWarnings("unchecked")
    void attentionDocumentsTableShowsRevisionAndRejectedWithBadgesLatestHandlerAndWorkingDetailLinks() throws Exception {
        approvalHistoryRepository.deleteAll();
        documentRepository.deleteAll();
        entityManager.flush();

        User admin = saveUser("dash-att-admin@example.test", "Quản trị kiểm duyệt", RoleName.ADMIN);
        User submitter = saveUser("dash-att-submitter@example.test", "Tác giả cần sửa", RoleName.SUBMITTER);
        User reviewerOld = saveUser("dash-att-rev1@example.test", "Giảng viên Cũ", RoleName.REVIEWER);
        User reviewerLatest = saveUser("dash-att-rev2@example.test", "Giảng viên Mới Nhất", RoleName.REVIEWER);
        Category category = saveCategory("Toán ứng dụng");

        Document revisionDoc = saveDocument("Tài liệu cần chỉnh sửa A", DocumentStatus.REVISION_REQUIRED, submitter, category, LocalDateTime.now().minusDays(2), null, 0, 0);
        Document rejectedDoc = saveDocument("Tài liệu bị từ chối B", DocumentStatus.REJECTED, submitter, category, LocalDateTime.now().minusDays(3), null, 0, 0);
        Document noHandlerDoc = saveDocument("Tài liệu chưa ghi nhận người xử lý", DocumentStatus.REVISION_REQUIRED, submitter, category, LocalDateTime.now().minusDays(4), null, 0, 0);
        Document submittedDoc = saveDocument("Tài liệu đang chờ không thuộc bảng 4", DocumentStatus.SUBMITTED, submitter, category, LocalDateTime.now(), null, 0, 0);

        saveHistory(revisionDoc, reviewerOld, ReviewAction.REVISION_REQUESTED, DocumentStatus.SUBMITTED, DocumentStatus.REVISION_REQUIRED);
        saveHistory(revisionDoc, reviewerLatest, ReviewAction.REVISION_REQUESTED, DocumentStatus.RESUBMITTED, DocumentStatus.REVISION_REQUIRED);
        saveHistory(rejectedDoc, reviewerOld, ReviewAction.REJECTED, DocumentStatus.UNDER_REVIEW, DocumentStatus.REJECTED);
        entityManager.flush();

        // Đặt updated_at rõ ràng để kiểm chứng thứ tự updatedAt giảm dần.
        setUpdatedAt(noHandlerDoc.getId(), LocalDateTime.of(2026, 11, 1, 8, 0));
        setUpdatedAt(rejectedDoc.getId(), LocalDateTime.of(2026, 11, 5, 10, 0));
        setUpdatedAt(revisionDoc.getId(), LocalDateTime.of(2026, 11, 10, 14, 30));
        entityManager.clear();

        MvcResult result = mockMvc.perform(get("/admin/dashboard").with(user(CustomUserPrincipal.from(admin))))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("status-pill status-revision_required")))
                .andExpect(content().string(containsString("status-pill status-rejected")))
                .andExpect(content().string(containsString("Giảng viên Mới Nhất")))
                .andExpect(content().string(containsString("Chưa ghi nhận")))
                .andExpect(content().string(containsString("/documents/" + revisionDoc.getId())))
                .andExpect(content().string(containsString("/documents/" + rejectedDoc.getId())))
                .andReturn();

        List<AdminAttentionDocumentRow> rows = (List<AdminAttentionDocumentRow>) result.getModelAndView()
                .getModel().get("attentionDocuments");
        assertEquals(3, rows.size());
        assertEquals(revisionDoc.getId(), rows.get(0).id());
        assertEquals("Giảng viên Mới Nhất", rows.get(0).displayHandler());
        assertEquals(rejectedDoc.getId(), rows.get(1).id());
        assertEquals("Giảng viên Cũ", rows.get(1).displayHandler());
        assertEquals(noHandlerDoc.getId(), rows.get(2).id());
        assertEquals("Chưa ghi nhận", rows.get(2).displayHandler());
        assertTrue(rows.stream().noneMatch(r -> r.id().equals(submittedDoc.getId())));

        mockMvc.perform(get("/documents/{id}", revisionDoc.getId()).with(user(CustomUserPrincipal.from(admin))))
                .andExpect(status().isOk())
                .andExpect(view().name("documents/detail"));
        mockMvc.perform(get("/documents/{id}", rejectedDoc.getId()).with(user(CustomUserPrincipal.from(admin))))
                .andExpect(status().isOk())
                .andExpect(view().name("documents/detail"));
    }

    @Test
    @DisplayName("Bảng Hoạt động quản trị gần đây giới hạn 10 bản ghi mới nhất và ẩn mật khẩu, token, nội dung riêng tư, đường dẫn nội bộ")
    @SuppressWarnings("unchecked")
    void recentAuditLogsTableLimitsTo10NewestAndRedactsSensitiveInformation() throws Exception {
        auditLogRepository.deleteAll();
        entityManager.flush();

        User admin = saveUser("dash-audit-admin@example.test", "Quản trị nhật ký", RoleName.ADMIN);
        LocalDateTime base = LocalDateTime.of(2026, 11, 15, 9, 0);

        for (int i = 0; i < 8; i++) {
            saveAuditLog(admin, AuditAction.CATEGORY_UPDATED, AuditTargetType.CATEGORY, (long) (i + 1),
                    "Danh mục #" + i, AuditResult.SUCCESS, base.plusMinutes(i));
        }
        saveAuditLog(admin, AuditAction.USER_UPDATED, AuditTargetType.USER, 91L,
                "password=MySecretPass999 token=tok_secret_12345", AuditResult.SUCCESS, base.plusMinutes(20));
        saveAuditLog(admin, AuditAction.DOCUMENT_UPDATED, AuditTargetType.DOCUMENT, 92L,
                "Bearer eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTYifQ.signature987654", AuditResult.SUCCESS, base.plusMinutes(21));
        saveAuditLog(admin, AuditAction.DOCUMENT_UPLOADED, AuditTargetType.DOCUMENT, 93L,
                "C:\\Users\\admin\\EduRepo\\.env và /var/lib/edurepo/private.key", AuditResult.FAILURE, base.plusMinutes(22));
        saveAuditLog(admin, AuditAction.ASSISTANT_FEEDBACK_SUBMITTED, AuditTargetType.ASSISTANT_MESSAGE, 94L,
                "Nội dung hội thoại riêng tư tuyệt mật của sinh viên", AuditResult.SUCCESS, base.plusMinutes(23));
        entityManager.flush();

        MvcResult result = mockMvc.perform(get("/admin/dashboard").with(user(CustomUserPrincipal.from(admin))))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("MySecretPass999"))))
                .andExpect(content().string(not(containsString("tok_secret_12345"))))
                .andExpect(content().string(not(containsString("eyJhbGciOiJIUzI1NiJ9"))))
                .andExpect(content().string(not(containsString("C:\\Users\\admin\\EduRepo\\.env"))))
                .andExpect(content().string(not(containsString("/var/lib/edurepo/private.key"))))
                .andExpect(content().string(not(containsString("Nội dung hội thoại riêng tư tuyệt mật"))))
                .andReturn();

        List<AdminRecentAuditRow> rows = (List<AdminRecentAuditRow>) result.getModelAndView()
                .getModel().get("recentAuditLogs");
        assertEquals(10, rows.size());
        assertEquals(94L, rows.get(0).targetId());
        assertEquals(93L, rows.get(1).targetId());
        assertEquals(92L, rows.get(2).targetId());
        assertEquals(91L, rows.get(3).targetId());
        assertFalse(rows.stream().anyMatch(r -> "Danh mục #0".equals(r.targetName())));
    }

    @Test
    @DisplayName("Chỉ tài khoản ADMIN được truy cập Admin Dashboard và truy vấn audit log dashboard")
    void adminDashboardAndAuditServiceEnforceAdminRole() throws Exception {
        User regularUser = saveUser("dash-sec-user@example.test", "Người dùng", RoleName.USER);
        User submitter = saveUser("dash-sec-sub@example.test", "Người nộp", RoleName.SUBMITTER);
        User reviewer = saveUser("dash-sec-rev@example.test", "Kiểm duyệt viên", RoleName.REVIEWER);

        mockMvc.perform(get("/admin/dashboard"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login"));
        mockMvc.perform(get("/admin/dashboard").with(user(CustomUserPrincipal.from(regularUser))))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/admin/dashboard").with(user(CustomUserPrincipal.from(submitter))))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/admin/dashboard").with(user(CustomUserPrincipal.from(reviewer))))
                .andExpect(status().isForbidden());

        CustomUserPrincipal reviewerPrincipal = CustomUserPrincipal.from(reviewer);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(reviewerPrincipal, null, reviewerPrincipal.getAuthorities()));
        try {
            assertThrows(AccessDeniedException.class, () -> auditLogService.findRecentForDashboard(10));
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    @DisplayName("Admin Dashboard không phát sinh N+1 query khi tải dữ liệu các bảng")
    void adminDashboardAvoidsNPlusOneQueries() throws Exception {
        approvalHistoryRepository.deleteAll();
        documentRepository.deleteAll();
        auditLogRepository.deleteAll();
        entityManager.flush();

        User admin = saveUser("dash-perf-admin@example.test", "Quản trị hiệu năng", RoleName.ADMIN);
        User submitter = saveUser("dash-perf-sub@example.test", "Tác giả hiệu năng", RoleName.SUBMITTER);
        User reviewer = saveUser("dash-perf-rev@example.test", "Kiểm duyệt hiệu năng", RoleName.REVIEWER);
        Category category = saveCategory("Danh mục hiệu năng");

        LocalDateTime now = LocalDateTime.now();
        for (int i = 0; i < 12; i++) {
            saveDocument("Perf Pending " + i, DocumentStatus.SUBMITTED, submitter, category, now.minusHours(20 - i), null, 0, 0);
            saveDocument("Perf Published " + i, DocumentStatus.PUBLISHED, submitter, category, now.minusDays(5), now.minusDays(1), 20 + i, 10 + i);
            Document attention = saveDocument("Perf Attention " + i,
                    i % 2 == 0 ? DocumentStatus.REVISION_REQUIRED : DocumentStatus.REJECTED,
                    submitter, category, now.minusDays(3), null, 0, 0);
            saveHistory(attention, reviewer,
                    i % 2 == 0 ? ReviewAction.REVISION_REQUESTED : ReviewAction.REJECTED,
                    DocumentStatus.SUBMITTED, attention.getStatus());
            saveAuditLog(admin, AuditAction.DOCUMENT_UPDATED, AuditTargetType.DOCUMENT, attention.getId(),
                    "Audit perf " + i, AuditResult.SUCCESS, now.minusMinutes(i));
        }
        entityManager.flush();
        entityManager.clear();

        Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        statistics.clear();

        mockMvc.perform(get("/admin/dashboard").with(user(CustomUserPrincipal.from(admin))))
                .andExpect(status().isOk());

        long executedStatements = statistics.getPrepareStatementCount();
        // Với 36 tài liệu + 12 lịch sử duyệt + 12 audit log, nếu có N+1 sẽ vượt > 60 câu truy vấn.
        // Dùng projection DTO + batch handler giữ tổng số câu SQL ở mức hằng số (~20-25 gồm cả AccountSessionFilter và audit record).
        assertTrue(executedStatements <= 30,
                "Expected constant bounded SQL queries without N+1, but got " + executedStatements);
    }

    @Test
    @DisplayName("API /admin/dashboard/metrics lọc chính xác 7 KPI theo Tất cả, Ngày, Tuần, Tháng, Năm và bảo vệ quyền ADMIN")
    void dashboardMetricsFiltersByDayWeekMonthYearAndAll() throws Exception {
        approvalHistoryRepository.deleteAll();
        documentRepository.deleteAll();
        auditLogRepository.deleteAll();
        entityManager.flush();

        User admin = saveUser("dash-kpi-admin@example.test", "Quản trị KPI", RoleName.ADMIN);
        User submitter = saveUser("dash-kpi-sub@example.test", "Tác giả KPI", RoleName.SUBMITTER);
        User regularUser = saveUser("dash-kpi-user@example.test", "Người xem KPI", RoleName.USER);
        Category category = saveCategory("Danh mục KPI");

        java.time.ZonedDateTime vnNow = java.time.ZonedDateTime.now(java.time.ZoneId.of("Asia/Ho_Chi_Minh"));
        java.time.LocalDate todayVn = vnNow.toLocalDate();
        LocalDateTime nowLocal = LocalDateTime.now();

        Document docToday = saveDocument("Doc Today", DocumentStatus.PUBLISHED, submitter, category, nowLocal, nowLocal, 120, 45);
        Document docOld = saveDocument("Doc Last Year", DocumentStatus.PUBLISHED, submitter, category, nowLocal.minusYears(1), nowLocal.minusYears(1), 300, 90);
        jdbcTemplate.update("UPDATE documents SET created_at = ?, updated_at = ?, published_at = ? WHERE id = ?",
                Timestamp.valueOf(nowLocal.minusYears(1)),
                Timestamp.valueOf(nowLocal.minusYears(1)),
                Timestamp.valueOf(nowLocal.minusYears(1)),
                docOld.getId());

        Document pendingToday = saveDocument("Pending Today", DocumentStatus.SUBMITTED, submitter, category, nowLocal, null, 0, 0);
        Document rejectedToday = saveDocument("Rejected Today", DocumentStatus.REJECTED, submitter, category, nowLocal, null, 0, 0);

        jdbcTemplate.update(
                "INSERT INTO document_view_events(document_id, user_id, actor_fingerprint, occurred_at) VALUES (?, ?, ?, ?)",
                docToday.getId(), regularUser.getId(), "fp-view-today", Timestamp.valueOf(nowLocal));
        jdbcTemplate.update(
                "INSERT INTO document_view_events(document_id, user_id, actor_fingerprint, occurred_at) VALUES (?, ?, ?, ?)",
                docOld.getId(), regularUser.getId(), "fp-view-old", Timestamp.valueOf(nowLocal.minusYears(1)));
        jdbcTemplate.update(
                "INSERT INTO document_download_events(document_id, user_id, actor_fingerprint, occurred_at) VALUES (?, ?, ?, ?)",
                docToday.getId(), regularUser.getId(), "fp-dl-today", Timestamp.valueOf(nowLocal));
        entityManager.flush();

        // Chặn quyền USER thường
        mockMvc.perform(get("/admin/dashboard/metrics").param("period", "DAY")
                        .with(user(CustomUserPrincipal.from(regularUser))))
                .andExpect(status().isForbidden());

        // DAY: chỉ đếm sự kiện & tài liệu hôm nay
        MvcResult dayRes = mockMvc.perform(get("/admin/dashboard/metrics").param("period", "DAY")
                        .with(user(CustomUserPrincipal.from(admin))))
                .andExpect(status().isOk())
                .andReturn();
        var dayJson = new tools.jackson.databind.ObjectMapper().readTree(dayRes.getResponse().getContentAsString());
        assertEquals("DAY", dayJson.path("period").asString());
        assertEquals(3L, dayJson.path("documentCount").asLong());
        assertEquals(1L, dayJson.path("pendingCount").asLong());
        assertEquals(1L, dayJson.path("publishedCount").asLong());
        assertEquals(1L, dayJson.path("rejectedCount").asLong());
        assertEquals(1L, dayJson.path("totalViews").asLong());
        assertEquals(1L, dayJson.path("totalDownloads").asLong());
        assertTrue(dayJson.path("userCount").asLong() >= 1L);

        // WEEK, MONTH, YEAR trả về HTTP 200 & đơn điệu >= DAY (khi tuần nằm trong năm hiện tại)
        for (String p : List.of("WEEK", "MONTH", "YEAR")) {
            MvcResult res = mockMvc.perform(get("/admin/dashboard/metrics").param("period", p)
                            .with(user(CustomUserPrincipal.from(admin))))
                    .andExpect(status().isOk())
                    .andReturn();
            var node = new tools.jackson.databind.ObjectMapper().readTree(res.getResponse().getContentAsString());
            assertEquals(p, node.path("period").asString());
            assertTrue(node.path("totalViews").asLong() >= 1L);
            assertTrue(node.path("totalDownloads").asLong() >= 1L);
        }

        // ALL: lấy tổng lũy kế bao gồm docOld (4 tài liệu, 2 published, 420 views, 135 downloads)
        MvcResult allRes = mockMvc.perform(get("/admin/dashboard/metrics").param("period", "ALL")
                        .with(user(CustomUserPrincipal.from(admin))))
                .andExpect(status().isOk())
                .andReturn();
        var allJson = new tools.jackson.databind.ObjectMapper().readTree(allRes.getResponse().getContentAsString());
        assertEquals("ALL", allJson.path("period").asString());
        assertEquals(4L, allJson.path("documentCount").asLong());
        assertEquals(2L, allJson.path("publishedCount").asLong());
        assertEquals(420L, allJson.path("totalViews").asLong());
        assertEquals(135L, allJson.path("totalDownloads").asLong());
        assertEquals(6, allJson.path("monthlyTrend").size());
        assertTrue(allJson.path("monthlyTrend").get(5).path("views").asLong() >= 1L);
        assertTrue(allJson.path("monthlyTrend").get(5).path("downloads").asLong() >= 1L);
        assertTrue(allJson.has("totalReviews"));
        assertTrue(allJson.has("averageRating"));

        // Tham số không hợp lệ -> 400 Bad Request
        mockMvc.perform(get("/admin/dashboard/metrics").param("period", "INVALID_RANGE")
                        .with(user(CustomUserPrincipal.from(admin))))
                .andExpect(status().isBadRequest());

        // HTML route hỗ trợ render các nút Ngày / Tuần / Tháng / Năm
        mockMvc.perform(get("/admin/dashboard").param("period", "DAY")
                        .with(user(CustomUserPrincipal.from(admin))))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("data-metrics-period=\"DAY\"")))
                .andExpect(content().string(containsString("Hôm nay (" + java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy").format(todayVn) + ")")));

        assertNotNull(pendingToday);
        assertNotNull(rejectedToday);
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

    private Document saveDocument(String title, DocumentStatus status, User creator, Category category,
                                  LocalDateTime submittedAt, LocalDateTime publishedAt,
                                  long viewCount, long downloadCount) {
        Document doc = new Document();
        doc.setTitle(title);
        doc.setDescription("Mô tả tài liệu " + title);
        doc.setAuthorName(creator.getFullName());
        doc.setFileName("sample.pdf");
        doc.setFilePath("sample-" + UUID.randomUUID() + ".pdf");
        doc.setFileType("application/pdf");
        doc.setFileSize(1024L);
        doc.setStatus(status);
        doc.setCreatedBy(creator);
        doc.setCategory(category);
        doc.setSubmittedAt(submittedAt);
        doc.setPublishedAt(publishedAt);
        doc.setViewCount(viewCount);
        doc.setDownloadCount(downloadCount);
        return documentRepository.saveAndFlush(doc);
    }

    private void saveHistory(Document document, User reviewer, ReviewAction action,
                             DocumentStatus oldStatus, DocumentStatus newStatus) {
        ApprovalHistory history = new ApprovalHistory();
        history.setDocument(document);
        history.setReviewer(reviewer);
        history.setAction(action);
        history.setOldStatus(oldStatus);
        history.setNewStatus(newStatus);
        history.setComment("Ghi chú kiểm duyệt");
        approvalHistoryRepository.saveAndFlush(history);
    }

    private void saveAuditLog(User actor, AuditAction action, AuditTargetType targetType,
                              Long targetId, String targetName, AuditResult result,
                              LocalDateTime occurredAt) {
        AuditLog log = new AuditLog();
        log.setOccurredAt(occurredAt);
        log.setActorId(actor.getId());
        log.setActorName(actor.getFullName());
        log.setActorIdentifier(actor.getEmail());
        log.setActorRoles("ADMIN");
        log.setAction(action);
        log.setTargetType(targetType);
        log.setTargetId(targetId);
        log.setTargetName(targetName);
        log.setDescription("Mô tả audit");
        log.setResult(result);
        auditLogRepository.saveAndFlush(log);
    }

    private void setUpdatedAt(Long documentId, LocalDateTime updatedAt) {
        jdbcTemplate.update("UPDATE documents SET updated_at = ? WHERE id = ?",
                Timestamp.valueOf(updatedAt), documentId);
    }

    private String extractSection(String html, String tableKey) {
        String marker = "data-dashboard-table=\"" + tableKey + "\"";
        int start = html.indexOf(marker);
        assertTrue(start >= 0, "Missing section " + tableKey);
        int end = html.indexOf("</section>", start);
        assertTrue(end > start, "Unclosed section " + tableKey);
        return html.substring(start, end);
    }
}
