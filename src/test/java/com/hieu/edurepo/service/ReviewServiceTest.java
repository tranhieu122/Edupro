package com.hieu.edurepo.service;

import com.hieu.edurepo.entity.ApprovalHistory;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.Role;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.ReviewAction;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.repository.ApprovalHistoryRepository;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.service.impl.ReviewServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.access.AccessDeniedException;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Kiểm thử dịch vụ thẩm định học liệu của Giảng viên (Review Service Test).
 * <p>
 * Mục đích kiểm thử:
 * <ul>
 *   <li>Xác thực vòng đời chuyển đổi trạng thái học liệu: SUBMITTED -> UNDER_REVIEW -> APPROVED / REVISION_REQUIRED / REJECTED -> PUBLISHED / ARCHIVED.</li>
 *   <li>Kiểm tra phân quyền nghiêm ngặt: Chỉ Quản trị viên (ADMIN) mới có quyền xuất bản (PUBLISH) hoặc lưu trữ (ARCHIVE); người dùng thông thường (USER) bị cấm duyệt.</li>
 *   <li>Lưu trữ lịch sử thẩm định chi tiết kèm phiếu chấm Rubric 3 tiêu chí: Chất lượng nội dung, Hiệu quả sư phạm, và Mức độ dễ tiếp cận.</li>
 * </ul>
 */
class ReviewServiceTest {

    /**
     * Kiểm thử Quản trị viên (ADMIN) có thể xuất bản trực tiếp tài liệu đang ở trạng thái SUBMITTED:
     * <ul>
     *   <li><b>Given:</b> Tài liệu ở trạng thái {@code SUBMITTED} và người thực hiện là {@code ADMIN}.</li>
     *   <li><b>When:</b> Gọi {@code reviewService.review(2L, ReviewAction.PUBLISHED, "Công khai", admin)}.</li>
     *   <li><b>Then:</b> Trạng thái tài liệu chuyển thành {@code PUBLISHED}, gán mốc thời gian xuất bản và ghi nhận lịch sử duyệt từ SUBMITTED sang PUBLISHED.</li>
     * </ul>
     */
    // Test Case: ST89
    @Test
    @DisplayName("Admin xuất bản trực tiếp tài liệu SUBMITTED và lưu vết lịch sử chuyển đổi trạng thái")
    void adminCanPublishSubmittedDocumentDirectlyAndCapturesStatuses() {
        Fixture fixture = fixture(DocumentStatus.SUBMITTED);

        fixture.service.review(2L, ReviewAction.PUBLISHED, "Công khai", admin());

        assertEquals(DocumentStatus.PUBLISHED, fixture.document.getStatus());
        assertNotNull(fixture.document.getPublishedAt());
        ArgumentCaptor<ApprovalHistory> captor = ArgumentCaptor.forClass(ApprovalHistory.class);
        verify(fixture.histories).save(captor.capture());
        assertEquals(DocumentStatus.SUBMITTED, captor.getValue().getOldStatus());
        assertEquals(DocumentStatus.PUBLISHED, captor.getValue().getNewStatus());
    }

    /**
     * Kiểm thử Giảng viên duyệt tài liệu kèm lưu trữ điểm đánh giá Rubric:
     * <ul>
     *   <li><b>Given:</b> Tài liệu đang trong trạng thái {@code UNDER_REVIEW} và người duyệt là {@code REVIEWER}.</li>
     *   <li><b>When:</b> Phê duyệt với các điểm Rubric: Chất lượng nội dung = 5, Sư phạm = 4, Sử dụng = 3.</li>
     *   <li><b>Then:</b> Trạng thái tài liệu chuyển sang {@code APPROVED} và bản ghi lịch sử lưu trữ đúng các điểm số Rubric thành phần.</li>
     * </ul>
     */
    // Test Case: UT48
    @Test
    @DisplayName("Giảng viên phê duyệt tài liệu và lưu điểm Rubric (Nội dung, Sư phạm, Độ tiện dụng)")
    void approveRequiresUnderReviewAndStoresRubric() {
        Fixture fixture = fixture(DocumentStatus.UNDER_REVIEW);

        fixture.service.review(2L, ReviewAction.APPROVED, "Đạt yêu cầu", reviewer(), 5, 4, 3);

        assertEquals(DocumentStatus.APPROVED, fixture.document.getStatus());
        ArgumentCaptor<ApprovalHistory> captor = ArgumentCaptor.forClass(ApprovalHistory.class);
        verify(fixture.histories).save(captor.capture());
        assertEquals(ReviewAction.APPROVED, captor.getValue().getAction());
        assertEquals(DocumentStatus.UNDER_REVIEW, captor.getValue().getOldStatus());
        assertEquals(DocumentStatus.APPROVED, captor.getValue().getNewStatus());
        assertEquals(5, captor.getValue().getContentQualityScore());
        assertEquals(4, captor.getValue().getTeachingEffectivenessScore());
        assertEquals(3, captor.getValue().getEaseOfUseScore());
    }

    /**
     * Kiểm thử các thao tác yêu cầu chỉnh sửa và từ chối tài liệu chuyển đúng trạng thái đích:
     * <ul>
     *   <li><b>Given:</b> Tài liệu đang trong tiến trình thẩm định {@code UNDER_REVIEW}.</li>
     *   <li><b>When:</b> Giảng viên thẩm định yêu cầu chỉnh sửa {@code REVISION_REQUESTED} hoặc từ chối {@code REJECTED}.</li>
     *   <li><b>Then:</b> Trạng thái tương ứng chuyển thành {@code REVISION_REQUIRED} hoặc {@code REJECTED} và lưu vào cơ sở dữ liệu.</li>
     * </ul>
     */
    // Test Case: ST10
    @Test
    @DisplayName("Yêu cầu chỉnh sửa và từ chối tài liệu chuyển đổi đúng trạng thái (REVISION_REQUIRED / REJECTED)")
    void revisionRequestAndRejectionUseExpectedStatuses() {
        assertDecision(ReviewAction.REVISION_REQUESTED, DocumentStatus.REVISION_REQUIRED);
        assertDecision(ReviewAction.REJECTED, DocumentStatus.REJECTED);
    }

    /**
     * Kiểm thử Giảng viên có thể phê duyệt trực tiếp tài liệu ở trạng thái vừa gửi nộp (SUBMITTED):
     * <ul>
     *   <li><b>Given:</b> Tài liệu mới nộp có trạng thái {@code SUBMITTED}.</li>
     *   <li><b>When:</b> Giảng viên thẩm định chọn hành động {@code APPROVED}.</li>
     *   <li><b>Then:</b> Trạng thái tài liệu chuyển sang {@code APPROVED} và lịch sử xét duyệt được khởi tạo thành công.</li>
     * </ul>
     */
    // Test Case: ST10
    @Test
    @DisplayName("Giảng viên thẩm định có thể duyệt trực tiếp tài liệu vừa nộp (SUBMITTED)")
    void reviewerCanApproveSubmittedDocumentDirectly() {
        Fixture fixture = fixture(DocumentStatus.SUBMITTED);

        fixture.service.review(2L, ReviewAction.APPROVED, "Đạt yêu cầu", reviewer());

        assertEquals(DocumentStatus.APPROVED, fixture.document.getStatus());
        verify(fixture.histories).save(org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("Bắt đầu kiểm duyệt chuyển tài liệu SUBMITTED sang UNDER_REVIEW")
    void startReviewMovesSubmittedDocumentToUnderReview() {
        Fixture fixture = fixture(DocumentStatus.SUBMITTED);

        fixture.service.review(2L, ReviewAction.START_REVIEW, "Bắt đầu kiểm tra", reviewer());

        assertEquals(DocumentStatus.UNDER_REVIEW, fixture.document.getStatus());
        ArgumentCaptor<ApprovalHistory> captor = ArgumentCaptor.forClass(ApprovalHistory.class);
        verify(fixture.histories).save(captor.capture());
        assertEquals(ReviewAction.START_REVIEW, captor.getValue().getAction());
        assertEquals(DocumentStatus.SUBMITTED, captor.getValue().getOldStatus());
        assertEquals(DocumentStatus.UNDER_REVIEW, captor.getValue().getNewStatus());
    }

    /**
     * Kiểm thử phân quyền độc quyền xuất bản và lưu trữ của Quản trị viên:
     * <ul>
     *   <li><b>Given:</b> Tài liệu đã được thông qua {@code APPROVED}. Người duyệt REVIEWER cố gắng xuất bản hoặc lưu trữ.</li>
     *   <li><b>When:</b> REVIEWER gọi lệnh PUBLISHED hoặc ARCHIVED.</li>
     *   <li><b>Then:</b> Ném ngoại lệ {@link AccessDeniedException}. Chỉ khi ADMIN thực hiện mới chuyển trạng thái thành công.</li>
     * </ul>
     */
    // Test Case: UT149
    @Test
    @DisplayName("Chỉ Quản trị viên (ADMIN) mới có đặc quyền Xuất bản (PUBLISH) và Lưu trữ (ARCHIVE)")
    void onlyAdminCanPublishAndArchive() {
        Fixture publish = fixture(DocumentStatus.APPROVED);
        assertThrows(AccessDeniedException.class,
                () -> publish.service.review(2L, ReviewAction.PUBLISHED, "Sai quyền", reviewer()));

        publish.service.review(2L, ReviewAction.PUBLISHED, "Công bố", admin());
        assertEquals(DocumentStatus.PUBLISHED, publish.document.getStatus());
        assertNotNull(publish.document.getPublishedAt());

        Fixture archive = fixture(DocumentStatus.PUBLISHED);
        archive.service.review(2L, ReviewAction.ARCHIVED, "Lưu trữ", admin());
        assertEquals(DocumentStatus.ARCHIVED, archive.document.getStatus());
    }

    @Test
    @DisplayName("Admin ẩn tài liệu công khai để kiểm duyệt lại, reviewer không được tự ẩn")
    void adminCanHidePublishedDocumentForReview() {
        Fixture fixture = fixture(DocumentStatus.PUBLISHED);
        assertThrows(AccessDeniedException.class,
                () -> fixture.service.review(2L, ReviewAction.HIDDEN_FOR_REVIEW, "Cần kiểm tra", reviewer()));

        fixture.service.review(2L, ReviewAction.HIDDEN_FOR_REVIEW, "Cần kiểm tra", admin());

        assertEquals(DocumentStatus.UNDER_REVIEW, fixture.document.getStatus());
        ArgumentCaptor<ApprovalHistory> captor = ArgumentCaptor.forClass(ApprovalHistory.class);
        verify(fixture.histories).save(captor.capture());
        assertEquals(ReviewAction.HIDDEN_FOR_REVIEW, captor.getValue().getAction());
        assertEquals(DocumentStatus.PUBLISHED, captor.getValue().getOldStatus());
        assertEquals(DocumentStatus.UNDER_REVIEW, captor.getValue().getNewStatus());
    }

    @Test
    @DisplayName("Ẩn hoặc lưu trữ tài liệu PUBLISHED phải thu hồi ngay PUBLIC index của trợ lý AI")
    void hidingOrArchivingPublishedDocumentInvalidatesPublicAssistantIndex() {
        Fixture hideFixture = fixture(DocumentStatus.PUBLISHED);
        var hideIndexes = mock(com.hieu.edurepo.assistant.retrieval.AssistantIndexService.class);
        org.springframework.test.util.ReflectionTestUtils.setField(hideFixture.service, "assistantIndexes", hideIndexes);

        hideFixture.service.review(2L, ReviewAction.HIDDEN_FOR_REVIEW, "Ẩn kiểm tra", admin());
        assertEquals(DocumentStatus.UNDER_REVIEW, hideFixture.document.getStatus());
        verify(hideIndexes).invalidatePublic(2L);

        Fixture archiveFixture = fixture(DocumentStatus.PUBLISHED);
        var archiveIndexes = mock(com.hieu.edurepo.assistant.retrieval.AssistantIndexService.class);
        org.springframework.test.util.ReflectionTestUtils.setField(archiveFixture.service, "assistantIndexes", archiveIndexes);

        archiveFixture.service.review(2L, ReviewAction.ARCHIVED, "Lưu trữ", admin());
        assertEquals(DocumentStatus.ARCHIVED, archiveFixture.document.getStatus());
        verify(archiveIndexes).invalidatePublic(2L);
    }

    /**
     * Kiểm thử ngăn chặn người dùng thông thường (USER) thực hiện thẩm định học liệu:
     * <ul>
     *   <li><b>Given:</b> Tài liệu đang chờ duyệt và tài khoản người dùng chỉ có vai trò {@code ROLE_USER}.</li>
     *   <li><b>When:</b> Người dùng cố gắng gọi hàm phê duyệt {@code review}.</li>
     *   <li><b>Then:</b> Ném ngoại lệ bảo mật {@link AccessDeniedException} từ chối truy cập.</li>
     * </ul>
     */
    // Test Case: IT224
    @Test
    @DisplayName("Người dùng thông thường (ROLE_USER) bị từ chối quyền tham gia thẩm định tài liệu")
    void ordinaryUserCannotReview() {
        Fixture fixture = fixture(DocumentStatus.SUBMITTED);
        User user = user(RoleName.USER);

        assertThrows(AccessDeniedException.class,
                () -> fixture.service.review(2L, ReviewAction.APPROVED, "Không có quyền", user));
    }

    private void assertDecision(ReviewAction action, DocumentStatus expectedStatus) {
        Fixture fixture = fixture(DocumentStatus.UNDER_REVIEW);
        fixture.service.review(2L, action, "Phản hồi", reviewer());
        assertEquals(expectedStatus, fixture.document.getStatus());
        verify(fixture.repository).save(fixture.document);
        verify(fixture.histories).save(org.mockito.ArgumentMatchers.any(ApprovalHistory.class));
    }

    private Fixture fixture(DocumentStatus status) {
        DocumentService documentService = mock(DocumentService.class);
        DocumentRepository repository = mock(DocumentRepository.class);
        ApprovalHistoryRepository histories = mock(ApprovalHistoryRepository.class);
        ReviewService service = new ReviewServiceImpl(documentService, repository, histories);
        Document document = new Document();
        document.setId(2L);
        document.setStatus(status);
        when(repository.findByIdForUpdate(2L)).thenReturn(java.util.Optional.of(document));
        return new Fixture(service, repository, histories, document);
    }

    private User reviewer() { return user(RoleName.REVIEWER); }
    private User admin() { return user(RoleName.ADMIN); }

    private User user(RoleName role) {
        User user = new User();
        user.setId(10L);
        user.setRoles(Set.of(new Role(role)));
        return user;
    }

    private record Fixture(ReviewService service, DocumentRepository repository,
                           ApprovalHistoryRepository histories, Document document) { }
}
