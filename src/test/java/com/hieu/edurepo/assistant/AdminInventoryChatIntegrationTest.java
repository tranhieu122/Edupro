package com.hieu.edurepo.assistant;

import com.hieu.edurepo.assistant.retrieval.EmbeddingProvider;
import com.hieu.edurepo.assistant.provider.ChatGenerationProvider;
import com.hieu.edurepo.entity.*;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.repository.*;
import com.hieu.edurepo.security.CustomUserPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDateTime;
import java.util.*;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:admin-inventory-chat-tests;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "app.assistant.enabled=true",
        "app.assistant.worker-enabled=false",
        "app.assistant.openai-api-key=test-key-never-sent"
})
@AutoConfigureMockMvc
@Sql(scripts = {
        "/db/migration/V25__document_assistant.sql",
        "/db/migration/V26__assistant_hybrid_retrieval.sql",
        "/db/migration/V27__assistant_chunk_language.sql",
        "/db/migration/V28__assistant_term_lookup.sql",
        "/db/migration/V29__assistant_source_locations_and_private_files.sql",
        "/db/migration/V30__assistant_pdf_highlight_boxes.sql",
        "/db/migration/V32__assistant_nullable_session_document.sql",
        "/db/migration/V34__assistant_review_private_scope.sql"
}, statements = {
        "ALTER TABLE assistant_sessions ADD COLUMN IF NOT EXISTS is_pinned BOOLEAN NOT NULL DEFAULT FALSE",
        "ALTER TABLE assistant_sessions ADD COLUMN IF NOT EXISTS pinned_at TIMESTAMP(6) NULL",
        "ALTER TABLE assistant_messages ADD COLUMN IF NOT EXISTS parent_message_id VARCHAR(36) NULL",
        "ALTER TABLE assistant_messages ADD COLUMN IF NOT EXISTS version_number INT NOT NULL DEFAULT 1",
        "ALTER TABLE assistant_messages ADD COLUMN IF NOT EXISTS is_active_version BOOLEAN NOT NULL DEFAULT TRUE"
}, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
class AdminInventoryChatIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired FacultyRepository faculties;
    @Autowired DepartmentRepository departments;
    @Autowired CategoryRepository categories;
    @Autowired DocumentRepository documents;

    @MockitoBean ChatGenerationProvider provider;
    @MockitoBean EmbeddingProvider embeddingProvider;

    private User adminUser;
    private User submitterUser;
    private User reviewerUser;
    private User regularUser;

    private Document adminLatestDoc;
    private Document adminRejectedDoc;
    private Document submitterRejectedRecentDoc;
    private Document submitterRejectedOldDoc;
    private Document submitterPublishedItDoc;
    private Document submitterDraftDoc;

    // Ground truth counts for each test
    private static final int ADMIN_TOTAL = 5;
    private static final int ADMIN_PUBLISHED = 1;
    private static final int ADMIN_REJECTED = 1;

    private static final int ALL_DRAFT = 1;
    private static final int ALL_SUBMITTED = 11;   // > 10 để kiểm tra phân trang "Xem thêm"
    private static final int ALL_RESUBMITTED = 2;
    private static final int ALL_UNDER_REVIEW = 2;
    private static final int ALL_REVISION_REQUIRED = 1;
    private static final int ALL_APPROVED = 2;
    private static final int ALL_PUBLISHED = 3;
    private static final int ALL_REJECTED = 3;     // 2 trong 30 ngày qua, 1 cách đây 60 ngày
    private static final int ALL_ARCHIVED = 1;
    private static final int ALL_TOTAL = ALL_DRAFT + ALL_SUBMITTED + ALL_RESUBMITTED + ALL_UNDER_REVIEW
            + ALL_REVISION_REQUIRED + ALL_APPROVED + ALL_PUBLISHED + ALL_REJECTED + ALL_ARCHIVED; // 26
    private static final int ALL_PENDING_QUEUE = ALL_SUBMITTED + ALL_RESUBMITTED; // 13 (KHÔNG gồm UNDER_REVIEW)
    private static final int IT_PUBLISHED_COUNT = 2;

    @BeforeEach
    void setUp() {
        jdbc.update("delete from assistant_messages");
        jdbc.update("delete from assistant_sessions");
        jdbc.update("delete from assistant_usage");
        jdbc.update("delete from assistant_indexes");
        jdbc.update("delete from approval_history");
        jdbc.update("delete from document_versions");
        documents.deleteAll();
        categories.deleteAll();
        departments.deleteAll();
        faculties.deleteAll();
        users.deleteAll();

        Role roleUser = ensureRole(RoleName.USER);
        Role roleSubmitter = ensureRole(RoleName.SUBMITTER);
        Role roleReviewer = ensureRole(RoleName.REVIEWER);
        Role roleAdmin = ensureRole(RoleName.ADMIN);

        adminUser = saveUser("admin_chat", "admin.secret@edurepo.local", "Quản Trị Chính", Set.of(roleUser, roleAdmin));
        submitterUser = saveUser("nguyen_submitter", "submitter.secret@edurepo.local", "Nguyễn Minh Khôi", Set.of(roleUser, roleSubmitter));
        reviewerUser = saveUser("tran_reviewer", "reviewer.secret@edurepo.local", "Trần Kiểm Duyệt", Set.of(roleUser, roleReviewer));
        regularUser = saveUser("le_student", "student.secret@edurepo.local", "Lê Học Viên", Set.of(roleUser));

        Faculty itFaculty = saveFaculty("Khoa Công nghệ Thông tin", "CNTT");
        Faculty econFaculty = saveFaculty("Khoa Kinh tế", "KT");

        Department seDept = saveDepartment("Công nghệ phần mềm", itFaculty);
        Department finDept = saveDepartment("Bộ môn Tài chính", econFaculty);

        Category itCategory = saveCategory("Công Nghệ Thông Tin");
        Category econCategory = saveCategory("Kinh Tế Học");

        LocalDateTime now = LocalDateTime.now().withNano(0);

        // === Tài liệu của ADMIN (tổng 5 tài liệu) ===
        // 1. PUBLISHED (Khoa CNTT)
        saveDocument("Giáo trình Spring Boot Admin", adminUser, itCategory, seDept, DocumentStatus.PUBLISHED,
                now.minusDays(20), now.minusDays(19), now.minusDays(18), now.minusDays(18));
        // 2. REJECTED (trong 30 ngày qua)
        adminRejectedDoc = saveDocument("Báo cáo bị từ chối của Admin", adminUser, itCategory, seDept, DocumentStatus.REJECTED,
                now.minusDays(12), now.minusDays(11), now.minusDays(5), null);
        // 3. SUBMITTED
        saveDocument("Đề cương nộp duyệt của Admin", adminUser, itCategory, seDept, DocumentStatus.SUBMITTED,
                now.minusDays(4), now.minusDays(4), now.minusDays(4), null);
        // 4. APPROVED (đã duyệt nhưng chưa công bố)
        saveDocument("Bài giảng đã duyệt chờ công bố Admin", adminUser, econCategory, finDept, DocumentStatus.APPROVED,
                now.minusDays(3), now.minusDays(3), now.minusDays(2), null);
        // 5. UNDER_REVIEW — tài liệu Admin đăng gần đây nhất
        adminLatestDoc = saveDocument("Tài liệu mới nhất của Admin", adminUser, itCategory, seDept, DocumentStatus.UNDER_REVIEW,
                now.minusHours(1), now.minusHours(1), now.minusMinutes(30), null);

        // === Tài liệu của SUBMITTER (tổng 21 tài liệu) ===
        // 1 DRAFT
        submitterDraftDoc = saveDocument("Bản nháp riêng tư của Submitter", submitterUser, itCategory, seDept, DocumentStatus.DRAFT,
                now.minusDays(15), null, now.minusDays(15), null);
        // 10 SUBMITTED (cộng với 1 của Admin = 11 SUBMITTED)
        for (int i = 1; i <= 10; i++) {
            saveDocument("Học liệu gửi duyệt #" + i, submitterUser, itCategory, seDept, DocumentStatus.SUBMITTED,
                    now.minusDays(10).plusHours(i), now.minusDays(9).plusHours(i), now.minusDays(9).plusHours(i), null);
        }
        // 2 RESUBMITTED
        saveDocument("Học liệu gửi lại lần 1", submitterUser, itCategory, seDept, DocumentStatus.RESUBMITTED,
                now.minusDays(8), now.minusDays(1), now.minusDays(1), null);
        saveDocument("Học liệu gửi lại lần 2", submitterUser, econCategory, finDept, DocumentStatus.RESUBMITTED,
                now.minusDays(7), now.minusHours(2), now.minusHours(2), null);
        // 1 UNDER_REVIEW (cộng 1 của Admin = 2 UNDER_REVIEW)
        saveDocument("Học liệu đang kiểm duyệt", submitterUser, itCategory, seDept, DocumentStatus.UNDER_REVIEW,
                now.minusDays(6), now.minusDays(6), now.minusDays(2), null);
        // 1 REVISION_REQUIRED
        saveDocument("Học liệu cần chỉnh sửa", submitterUser, econCategory, finDept, DocumentStatus.REVISION_REQUIRED,
                now.minusDays(9), now.minusDays(9), now.minusDays(3), null);
        // 1 APPROVED (cộng 1 của Admin = 2 APPROVED)
        saveDocument("Học liệu đã duyệt chưa công bố", submitterUser, itCategory, seDept, DocumentStatus.APPROVED,
                now.minusDays(10), now.minusDays(9), now.minusDays(4), null);
        // 2 PUBLISHED (1 Khoa CNTT + 1 Khoa Kinh tế -> tổng 3 PUBLISHED, trong đó 2 thuộc Khoa CNTT)
        submitterPublishedItDoc = saveDocument("Kiến trúc Microservices CNTT", submitterUser, itCategory, seDept, DocumentStatus.PUBLISHED,
                now.minusDays(14), now.minusDays(13), now.minusDays(12), now.minusDays(12));
        saveDocument("Tài chính Doanh nghiệp căn bản", submitterUser, econCategory, finDept, DocumentStatus.PUBLISHED,
                now.minusDays(13), now.minusDays(12), now.minusDays(11), now.minusDays(11));
        // 2 REJECTED (1 mới bị từ chối 10 ngày trước, 1 bị từ chối 60 ngày trước)
        submitterRejectedRecentDoc = saveDocument("Tài liệu bị từ chối gần đây của Khôi", submitterUser, itCategory, seDept, DocumentStatus.REJECTED,
                now.minusDays(25), now.minusDays(24), now.minusDays(10), null);
        submitterRejectedOldDoc = saveDocument("Tài liệu bị từ chối cũ 60 ngày", submitterUser, econCategory, finDept, DocumentStatus.REJECTED,
                now.minusDays(70), now.minusDays(65), now.minusDays(60), null);
        // 1 ARCHIVED
        saveDocument("Tài liệu đã lưu trữ cũ", submitterUser, econCategory, finDept, DocumentStatus.ARCHIVED,
                now.minusDays(90), now.minusDays(89), now.minusDays(80), now.minusDays(85));
    }

    @Test
    void adminGroupAQuestionsOnlyReturnAuthenticatedAdminsDocumentsWithoutLlm() throws Exception {
        // 1. "Tôi đã đăng tải những tài liệu nào?"
        JsonNode listRes = chatAs(adminUser, "Tôi đã đăng tải những tài liệu nào?", null);
        assertEquals("MY_DOCUMENTS_LIST", listRes.path("inventory").path("intent").asString());
        assertEquals("MY_DOCUMENTS", listRes.path("inventory").path("scope").asString());
        assertEquals(ADMIN_TOTAL, listRes.path("inventory").path("total").asInt());
        assertEquals(ADMIN_TOTAL, listRes.path("inventory").path("items").size());
        for (JsonNode item : listRes.path("inventory").path("items")) {
            assertEquals("Quản Trị Chính", item.path("uploaderName").asString());
        }

        // 2. "Tôi đã đăng bao nhiêu tài liệu?"
        JsonNode countRes = chatAs(adminUser, "Tôi đã đăng bao nhiêu tài liệu?", null);
        assertEquals("MY_DOCUMENTS_COUNT", countRes.path("inventory").path("intent").asString());
        assertEquals("MY_DOCUMENTS", countRes.path("inventory").path("scope").asString());
        assertEquals(ADMIN_TOTAL, countRes.path("inventory").path("total").asInt());

        // 3. "Tài liệu tôi đăng gần đây nhất là gì?"
        JsonNode latestRes = chatAs(adminUser, "Tài liệu tôi đăng gần đây nhất là gì?", null);
        assertEquals("MY_LATEST_DOCUMENT", latestRes.path("inventory").path("intent").asString());
        assertEquals(1, latestRes.path("inventory").path("items").size());
        assertEquals(adminLatestDoc.getId(), latestRes.path("inventory").path("items").get(0).path("id").asLong());

        // 4. "Tài liệu của tôi có cái nào bị từ chối không?"
        JsonNode myRejectedRes = chatAs(adminUser, "Tài liệu của tôi có cái nào bị từ chối không?", null);
        assertEquals("MY_DOCUMENTS_LIST", myRejectedRes.path("inventory").path("intent").asString());
        assertEquals(ADMIN_REJECTED, myRejectedRes.path("inventory").path("total").asInt());
        assertEquals(adminRejectedDoc.getId(), myRejectedRes.path("inventory").path("items").get(0).path("id").asLong());

        // 5. "Có bao nhiêu tài liệu của tôi đã công bố?"
        JsonNode myPublishedRes = chatAs(adminUser, "Có bao nhiêu tài liệu của tôi đã công bố?", null);
        assertEquals("MY_DOCUMENTS_COUNT", myPublishedRes.path("inventory").path("intent").asString());
        assertEquals(ADMIN_PUBLISHED, myPublishedRes.path("inventory").path("total").asInt());

        // Đảm bảo 0 lần gọi OpenAI, 0 lần tạo embedding, 0 lượt trừ quota AI
        verifyNoInteractions(provider, embeddingProvider);
        assertEquals(0, countAiUsageRows());
    }

    @Test
    void adminGroupBRepositoryStatsAndStatusRulesAreExactWithoutDoubleCounting() throws Exception {
        // 1. "Hiện có tất cả bao nhiêu tài liệu?"
        JsonNode allStats = chatAs(adminUser, "Hiện có tất cả bao nhiêu tài liệu?", null);
        JsonNode inv = allStats.path("inventory");
        assertEquals("ALL_DOCUMENTS_STATS", inv.path("intent").asString());
        assertEquals("ALL_DOCUMENTS", inv.path("scope").asString());
        assertEquals(ALL_TOTAL, inv.path("total").asInt());

        JsonNode breakdown = inv.path("statusBreakdown");
        assertEquals(ALL_DRAFT, breakdown.path("draft").asInt());
        assertEquals(ALL_SUBMITTED, breakdown.path("submitted").asInt());
        assertEquals(ALL_RESUBMITTED, breakdown.path("resubmitted").asInt());
        assertEquals(ALL_PENDING_QUEUE, breakdown.path("pendingReview").asInt());
        assertEquals(ALL_UNDER_REVIEW, breakdown.path("underReview").asInt());
        assertEquals(ALL_REVISION_REQUIRED, breakdown.path("revisionRequired").asInt());
        assertEquals(ALL_APPROVED, breakdown.path("approved").asInt());
        assertEquals(ALL_PUBLISHED, breakdown.path("published").asInt());
        assertEquals(ALL_REJECTED, breakdown.path("rejected").asInt());
        assertEquals(ALL_ARCHIVED, breakdown.path("archived").asInt());
        int sumOfStatuses = breakdown.path("draft").asInt()
                + breakdown.path("submitted").asInt()
                + breakdown.path("resubmitted").asInt()
                + breakdown.path("underReview").asInt()
                + breakdown.path("revisionRequired").asInt()
                + breakdown.path("approved").asInt()
                + breakdown.path("published").asInt()
                + breakdown.path("rejected").asInt()
                + breakdown.path("archived").asInt();
        assertEquals(ALL_TOTAL, sumOfStatuses, "Không được đếm trùng trạng thái");

        // 2. "Bao nhiêu tài liệu đang chờ duyệt?" -> SUBMITTED + RESUBMITTED, KHÔNG gộp UNDER_REVIEW
        JsonNode pendingRes = chatAs(adminUser, "Bao nhiêu tài liệu đang chờ duyệt?", null);
        assertEquals(ALL_PENDING_QUEUE, pendingRes.path("inventory").path("total").asInt());
        assertTrue(pendingRes.path("answer").asString().contains("Đang chờ duyệt gồm Đã gửi duyệt và Đã gửi lại; Đang kiểm duyệt được tính riêng."));

        // 3. "Bao nhiêu tài liệu đang được kiểm duyệt?" -> chỉ UNDER_REVIEW
        JsonNode underReviewRes = chatAs(adminUser, "Bao nhiêu tài liệu đang được kiểm duyệt?", null);
        assertEquals(ALL_UNDER_REVIEW, underReviewRes.path("inventory").path("total").asInt());

        // 4. "Bao nhiêu tài liệu bị từ chối?" -> tất cả REJECTED
        JsonNode rejectedRes = chatAs(adminUser, "Bao nhiêu tài liệu bị từ chối?", null);
        assertEquals(ALL_REJECTED, rejectedRes.path("inventory").path("total").asInt());

        // 5. "Bao nhiêu tài liệu đã duyệt nhưng chưa công bố?" -> chỉ APPROVED (khác PUBLISHED)
        JsonNode approvedRes = chatAs(adminUser, "Bao nhiêu tài liệu đã duyệt nhưng chưa công bố?", null);
        assertEquals(ALL_APPROVED, approvedRes.path("inventory").path("total").asInt());
        assertNotEquals(ALL_PUBLISHED, approvedRes.path("inventory").path("total").asInt());

        // 6. "Có bao nhiêu tài liệu đã công bố?" -> chỉ PUBLISHED
        JsonNode publishedRes = chatAs(adminUser, "Có bao nhiêu tài liệu đã công bố?", null);
        assertEquals(ALL_PUBLISHED, publishedRes.path("inventory").path("total").asInt());

        // 7. "Liệt kê 10 tài liệu mới gửi duyệt." -> 10 bản ghi, hasNext = true (vì có 13 pending)
        JsonNode pendingList = chatAs(adminUser, "Liệt kê 10 tài liệu mới gửi duyệt.", null);
        assertEquals("ALL_DOCUMENTS_LIST", pendingList.path("inventory").path("intent").asString());
        assertEquals(ALL_PENDING_QUEUE, pendingList.path("inventory").path("total").asInt());
        assertEquals(10, pendingList.path("inventory").path("items").size());
        assertTrue(pendingList.path("inventory").path("hasNext").asBoolean());
        for (JsonNode item : pendingList.path("inventory").path("items")) {
            String st = item.path("status").asString();
            assertTrue(st.equals("SUBMITTED") || st.equals("RESUBMITTED"), "Không được lẫn UNDER_REVIEW: " + st);
            assertTrue(item.path("viewUrl").asString().startsWith("/reviews/"));
        }

        // 8. "Liệt kê tài liệu bị từ chối trong 30 ngày qua." -> lọc theo updated_at, loại bản ghi cũ 60 ngày
        JsonNode rejected30d = chatAs(adminUser, "Liệt kê tài liệu bị từ chối trong 30 ngày qua.", null);
        assertEquals(2, rejected30d.path("inventory").path("total").asInt());
        assertEquals("UPDATED_AT", rejected30d.path("inventory").path("filters").path("dateField").asString());
        List<Long> rejectedIds = new ArrayList<>();
        rejected30d.path("inventory").path("items").forEach(item -> rejectedIds.add(item.path("id").asLong()));
        assertTrue(rejectedIds.contains(adminRejectedDoc.getId()));
        assertTrue(rejectedIds.contains(submitterRejectedRecentDoc.getId()));
        assertFalse(rejectedIds.contains(submitterRejectedOldDoc.getId()));

        // 9. "Khoa CNTT đang có bao nhiêu tài liệu công khai?" -> alias CNTT -> Công nghệ Thông tin
        JsonNode itPublished = chatAs(adminUser, "Khoa CNTT đang có bao nhiêu tài liệu công khai?", null);
        assertEquals(IT_PUBLISHED_COUNT, itPublished.path("inventory").path("total").asInt());

        // 10. "Ai đăng tài liệu có ID <id> và trạng thái hiện tại là gì?" -> không lộ email / filePath
        JsonNode byId = chatAs(adminUser,
                "Ai đăng tài liệu có ID " + submitterPublishedItDoc.getId() + " và trạng thái hiện tại là gì?", null);
        assertEquals("DOCUMENT_LOOKUP_BY_ID", byId.path("inventory").path("intent").asString());
        assertEquals(1, byId.path("inventory").path("total").asInt());
        assertEquals("Nguyễn Minh Khôi", byId.path("inventory").path("items").get(0).path("uploaderName").asString());
        assertEquals("PUBLISHED", byId.path("inventory").path("items").get(0).path("status").asString());
        assertEquals("/repository/" + submitterPublishedItDoc.getId(), byId.path("inventory").path("items").get(0).path("viewUrl").asString());
        String answerText = byId.path("answer").asString();
        assertFalse(answerText.contains("submitter.secret@edurepo.local"), "Không được lộ email người đăng");
        assertFalse(answerText.contains("/storage/"), "Không được lộ đường dẫn file nội bộ");

        verifyNoInteractions(provider, embeddingProvider);
        assertEquals(0, countAiUsageRows());
    }

    @Test
    void groupCCombinedFiltersAndUnsupportedFiltersWorkAccurately() throws Exception {
        // Kết hợp nhiều bộ lọc: trạng thái + khoa + danh mục + người đăng
        JsonNode combined = chatAs(adminUser,
                "Liệt kê tài liệu đã công bố khoa CNTT danh mục Công Nghệ Thông Tin do Nguyễn Minh Khôi đăng", null);
        assertEquals("ALL_DOCUMENTS_LIST", combined.path("inventory").path("intent").asString());
        assertEquals(1, combined.path("inventory").path("total").asInt());
        assertEquals(submitterPublishedItDoc.getId(), combined.path("inventory").path("items").get(0).path("id").asLong());

        // Bộ lọc chưa có trong schema (xóa mềm, học kỳ / năm học) -> trả lời rõ chưa hỗ trợ, không bịa số liệu
        JsonNode unsupported = chatAs(adminUser,
                "Có bao nhiêu tài liệu đã xóa mềm trong học kỳ 1 năm học 2026?", null);
        assertEquals("UNSUPPORTED_FILTER", unsupported.path("inventory").path("intent").asString());
        assertEquals(0, unsupported.path("inventory").path("total").asInt());
        assertTrue(unsupported.path("answer").asString().contains("chưa được hỗ trợ"));

        verifyNoInteractions(provider, embeddingProvider);
        assertEquals(0, countAiUsageRows());
    }

    @Test
    void nonAdminCannotAccessAdminInventoryEndpointOrRepositoryStatsOrLeakDocumentExistence() throws Exception {
        String statsPayload = json.writeValueAsString(Map.of("question", "Thống kê tài liệu theo trạng thái"));

        for (User nonAdmin : List.of(regularUser, submitterUser, reviewerUser)) {
            // 1. Gọi thẳng endpoint admin -> HTTP 403 Forbidden
            mvc.perform(post("/api/admin/assistant/inventory/query")
                            .with(user(CustomUserPrincipal.from(nonAdmin)))
                            .with(csrf())
                            .contentType("application/json")
                            .content(statsPayload))
                    .andExpect(status().isForbidden());

            // 2. Hỏi thống kê toàn kho qua chat -> bị từ chối rõ ràng, không lộ số liệu
            JsonNode denied = chatAs(nonAdmin, "Thống kê tài liệu theo trạng thái", null);
            assertEquals("ACCESS_DENIED", denied.path("inventory").path("intent").asString());
            assertEquals(0, denied.path("inventory").path("total").asInt());
            assertTrue(denied.path("answer").asString().toLowerCase(Locale.ROOT).contains("quản trị viên"));

            // 3. Hỏi tài liệu nội bộ không thuộc quyền qua ID -> không tiết lộ sự tồn tại
            JsonNode hiddenDoc = chatAs(nonAdmin,
                    "Ai đăng tài liệu có ID " + submitterDraftDoc.getId() + " và trạng thái hiện tại là gì?", null);
            assertEquals("DOCUMENT_LOOKUP_BY_ID", hiddenDoc.path("inventory").path("intent").asString());
            assertEquals(0, hiddenDoc.path("inventory").path("total").asInt());
            assertEquals(0, hiddenDoc.path("inventory").path("items").size());
            assertFalse(hiddenDoc.path("answer").asString().contains(submitterDraftDoc.getTitle()));
            assertFalse(hiddenDoc.path("answer").asString().contains("Nguyễn Minh Khôi"));
        }

        // 4. Gợi ý nhanh Admin chỉ hiển thị trên /assistant với ADMIN, ẩn với các role khác
        mvc.perform(get("/assistant").with(user(CustomUserPrincipal.from(adminUser))))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Thống kê tài liệu theo trạng thái")))
                .andExpect(content().string(containsString("Tài liệu tôi đã đăng")))
                .andExpect(content().string(containsString("Tài liệu đang chờ duyệt")))
                .andExpect(content().string(containsString("Tài liệu bị từ chối gần đây")));

        for (User nonAdmin : List.of(regularUser, submitterUser, reviewerUser)) {
            mvc.perform(get("/assistant").with(user(CustomUserPrincipal.from(nonAdmin))))
                    .andExpect(status().isOk())
                    .andExpect(content().string(not(containsString("Thống kê tài liệu theo trạng thái"))))
                    .andExpect(content().string(not(containsString("Tài liệu bị từ chối gần đây"))));
        }

        verifyNoInteractions(provider, embeddingProvider);
        assertEquals(0, countAiUsageRows());
    }

    @Test
    void paginationLoadMoreAndF5ReloadPreserveConversationAndContent() throws Exception {
        // Trang 1: 10/13 tài liệu đang chờ duyệt
        JsonNode page1 = chatAs(adminUser, "Tài liệu đang chờ duyệt", null);
        String sessionId = page1.path("sessionId").asString();
        assertFalse(sessionId.isBlank(), "Phải trả về sessionId để giữ hội thoại sau F5");
        assertEquals(ALL_PENDING_QUEUE, page1.path("inventory").path("total").asInt());
        assertEquals(10, page1.path("inventory").path("items").size());
        assertTrue(page1.path("inventory").path("hasNext").asBoolean());

        // Nhấn "Xem thêm" -> tải trang 2 (3 tài liệu còn lại) và nối vào cùng sessionId
        JsonNode nextQuery = page1.path("inventory").path("nextPageQuery");
        Map<String, Object> nextPayload = new LinkedHashMap<>();
        nextPayload.put("intent", nextQuery.path("intent").asString());
        nextPayload.put("scope", nextQuery.path("scope").asString());
        nextPayload.put("statuses", json.convertValue(nextQuery.path("statuses"), List.class));
        nextPayload.put("pendingQueueGroup", nextQuery.path("pendingQueueGroup").asBoolean());
        nextPayload.put("dateField", nextQuery.path("dateField").asString());
        nextPayload.put("page", nextQuery.path("nextPage").asInt());
        nextPayload.put("size", nextQuery.path("size").asInt());
        nextPayload.put("sessionId", sessionId);

        MvcResult page2Mvc = mvc.perform(post("/api/admin/assistant/inventory/query")
                        .with(user(CustomUserPrincipal.from(adminUser)))
                        .with(csrf())
                        .contentType("application/json")
                        .content(json.writeValueAsString(nextPayload)))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode page2 = json.readTree(page2Mvc.getResponse().getContentAsString());
        assertEquals(1, page2.path("page").asInt());
        assertEquals(3, page2.path("items").size());
        assertFalse(page2.path("hasNext").asBoolean());

        // Giả lập F5: tải lại lịch sử tin nhắn của sessionId qua GET /api/assistant/sessions/{id}/messages
        MvcResult reloadMvc = mvc.perform(get("/api/assistant/sessions/" + sessionId + "/messages")
                        .with(user(CustomUserPrincipal.from(adminUser))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode history = json.readTree(reloadMvc.getResponse().getContentAsString()).path("items");
        assertEquals(2, history.size(), "Phải giữ lại câu hỏi và câu trả lời đã nối trang 2 sau F5");
        assertEquals("USER", history.get(0).path("role").asString());
        assertEquals("Tài liệu đang chờ duyệt", history.get(0).path("content").asString());
        assertEquals("ASSISTANT", history.get(1).path("role").asString());
        String restoredAssistantContent = history.get(1).path("content").asString();
        assertTrue(restoredAssistantContent.contains("1–10"), "Phải giữ nội dung trang 1 sau F5");
        assertTrue(restoredAssistantContent.contains("11–13"), "Phải giữ nội dung trang 2 đã bấm Xem thêm sau F5");

        verifyNoInteractions(provider, embeddingProvider);
        assertEquals(0, countAiUsageRows());
    }

    @Test
    void adminCanAutoPublishUploadedFileByChatCommandWhileNonAdminIsForbiddenAndRemovedUiElementsStayGone() throws Exception {
        // 1. Kiểm tra UI /assistant đã xóa hẳn 2 nút reindex và panel "Chọn tài liệu" bên phải
        mvc.perform(get("/assistant").with(user(CustomUserPrincipal.from(adminUser))))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("Lập lại chỉ mục cũ hoặc lỗi"))))
                .andExpect(content().string(not(containsString("Lập lại toàn bộ chỉ mục"))))
                .andExpect(content().string(not(containsString("id=\"document-panel\""))))
                .andExpect(content().string(not(containsString("id=\"publish-selected-file-btn\""))));

        // 2. Admin tải tệp lên chatbot
        byte[] sampleBytes = ("Giáo trình Kiến trúc Phần mềm và Thiết kế Hệ thống Phân tán cho sinh viên Công nghệ Thông tin. "
                + "Nội dung bao gồm nguyên lý SOLID, Clean Architecture, Microservices và bảo mật ứng dụng Java Spring Boot.")
                .getBytes(java.nio.charset.StandardCharsets.UTF_8);
        org.springframework.mock.web.MockMultipartFile mockFile = new org.springframework.mock.web.MockMultipartFile(
                "file", "giao-trinh-kien-truc-phan-mem.txt", "text/plain", sampleBytes);

        MvcResult uploadRes = mvc.perform(multipart("/api/assistant/private-files")
                        .file(mockFile)
                        .with(user(CustomUserPrincipal.from(adminUser)))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andReturn();
        String adminToken = json.readTree(uploadRes.getResponse().getContentAsString()).path("token").asString();
        assertFalse(adminToken.isBlank());

        MvcResult beforePublish = mvc.perform(post("/api/assistant/private-files/" + adminToken + "/messages")
                        .with(user(CustomUserPrincipal.from(adminUser))).with(csrf())
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("question", "Tài liệu này đã đăng tải hay chưa?",
                                "clientMessageId", "msg_status_before"))))
                .andExpect(status().isOk()).andReturn();
        assertTrue(json.readTree(beforePublish.getResponse().getContentAsString()).path("answer").asString()
                .contains("chưa tìm thấy bản xuất bản"));

        long countBefore = documents.count();

        // 3. Admin ra lệnh trong chat: "Đăng tài liệu này lên kho"
        MvcResult publishChatRes = mvc.perform(post("/api/assistant/private-files/" + adminToken + "/messages")
                        .with(user(CustomUserPrincipal.from(adminUser)))
                        .with(csrf())
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of(
                                "question", "Đăng tài liệu này lên kho",
                                "clientMessageId", "msg_publish_admin_1"
                        ))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode publishJson = json.readTree(publishChatRes.getResponse().getContentAsString());
        assertTrue(publishJson.path("autoPublished").asBoolean(), "Phải đánh dấu autoPublished = true");
        String markdownAnswer = publishJson.path("answer").asString();
        assertTrue(markdownAnswer.contains("PUBLISHED"), "Phản hồi phải xác nhận trạng thái PUBLISHED");
        assertEquals(countBefore + 1, documents.count(), "Phải tạo đúng 1 tài liệu mới trong bảng documents");
        Document publishedDoc = documents.findAll().stream().max(Comparator.comparing(Document::getId)).orElseThrow();
        assertEquals("Khoa Công nghệ Thông tin", publishedDoc.getDepartment().getFaculty().getName());
        assertTrue(markdownAnswer.contains("/repository/" + publishedDoc.getId()));

        MvcResult afterPublish = mvc.perform(post("/api/assistant/private-files/" + adminToken + "/messages")
                        .with(user(CustomUserPrincipal.from(adminUser))).with(csrf())
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("question", "Tài liệu này đã đăng tải hay chưa?",
                                "clientMessageId", "msg_status_after"))))
                .andExpect(status().isOk()).andReturn();
        String statusAnswer = json.readTree(afterPublish.getResponse().getContentAsString()).path("answer").asString();
        assertTrue(statusAnswer.contains("/repository/" + publishedDoc.getId()));

        // Kiểm tra chống trùng lặp khi Admin gõ lệnh đăng lần 2 trên cùng tệp
        mvc.perform(post("/api/assistant/private-files/" + adminToken + "/messages")
                        .with(user(CustomUserPrincipal.from(adminUser)))
                        .with(csrf())
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of(
                                "question", "Đăng tài liệu này lên kho",
                                "clientMessageId", "msg_publish_admin_2"
                        ))))
                .andExpect(status().isOk());
        assertEquals(countBefore + 1, documents.count(), "Gõ lệnh lần 2 trên cùng tệp không được tạo bản ghi trùng");

        // 4. Các vai trò USER / SUBMITTER / REVIEWER tải tệp lên và ra lệnh "Đăng tài liệu này lên kho" -> bị chặn 403
        for (User nonAdmin : List.of(regularUser, submitterUser, reviewerUser)) {
            MvcResult nonAdminUpload = mvc.perform(multipart("/api/assistant/private-files")
                            .file(mockFile)
                            .with(user(CustomUserPrincipal.from(nonAdmin)))
                            .with(csrf()))
                    .andExpect(status().isOk())
                    .andReturn();
            String nonAdminToken = json.readTree(nonAdminUpload.getResponse().getContentAsString()).path("token").asString();

            mvc.perform(post("/api/assistant/private-files/" + nonAdminToken + "/messages")
                            .with(user(CustomUserPrincipal.from(nonAdmin)))
                            .with(csrf())
                            .contentType("application/json")
                            .content(json.writeValueAsString(Map.of(
                                    "question", "Đăng tài liệu này lên kho",
                                    "clientMessageId", "msg_publish_denied_" + nonAdmin.getId()
                            ))))
                    .andExpect(status().isForbidden());
        }
        assertEquals(countBefore + 1, documents.count(), "Người không phải Admin tuyệt đối không được đăng tài liệu qua chatbot");
    }

    @Test
    void unapprovedQuestionUsesInternalStatusesOnlyForAdmin() throws Exception {
        JsonNode response = chatAs(adminUser, "hiện tại có tài liệu nào chưa duyệt không", null);
        assertEquals("ALL_DOCUMENTS_LIST", response.path("inventory").path("intent").asString());
        assertEquals(ALL_PENDING_QUEUE + ALL_UNDER_REVIEW, response.path("inventory").path("total").asInt());
        assertTrue(response.path("answer").asString().contains("UNDER_REVIEW"));

        JsonNode denied = chatAs(regularUser, "hiện tại có tài liệu nào chưa duyệt không", null);
        assertEquals("ACCESS_DENIED", denied.path("inventory").path("intent").asString());
        verifyNoInteractions(provider, embeddingProvider);
    }

    @Test
    void myApprovedReviewsComeFromReviewerHistoryEvenAfterPublication() throws Exception {
        Document otherDocument = documents.findAll().stream()
                .filter(d -> d.getStatus() == DocumentStatus.APPROVED).findFirst().orElseThrow();
        jdbc.update("insert into approval_history (document_id, reviewer_id, action, created_at) values (?, ?, 'APPROVED', current_timestamp)",
                submitterPublishedItDoc.getId(), reviewerUser.getId());
        jdbc.update("insert into approval_history (document_id, reviewer_id, action, created_at) values (?, ?, 'APPROVED', current_timestamp)",
                otherDocument.getId(), adminUser.getId());

        JsonNode reviewerResult = chatAs(reviewerUser, "tài liệu tôi đã duyệt", null);
        assertEquals("MY_COMPLETED_REVIEWS", reviewerResult.path("inventory").path("intent").asString());
        assertEquals(1, reviewerResult.path("inventory").path("total").asInt());
        assertEquals(submitterPublishedItDoc.getId().longValue(), reviewerResult.path("inventory").path("items").get(0).path("id").asLong());
        assertFalse(reviewerResult.path("answer").asString().contains(otherDocument.getTitle()));

        JsonNode adminResult = chatAs(adminUser, "tài liệu tôi đã duyệt", null);
        assertEquals(1, adminResult.path("inventory").path("total").asInt());
        assertEquals(otherDocument.getId().longValue(), adminResult.path("inventory").path("items").get(0).path("id").asLong());
        verifyNoInteractions(provider, embeddingProvider);
    }

    private JsonNode chatAs(User actor, String question, String sessionId) throws Exception {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("question", question);
        payload.put("clientMessageId", "msg_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12));
        if (sessionId != null) {
            payload.put("sessionId", sessionId);
        }
        MvcResult result = mvc.perform(post("/api/assistant/chat")
                        .with(user(CustomUserPrincipal.from(actor)))
                        .with(csrf())
                        .contentType("application/json")
                        .content(json.writeValueAsString(payload)))
                .andExpect(status().isOk())
                .andReturn();
        return json.readTree(result.getResponse().getContentAsString());
    }

    private int countAiUsageRows() {
        Integer count = jdbc.queryForObject("select count(*) from assistant_usage", Integer.class);
        return count == null ? 0 : count;
    }

    private Role ensureRole(RoleName name) {
        return roles.findByName(name).orElseGet(() -> {
            Role role = new Role();
            role.setName(name);
            return roles.saveAndFlush(role);
        });
    }

    private User saveUser(String username, String email, String fullName, Set<Role> roleSet) {
        User u = new User();
        u.setUsername(username);
        u.setEmail(email);
        u.setPassword("bcrypt-placeholder");
        u.setFullName(fullName);
        u.setEnabled(true);
        u.setRoles(roleSet);
        return users.saveAndFlush(u);
    }

    private Faculty saveFaculty(String name, String code) {
        Faculty f = new Faculty();
        f.setName(name);
        f.setDescription(code);
        return faculties.saveAndFlush(f);
    }

    private Department saveDepartment(String name, Faculty faculty) {
        Department d = new Department();
        d.setName(name);
        d.setFaculty(faculty);
        return departments.saveAndFlush(d);
    }

    private Category saveCategory(String name) {
        Category c = new Category();
        c.setName(name);
        return categories.saveAndFlush(c);
    }

    private Document saveDocument(String title, User uploader, Category category, Department department,
                                  DocumentStatus status, LocalDateTime createdAt, LocalDateTime submittedAt,
                                  LocalDateTime updatedAt, LocalDateTime publishedAt) {
        Document doc = new Document();
        doc.setTitle(title);
        doc.setDescription("Mô tả tài liệu " + title);
        doc.setCreatedBy(uploader);
        doc.setCategory(category);
        doc.setDepartment(department);
        doc.setStatus(status);
        doc.setSubmittedAt(submittedAt);
        doc.setPublishedAt(publishedAt);
        Document saved = documents.saveAndFlush(doc);
        // Cập nhật chính xác các cột thời gian để kiểm tra lọc ngày (vì @PrePersist/@PreUpdate tự gán createdAt/updatedAt)
        jdbc.update("update documents set created_at = ?, submitted_at = ?, updated_at = ?, published_at = ? where id = ?",
                createdAt, submittedAt, updatedAt, publishedAt, saved.getId());
        return saved;
    }
}
