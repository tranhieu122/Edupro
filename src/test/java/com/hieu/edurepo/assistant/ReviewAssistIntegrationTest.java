package com.hieu.edurepo.assistant;

import com.hieu.edurepo.assistant.retrieval.AssistantIndexService;
import com.hieu.edurepo.assistant.security.AssistantAccessPolicy;
import com.hieu.edurepo.assistant.provider.RubricAiProvider;
import com.hieu.edurepo.assistant.provider.SourceTranslationService;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.entity.*;
import com.hieu.edurepo.enums.AuditAction;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.ReviewAction;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.repository.*;
import com.hieu.edurepo.security.CustomUserPrincipal;
import com.hieu.edurepo.service.FileStorageService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.*;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:review-assist-tests;MODE=MySQL;DB_CLOSE_DELAY=-1",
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
        "/db/migration/V33__assistant_rubric_drafts.sql",
        "/db/migration/V34__assistant_review_private_scope.sql",
        "/sql/review-ai-support-h2.sql"
}, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
class ReviewAssistIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired CategoryRepository categories;
    @Autowired DocumentRepository documents;
    @Autowired DocumentVersionRepository versions;
    @Autowired ApprovalHistoryRepository approvalHistory;
    @Autowired AuditLogRepository auditLogs;
    @Autowired AssistantProperties properties;

    @MockitoBean RubricAiProvider aiProvider;
    @MockitoBean FileStorageService storage;
    @MockitoBean SourceTranslationService translations;

    private Role roleUser;
    private Role roleSubmitter;
    private Role roleReviewer;
    private Role roleAdmin;

    private User adminUser;
    private User reviewerUser;
    private User submitterUser;
    private User regularUser;
    private Category defaultCategory;

    @BeforeEach
    void setUp() {
        jdbc.update("delete from assistant_usage");
        jdbc.update("delete from notifications");
        jdbc.update("delete from assistant_rubric_drafts");
        jdbc.update("delete from assistant_chunks");
        jdbc.update("delete from assistant_indexes");
        auditLogs.deleteAll();
        approvalHistory.deleteAll();
        versions.deleteAll();
        documents.deleteAll();
        categories.deleteAll();
        users.deleteAll();

        properties.setRubricInputPricePerMillionUsd(null);
        properties.setRubricOutputPricePerMillionUsd(null);
        properties.setReviewReanalyzeMaxPerWindow(2);
        properties.setReviewReanalyzeWindowMinutes(60);

        roleUser = ensureRole(RoleName.USER);
        roleSubmitter = ensureRole(RoleName.SUBMITTER);
        roleReviewer = ensureRole(RoleName.REVIEWER);
        roleAdmin = ensureRole(RoleName.ADMIN);

        adminUser = saveUser("admin_ra", "admin.ra@edurepo.local", "Quản Trị Kiểm Duyệt", Set.of(roleUser, roleAdmin));
        reviewerUser = saveUser("rev_ra", "rev.ra@edurepo.local", "Giảng Viên Kiểm Duyệt", Set.of(roleUser, roleReviewer));
        submitterUser = saveUser("sub_ra", "sub.ra@edurepo.local", "Tác Giả Học Liệu", Set.of(roleUser, roleSubmitter));
        regularUser = saveUser("user_ra", "user.ra@edurepo.local", "Sinh Viên", Set.of(roleUser));

        Category c = new Category();
        c.setName("Hệ Thống Thông Tin");
        defaultCategory = categories.saveAndFlush(c);

        when(storage.checksum(anyString())).thenReturn("chk-v1");
        when(storage.load(anyString())).thenReturn(new ByteArrayResource("review-private-pdf".getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void adminAnalyzesPendingDocumentWithReviewPrivateIndexAndDoesNotChangeWorkflowState() throws Exception {
        var seeded = seedReviewDocument("Giáo trình Cơ sở dữ liệu phân tán", DocumentStatus.SUBMITTED, "READY", 9, "chk-v1", true, "REVIEW_PRIVATE");

        // 1. Preflight -> READY, 0 OpenAI calls
        MvcResult pfMvc = mvc.perform(get("/api/reviews/ai/" + seeded.doc().getId() + "/preflight")
                        .with(user(CustomUserPrincipal.from(adminUser))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode pf = json.readTree(pfMvc.getResponse().getContentAsString());
        assertEquals("READY", pf.path("preflightStatus").asString());
        assertTrue(pf.path("canAnalyze").asBoolean());
        assertEquals("REVIEW_PRIVATE", pf.path("indexScope").asString());
        assertTrue(pf.path("plannedSampleChunkCount").asInt() >= 6);
        verifyNoInteractions(aiProvider);

        when(aiProvider.evaluate(anyString(), anyString())).thenReturn(
                new RubricAiProvider.RubricModelResult(validAssistJson(seeded.chunkIds().get(0), seeded.chunkIds().get(4), seeded.chunkIds().get(8)),
                        "gpt-5-nano", 1560, 420, 1980, 200, 520L));

        // 2. Analyze -> gọi OpenAI đúng 1 lần
        MvcResult resMvc = mvc.perform(post("/api/reviews/ai/" + seeded.doc().getId() + "/analyze")
                        .with(user(CustomUserPrincipal.from(adminUser)))
                        .with(csrf())
                        .contentType("application/json")
                        .content("{\"forceRefresh\":false}"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode report = json.readTree(resMvc.getResponse().getContentAsString());

        assertEquals("AI_DRAFT", report.path("status").asString());
        assertEquals("REVIEW_PRIVATE", report.path("indexScope").asString());
        assertEquals("AI chỉ hỗ trợ nhận xét; điểm và quyết định chính thức do người kiểm duyệt xác nhận.",
                report.path("disclaimer").asString());
        assertEquals(2, report.path("criteria").size());
        assertFalse(report.path("reviewerChecklist").isEmpty());
        assertEquals(1560, report.path("usage").path("actualInputTokens").asInt());
        assertEquals(420, report.path("usage").path("actualOutputTokens").asInt());
        assertEquals(1980, report.path("usage").path("actualTotalTokens").asInt());
        assertTrue(report.path("usage").path("estimatedCostUsd").isNull());

        verify(aiProvider, times(1)).evaluate(anyString(), anyString());

        // Mở bằng chứng trích dẫn -> 200 OK
        String viewerUrl = report.path("criteria").get(0).path("evidence").get(0).path("viewerUrl").asString();
        assertTrue(viewerUrl.startsWith("/api/reviews/ai/drafts/"));
        mvc.perform(get(viewerUrl).with(user(CustomUserPrincipal.from(adminUser))))
                .andExpect(status().isOk());

        when(translations.translate(any())).thenReturn("Bản dịch thử nghiệm");
        String translationUrl = viewerUrl.replace("/viewer", "/translation");
        mvc.perform(post(translationUrl).with(user(CustomUserPrincipal.from(adminUser))).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.translation").value("Bản dịch thử nghiệm"));
        mvc.perform(post(translationUrl).with(user(CustomUserPrincipal.from(submitterUser))).with(csrf()))
                .andExpect(status().isForbidden());
        verify(translations, times(1)).translate(any());

        // Kiểm tra AuditLog ghi nhận AI tạo phiếu sơ bộ
        assertTrue(auditLogs.findAll().stream().anyMatch(a -> a.getAction() == AuditAction.REVIEW_AI_DRAFT_GENERATED));

        // Trạng thái tài liệu và ApprovalHistory KHÔNG bị thay đổi
        assertEquals(DocumentStatus.SUBMITTED, documents.findById(seeded.doc().getId()).orElseThrow().getStatus());
        assertEquals(0, approvalHistory.count());
    }

    @Test
    void reviewerAnalyzesUnderReviewDocumentAndSubmitsOfficialDecisionViaReviewForm() throws Exception {
        var seeded = seedReviewDocument("Bài giảng An toàn Mạng", DocumentStatus.UNDER_REVIEW, "READY", 8, "chk-v1", true, "REVIEW_PRIVATE");

        // Hàng chờ và trang chi tiết hiển thị nút "AI hỗ trợ kiểm duyệt" cho REVIEWER
        mvc.perform(get("/reviews/pending").with(user(CustomUserPrincipal.from(reviewerUser))))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("AI hỗ trợ kiểm duyệt")));
        mvc.perform(get("/reviews/" + seeded.doc().getId()).with(user(CustomUserPrincipal.from(reviewerUser))))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("review-ai-assist-panel")))
                .andExpect(content().string(containsString("contentQualityScore")));

        when(aiProvider.evaluate(anyString(), anyString())).thenReturn(
                new RubricAiProvider.RubricModelResult(validAssistJson(seeded.chunkIds().get(0), seeded.chunkIds().get(4), seeded.chunkIds().get(7)),
                        "gpt-5-nano", 1300, 350, 1650, 200, 410L));

        // Reviewer phân tích bằng AI
        MvcResult resMvc = mvc.perform(post("/api/reviews/ai/" + seeded.doc().getId() + "/analyze")
                        .with(user(CustomUserPrincipal.from(reviewerUser)))
                        .with(csrf())
                        .contentType("application/json")
                        .content("{\"forceRefresh\":false}"))
                .andExpect(status().isOk())
                .andReturn();
        assertEquals("AI_DRAFT", json.readTree(resMvc.getResponse().getContentAsString()).path("status").asString());
        assertEquals(DocumentStatus.UNDER_REVIEW, documents.findById(seeded.doc().getId()).orElseThrow().getStatus());
        assertEquals(0, approvalHistory.count());

        // Reviewer tự chấm điểm & ra quyết định chính thức qua ReviewForm hiện hữu
        mvc.perform(post("/reviews/" + seeded.doc().getId())
                        .with(user(CustomUserPrincipal.from(reviewerUser)))
                        .with(csrf())
                        .param("action", "APPROVED")
                        .param("contentQualityScore", "4")
                        .param("easeOfUseScore", "5")
                        .param("comment", "Giảng viên tự thẩm định và phê duyệt."))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/reviews/pending"));

        assertEquals(DocumentStatus.APPROVED, documents.findById(seeded.doc().getId()).orElseThrow().getStatus());
        List<ApprovalHistory> hist = approvalHistory.findByDocumentIdOrderByCreatedAtDesc(
                seeded.doc().getId(), org.springframework.data.domain.PageRequest.of(0, 10)).getContent();
        assertEquals(1, hist.size());
        assertEquals(ReviewAction.APPROVED, hist.getFirst().getAction());
        assertEquals(4, hist.getFirst().getContentQualityScore());
        assertNull(hist.getFirst().getTeachingEffectivenessScore());
        assertEquals(5, hist.getFirst().getEaseOfUseScore());
        mvc.perform(get("/reviews/" + seeded.doc().getId())
                        .with(user(CustomUserPrincipal.from(reviewerUser))))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Dễ sử dụng 5/5")))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("Hiệu quả giảng dạy"))));
        assertTrue(auditLogs.findAll().stream().anyMatch(a -> a.getAction() == AuditAction.DOCUMENT_APPROVED));
    }

    @Test
    void resubmittedDocumentComparesAgainstPriorRevisionCommentsAndPreviousVersionChunks() throws Exception {
        // Tạo tài liệu v1 bị yêu cầu chỉnh sửa + có chunk REVIEW_PRIVATE v1 + bản gửi lại v2
        Document doc = new Document();
        doc.setTitle("Giáo trình Kiểm thử Tự động");
        doc.setAuthorName("TS. Trần Văn B");
        doc.setCreatedBy(submitterUser);
        doc.setCategory(defaultCategory);
        doc.setStatus(DocumentStatus.RESUBMITTED);
        doc.setFileName("testing-v2.pdf");
        doc.setFilePath("uploads/testing-v2.pdf");
        doc.setFileType("application/pdf");
        doc.setSubmittedAt(LocalDateTime.now().minusHours(2));
        doc = documents.saveAndFlush(doc);

        DocumentVersion v1 = new DocumentVersion();
        v1.setDocument(doc);
        v1.setVersionNumber(1);
        v1.setFileName("testing-v1.pdf");
        v1.setFilePath("uploads/testing-v1.pdf");
        v1.setChecksum("chk-v1");
        v1.setCurrentVersion(false);
        v1.setCreatedBy(submitterUser);
        v1 = versions.saveAndFlush(v1);

        DocumentVersion v2 = new DocumentVersion();
        v2.setDocument(doc);
        v2.setVersionNumber(2);
        v2.setFileName("testing-v2.pdf");
        v2.setFilePath("uploads/testing-v2.pdf");
        v2.setChecksum("chk-v2");
        v2.setCurrentVersion(true);
        v2.setCreatedBy(submitterUser);
        v2 = versions.saveAndFlush(v2);
        when(storage.checksum("uploads/testing-v2.pdf")).thenReturn("chk-v2");

        ApprovalHistory priorRev = new ApprovalHistory();
        priorRev.setDocument(doc);
        priorRev.setReviewer(reviewerUser);
        priorRev.setAction(ReviewAction.REVISION_REQUESTED);
        priorRev.setOldStatus(DocumentStatus.UNDER_REVIEW);
        priorRev.setNewStatus(DocumentStatus.REVISION_REQUIRED);
        priorRev.setComment("Cần bổ sung ví dụ kiểm thử MockMvc và làm rõ phần bảo mật CSRF.");
        approvalHistory.saveAndFlush(priorRev);

        // Index REVIEW_PRIVATE v1 (SUPERSEDED nhưng vẫn có chunk để so sánh phiên bản cũ)
        insertIndexAndChunks(doc, v1, "SUPERSEDED", 3, "chk-v1", "REVIEW_PRIVATE");
        // Index REVIEW_PRIVATE v2 (READY)
        List<String> v2Chunks = insertIndexAndChunks(doc, v2, "READY", 8, "chk-v2", "REVIEW_PRIVATE");

        String cmpJson = """
                {
                  "contentSummary": "Bản v2 đã cập nhật bổ sung phần ví dụ kiểm thử MockMvc.",
                  "uncoveredAreas": ["Phụ lục cuối tài liệu chưa có trong mẫu."],
                  "criteria": [
                    {"key":"contentQualityScore","suggestedScore":4,"sufficientEvidence":true,"assessment":"Nội dung đạt chuẩn.","strengths":["Rõ ràng"],"issuesToVerify":["Kiểm tra trích dẫn chuẩn"],"evidenceChunkIds":["%s"]},
                    {"key":"teachingEffectivenessScore","suggestedScore":4,"sufficientEvidence":true,"assessment":"Đã có ví dụ MockMvc.","strengths":["Có ví dụ thực hành"],"issuesToVerify":[],"evidenceChunkIds":["%s"]},
                    {"key":"easeOfUseScore","suggestedScore":4,"sufficientEvidence":true,"assessment":"Cấu trúc rõ ràng.","strengths":["Phân mục hợp lý"],"issuesToVerify":[],"evidenceChunkIds":["%s"]}
                  ],
                  "reviewerChecklist": ["Xác nhận lại ví dụ CSRF trong toàn văn PDF v2."],
                  "resubmissionComparison": {
                    "addressedItems": [
                      {"summary": "Đã bổ sung ví dụ thực hành kiểm thử MockMvc theo yêu cầu trước.", "evidenceChunkIds": ["%s"]}
                    ],
                    "unverifiedOrMissingItems": ["Chưa thấy mục giải thích sâu về CSRF trong mẫu chunk đã đọc."],
                    "newChangesToReview": ["Có bổ sung thêm mục kiểm thử hiệu năng cần xem lại."]
                  },
                  "limitations": ["Chỉ đọc mẫu đoạn trích của v1 và v2."]
                }
                """.formatted(v2Chunks.get(0), v2Chunks.get(4), v2Chunks.get(7), v2Chunks.get(4));

        when(aiProvider.evaluate(anyString(), anyString())).thenReturn(
                new RubricAiProvider.RubricModelResult(cmpJson, "gpt-5-nano", 1850, 480, 2330, 200, 610L));

        MvcResult resMvc = mvc.perform(post("/api/reviews/ai/" + doc.getId() + "/analyze")
                        .with(user(CustomUserPrincipal.from(reviewerUser)))
                        .with(csrf())
                        .contentType("application/json")
                        .content("{\"forceRefresh\":false}"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode report = json.readTree(resMvc.getResponse().getContentAsString());
        JsonNode cmp = report.path("resubmissionComparison");
        assertTrue(cmp.path("applicable").asBoolean());
        assertTrue(cmp.path("available").asBoolean());
        assertEquals(1, cmp.path("previousVersionNumber").asInt());
        assertEquals(1, cmp.path("previousRevisionRequests").size());
        assertEquals(1, cmp.path("addressedItems").size());
        assertEquals(1, cmp.path("addressedItems").get(0).path("evidence").size());
        assertEquals(1, cmp.path("unverifiedOrMissingItems").size());
        assertTrue(cmp.path("comparisonDisclaimer").asString().contains("không khẳng định chắc chắn"));
    }

    @Test
    void userSubmitterOutOfScopeReviewerAndRevokedReviewerAreAllBlocked() throws Exception {
        var pending = seedReviewDocument("Hồ sơ bảo mật kiểm duyệt", DocumentStatus.SUBMITTED, "READY", 7, "chk-v1", true, "REVIEW_PRIVATE");
        var draftDoc = seedReviewDocument("Bản nháp riêng của tác giả", DocumentStatus.DRAFT, null, 0, "chk-v1", true, "REVIEW_PRIVATE");

        // 1. USER và SUBMITTER bị chặn 403 trên mọi endpoint trợ lý kiểm duyệt
        for (User unauthorized : List.of(regularUser, submitterUser)) {
            mvc.perform(get("/api/reviews/ai/" + pending.doc().getId() + "/preflight")
                            .with(user(CustomUserPrincipal.from(unauthorized))))
                    .andExpect(status().isForbidden());
            mvc.perform(post("/api/reviews/ai/" + pending.doc().getId() + "/analyze")
                            .with(user(CustomUserPrincipal.from(unauthorized)))
                            .with(csrf())
                            .contentType("application/json")
                            .content("{\"forceRefresh\":false}"))
                    .andExpect(status().isForbidden());
        }

        // 2. REVIEWER không được đọc bản DRAFT ngoài phạm vi hàng chờ -> 403
        mvc.perform(get("/api/reviews/ai/" + draftDoc.doc().getId() + "/preflight")
                        .with(user(CustomUserPrincipal.from(reviewerUser))))
                .andExpect(status().isForbidden());

        // 3. REVIEWER tạo phiếu hợp lệ, sau đó bị thu hồi quyền REVIEWER trong DB -> không thể mở lại phiếu hay trích dẫn
        when(aiProvider.evaluate(anyString(), anyString())).thenReturn(
                new RubricAiProvider.RubricModelResult(validAssistJson(pending.chunkIds().get(0), pending.chunkIds().get(3), pending.chunkIds().get(6)),
                        "gpt-5-nano", 1200, 300, 1500, 200, 300L));
        MvcResult createdMvc = mvc.perform(post("/api/reviews/ai/" + pending.doc().getId() + "/analyze")
                        .with(user(CustomUserPrincipal.from(reviewerUser)))
                        .with(csrf())
                        .contentType("application/json")
                        .content("{\"forceRefresh\":false}"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode created = json.readTree(createdMvc.getResponse().getContentAsString());
        String draftId = created.path("draftId").asString();
        String viewerUrl = created.path("criteria").get(0).path("evidence").get(0).path("viewerUrl").asString();

        // Thu hồi quyền REVIEWER trực tiếp trong DB nhưng vẫn giữ CustomUserPrincipal cũ để mô phỏng phiên cũ
        CustomUserPrincipal stalePrincipal = CustomUserPrincipal.from(reviewerUser);
        reviewerUser.setRoles(Set.of(roleUser));
        users.saveAndFlush(reviewerUser);

        mvc.perform(get("/api/reviews/ai/drafts/" + draftId).with(user(stalePrincipal)))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(viewerUrl).with(user(stalePrincipal)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void missingFailedEmptyPublicOnlyAndStaleIndexesNeverCallOpenAi() throws Exception {
        var noIndex = seedReviewDocument("Chưa có index", DocumentStatus.SUBMITTED, null, 0, "chk-v1", true, "REVIEW_PRIVATE");
        var failed = seedReviewDocument("Index lỗi", DocumentStatus.SUBMITTED, "FAILED", 0, "chk-v1", true, "REVIEW_PRIVATE");
        var empty = seedReviewDocument("Index rỗng", DocumentStatus.SUBMITTED, "READY", 0, "chk-v1", true, "REVIEW_PRIVATE");
        var stale = seedReviewDocument("Index phiên bản cũ", DocumentStatus.SUBMITTED, "READY", 6, "chk-v1", false, "REVIEW_PRIVATE");
        var publicOnly = seedReviewDocument("Chỉ có index PUBLIC không hợp lệ cho review", DocumentStatus.SUBMITTED, "READY", 6, "chk-v1", true, "PUBLIC");

        assertAnalyzeBlocked(noIndex.doc().getId(), "NO_INDEX_AVAILABLE");
        assertAnalyzeBlocked(failed.doc().getId(), "INDEX_FAILED");
        assertAnalyzeBlocked(empty.doc().getId(), "INDEX_EMPTY");
        assertAnalyzeBlocked(stale.doc().getId(), "INDEX_STALE_VERSION");
        assertAnalyzeBlocked(publicOnly.doc().getId(), "NO_INDEX_AVAILABLE");

        verifyNoInteractions(aiProvider);
    }

    @Test
    void fakeCitationsAreDroppedCacheReusedReanalyzeRateLimitedAndVersionChangeInvalidatesEvidence() throws Exception {
        var seeded = seedReviewDocument("Học liệu kiểm chứng độ tin cậy", DocumentStatus.SUBMITTED, "READY", 8, "chk-v1", true, "REVIEW_PRIVATE");

        // Model trả điểm 7 và chunk giả -> bị loại bỏ an toàn
        String noisyJson = """
                {
                  "contentSummary": "Tóm tắt sơ bộ.",
                  "uncoveredAreas": [],
                  "criteria": [
                    {"key":"contentQualityScore","suggestedScore":7,"sufficientEvidence":true,"assessment":"Điểm sai","strengths":["X"],"issuesToVerify":[],"evidenceChunkIds":["%s"]},
                    {"key":"teachingEffectivenessScore","suggestedScore":5,"sufficientEvidence":true,"assessment":"Nguồn giả","strengths":["Y"],"issuesToVerify":[],"evidenceChunkIds":["chunk-fake-999"]},
                    {"key":"easeOfUseScore","suggestedScore":4,"sufficientEvidence":true,"assessment":"Ổn","strengths":["Z"],"issuesToVerify":[],"evidenceChunkIds":["%s","chunk-fake-888"]}
                  ],
                  "reviewerChecklist": ["Kiểm tra lại toàn văn"],
                  "resubmissionComparison": null,
                  "limitations": []
                }
                """.formatted(seeded.chunkIds().get(0), seeded.chunkIds().get(4));

        when(aiProvider.evaluate(anyString(), anyString())).thenReturn(
                new RubricAiProvider.RubricModelResult(noisyJson, "gpt-5-nano", 1100, 310, 1410, 200, 350L));

        // 1. Lần 1 -> gọi OpenAI 1 lần, lọc điểm 7 và 2 chunk giả
        MvcResult firstMvc = mvc.perform(post("/api/reviews/ai/" + seeded.doc().getId() + "/analyze")
                        .with(user(CustomUserPrincipal.from(reviewerUser)))
                        .with(csrf())
                        .contentType("application/json")
                        .content("{\"forceRefresh\":false}"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode first = json.readTree(firstMvc.getResponse().getContentAsString());
        assertTrue(first.path("criteria").get(0).path("suggestedScore").isNull());
        assertEquals(2, first.path("criteria").size());
        assertEquals(1, first.path("criteria").get(1).path("evidence").size());
        assertEquals(1, first.path("droppedInvalidCitations").asInt());

        // 2. Mở lại (forceRefresh=false) -> dùng cache, 0 lượt gọi OpenAI mới + ghi audit VIEWED
        MvcResult cachedMvc = mvc.perform(post("/api/reviews/ai/" + seeded.doc().getId() + "/analyze")
                        .with(user(CustomUserPrincipal.from(reviewerUser)))
                        .with(csrf())
                        .contentType("application/json")
                        .content("{\"forceRefresh\":false}"))
                .andExpect(status().isOk())
                .andReturn();
        assertTrue(json.readTree(cachedMvc.getResponse().getContentAsString()).path("reusedFromCache").asBoolean());
        verify(aiProvider, times(1)).evaluate(anyString(), anyString());
        assertTrue(auditLogs.findAll().stream().anyMatch(a -> a.getAction() == AuditAction.REVIEW_AI_DRAFT_VIEWED));

        // 3. Phân tích lại (forceRefresh=true): giới hạn 2 lượt/giờ -> lượt 1 & 2 OK, lượt 3 trả 429
        for (int i = 0; i < 2; i++) {
            mvc.perform(post("/api/reviews/ai/" + seeded.doc().getId() + "/analyze")
                            .with(user(CustomUserPrincipal.from(reviewerUser)))
                            .with(csrf())
                            .contentType("application/json")
                            .content("{\"forceRefresh\":true}"))
                    .andExpect(status().isOk());
        }
        mvc.perform(post("/api/reviews/ai/" + seeded.doc().getId() + "/analyze")
                        .with(user(CustomUserPrincipal.from(reviewerUser)))
                        .with(csrf())
                        .contentType("application/json")
                        .content("{\"forceRefresh\":true}"))
                .andExpect(status().isTooManyRequests());
        verify(aiProvider, times(3)).evaluate(anyString(), anyString());

        // 4. Đổi file/phiên bản sang v2 -> lịch sử gắn "Thuộc phiên bản cũ", mở trích dẫn bản cũ bị chặn 409
        Document doc = documents.findById(seeded.doc().getId()).orElseThrow();
        DocumentVersion v1 = versions.findById(seeded.version().getId()).orElseThrow();
        v1.setCurrentVersion(false);
        versions.saveAndFlush(v1);

        DocumentVersion v2 = new DocumentVersion();
        v2.setDocument(doc);
        v2.setVersionNumber(2);
        v2.setFileName("updated-v2.pdf");
        v2.setFilePath("uploads/updated-v2.pdf");
        v2.setChecksum("chk-v2");
        v2.setCurrentVersion(true);
        v2.setCreatedBy(submitterUser);
        versions.saveAndFlush(v2);

        doc.setFileName("updated-v2.pdf");
        doc.setFilePath("uploads/updated-v2.pdf");
        documents.saveAndFlush(doc);
        when(storage.checksum("uploads/updated-v2.pdf")).thenReturn("chk-v2");

        MvcResult histMvc = mvc.perform(get("/api/reviews/ai/" + doc.getId() + "/history")
                        .with(user(CustomUserPrincipal.from(reviewerUser))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode hist = json.readTree(histMvc.getResponse().getContentAsString());
        assertTrue(hist.size() >= 1);
        assertTrue(hist.get(0).path("staleVersion").asBoolean());
        assertTrue(hist.get(0).path("versionBadgeLabel").asString().contains("Thuộc phiên bản cũ"));

        String oldViewerUrl = first.path("criteria").get(1).path("evidence").get(0).path("viewerUrl").asString();
        mvc.perform(get(oldViewerUrl).with(user(CustomUserPrincipal.from(reviewerUser))))
                .andExpect(status().isConflict());
    }

    private void assertAnalyzeBlocked(long docId, String expectedCode) throws Exception {
        MvcResult result = mvc.perform(post("/api/reviews/ai/" + docId + "/analyze")
                        .with(user(CustomUserPrincipal.from(reviewerUser)))
                        .with(csrf())
                        .contentType("application/json")
                        .content("{\"forceRefresh\":false}"))
                .andExpect(status().isConflict())
                .andReturn();
        assertEquals(expectedCode, json.readTree(result.getResponse().getContentAsString()).path("code").asString());
    }

    private String validAssistJson(String c1, String c2, String c3) {
        return """
                {
                  "contentSummary": "Tài liệu trình bày khái niệm cốt lõi, ví dụ thực hành và tổng kết chương rõ ràng.",
                  "uncoveredAreas": ["Các phụ lục bài tập mở rộng ở cuối file không nằm trong mẫu."],
                  "criteria": [
                    {"key":"contentQualityScore","suggestedScore":4,"sufficientEvidence":true,"assessment":"Nội dung học thuật chặt chẽ.","strengths":["Khái niệm rõ ràng"],"issuesToVerify":["Đối chiếu nguồn trích dẫn"],"evidenceChunkIds":["%s"]},
                    {"key":"teachingEffectivenessScore","suggestedScore":4,"sufficientEvidence":true,"assessment":"Có ví dụ minh họa thực tế.","strengths":["Ví dụ dễ theo dõi"],"issuesToVerify":["Kiểm tra độ khó bài tập"],"evidenceChunkIds":["%s"]},
                    {"key":"easeOfUseScore","suggestedScore":4,"sufficientEvidence":true,"assessment":"Phân chia mục mạch lạc.","strengths":["Cấu trúc nhất quán"],"issuesToVerify":["Xem lại định dạng bảng biểu"],"evidenceChunkIds":["%s"]}
                  ],
                  "reviewerChecklist": [
                    "Kiểm tra toàn văn các phần không nằm trong mẫu chunk.",
                    "Xác minh tính bản quyền và nguồn trích dẫn học thuật."
                  ],
                  "resubmissionComparison": null,
                  "limitations": ["Chỉ dựa trên mẫu đoạn trích đại diện."]
                }
                """.formatted(c1, c2, c3);
    }

    private record SeededReviewDoc(Document doc, DocumentVersion version, List<String> chunkIds) {}

    private SeededReviewDoc seedReviewDocument(String title, DocumentStatus status, String indexStatus,
                                               int chunkCount, String checksum, boolean matchingFingerprint,
                                               String scopeType) {
        Document doc = new Document();
        doc.setTitle(title);
        doc.setDescription("Mô tả " + title);
        doc.setAuthorName("PGS. TS. Nguyễn Văn A");
        doc.setCreatedBy(submitterUser);
        doc.setCategory(defaultCategory);
        doc.setStatus(status);
        doc.setFileName("review-doc.pdf");
        doc.setFilePath("uploads/review-" + UUID.randomUUID() + ".pdf");
        doc.setFileType("application/pdf");
        doc.setSubmittedAt(LocalDateTime.now().minusHours(5));
        doc = documents.saveAndFlush(doc);

        DocumentVersion v = new DocumentVersion();
        v.setDocument(doc);
        v.setVersionNumber(1);
        v.setFileName(doc.getFileName());
        v.setFilePath(doc.getFilePath());
        v.setChecksum(checksum);
        v.setCurrentVersion(true);
        v.setCreatedBy(submitterUser);
        v = versions.saveAndFlush(v);

        if (indexStatus == null) {
            return new SeededReviewDoc(doc, v, List.of());
        }
        String fp = matchingFingerprint
                ? AssistantAccessPolicy.hash(doc.getFilePath() + ":" + checksum + ":" + v.getId())
                : AssistantAccessPolicy.hash("outdated-fp-" + doc.getId());
        List<String> chunkIds = insertIndexWithFingerprint(doc, v, indexStatus, chunkCount, fp, scopeType);
        return new SeededReviewDoc(doc, v, chunkIds);
    }

    private List<String> insertIndexAndChunks(Document doc, DocumentVersion v, String status, int chunkCount,
                                              String checksum, String scopeType) {
        String fp = AssistantAccessPolicy.hash(v.getFilePath() + ":" + checksum + ":" + v.getId());
        return insertIndexWithFingerprint(doc, v, status, chunkCount, fp, scopeType);
    }

    private List<String> insertIndexWithFingerprint(Document doc, DocumentVersion v, String status, int chunkCount,
                                                    String fingerprint, String scopeType) {
        String indexId = UUID.randomUUID().toString();
        String algorithm = "REVIEW_PRIVATE".equals(scopeType) ? "review-private-v1" : AssistantIndexService.algorithm(properties);
        LocalDateTime now = LocalDateTime.now();

        jdbc.update("""
                insert into assistant_indexes(
                    id, document_id, version_id, fingerprint, file_path, file_name, version_number,
                    algorithm, scope_type, status, attempts, next_attempt_at, chunk_count, partial_content, created_at, finished_at
                ) values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                """, indexId, doc.getId(), v.getId(), fingerprint, v.getFilePath(), v.getFileName(), v.getVersionNumber(),
                algorithm, scopeType, status, 1, now, chunkCount, false, now, now);

        List<String> chunkIds = new ArrayList<>();
        for (int i = 0; i < chunkCount; i++) {
            String cid = "rchunk-" + doc.getId() + "-v" + v.getVersionNumber() + "-" + i;
            String content = switch (i) {
                case 0 -> "Mở đầu và mục tiêu học tập: tài liệu cung cấp kiến thức hệ thống, chuẩn đầu ra rõ ràng và hướng dẫn tự học cho sinh viên ngành công nghệ thông tin.";
                case 4 -> "Ví dụ thực hành và bài tập kiểm thử MockMvc: hướng dẫn từng bước viết test cho endpoint Spring Security, đối chiếu kết quả thực thi và phân tích lỗi phổ biến.";
                default -> "Nội dung chính chương " + (i + 1)
                        + " trình bày chi tiết nguyên lý thiết kế hệ thống, mô hình dữ liệu quan hệ, đánh giá hiệu năng và kết luận tổng hợp tài liệu tham khảo.";
            };
            jdbc.update("""
                    insert into assistant_chunks(id, index_id, ordinal, page_number, section_label, content)
                    values (?,?,?,?,?,?)
                    """, cid, indexId, i, i + 1, "Chương " + (i + 1), content);
            chunkIds.add(cid);
        }
        return chunkIds;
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
}
