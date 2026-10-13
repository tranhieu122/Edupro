package com.hieu.edurepo.controller;

import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.DocumentReport;
import com.hieu.edurepo.entity.DocumentReview;
import com.hieu.edurepo.entity.Role;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.DocumentReportReason;
import com.hieu.edurepo.enums.DocumentReportStatus;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.repository.DocumentReportRepository;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.DocumentReviewRepository;
import com.hieu.edurepo.repository.RoleRepository;
import com.hieu.edurepo.repository.UserRepository;
import com.hieu.edurepo.security.CustomUserPrincipal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.hamcrest.Matchers.containsString;

/**
 * Kiểm thử tích hợp chức năng phản hồi, đánh giá và kiểm duyệt tài liệu (Document Feedback & Moderation Integration Test).
 * <p>
 * Bộ kiểm thử bao phủ toàn diện các kịch bản:
 * <ul>
 *   <li>Quy trình đánh giá (Review): Tạo đánh giá sao, bình luận, tính hữu ích và ngăn chặn đánh giá trùng lặp.</li>
 *   <li>Ràng buộc trạng thái tài liệu: Chỉ cho phép người dùng đánh giá tài liệu đã công bố (PUBLISHED).</li>
 *   <li>Phân quyền RBAC (Role-Based Access Control): Tác giả chỉnh sửa/xóa đánh giá của chính mình; chặn người khác can thiệp trái phép (HTTP 403).</li>
 *   <li>Báo cáo vi phạm (Document Report): Báo cáo vi phạm bản quyền/nội dung xấu, ngăn chặn gửi trùng lặp cùng lý do.</li>
 *   <li>Kiểm duyệt (Moderation): Kiểm duyệt viên (REVIEWER) duyệt báo cáo, ẩn bình luận độc hại và cảnh báo quản trị khi có nhiều vi phạm.</li>
 *   <li>Tính toán thống kê: Điểm số trung bình và số lượng đánh giá công khai loại trừ các đánh giá đã bị ẩn.</li>
 * </ul>
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class DocumentFeedbackIntegrationTest {

    @Autowired MockMvc mockMvc;
    @Autowired DocumentRepository documentRepository;
    @Autowired DocumentReviewRepository reviewRepository;
    @Autowired DocumentReportRepository reportRepository;
    @Autowired UserRepository userRepository;
    @Autowired RoleRepository roleRepository;

    /**
     * Kiểm thử: Người dùng đã đăng nhập đánh giá thành công tài liệu đã công bố.
     * <ul>
     *   <li><b>Given:</b> Tài liệu ở trạng thái PUBLISHED và người dùng thông thường đã xác thực hợp lệ.</li>
     *   <li><b>When:</b> Gửi yêu cầu POST tới "/document-reviews/{id}" kèm điểm đánh giá 5 sao, bình luận và đánh dấu hữu ích.</li>
     *   <li><b>Then:</b> Redirect về trang chi tiết kèm flash message thành công; bản ghi review được lưu vào DB với rating 5 và helpful=true.</li>
     * </ul>
     */
    // Test Case: IT52
    @Test
    @DisplayName("Người dùng đã đăng nhập đánh giá thành công tài liệu đã công bố")
    void authenticatedUserCanReviewPublishedDocument() throws Exception {
        User reader = saveUser("review-reader@example.test", RoleName.USER);
        Document document = saveDocument("Tài liệu công khai", DocumentStatus.PUBLISHED);

        mockMvc.perform(post("/document-reviews/{id}", document.getId())
                        .param("rating", "5").param("comment", "Rất hữu ích")
                        .param("helpful", "true").with(user(CustomUserPrincipal.from(reader))).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/repository/" + document.getId() + "#document-reviews"))
                .andExpect(flash().attribute("success", "Cảm ơn bạn đã đánh giá chất lượng tài liệu."));

        DocumentReview review = reviewRepository.findByDocumentIdAndUserId(document.getId(), reader.getId()).orElseThrow();
        assertEquals(5, review.getRating());
        assertTrue(review.isHelpful());
    }

    /**
     * Kiểm thử: Khách vãng lai (chưa đăng nhập) bị chặn khi gửi đánh giá tài liệu.
     * <ul>
     *   <li><b>Given:</b> Tài liệu đã công bố và phiên làm việc nặc danh (anonymous user).</li>
     *   <li><b>When:</b> Gửi yêu cầu POST đánh giá tài liệu mà không có thông tin xác thực.</li>
     *   <li><b>Then:</b> Hệ thống chuyển hướng HTTP 3xx về trang đăng nhập; không có bản ghi review nào được tạo trong cơ sở dữ liệu.</li>
     * </ul>
     */
    // Test Case: IT52
    @Test
    @DisplayName("Khách vãng lai chưa đăng nhập bị chặn khi gửi đánh giá tài liệu")
    void anonymousUserCannotReview() throws Exception {
        Document document = saveDocument("Cần đăng nhập", DocumentStatus.PUBLISHED);
        mockMvc.perform(post("/document-reviews/{id}", document.getId()).param("rating", "4").with(csrf()))
                .andExpect(status().is3xxRedirection());
        assertEquals(0, reviewRepository.count());
    }

    /**
     * Kiểm thử: Chặn đánh giá tài liệu chưa được công bố công khai (ví dụ chỉ mới APPROVED).
     * <ul>
     *   <li><b>Given:</b> Tài liệu ở trạng thái APPROVED (chưa qua bước PUBLISHED phát hành rộng rãi).</li>
     *   <li><b>When:</b> Người dùng gửi yêu cầu đánh giá tài liệu này.</li>
     *   <li><b>Then:</b> Bị từ chối với flash attribute thông báo lỗi nghiệp vụ; số lượng review trong DB duy trì bằng 0.</li>
     * </ul>
     */
    // Test Case: IT52
    @Test
    @DisplayName("Tài liệu chưa công bố công khai không thể được đánh giá")
    void unpublishedDocumentCannotBeReviewed() throws Exception {
        User reader = saveUser("draft-reader@example.test", RoleName.USER);
        Document document = saveDocument("Bản chưa công bố", DocumentStatus.APPROVED);
        mockMvc.perform(post("/document-reviews/{id}", document.getId()).param("rating", "4")
                        .with(user(CustomUserPrincipal.from(reader))).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("error", "Chỉ tài liệu đã công bố mới có thể được đánh giá."));
        assertEquals(0, reviewRepository.count());
    }

    /**
     * Kiểm thử: Chặn đánh giá trùng lặp từ cùng một người dùng trên một tài liệu.
     * <ul>
     *   <li><b>Given:</b> Người dùng đã có sẵn một bản ghi đánh giá cho tài liệu được chỉ định.</li>
     *   <li><b>When:</b> Người dùng gửi thêm một yêu cầu POST tạo đánh giá mới cho chính tài liệu đó.</li>
     *   <li><b>Then:</b> Hệ thống phát hiện vi phạm tính duy nhất, trả về lỗi cảnh báo yêu cầu chỉnh sửa bản ghi hiện có; tổng số review không tăng.</li>
     * </ul>
     */
    // Test Case: UT17
    @Test
    @DisplayName("Từ chối tạo đánh giá trùng lặp từ cùng một người dùng")
    void duplicateReviewIsRejected() throws Exception {
        User reader = saveUser("duplicate-review@example.test", RoleName.USER);
        Document document = saveDocument("Một lượt đánh giá", DocumentStatus.PUBLISHED);
        saveReview(document, reader, 4, "Đánh giá đầu tiên");

        mockMvc.perform(post("/document-reviews/{id}", document.getId()).param("rating", "5")
                        .with(user(CustomUserPrincipal.from(reader))).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("error", "Bạn đã đánh giá tài liệu này. Hãy chỉnh sửa đánh giá hiện có."));
        assertEquals(1, reviewRepository.count());
    }

    /**
     * Kiểm thử: Tác giả đánh giá có toàn quyền chỉnh sửa và xóa đánh giá của chính mình.
     * <ul>
     *   <li><b>Given:</b> Đánh giá tồn tại với điểm số 2 sao do người dùng sở hữu tạo ra.</li>
     *   <li><b>When:</b> Gửi yêu cầu cập nhật rating thành 5 sao, sau đó gửi tiếp yêu cầu POST xóa review.</li>
     *   <li><b>Then:</b> Điểm số được cập nhật chính xác thành 5 sao; sau khi gọi xóa, bản ghi bị xóa hoàn toàn khỏi cơ sở dữ liệu.</li>
     * </ul>
     */
    // Test Case: IT52
    @Test
    @DisplayName("Tác giả có thể cập nhật và xóa đánh giá của chính mình")
    void ownerCanEditAndDeleteOwnReview() throws Exception {
        User reader = saveUser("review-owner@example.test", RoleName.USER);
        Document document = saveDocument("Sửa đánh giá", DocumentStatus.PUBLISHED);
        DocumentReview review = saveReview(document, reader, 2, "Bản cũ");

        mockMvc.perform(post("/document-reviews/{documentId}/{reviewId}", document.getId(), review.getId())
                        .param("rating", "5").param("comment", "Bản mới")
                        .with(user(CustomUserPrincipal.from(reader))).with(csrf()))
                .andExpect(status().is3xxRedirection());
        assertEquals(5, reviewRepository.findById(review.getId()).orElseThrow().getRating());

        mockMvc.perform(post("/document-reviews/{documentId}/{reviewId}/delete", document.getId(), review.getId())
                        .with(user(CustomUserPrincipal.from(reader))).with(csrf()))
                .andExpect(status().is3xxRedirection());
        assertFalse(reviewRepository.existsById(review.getId()));
    }

    /**
     * Kiểm thử: Người dùng khác không được phép sửa hoặc xóa đánh giá của người khác (Bảo vệ RBAC/IDOR).
     * <ul>
     *   <li><b>Given:</b> Đánh giá thuộc sở hữu của người dùng A với điểm số 3 sao.</li>
     *   <li><b>When:</b> Người dùng B (intruder) gửi yêu cầu POST chỉnh sửa hoặc xóa đánh giá của người dùng A.</li>
     *   <li><b>Then:</b> Hệ thống trả về mã lỗi HTTP 403 Forbidden; dữ liệu đánh giá ban đầu được bảo toàn nguyên vẹn.</li>
     * </ul>
     */
    // Test Case: IT52
    @Test
    @DisplayName("Chặn người dùng sửa hoặc xóa đánh giá của người khác (403 Forbidden)")
    void userCannotEditOrDeleteAnotherUsersReview() throws Exception {
        User owner = saveUser("real-review-owner@example.test", RoleName.USER);
        User intruder = saveUser("review-intruder@example.test", RoleName.USER);
        Document document = saveDocument("Phân quyền đánh giá", DocumentStatus.PUBLISHED);
        DocumentReview review = saveReview(document, owner, 3, "Của người khác");

        mockMvc.perform(post("/document-reviews/{documentId}/{reviewId}", document.getId(), review.getId())
                        .param("rating", "1").with(user(CustomUserPrincipal.from(intruder))).with(csrf()))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/document-reviews/{documentId}/{reviewId}/delete", document.getId(), review.getId())
                        .with(user(CustomUserPrincipal.from(intruder))).with(csrf()))
                .andExpect(status().isForbidden());
        assertEquals(3, reviewRepository.findById(review.getId()).orElseThrow().getRating());
    }

    /**
     * Kiểm thử: Gửi báo cáo vi phạm tài liệu và từ chối báo cáo trùng lặp cùng lý do.
     * <ul>
     *   <li><b>Given:</b> Tài liệu đang lưu hành bình thường.</li>
     *   <li><b>When:</b> Người dùng gửi báo cáo lý do FILE_UNOPENABLE lần đầu, sau đó tiếp tục gửi báo cáo lần thứ hai cùng lý do này.</li>
     *   <li><b>Then:</b> Lần đầu thành công đưa vào danh sách kiểm duyệt (tài liệu vẫn giữ trạng thái PUBLISHED); lần hai bị từ chối với thông báo trùng lặp.</li>
     * </ul>
     */
    // Test Case: IT114
    @Test
    @DisplayName("Tiếp nhận báo cáo vi phạm và từ chối báo cáo trùng lặp cùng lý do")
    void reportCanBeSentButDuplicateReasonIsRejected() throws Exception {
        User reader = saveUser("reporter@example.test", RoleName.USER);
        Document document = saveDocument("Tài liệu cần báo cáo", DocumentStatus.PUBLISHED);

        mockMvc.perform(post("/document-reports/{id}", document.getId())
                        .param("reason", "FILE_UNOPENABLE").param("description", "Trình đọc báo lỗi")
                        .with(user(CustomUserPrincipal.from(reader))).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("success",
                        "Đã gửi báo cáo để đội ngũ kiểm duyệt xem xét. Tài liệu chưa bị xóa."));
        mockMvc.perform(post("/document-reports/{id}", document.getId())
                        .param("reason", "FILE_UNOPENABLE")
                        .with(user(CustomUserPrincipal.from(reader))).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("error", "Bạn đã báo cáo tài liệu này với cùng lý do."));
        assertEquals(1, reportRepository.count());
        assertEquals(DocumentStatus.PUBLISHED, documentRepository.findById(document.getId()).orElseThrow().getStatus());
    }

    /**
     * Kiểm thử: Kiểm duyệt viên (REVIEWER) có quyền xem danh sách báo cáo, xử lý báo cáo và ẩn đánh giá không phù hợp.
     * <ul>
     *   <li><b>Given:</b> Báo cáo vi phạm và đánh giá chứa nội dung không phù hợp trong hệ thống.</li>
     *   <li><b>When:</b> Tài khoản vai trò REVIEWER truy cập "/moderation/reports", chuyển trạng thái báo cáo sang RESOLVED và ẩn đánh giá.</li>
     *   <li><b>Then:</b> Trả về HTTP 200 trang moderation/reports; báo cáo được cập nhật người xử lý và trạng thái RESOLVED; đánh giá chuyển thành hidden=true.</li>
     * </ul>
     */
    // Test Case: IT171
    @Test
    @DisplayName("Kiểm duyệt viên xử lý báo cáo vi phạm và ẩn bình luận độc hại")
    void reviewerCanViewAndProcessReportsAndHideReviews() throws Exception {
        User reader = saveUser("moderated-reader@example.test", RoleName.USER);
        User reviewer = saveUser("moderator@example.test", RoleName.REVIEWER);
        Document document = saveDocument("Điều tiết phản hồi", DocumentStatus.PUBLISHED);
        DocumentReport report = saveReport(document, reader);
        DocumentReview review = saveReview(document, reader, 1, "Nội dung không phù hợp");

        mockMvc.perform(get("/moderation/reports").with(user(CustomUserPrincipal.from(reviewer))))
                .andExpect(status().isOk()).andExpect(view().name("moderation/reports"));
        mockMvc.perform(post("/moderation/reports/{id}/status", report.getId())
                        .param("status", "RESOLVED").with(user(CustomUserPrincipal.from(reviewer))).with(csrf()))
                .andExpect(status().is3xxRedirection());
        mockMvc.perform(post("/moderation/reviews/{id}/visibility", review.getId())
                        .param("hidden", "true").with(user(CustomUserPrincipal.from(reviewer))).with(csrf()))
                .andExpect(status().is3xxRedirection());

        DocumentReport updatedReport = reportRepository.findById(report.getId()).orElseThrow();
        assertEquals(DocumentReportStatus.RESOLVED, updatedReport.getStatus());
        assertEquals(reviewer.getId(), updatedReport.getHandledBy().getId());
        assertTrue(reviewRepository.findById(review.getId()).orElseThrow().isHidden());
    }

    /**
     * Kiểm thử: Người dùng thông thường (USER) bị chặn không thể truy cập trang quản lý kiểm duyệt báo cáo.
     * <ul>
     *   <li><b>Given:</b> Người dùng chỉ có quyền hạn vai trò USER tiêu chuẩn.</li>
     *   <li><b>When:</b> Cố tình truy cập trang kiểm duyệt "/moderation/reports".</li>
     *   <li><b>Then:</b> Spring Security phát hiện thiếu quyền REVIEWER/ADMIN và chặn với HTTP 403 Forbidden.</li>
     * </ul>
     */
    // Test Case: IT224
    @Test
    @WithMockUser(roles = "USER")
    @DisplayName("Người dùng thông thường bị từ chối truy cập trang quản lý kiểm duyệt (403 Forbidden)")
    void regularUserCannotOpenReportManagement() throws Exception {
        mockMvc.perform(get("/moderation/reports")).andExpect(status().isForbidden());
    }

    /**
     * Kiểm thử: Hiển thị cảnh báo quản trị khi tài liệu nhận từ 3 báo cáo nghiêm trọng chưa xử lý.
     * <ul>
     *   <li><b>Given:</b> Tài liệu nhận 3 báo cáo vi phạm khác nhau từ 3 người dùng và chưa được đóng.</li>
     *   <li><b>When:</b> Kiểm duyệt viên truy cập giao diện danh sách báo cáo vi phạm.</li>
     *   <li><b>Then:</b> View template render cảnh báo trực quan 'Nhiều báo cáo nghiêm trọng chưa đóng'.</li>
     * </ul>
     */
    // Test Case: IT52
    @Test
    @DisplayName("Hiển thị cảnh báo quản trị khi tài liệu nhận từ 3 báo cáo nghiêm trọng chưa đóng")
    void threeOpenSeriousReportsShowAdministrativeWarning() throws Exception {
        User reviewer = saveUser("warning-reviewer@example.test", RoleName.REVIEWER);
        Document document = saveDocument("Tài liệu có cảnh báo", DocumentStatus.PUBLISHED);
        saveReport(document, saveUser("warning-one@example.test", RoleName.USER));
        saveReport(document, saveUser("warning-two@example.test", RoleName.USER));
        saveReport(document, saveUser("warning-three@example.test", RoleName.USER));

        mockMvc.perform(get("/moderation/reports").with(user(CustomUserPrincipal.from(reviewer))))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Nhiều báo cáo nghiêm trọng chưa đóng")));
    }

    /**
     * Kiểm thử: Trang chi tiết tài liệu tính toán chính xác điểm trung bình và loại trừ các đánh giá bị ẩn.
     * <ul>
     *   <li><b>Given:</b> Tài liệu có 2 đánh giá hiển thị (5 sao, 3 sao) và 1 đánh giá 1 sao nhưng đã bị ẩn (hidden = true).</li>
     *   <li><b>When:</b> Người dùng truy cập trang chi tiết tài liệu "/repository/{id}".</li>
     *   <li><b>Then:</b> Model chứa DTO reviewSummary với điểm trung bình là 4.0 và tổng số lượt đánh giá hiển thị là 2.</li>
     * </ul>
     */
    // Test Case: IT52
    @Test
    @DisplayName("Trang chi tiết tính điểm trung bình và số lượng đánh giá chính xác loại trừ đánh giá bị ẩn")
    void detailShowsCorrectAverageAndVisibleReviewCount() throws Exception {
        User first = saveUser("score-one@example.test", RoleName.USER);
        User second = saveUser("score-two@example.test", RoleName.USER);
        User hidden = saveUser("score-hidden@example.test", RoleName.USER);
        Document document = saveDocument("Điểm đánh giá", DocumentStatus.PUBLISHED);
        saveReview(document, first, 5, "Tốt");
        saveReview(document, second, 3, "Khá");
        DocumentReview hiddenReview = saveReview(document, hidden, 1, "Bị ẩn");
        hiddenReview.setHidden(true);
        reviewRepository.saveAndFlush(hiddenReview);

        var result = mockMvc.perform(get("/repository/{id}", document.getId()))
                .andExpect(status().isOk()).andReturn();
        var summary = (com.hieu.edurepo.dto.DocumentReviewSummary) Objects.requireNonNull(result.getModelAndView(),
                "Expected the document-detail request to render a model").getModel().get("reviewSummary");
        assertEquals(4.0, summary.averageRating(), 0.001);
        assertEquals(2, summary.reviewCount());
    }

    private User saveUser(String email, RoleName roleName) {
        Role role = roleRepository.findByName(roleName).orElseThrow();
        User user = new User();
        user.setUsername(email);
        user.setFullName("Người dùng " + email);
        user.setEmail(email);
        user.setPassword("password123");
        user.setRoles(Set.of(role));
        return userRepository.saveAndFlush(user);
    }

    private Document saveDocument(String title, DocumentStatus status) {
        Document document = new Document();
        document.setTitle(title);
        document.setStatus(status);
        document.setFileName("document.pdf");
        document.setFilePath("document.pdf");
        document.setFileType("application/pdf");
        return documentRepository.saveAndFlush(document);
    }

    private DocumentReview saveReview(Document document, User user, int rating, String comment) {
        DocumentReview review = new DocumentReview();
        review.setDocument(document);
        review.setUser(user);
        review.setRating(rating);
        review.setComment(comment);
        return reviewRepository.saveAndFlush(review);
    }

    private DocumentReport saveReport(Document document, User user) {
        DocumentReport report = new DocumentReport();
        report.setDocument(document);
        report.setReporter(user);
        report.setReason(DocumentReportReason.COPYRIGHT_CONCERN);
        return reportRepository.saveAndFlush(report);
    }
}
