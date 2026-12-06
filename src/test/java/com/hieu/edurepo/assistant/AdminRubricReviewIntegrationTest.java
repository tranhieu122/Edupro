package com.hieu.edurepo.assistant;

import com.hieu.edurepo.assistant.retrieval.AssistantIndexService;
import com.hieu.edurepo.assistant.security.AssistantAccessPolicy;
import com.hieu.edurepo.assistant.provider.RubricAiProvider;
import com.hieu.edurepo.assistant.provider.SourceTranslationService;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.entity.*;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.repository.*;
import com.hieu.edurepo.security.CustomUserPrincipal;
import com.hieu.edurepo.service.FileStorageService;
import com.hieu.edurepo.service.DocumentService;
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
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:admin-rubric-review-tests;MODE=MySQL;DB_CLOSE_DELAY=-1",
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
class AdminRubricReviewIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired CategoryRepository categories;
    @Autowired DocumentRepository documents;
    @Autowired DocumentVersionRepository versions;
    @Autowired ApprovalHistoryRepository approvalHistory;
    @Autowired AssistantProperties properties;
    @Autowired AssistantIndexService indexes;
    @Autowired DocumentService documentService;

    @MockitoBean RubricAiProvider aiProvider;
    @MockitoBean FileStorageService storage;
    @MockitoBean SourceTranslationService translations;

    private User adminUser;
    private User reviewerUser;
    private User submitterUser;
    private User regularUser;
    private Category defaultCategory;

    @BeforeEach
    void setUp() {
        jdbc.update("delete from assistant_usage");
        jdbc.update("delete from assistant_rubric_drafts");
        jdbc.update("delete from assistant_chunks");
        jdbc.update("delete from assistant_indexes");
        approvalHistory.deleteAll();
        versions.deleteAll();
        documents.deleteAll();
        categories.deleteAll();
        users.deleteAll();

        properties.setRubricInputPricePerMillionUsd(null);
        properties.setRubricOutputPricePerMillionUsd(null);

        Role rUser = ensureRole(RoleName.USER);
        Role rSubmitter = ensureRole(RoleName.SUBMITTER);
        Role rReviewer = ensureRole(RoleName.REVIEWER);
        Role rAdmin = ensureRole(RoleName.ADMIN);

        adminUser = saveUser("admin_rubric", "admin.rubric@edurepo.local", "Quản Trị Thẩm Định", Set.of(rUser, rAdmin));
        reviewerUser = saveUser("rev_rubric", "rev.rubric@edurepo.local", "Giảng Viên Duyệt", Set.of(rUser, rReviewer));
        submitterUser = saveUser("sub_rubric", "sub.rubric@edurepo.local", "Tác Giả Nộp Bài", Set.of(rUser, rSubmitter));
        regularUser = saveUser("user_rubric", "user.rubric@edurepo.local", "Sinh Viên", Set.of(rUser));

        Category c = new Category();
        c.setName("Công Nghệ Phần Mềm");
        defaultCategory = categories.saveAndFlush(c);

        when(storage.checksum(anyString())).thenReturn("chk-v1");
        when(storage.load(anyString())).thenReturn(new ByteArrayResource("fake-pdf-content".getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void submissionAndResubmissionEnqueuePrivateIndexWithoutEmbedding() {
        Document fresh = new Document();
        fresh.setTitle("Tài liệu mới cần duyệt");
        fresh.setCategory(defaultCategory);
        fresh.setFileName("sample.pdf");
        fresh.setFilePath("uploads/new-private.pdf");
        fresh.setFileType("application/pdf");
        Document submitted = documentService.submitNew(fresh, submitterUser);
        assertEquals(DocumentStatus.SUBMITTED, submitted.getStatus());
        assertEquals(1, jdbc.queryForObject("select count(*) from assistant_indexes where document_id=? and scope_type='REVIEW_PRIVATE' and status='QUEUED'",
                Integer.class, submitted.getId()));

        submitted.setStatus(DocumentStatus.REVISION_REQUIRED);
        documents.saveAndFlush(submitted);
        Document resubmitted = documentService.submit(submitted.getId(), submitterUser);
        assertEquals(DocumentStatus.RESUBMITTED, resubmitted.getStatus());
        assertEquals(1, jdbc.queryForObject("select count(*) from assistant_indexes where document_id=? and scope_type='REVIEW_PRIVATE'",
                Integer.class, submitted.getId()));
        verifyNoInteractions(aiProvider);
    }

    @Test
    void privateReviewIndexIsAvailableOnlyToAdminAndNeverBecomesPublicIndex() throws Exception {
        var seeded = seedDocumentWithIndex("Bản nộp riêng tư", DocumentStatus.SUBMITTED,
                "READY", 8, "chk-v1", true);
        jdbc.update("update assistant_indexes set scope_type='REVIEW_PRIVATE', algorithm='review-private-v1' where id=?",
                seeded.indexId());

        var response = mvc.perform(get("/api/admin/assistant/rubric/" + seeded.doc().getId() + "/preflight")
                        .with(user(CustomUserPrincipal.from(adminUser))))
                .andExpect(status().isOk()).andReturn();
        assertEquals("READY", json.readTree(response.getResponse().getContentAsString())
                .path("preflightStatus").asString());
        assertEquals(0, jdbc.queryForObject("select count(*) from assistant_chunk_embeddings where index_id=?",
                Integer.class, seeded.indexId()));
        for (User denied : List.of(regularUser, submitterUser, reviewerUser)) {
            mvc.perform(get("/api/admin/assistant/rubric/" + seeded.doc().getId() + "/preflight")
                    .with(user(CustomUserPrincipal.from(denied))))
                    .andExpect(status().isForbidden());
        }
        assertEquals(0, jdbc.queryForObject("select count(*) from assistant_indexes where id=? and scope_type='PUBLIC'",
                Integer.class, seeded.indexId()));
        seeded.doc().setStatus(DocumentStatus.PUBLISHED);
        seeded.doc().setPublishedAt(LocalDateTime.now());
        documents.saveAndFlush(seeded.doc());
        assertEquals("NOT_INDEXED", indexes.status(seeded.doc().getId()).status());
        verifyNoInteractions(aiProvider);
    }

    @Test
    void publishedDocumentWithReadyChunksGeneratesVerifiedDraftWithoutMutatingStatusOrApprovalHistory() throws Exception {
        var seeded = seedDocumentWithIndex("Giáo trình Kiến trúc Phần mềm", DocumentStatus.PUBLISHED, "READY", 10, "chk-v1", true);

        // 1. Preflight -> READY, 0 lượt gọi OpenAI
        MvcResult preflightMvc = mvc.perform(get("/api/admin/assistant/rubric/" + seeded.doc().getId() + "/preflight")
                        .with(user(CustomUserPrincipal.from(adminUser))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode preflight = json.readTree(preflightMvc.getResponse().getContentAsString());
        assertEquals("READY", preflight.path("preflightStatus").asString());
        assertTrue(preflight.path("canEvaluate").asBoolean());
        assertTrue(preflight.path("plannedSampleChunkCount").asInt() >= 6);
        assertTrue(preflight.path("estimatedInputTokens").asInt() > 0);
        verifyNoInteractions(aiProvider);

        // Mock phản hồi hợp lệ từ OpenAI dùng đúng chunkId đầu & cuối của tài liệu
        String validModelJson = """
                {
                  "overallSummary": "Tài liệu trình bày mạch lạc mục tiêu, kiến trúc và có ví dụ thực hành trong các đoạn trích.",
                  "criteria": [
                    {
                      "key": "contentQualityScore",
                      "suggestedScore": 4,
                      "sufficientEvidence": true,
                      "assessment": "Nội dung học thuật rõ ràng, giải thích tốt nguyên lý thiết kế.",
                      "strengths": ["Trình bày rõ khái niệm cốt lõi"],
                      "areasToVerify": ["Kiểm tra thêm độ đầy đủ phần bảo mật nâng cao"],
                      "evidenceChunkIds": ["%s", "%s"]
                    },
                    {
                      "key": "teachingEffectivenessScore",
                      "suggestedScore": 4,
                      "sufficientEvidence": true,
                      "assessment": "Có ví dụ thực hành và hướng dẫn học tập cụ thể.",
                      "strengths": ["Có bài tập áp dụng"],
                      "areasToVerify": ["Kiểm tra đáp án gợi ý cho sinh viên"],
                      "evidenceChunkIds": ["%s"]
                    },
                    {
                      "key": "easeOfUseScore",
                      "suggestedScore": null,
                      "sufficientEvidence": false,
                      "assessment": "Mẫu đoạn trích chưa thể hiện đầy đủ định dạng hình vẽ của toàn bộ PDF.",
                      "strengths": [],
                      "areasToVerify": ["Kiểm tra bố cục trực quan khi mở toàn văn PDF"],
                      "evidenceChunkIds": []
                    }
                  ],
                  "limitations": ["Chỉ xem mẫu đoạn trích, chưa đọc toàn bộ tài liệu."]
                }
                """.formatted(seeded.chunkIds().get(0), seeded.chunkIds().get(9), seeded.chunkIds().get(4));

        when(aiProvider.evaluate(anyString(), anyString())).thenReturn(
                new RubricAiProvider.RubricModelResult(validModelJson, "gpt-5-nano", 1420, 380, 1800, 200, 640L));

        // 2. Evaluate -> gọi OpenAI đúng 1 lần
        MvcResult evalMvc = mvc.perform(post("/api/admin/assistant/rubric/" + seeded.doc().getId() + "/evaluate")
                        .with(user(CustomUserPrincipal.from(adminUser)))
                        .with(csrf())
                        .contentType("application/json")
                        .content("{\"forceRefresh\":false}"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode report = json.readTree(evalMvc.getResponse().getContentAsString());

        assertEquals("AI_DRAFT", report.path("status").asString());
        assertEquals("Bản nhận xét AI — chưa phải phê duyệt", report.path("badgeLabel").asString());
        assertEquals(seeded.doc().getId(), report.path("documentId").asLong());
        assertEquals(seeded.version().getId(), report.path("versionId").asLong());
        assertFalse(report.path("reusedFromCache").asBoolean());
        assertFalse(report.path("staleVersion").asBoolean());
        assertEquals(0, report.path("droppedInvalidCitations").asInt());
        assertEquals(2, report.path("criteria").size());

        // Kiểm tra tiêu chí 1 (đủ căn cứ) & tiêu chí 2 (chưa đủ căn cứ)
        JsonNode c1 = report.path("criteria").get(0);
        assertEquals(4, c1.path("suggestedScore").asInt());
        assertTrue(c1.path("sufficientEvidence").asBoolean());
        assertEquals(2, c1.path("evidence").size());
        String evidenceViewerUrl = c1.path("evidence").get(0).path("viewerUrl").asString();
        assertTrue(evidenceViewerUrl.startsWith("/api/admin/assistant/rubric/drafts/"));

        JsonNode c3 = report.path("criteria").get(1);
        assertTrue(c3.path("suggestedScore").isNull());
        assertFalse(c3.path("sufficientEvidence").asBoolean());
        assertEquals("Chưa đủ căn cứ", c3.path("statusLabel").asString());

        // Kiểm tra token thực tế & không bịa chi phí khi chưa cấu hình đơn giá
        assertEquals(1420, report.path("usage").path("actualInputTokens").asInt());
        assertEquals(380, report.path("usage").path("actualOutputTokens").asInt());
        assertEquals(1800, report.path("usage").path("actualTotalTokens").asInt());
        assertFalse(report.path("usage").path("pricingConfigured").asBoolean());
        assertTrue(report.path("usage").path("estimatedCostUsd").isNull());

        verify(aiProvider, times(1)).evaluate(anyString(), anyString());

        // 3. Mở trang xem bằng chứng trích dẫn -> 200 OK cho ADMIN
        mvc.perform(get(evidenceViewerUrl).with(user(CustomUserPrincipal.from(adminUser))))
                .andExpect(status().isOk());

        when(translations.translate(any())).thenReturn("Bản dịch thử nghiệm");
        String translationUrl = evidenceViewerUrl.replace("/viewer", "/translation");
        mvc.perform(post(translationUrl).with(user(CustomUserPrincipal.from(adminUser))).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.translation").value("Bản dịch thử nghiệm"));
        mvc.perform(post(translationUrl).with(user(CustomUserPrincipal.from(reviewerUser))).with(csrf()))
                .andExpect(status().isForbidden());
        verify(translations, times(1)).translate(any());

        // 4. Đảm bảo KHÔNG thay đổi trạng thái tài liệu và KHÔNG ghi vào ApprovalHistory
        Document reloaded = documents.findById(seeded.doc().getId()).orElseThrow();
        assertEquals(DocumentStatus.PUBLISHED, reloaded.getStatus());
        assertEquals(0, approvalHistory.count(), "Không được ghi điểm duyệt hay lịch sử phê duyệt chính thức");
    }

    @Test
    void pendingDocumentWithoutIndexReturnsNoIndexAvailableAndNeverCallsOpenAi() throws Exception {
        var pending = seedDocumentWithIndex("Đề cương đang chờ duyệt", DocumentStatus.SUBMITTED, null, 0, "chk-v1", true);

        MvcResult preflightMvc = mvc.perform(get("/api/admin/assistant/rubric/" + pending.doc().getId() + "/preflight")
                        .with(user(CustomUserPrincipal.from(adminUser))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode preflight = json.readTree(preflightMvc.getResponse().getContentAsString());
        assertEquals("NO_INDEX_AVAILABLE", preflight.path("preflightStatus").asString());
        assertFalse(preflight.path("canEvaluate").asBoolean());
        assertEquals("Tài liệu này chưa có chunk hợp lệ để AI nhận xét. Chưa thực hiện đánh giá.",
                preflight.path("message").asString());

        MvcResult evalMvc = mvc.perform(post("/api/admin/assistant/rubric/" + pending.doc().getId() + "/evaluate")
                        .with(user(CustomUserPrincipal.from(adminUser)))
                        .with(csrf())
                        .contentType("application/json")
                        .content("{\"forceRefresh\":false}"))
                .andExpect(status().isConflict())
                .andReturn();
        JsonNode err = json.readTree(evalMvc.getResponse().getContentAsString());
        assertEquals("NO_INDEX_AVAILABLE", err.path("code").asString());

        verifyNoInteractions(aiProvider);
        assertEquals(DocumentStatus.SUBMITTED, documents.findById(pending.doc().getId()).orElseThrow().getStatus());
        assertEquals(0, approvalHistory.count());
    }

    @Test
    void failedEmptyAndStaleIndexesNeverCallOpenAi() throws Exception {
        var failedDoc = seedDocumentWithIndex("Tài liệu index lỗi", DocumentStatus.PUBLISHED, "FAILED", 0, "chk-v1", true);
        var emptyDoc = seedDocumentWithIndex("Tài liệu index rỗng", DocumentStatus.PUBLISHED, "READY", 0, "chk-v1", true);
        var staleDoc = seedDocumentWithIndex("Tài liệu index cũ", DocumentStatus.PUBLISHED, "READY", 6, "chk-v1", false);

        assertEvaluateBlocked(failedDoc.doc().getId(), "INDEX_FAILED");
        assertEvaluateBlocked(emptyDoc.doc().getId(), "INDEX_EMPTY");
        assertEvaluateBlocked(staleDoc.doc().getId(), "INDEX_STALE_VERSION");

        verifyNoInteractions(aiProvider);
    }

    @Test
    void invalidScoreAndFakeChunkCitationsAreSanitizedAndTimeoutDoesNotCreateFakeDraft() throws Exception {
        var seeded = seedDocumentWithIndex("Tài liệu kiểm tra validate AI", DocumentStatus.PUBLISHED, "READY", 8, "chk-v1", true);

        // Trường hợp 1: Điểm 9 ngoài thang 1..5 + chunkId giả "fake-chunk-999"
        String badModelJson = """
                {
                  "overallSummary": "Tài liệu rất tuyệt vời toàn diện 100%%.",
                  "criteria": [
                    {
                      "key": "contentQualityScore",
                      "suggestedScore": 9,
                      "sufficientEvidence": true,
                      "assessment": "Điểm vượt khung 1..5",
                      "strengths": ["Điểm mạnh"],
                      "areasToVerify": [],
                      "evidenceChunkIds": ["%s"]
                    },
                    {
                      "key": "teachingEffectivenessScore",
                      "suggestedScore": 5,
                      "sufficientEvidence": true,
                      "assessment": "Nhận xét viện dẫn nguồn giả mạo",
                      "strengths": ["Nguồn giả"],
                      "areasToVerify": [],
                      "evidenceChunkIds": ["fake-chunk-999"]
                    },
                    {
                      "key": "easeOfUseScore",
                      "suggestedScore": 4,
                      "sufficientEvidence": true,
                      "assessment": "Có 1 nguồn thật và 1 nguồn giả.",
                      "strengths": ["Bố cục ổn"],
                      "areasToVerify": ["Kiểm tra thêm"],
                      "evidenceChunkIds": ["%s", "fake-chunk-888"]
                    }
                  ],
                  "limitations": []
                }
                """.formatted(seeded.chunkIds().get(0), seeded.chunkIds().get(2));

        when(aiProvider.evaluate(anyString(), anyString())).thenReturn(
                new RubricAiProvider.RubricModelResult(badModelJson, "gpt-5-nano", 900, 260, 1160, 200, 410L));

        MvcResult res = mvc.perform(post("/api/admin/assistant/rubric/" + seeded.doc().getId() + "/evaluate")
                        .with(user(CustomUserPrincipal.from(adminUser)))
                        .with(csrf())
                        .contentType("application/json")
                        .content("{\"forceRefresh\":false}"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode report = json.readTree(res.getResponse().getContentAsString());

        // Tiêu chí 1: điểm 9 -> bị hủy về null & đánh dấu Chưa đủ căn cứ
        assertTrue(report.path("criteria").get(0).path("suggestedScore").isNull());
        assertFalse(report.path("criteria").get(0).path("sufficientEvidence").asBoolean());

        // Tiêu chí 2: giữ nguồn thật, bỏ nguồn giả; tiêu chí cũ ngoài rubric bị bỏ qua.
        assertEquals(4, report.path("criteria").get(1).path("suggestedScore").asInt());
        assertEquals(1, report.path("criteria").get(1).path("evidence").size());
        assertEquals(seeded.chunkIds().get(2), report.path("criteria").get(1).path("evidence").get(0).path("chunkId").asString());
        assertEquals(1, report.path("droppedInvalidCitations").asInt());

        // Chỉ gọi OpenAI đúng 1 lần, không tự gọi lại khi thiếu bằng chứng
        verify(aiProvider, times(1)).evaluate(anyString(), anyString());

        // Trường hợp 2: Timeout -> trả 504, không tạo thêm phiếu giả
        int draftsBeforeTimeout = countDrafts();
        when(aiProvider.evaluate(anyString(), anyString()))
                .thenThrow(new AssistantFailure(504, "PROVIDER_TIMEOUT", "OpenAI phản hồi quá thời gian cho phép."));

        mvc.perform(post("/api/admin/assistant/rubric/" + seeded.doc().getId() + "/evaluate")
                        .with(user(CustomUserPrincipal.from(adminUser)))
                        .with(csrf())
                        .contentType("application/json")
                        .content("{\"forceRefresh\":true}"))
                .andExpect(status().isGatewayTimeout());
        assertEquals(draftsBeforeTimeout, countDrafts(), "Timeout không được lưu phiếu giả");
    }

    @Test
    void nonAdminIsBlockedFromAllRubricEndpointsAndUiHidesAdminControls() throws Exception {
        var seeded = seedDocumentWithIndex("Tài liệu kiểm tra quyền", DocumentStatus.PUBLISHED, "READY", 6, "chk-v1", true);

        for (User nonAdmin : List.of(regularUser, submitterUser, reviewerUser)) {
            mvc.perform(get("/api/admin/assistant/rubric/" + seeded.doc().getId() + "/preflight")
                            .with(user(CustomUserPrincipal.from(nonAdmin))))
                    .andExpect(status().isForbidden());

            mvc.perform(post("/api/admin/assistant/rubric/" + seeded.doc().getId() + "/evaluate")
                            .with(user(CustomUserPrincipal.from(nonAdmin)))
                            .with(csrf())
                            .contentType("application/json")
                            .content("{\"forceRefresh\":false}"))
                    .andExpect(status().isForbidden());

            mvc.perform(get("/assistant").with(user(CustomUserPrincipal.from(nonAdmin))))
                    .andExpect(status().isOk())
                    .andExpect(content().string(not(containsString("rubric-review-dialog"))))
                    .andExpect(content().string(not(containsString("AI nhận xét sơ bộ"))));
        }

        // ADMIN thấy nút và nhãn cảnh báo, không có nút phê duyệt tự động
        mvc.perform(get("/assistant").with(user(CustomUserPrincipal.from(adminUser))))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("AI nhận xét sơ bộ")))
                .andExpect(content().string(containsString("Bản nhận xét AI — chưa phải phê duyệt")))
                .andExpect(content().string(not(containsString("Phê duyệt tự động"))));

        verifyNoInteractions(aiProvider);
    }

    @Test
    void reopeningSameDraftReusesCacheAndNewVersionMarksOldDraftAsStale() throws Exception {
        var seeded = seedDocumentWithIndex("Tài liệu theo dõi phiên bản", DocumentStatus.PUBLISHED, "READY", 8, "chk-v1", true);
        String validJson = """
                {
                  "overallSummary": "Nhận xét sơ bộ bản v1.",
                  "criteria": [
                    {"key":"contentQualityScore","suggestedScore":4,"sufficientEvidence":true,"assessment":"Tốt","strengths":["Rõ"],"areasToVerify":[],"evidenceChunkIds":["%s"]},
                    {"key":"teachingEffectivenessScore","suggestedScore":3,"sufficientEvidence":true,"assessment":"Ổn","strengths":["Có ví dụ"],"areasToVerify":[],"evidenceChunkIds":["%s"]},
                    {"key":"easeOfUseScore","suggestedScore":4,"sufficientEvidence":true,"assessment":"Dễ đọc","strengths":["Mạch lạc"],"areasToVerify":[],"evidenceChunkIds":["%s"]}
                  ],
                  "limitations": ["Chỉ dựa trên mẫu chunk."]
                }
                """.formatted(seeded.chunkIds().get(0), seeded.chunkIds().get(4), seeded.chunkIds().get(7));

        when(aiProvider.evaluate(anyString(), anyString())).thenReturn(
                new RubricAiProvider.RubricModelResult(validJson, "gpt-5-nano", 1100, 310, 1410, 200, 500L));

        // Lần 1: gọi OpenAI
        MvcResult first = mvc.perform(post("/api/admin/assistant/rubric/" + seeded.doc().getId() + "/evaluate")
                        .with(user(CustomUserPrincipal.from(adminUser)))
                        .with(csrf())
                        .contentType("application/json")
                        .content("{\"forceRefresh\":false}"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode firstReport = json.readTree(first.getResponse().getContentAsString());
        assertFalse(firstReport.path("reusedFromCache").asBoolean());

        // Lần 2: mở lại không forceRefresh -> dùng lại phiếu cũ, KHÔNG gọi OpenAI mới
        MvcResult second = mvc.perform(post("/api/admin/assistant/rubric/" + seeded.doc().getId() + "/evaluate")
                        .with(user(CustomUserPrincipal.from(adminUser)))
                        .with(csrf())
                        .contentType("application/json")
                        .content("{\"forceRefresh\":false}"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode secondReport = json.readTree(second.getResponse().getContentAsString());
        assertTrue(secondReport.path("reusedFromCache").asBoolean());
        assertEquals(firstReport.path("draftId").asString(), secondReport.path("draftId").asString());
        verify(aiProvider, times(1)).evaluate(anyString(), anyString());

        // Cập nhật tài liệu sang phiên bản v2 -> phiếu cũ phải được đánh dấu "Đánh giá cho phiên bản cũ"
        Document doc = documents.findById(seeded.doc().getId()).orElseThrow();
        DocumentVersion oldV = versions.findById(seeded.version().getId()).orElseThrow();
        oldV.setCurrentVersion(false);
        versions.saveAndFlush(oldV);

        DocumentVersion newV = new DocumentVersion();
        newV.setDocument(doc);
        newV.setVersionNumber(2);
        newV.setFileName("doc-v2.pdf");
        newV.setFilePath("uploads/doc-v2.pdf");
        newV.setChecksum("chk-v2");
        newV.setCurrentVersion(true);
        newV.setCreatedBy(adminUser);
        versions.saveAndFlush(newV);

        doc.setFileName("doc-v2.pdf");
        doc.setFilePath("uploads/doc-v2.pdf");
        documents.saveAndFlush(doc);
        when(storage.checksum("uploads/doc-v2.pdf")).thenReturn("chk-v2");

        MvcResult preflightAfterV2 = mvc.perform(get("/api/admin/assistant/rubric/" + doc.getId() + "/preflight")
                        .with(user(CustomUserPrincipal.from(adminUser))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode pfV2 = json.readTree(preflightAfterV2.getResponse().getContentAsString());
        assertEquals("INDEX_STALE_VERSION", pfV2.path("preflightStatus").asString());
        assertFalse(pfV2.path("canEvaluate").asBoolean());
        assertFalse(pfV2.path("hasReusableDraft").asBoolean());
        assertTrue(pfV2.path("latestDraft").path("staleVersion").asBoolean());
        assertTrue(pfV2.path("latestDraft").path("staleVersionNotice").asString().contains("Đánh giá cho phiên bản cũ"));

        // Mở trích dẫn của phiếu cũ sau khi đã sang v2 -> bị từ chối (409) để không trả nội dung bản cũ
        String oldViewerUrl = firstReport.path("criteria").get(0).path("evidence").get(0).path("viewerUrl").asString();
        mvc.perform(get(oldViewerUrl).with(user(CustomUserPrincipal.from(adminUser))))
                .andExpect(status().isConflict());
    }

    private void assertEvaluateBlocked(long docId, String expectedCode) throws Exception {
        MvcResult result = mvc.perform(post("/api/admin/assistant/rubric/" + docId + "/evaluate")
                        .with(user(CustomUserPrincipal.from(adminUser)))
                        .with(csrf())
                        .contentType("application/json")
                        .content("{\"forceRefresh\":false}"))
                .andExpect(status().isConflict())
                .andReturn();
        assertEquals(expectedCode, json.readTree(result.getResponse().getContentAsString()).path("code").asString());
    }

    private int countDrafts() {
        Integer count = jdbc.queryForObject("select count(*) from assistant_rubric_drafts", Integer.class);
        return count == null ? 0 : count;
    }

    private record SeededDocument(Document doc, DocumentVersion version, String indexId, List<String> chunkIds) {}

    private SeededDocument seedDocumentWithIndex(String title, DocumentStatus status, String indexStatus,
                                                 int chunkCount, String checksum, boolean matchingFingerprint) {
        Document doc = new Document();
        doc.setTitle(title);
        doc.setDescription("Mô tả " + title);
        doc.setCreatedBy(submitterUser);
        doc.setCategory(defaultCategory);
        doc.setStatus(status);
        doc.setFileName("sample.pdf");
        doc.setFilePath("uploads/sample-" + UUID.randomUUID() + ".pdf");
        doc.setFileType("application/pdf");
        if (status == DocumentStatus.PUBLISHED) {
            doc.setPublishedAt(LocalDateTime.now().minusDays(2));
        }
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
            return new SeededDocument(doc, v, null, List.of());
        }

        String fp = matchingFingerprint
                ? AssistantAccessPolicy.hash(doc.getFilePath() + ":" + checksum + ":" + v.getId())
                : AssistantAccessPolicy.hash("outdated-fingerprint-" + doc.getId());
        String indexId = UUID.randomUUID().toString();
        String algo = AssistantIndexService.algorithm(properties);
        LocalDateTime now = LocalDateTime.now();

        jdbc.update("""
                insert into assistant_indexes(
                    id, document_id, version_id, fingerprint, file_path, file_name, version_number,
                    algorithm, status, attempts, next_attempt_at, chunk_count, partial_content, created_at, finished_at
                ) values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                """, indexId, doc.getId(), v.getId(), fp, doc.getFilePath(), doc.getFileName(), 1,
                algo, indexStatus, 1, now, chunkCount, false, now, now);

        List<String> chunkIds = new ArrayList<>();
        for (int i = 0; i < chunkCount; i++) {
            String cid = "chunk-" + doc.getId() + "-" + i;
            String content = switch (i) {
                case 0 -> "Giới thiệu và mục tiêu học tập của giáo trình: xây dựng nền tảng kiến trúc phần mềm vững chắc, phân tầng rõ ràng và áp dụng chuẩn kiểm thử tự động.";
                case 4 -> "Ví dụ thực hành và bài tập minh họa cách triển khai truy vấn tham số hóa, tránh lỗi N+1 và kiểm chứng độ bao phủ bằng JUnit 5.";
                default -> "Nội dung chính chương " + (i + 1)
                        + " phân tích sâu về thiết kế mô-đun, tối ưu hóa truy vấn cơ sở dữ liệu quan hệ, xử lý ngoại lệ an toàn và tài liệu hướng dẫn học tập cho sinh viên.";
            };
            jdbc.update("""
                    insert into assistant_chunks(id, index_id, ordinal, page_number, section_label, content)
                    values (?,?,?,?,?,?)
                    """, cid, indexId, i, i + 1, "Chương " + (i + 1), content);
            chunkIds.add(cid);
        }
        return new SeededDocument(doc, v, indexId, chunkIds);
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
