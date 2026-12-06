package com.hieu.edurepo.controller;

import com.hieu.edurepo.entity.AuditLog;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.Role;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.AuditAction;
import com.hieu.edurepo.enums.AuditResult;
import com.hieu.edurepo.enums.AuditTargetType;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.repository.AuditLogRepository;
import com.hieu.edurepo.repository.CategoryRepository;
import com.hieu.edurepo.repository.DepartmentRepository;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.FacultyRepository;
import com.hieu.edurepo.repository.RoleRepository;
import com.hieu.edurepo.repository.UserRepository;
import com.hieu.edurepo.security.CustomUserPrincipal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.Page;
import org.springframework.test.context.transaction.AfterTransaction;
import org.springframework.test.context.transaction.BeforeTransaction;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

/**
 * Kiểm thử tích hợp hệ thống nhật ký kiểm toán bảo mật (Audit Log Integration Test Suite).
 * <p>
 * Đảm bảo:
 * <ul>
 *   <li>Phân quyền quản trị: Chỉ Quản trị viên (ADMIN) mới có quyền tra cứu và xem chi tiết nhật ký kiểm toán; người dùng thông thường bị chặn (403 Forbidden).</li>
 *   <li>Tự động ghi nhận nhật ký (Auditing Pipeline) cho toàn bộ vòng đời tài liệu: Tải lên (Upload), Nộp bài (Submit), Phê duyệt (Approve), Từ chối (Reject), Tải xuống (Download).</li>
 *   <li>Ghi nhận hoạt động tương tác cá nhân: Thêm và gỡ bỏ Bookmark, xem trang chủ công khai (Guest Auditing).</li>
 *   <li>Bộ lọc truy vấn đa tiêu chí: Lọc chính xác nhật ký theo Hành động (Action), Tác nhân (Actor), Vai trò (Role), và Khoảng thời gian (Date Range).</li>
 * </ul>
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AuditLogIntegrationTest {

    @Autowired MockMvc mockMvc;
    @Autowired AuditLogRepository auditLogs;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired DocumentRepository documents;
    @Autowired CategoryRepository categories;
    @Autowired FacultyRepository faculties;
    @Autowired DepartmentRepository departments;
    @Autowired com.hieu.edurepo.service.FileStorageService files;

    @BeforeTransaction
    @AfterTransaction
    void clearCommittedAuditLogs() {
        auditLogs.deleteAll();
    }

    /**
     * Kiểm thử: Quản trị viên xem được trang danh sách và chi tiết audit log; người dùng thường bị từ chối 403.
     * <ul>
     *   <li><b>Given:</b> Bản ghi nhật ký kiểm toán chi tiết tồn tại trong cơ sở dữ liệu.</li>
     *   <li><b>When:</b> Tài khoản ADMIN và USER lần lượt truy cập các đường dẫn /admin/audit-logs và /admin/audit-logs/{id}.</li>
     *   <li><b>Then:</b> Admin truy cập thành công với HTTP 200 view admin/audit-logs và admin/audit-log-detail; USER bị Spring Security chặn 403 Forbidden.</li>
     * </ul>
     */
    // Test Case: IT76
    @Test
    @DisplayName("Chỉ quản trị viên mới có quyền xem trang danh sách và chi tiết nhật ký kiểm toán")
    void adminCanViewAuditPageAndRegularUserCannot() throws Exception {
        User admin = saveUser("audit-admin@example.test", RoleName.ADMIN);
        User user = saveUser("audit-user@example.test", RoleName.USER);
        AuditLog detailLog = saveLog(admin, AuditAction.LOGIN_SUCCESS, "Đăng nhập kiểm thử", LocalDateTime.now());

        mockMvc.perform(get("/admin/audit-logs").with(user(CustomUserPrincipal.from(admin))))
                .andExpect(status().isOk()).andExpect(view().name("admin/audit-logs"));
        mockMvc.perform(get("/admin/audit-logs").with(user(CustomUserPrincipal.from(user))))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/admin/audit-logs/{id}", detailLog.getId())
                        .with(user(CustomUserPrincipal.from(admin))))
                .andExpect(status().isOk()).andExpect(view().name("admin/audit-log-detail"));
    }

    /**
     * Kiểm thử: Tác giả nộp tài liệu phê duyệt tự động sinh bản ghi nhật ký DOCUMENT_SUBMITTED.
     * <ul>
     *   <li><b>Given:</b> Tài liệu ở trạng thái bản nháp DRAFT thuộc về tác giả đã xác thực.</li>
     *   <li><b>When:</b> Tác giả gửi yêu cầu nộp tài liệu qua POST "/documents/{id}/submit".</li>
     *   <li><b>Then:</b> Bản ghi AuditLog được tạo với hành động DOCUMENT_SUBMITTED, targetId là id tài liệu và kết quả SUCCESS.</li>
     * </ul>
     */
    // Test Case: IT04
    @Test
    @DisplayName("Nộp tài liệu kiểm duyệt tự động sinh bản ghi nhật ký DOCUMENT_SUBMITTED")
    void submittingDocumentCreatesAuditLog() throws Exception {
        User submitter = saveUser("audit-submitter@example.test", RoleName.SUBMITTER);
        Document document = saveDocument("Tài liệu cần gửi", DocumentStatus.DRAFT, submitter);

        mockMvc.perform(post("/documents/{id}/submit", document.getId())
                        .with(user(CustomUserPrincipal.from(submitter))).with(csrf()))
                .andExpect(status().is3xxRedirection());

        var log = auditLogs.findTopByActionOrderByOccurredAtDescIdDesc(AuditAction.DOCUMENT_SUBMITTED).orElseThrow();
        assertEquals(document.getId(), log.getTargetId());
        assertEquals(submitter.getId(), log.getActorId());
        assertEquals(AuditResult.SUCCESS, log.getResult());
    }

    /**
     * Kiểm thử: Toàn bộ chuỗi thao tác Tải lên, Nộp bài và Tải xuống đều được lưu vết kiểm toán kiên cố.
     * <ul>
     *   <li><b>Given:</b> Tác giả thực hiện tải lên tệp PDF mới kèm thông tin khoa bộ môn và danh mục.</li>
     *   <li><b>When:</b> Gửi yêu cầu multipart upload/submit, sau đó tài liệu được công bố và tác giả tải xuống tệp.</li>
     *   <li><b>Then:</b> Sinh đầy đủ 3 bản ghi audit: DOCUMENT_UPLOADED, DOCUMENT_SUBMITTED, và DOCUMENT_DOWNLOADED tương ứng với ID tài liệu.</li>
     * </ul>
     */
    // Test Case: IT04
    @Test
    @DisplayName("Toàn bộ chuỗi hành động Tải lên, Nộp bài và Tải xuống đều được lưu vết kiểm toán")
    void uploadSubmitAndDownloadArePersistedAsAuditLogs() throws Exception {
        User submitter = saveUser("audit-file-flow@example.test", RoleName.SUBMITTER);
        var category = new com.hieu.edurepo.entity.Category();
        category.setName("Audit category " + java.util.UUID.randomUUID());
        category.setActive(true);
        category = categories.saveAndFlush(category);
        var faculty = new com.hieu.edurepo.entity.Faculty();
        faculty.setName("Audit faculty " + java.util.UUID.randomUUID());
        faculty.setActive(true);
        faculty = faculties.saveAndFlush(faculty);
        var department = new com.hieu.edurepo.entity.Department();
        department.setName("Audit department " + java.util.UUID.randomUUID());
        department.setFaculty(faculty);
        department.setActive(true);
        department = departments.saveAndFlush(department);
        String title = "Tài liệu audit " + java.util.UUID.randomUUID();
        MockMultipartFile file = new MockMultipartFile("file", "audit-flow.pdf", "application/pdf",
                "%PDF-1.4\nAudit integration".getBytes(java.nio.charset.StandardCharsets.US_ASCII));

        mockMvc.perform(multipart("/documents").file(file)
                        .param("title", title).param("description", "Kiểm tra lưu audit xuống database")
                        .param("categoryId", category.getId().toString())
                        .param("facultyId", faculty.getId().toString())
                        .param("departmentId", department.getId().toString())
                        .param("learningResourceType", "OTHER").param("educationLevel", "ALL_LEVELS")
                        .param("intent", "submit")
                        .with(user(CustomUserPrincipal.from(submitter))).with(csrf()))
                .andExpect(status().is3xxRedirection());

        Document document = documents.findAll().stream().filter(item -> title.equals(item.getTitle())).findFirst().orElseThrow();
        try {
            assertEquals(document.getId(), auditLogs.findTopByActionOrderByOccurredAtDescIdDesc(AuditAction.DOCUMENT_UPLOADED)
                    .orElseThrow().getTargetId());
            assertEquals(document.getId(), auditLogs.findTopByActionOrderByOccurredAtDescIdDesc(AuditAction.DOCUMENT_SUBMITTED)
                    .orElseThrow().getTargetId());

            document.setStatus(DocumentStatus.PUBLISHED);
            documents.saveAndFlush(document);
            mockMvc.perform(get("/download/{id}", document.getId())
                            .with(user(CustomUserPrincipal.from(submitter))))
                    .andExpect(status().isOk());
            assertEquals(document.getId(), auditLogs.findTopByActionOrderByOccurredAtDescIdDesc(AuditAction.DOCUMENT_DOWNLOADED)
                    .orElseThrow().getTargetId());
        } finally {
            if (document.getFilePath() != null) files.delete(document.getFilePath());
        }
    }

    /**
     * Kiểm thử: Thao tác duyệt bài (Approved) hoặc từ chối (Rejected) của kiểm duyệt viên sinh audit log tương ứng.
     * <ul>
     *   <li><b>Given:</b> Hai tài liệu nộp chờ duyệt và kiểm duyệt viên (REVIEWER) đăng nhập.</li>
     *   <li><b>When:</b> Kiểm duyệt viên xem danh sách chờ, xem chi tiết và thực hiện quyết định phê duyệt tài liệu 1, từ chối tài liệu 2.</li>
     *   <li><b>Then:</b> Sinh đầy đủ các bản ghi kiểm toán: REVIEW_QUEUE_VIEWED, REVIEW_DOCUMENT_VIEWED, DOCUMENT_APPROVED, và DOCUMENT_REJECTED.</li>
     * </ul>
     */
    // Test Case: IT04
    @Test
    @DisplayName("Thao tác phê duyệt và từ chối tài liệu của kiểm duyệt viên được ghi log đầy đủ")
    void reviewerApprovalAndRejectionCreateAuditLogs() throws Exception {
        User submitter = saveUser("audit-review-owner@example.test", RoleName.SUBMITTER);
        User reviewer = saveUser("audit-reviewer@example.test", RoleName.REVIEWER);
        Document approved = saveDocument("Tài liệu được duyệt", DocumentStatus.SUBMITTED, submitter);
        Document rejected = saveDocument("Tài liệu bị từ chối", DocumentStatus.SUBMITTED, submitter);

        mockMvc.perform(get("/reviews/pending").with(user(CustomUserPrincipal.from(reviewer))))
                .andExpect(status().isOk());
        mockMvc.perform(get("/reviews/{id}", approved.getId()).with(user(CustomUserPrincipal.from(reviewer))))
                .andExpect(status().isOk());

        review(approved, reviewer, "APPROVED");
        review(rejected, reviewer, "REJECTED");

        assertEquals(approved.getId(), auditLogs.findTopByActionOrderByOccurredAtDescIdDesc(AuditAction.DOCUMENT_APPROVED)
                .orElseThrow().getTargetId());
        assertEquals(rejected.getId(), auditLogs.findTopByActionOrderByOccurredAtDescIdDesc(AuditAction.DOCUMENT_REJECTED)
                .orElseThrow().getTargetId());
        assertTrue(auditLogs.findTopByActionOrderByOccurredAtDescIdDesc(AuditAction.REVIEW_QUEUE_VIEWED).isPresent());
        assertEquals(approved.getTitle(), auditLogs.findTopByActionOrderByOccurredAtDescIdDesc(AuditAction.REVIEW_DOCUMENT_VIEWED)
                .orElseThrow().getTargetName());
    }

    /**
     * Kiểm thử: Lượt truy cập trang chủ của khách vãng lai được ghi nhận và hành vi trái phép bị chặn không sinh log thành công.
     * <ul>
     *   <li><b>Given:</b> Khách nặc danh truy cập trang chủ "/" và người dùng thường cố vào trang duyệt bài.</li>
     *   <li><b>When:</b> Gửi các yêu cầu tương ứng.</li>
     *   <li><b>Then:</b> Ghi nhận HOME_VIEWED với vai trò GUEST; yêu cầu trái phép bị chặn 403 không sinh bản ghi REVIEW_QUEUE_VIEWED.</li>
     * </ul>
     */
    // Test Case: IT04
    @Test
    @DisplayName("Lượt xem trang chủ của khách được ghi log và hành vi trái phép không sinh log thành công")
    void guestViewsAreLoggedButUnauthorizedReviewerActionIsNot() throws Exception {
        User regularUser = saveUser("audit-regular@example.test", RoleName.USER);

        mockMvc.perform(get("/")) .andExpect(status().isOk());

        AuditLog guestView = auditLogs.findTopByActionOrderByOccurredAtDescIdDesc(AuditAction.HOME_VIEWED).orElseThrow();
        assertEquals("GUEST", guestView.getActorRoles());
        assertEquals("Trang chủ", guestView.getTargetName());

        mockMvc.perform(get("/reviews/pending").with(user(CustomUserPrincipal.from(regularUser))))
                .andExpect(status().isForbidden());
        assertTrue(auditLogs.findTopByActionOrderByOccurredAtDescIdDesc(AuditAction.REVIEW_QUEUE_VIEWED).isEmpty());
    }

    /**
     * Kiểm thử: Thao tác đánh dấu và gỡ bỏ Bookmark tài liệu được lưu vết kiểm toán rõ ràng.
     * <ul>
     *   <li><b>Given:</b> Người dùng thực hiện lưu tài liệu vào danh sách yêu thích và sau đó bỏ lưu.</li>
     *   <li><b>When:</b> Gửi yêu cầu POST tới "/library/bookmarks/{id}".</li>
     *   <li><b>Then:</b> Sinh lần lượt các bản ghi BOOKMARK_SAVED và BOOKMARK_REMOVED gắn với targetId và tiêu đề của tài liệu.</li>
     * </ul>
     */
    // Test Case: IT04
    @Test
    @DisplayName("Thao tác đánh dấu và gỡ bỏ Bookmark được ghi nhật ký kèm thông tin tài liệu mục tiêu")
    void userBookmarkActionsAreLoggedWithDocumentTarget() throws Exception {
        User user = saveUser("audit-bookmark@example.test", RoleName.USER);
        Document document = saveDocument("Tài liệu bookmark", DocumentStatus.PUBLISHED, user);

        mockMvc.perform(post("/library/bookmarks/{id}", document.getId())
                        .with(user(CustomUserPrincipal.from(user))).with(csrf()))
                .andExpect(status().is3xxRedirection());
        AuditLog saved = auditLogs.findTopByActionOrderByOccurredAtDescIdDesc(AuditAction.BOOKMARK_SAVED).orElseThrow();
        assertEquals(document.getId(), saved.getTargetId());
        assertEquals(document.getTitle(), saved.getTargetName());

        mockMvc.perform(post("/library/bookmarks/{id}", document.getId())
                        .with(user(CustomUserPrincipal.from(user))).with(csrf()))
                .andExpect(status().is3xxRedirection());
        assertTrue(auditLogs.findTopByActionOrderByOccurredAtDescIdDesc(AuditAction.BOOKMARK_REMOVED).isPresent());
    }

    /**
     * Kiểm thử: Bộ lọc nhật ký kiểm toán lọc chính xác theo Hành động, Tác nhân và Khoảng thời gian.
     * <ul>
     *   <li><b>Given:</b> 3 bản ghi audit log khác nhau về hành động, người thực hiện và ngày tháng.</li>
     *   <li><b>When:</b> Quản trị viên truy vấn trang kiểm toán với bộ lọc DOCUMENT_CREATED, actorId của admin và khoảng ngày hôm nay.</li>
     *   <li><b>Then:</b> Trả về chính xác 1 bản ghi duy nhất khớp toàn bộ các tiêu chí lọc.</li>
     * </ul>
     */
    // Test Case: IT04
    @Test
    @DisplayName("Lọc nhật ký kiểm toán chính xác theo Hành động, Tác nhân và Khoảng thời gian")
    void filtersByActionActorAndDate() throws Exception {
        User admin = saveUser("audit-filter-admin@example.test", RoleName.ADMIN);
        saveLog(admin, AuditAction.DOCUMENT_CREATED, "Tạo tài liệu phù hợp", LocalDateTime.now());
        saveLog(admin, AuditAction.USER_UPDATED, "Bản ghi không phù hợp", LocalDateTime.now().minusDays(10));
        saveGuestLog(AuditAction.DOCUMENT_CREATED, "Tạo tài liệu không đúng vai trò", LocalDateTime.now());

        var result = mockMvc.perform(get("/admin/audit-logs")
                        .param("action", "DOCUMENT_CREATED")
                        .param("actorId", admin.getId().toString())
                        .param("actorRole", "ADMIN")
                        .param("fromDate", java.time.LocalDate.now().minusDays(1).toString())
                        .param("toDate", java.time.LocalDate.now().toString())
                        .with(user(CustomUserPrincipal.from(admin))))
                .andExpect(status().isOk()).andReturn();

        @SuppressWarnings("unchecked")
        Page<AuditLog> page = (Page<AuditLog>) Objects.requireNonNull(result.getModelAndView(),
                "Expected the audit-log request to render a model").getModel().get("logs");
        assertEquals(1, page.getTotalElements());
        assertEquals(AuditAction.DOCUMENT_CREATED, page.getContent().get(0).getAction());
        @SuppressWarnings("unchecked")
        var chart = (java.util.List<com.hieu.edurepo.dto.AuditActionCount>) result.getModelAndView()
                .getModel().get("actionCounts");
        assertEquals(1, chart.size());
        assertEquals("Tạo tài liệu", chart.get(0).label());
        assertEquals(1, chart.get(0).count());
    }

    @Test
    @DisplayName("Biểu đồ đếm toàn bộ kết quả dù bảng chỉ hiển thị 25 bản ghi mỗi trang")
    void actionChartCountsBeyondCurrentPage() throws Exception {
        User admin = saveUser("audit-chart-admin@example.test", RoleName.ADMIN);
        for (int i = 0; i < 30; i++) {
            saveLog(admin, AuditAction.DOCUMENT_CREATED, "Biểu đồ " + i, LocalDateTime.now());
        }

        var result = mockMvc.perform(get("/admin/audit-logs")
                        .param("action", "DOCUMENT_CREATED")
                        .with(user(CustomUserPrincipal.from(admin))))
                .andExpect(status().isOk())
                .andReturn();
        var model = result.getModelAndView().getModel();
        @SuppressWarnings("unchecked")
        Page<AuditLog> page = (Page<AuditLog>) model.get("logs");
        @SuppressWarnings("unchecked")
        var chart = (java.util.List<com.hieu.edurepo.dto.AuditActionCount>) model.get("actionCounts");
        assertEquals(25, page.getContent().size());
        assertEquals(30, page.getTotalElements());
        assertEquals(30, chart.get(0).count());
        assertTrue(result.getResponse().getContentAsString().contains("Hành động được ghi nhận nhiều nhất"));
        assertTrue(result.getResponse().getContentAsString().contains("data-audit-echarts"));
        assertTrue(result.getResponse().getContentAsString().contains("data-count=\"30\""));
    }

    @Test
    @DisplayName("Thẻ kết quả của biểu đồ dùng cùng bộ lọc với nhật ký")
    void actionChartOutcomeSummaryFollowsFilter() throws Exception {
        User admin = saveUser("audit-outcome-admin@example.test", RoleName.ADMIN);
        saveLog(admin, AuditAction.DOCUMENT_CREATED, "Thao tác thành công", LocalDateTime.now());
        AuditLog failure = saveLog(admin, AuditAction.DOCUMENT_CREATED, "Thao tác thất bại", LocalDateTime.now());
        failure.setResult(AuditResult.FAILURE);
        auditLogs.saveAndFlush(failure);

        var result = mockMvc.perform(get("/admin/audit-logs")
                        .param("actorId", admin.getId().toString())
                        .param("result", "FAILURE")
                        .with(user(CustomUserPrincipal.from(admin))))
                .andExpect(status().isOk())
                .andReturn();
        var summary = (com.hieu.edurepo.dto.AuditOutcomeSummary) result.getModelAndView()
                .getModel().get("auditOutcome");
        assertEquals(0, summary.successCount());
        assertEquals(1, summary.failureCount());
        assertTrue(result.getResponse().getContentAsString().contains("Kết quả thực thi"));
    }

    @Test
    @DisplayName("Thanh ngang xếp số lượt từ ít đến nhiều nhưng vẫn chỉ đúng hành động nổi bật")
    void actionChartSortsAscendingAndKeepsTopInsight() throws Exception {
        User admin = saveUser("audit-ascending-admin@example.test", RoleName.ADMIN);
        saveLog(admin, AuditAction.DOCUMENT_CREATED, "Một lượt", LocalDateTime.now());
        for (int i = 0; i < 2; i++) saveLog(admin, AuditAction.USER_UPDATED, "Hai lượt " + i, LocalDateTime.now());
        for (int i = 0; i < 3; i++) saveLog(admin, AuditAction.HOME_VIEWED, "Ba lượt " + i, LocalDateTime.now());

        var result = mockMvc.perform(get("/admin/audit-logs")
                        .param("actorId", admin.getId().toString())
                        .with(user(CustomUserPrincipal.from(admin))))
                .andExpect(status().isOk())
                .andReturn();
        var model = result.getModelAndView().getModel();
        @SuppressWarnings("unchecked")
        var rows = (java.util.List<com.hieu.edurepo.dto.AuditActionCount>) model.get("actionCounts");
        assertEquals(java.util.List.of(1L, 2L, 3L), rows.stream().map(com.hieu.edurepo.dto.AuditActionCount::count).toList());
        var top = (com.hieu.edurepo.dto.AuditActionCount) model.get("topAuditAction");
        assertEquals(AuditAction.HOME_VIEWED.getLabel(), top.label());
    }

    @Test
    @DisplayName("Analytics, latest và CSV chỉ Admin truy cập; CSV vô hiệu hóa công thức")
    void auditDashboardEndpointsAreAdminOnlyAndCsvIsSafe() throws Exception {
        User admin = saveUser("audit-export-admin@example.test", RoleName.ADMIN);
        User ordinary = saveUser("audit-export-user@example.test", RoleName.USER);
        AuditLog log = saveLog(admin, AuditAction.DOCUMENT_CREATED, "Kiểm tra xuất báo cáo", LocalDateTime.now());
        log.setActorName("=2+2");
        auditLogs.saveAndFlush(log);

        for (String path : java.util.List.of("/admin/audit-logs/analytics", "/admin/audit-logs/latest", "/admin/audit-logs/export.csv")) {
            mockMvc.perform(get(path).with(user(CustomUserPrincipal.from(ordinary))))
                    .andExpect(status().isForbidden());
        }
        var analytics = mockMvc.perform(get("/admin/audit-logs/analytics")
                        .param("action", "DOCUMENT_CREATED").with(user(CustomUserPrincipal.from(admin))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertTrue(analytics.contains("\"total\":1"));
        assertTrue(analytics.contains("\"count\":1"));
        var csv = mockMvc.perform(get("/admin/audit-logs/export.csv")
                        .param("action", "DOCUMENT_CREATED").with(user(CustomUserPrincipal.from(admin))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertTrue(csv.contains("\"'=2+2\""));
        mockMvc.perform(get("/admin/audit-logs").param("size", "999")
                        .with(user(CustomUserPrincipal.from(admin))))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("KPI, chuỗi thời gian, heatmap và nhóm chức năng cùng đếm một tập sự kiện")
    void dashboardAggregatesMatchFilteredAuditRows() throws Exception {
        User admin = saveUser("audit-metrics-admin@example.test", RoleName.ADMIN);
        saveLog(admin, AuditAction.DOCUMENT_CREATED, "Tạo tài liệu", LocalDateTime.now());
        AuditLog failure = saveLog(admin, AuditAction.DOCUMENT_UPDATED, "Cập nhật lỗi", LocalDateTime.now());
        failure.setResult(AuditResult.FAILURE);
        auditLogs.saveAndFlush(failure);
        saveLog(admin, AuditAction.LOGIN_FAILURE, "Đăng nhập lỗi", LocalDateTime.now());

        var result = mockMvc.perform(get("/admin/audit-logs")
                        .param("actorId", admin.getId().toString())
                        .with(user(CustomUserPrincipal.from(admin))))
                .andExpect(status().isOk()).andReturn();
        var snapshot = (com.hieu.edurepo.dto.AuditDashboardSnapshot) result.getModelAndView()
                .getModel().get("dashboard");
        assertEquals(3, snapshot.total());
        assertEquals(3, snapshot.actions().stream().mapToLong(com.hieu.edurepo.dto.AuditActionMetric::count).sum());
        assertEquals(3, snapshot.groups().stream().mapToLong(com.hieu.edurepo.dto.AuditGroupMetric::count).sum());
        assertEquals(3, snapshot.timeline().stream().mapToLong(com.hieu.edurepo.dto.AuditTimelinePoint::total).sum());
        assertEquals(3, snapshot.heatmap().stream().mapToLong(com.hieu.edurepo.dto.AuditHeatmapCell::count).sum());
        assertEquals(1, snapshot.loginFailures());
    }

    private void review(Document document, User reviewer, String action) throws Exception {
        mockMvc.perform(post("/reviews/{id}", document.getId()).param("action", action)
                        .param("comment", "Kiểm thử nhật kí").param("contentQualityScore", "4")
                        .param("teachingEffectivenessScore", "4").param("easeOfUseScore", "4")
                        .with(user(CustomUserPrincipal.from(reviewer))).with(csrf()))
                .andExpect(status().is3xxRedirection());
    }

    private AuditLog saveLog(User actor, AuditAction action, String description, LocalDateTime time) {
        AuditLog log = new AuditLog();
        log.setOccurredAt(time);
        log.setActorId(actor.getId());
        log.setActorName(actor.getFullName());
        log.setActorIdentifier(actor.getEmail());
        log.setActorRoles("ADMIN");
        log.setAction(action);
        log.setTargetType(AuditTargetType.SYSTEM);
        log.setDescription(description);
        log.setResult(AuditResult.SUCCESS);
        return auditLogs.saveAndFlush(log);
    }

    private AuditLog saveGuestLog(AuditAction action, String description, LocalDateTime time) {
        AuditLog log = new AuditLog();
        log.setOccurredAt(time);
        log.setActorName("Khách");
        log.setActorRoles("GUEST");
        log.setAction(action);
        log.setTargetType(AuditTargetType.SYSTEM);
        log.setDescription(description);
        log.setResult(AuditResult.SUCCESS);
        return auditLogs.saveAndFlush(log);
    }

    private Document saveDocument(String title, DocumentStatus status, User owner) {
        Document document = new Document();
        document.setTitle(title);
        document.setStatus(status);
        document.setCreatedBy(owner);
        document.setFileName("audit.pdf");
        document.setFilePath("audit.pdf");
        document.setFileType("application/pdf");
        return documents.saveAndFlush(document);
    }

    private User saveUser(String email, RoleName roleName) {
        Role role = roles.findByName(roleName).orElseThrow();
        User user = new User();
        user.setUsername(email);
        user.setFullName("Người dùng audit");
        user.setEmail(email);
        user.setPassword("Password123");
        user.setRoles(Set.of(role));
        return users.saveAndFlush(user);
    }
}
