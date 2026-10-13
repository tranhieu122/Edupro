package com.hieu.edurepo.service;

import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.DocumentVersion;
import com.hieu.edurepo.entity.Role;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.exception.InvalidStatusException;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.DocumentVersionRepository;
import com.hieu.edurepo.service.impl.DocumentServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.access.AccessDeniedException;

import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Kiểm thử nghiệp vụ quản lý tài liệu học liệu (Document Service Test).
 * <p>
 * Mục đích kiểm thử:
 * <ul>
 *   <li>Quản lý vòng đời tài liệu: Chuyển đổi DRAFT -> SUBMITTED, REVISION_REQUIRED -> RESUBMITTED.</li>
 *   <li>Phòng thủ leo thang đặc quyền (Privilege Escalation): Ngăn chặn tác giả tự ý đặt trạng thái PUBLISHED khi lưu bản nháp hoặc nộp bài.</li>
 *   <li>Kiểm soát quyền sở hữu: Từ chối người dùng khác nộp bài hoặc chỉnh sửa tài liệu không thuộc quyền sở hữu của họ.</li>
 *   <li>Quản lý phiên bản tệp tin (Document Versioning): Tự động tạo phiên bản mới (Version 2, 3...) kèm mã băm kiểm tra toàn vẹn Checksum khi cập nhật tệp thay thế.</li>
 *   <li>Dọn dẹp tài nguyên vật lý: Xóa sạch toàn bộ các tệp PDF chính và tệp phiên bản cũ trên đĩa khi bản nháp bị xóa bỏ.</li>
 * </ul>
 */
class DocumentServiceTest {

    /**
     * Kiểm thử nộp tài liệu chuyển trạng thái từ DRAFT sang SUBMITTED:
     * <ul>
     *   <li><b>Given:</b> Tài liệu ở trạng thái bản nháp {@code DRAFT} do người dùng {@code owner} tạo.</li>
     *   <li><b>When:</b> Chủ sở hữu gọi phương thức nộp duyệt {@code service.submit(10L, owner)}.</li>
     *   <li><b>Then:</b> Trạng thái tài liệu chuyển thành {@code SUBMITTED}, sẵn sàng cho ban thẩm định xét duyệt.</li>
     * </ul>
     */
    // Test Case: UT13
    @Test
    @DisplayName("Nộp tài liệu: Chuyển trạng thái bản nháp DRAFT thành SUBMITTED để thẩm định")
    void submitMovesDraftToSubmitted() {
        DocumentRepository repository = mock(DocumentRepository.class);
        DocumentService service = new DocumentServiceImpl(repository);
        User owner = new User();
        owner.setId(1L);
        Document document = new Document();
        document.setId(10L);
        document.setCreatedBy(owner);
        document.setStatus(DocumentStatus.DRAFT);
        when(repository.findByIdForUpdate(10L)).thenReturn(Optional.of(document));
        when(repository.save(document)).thenReturn(document);

        Document result = service.submit(10L, owner);

        assertEquals(DocumentStatus.SUBMITTED, result.getStatus());
    }

    /**
     * Kiểm thử từ chối người dùng không phải chủ sở hữu nộp duyệt tài liệu:
     * <ul>
     *   <li><b>Given:</b> Tài liệu thuộc sở hữu của {@code owner} (id=1L).</li>
     *   <li><b>When:</b> Một người dùng khác {@code intruder} (id=2L) cố gắng nộp tài liệu này.</li>
     *   <li><b>Then:</b> Ném ngoại lệ bảo mật {@link AccessDeniedException}.</li>
     * </ul>
     */
    // Test Case: UT55
    @Test
    @DisplayName("Bảo mật nộp bài: Từ chối người dùng không sở hữu tài liệu nộp duyệt")
    void submitRejectsAUserWhoDoesNotOwnTheDocument() {
        DocumentRepository repository = mock(DocumentRepository.class);
        DocumentService service = new DocumentServiceImpl(repository);
        User owner = new User();
        owner.setId(1L);
        User intruder = new User();
        intruder.setId(2L);
        Document document = new Document();
        document.setId(10L);
        document.setCreatedBy(owner);
        document.setStatus(DocumentStatus.DRAFT);
        when(repository.findByIdForUpdate(10L)).thenReturn(Optional.of(document));

        assertThrows(AccessDeniedException.class, () -> service.submit(10L, intruder));
    }

    /**
     * Kiểm thử lưu bản nháp không thể lách quy trình duyệt bằng cách truyền trạng thái PUBLISHED:
     * <ul>
     *   <li><b>Given:</b> Đối tượng tài liệu gửi lên bị kẻ xấu can thiệp gán sẵn trạng thái {@code PUBLISHED}.</li>
     *   <li><b>When:</b> Gọi lưu bản nháp {@code service.saveDraft(document, owner)}.</li>
     *   <li><b>Then:</b> Hệ thống ghi đè và ép buộc trạng thái phải là {@code DRAFT}, gán đúng chủ sở hữu {@code owner}.</li>
     * </ul>
     */
    // Test Case: UT04
    @Test
    @DisplayName("Lưu bản nháp: Ép buộc trạng thái DRAFT, không cho phép lách qua cửa kiểm duyệt")
    void saveDraftCannotBypassReviewWithCallerSuppliedStatus() {
        DocumentRepository repository = mock(DocumentRepository.class);
        DocumentService service = new DocumentServiceImpl(repository);
        User owner = new User();
        owner.setId(1L);
        Document document = new Document();
        document.setStatus(DocumentStatus.PUBLISHED);
        when(repository.save(document)).thenReturn(document);

        Document saved = service.saveDraft(document, owner);

        assertEquals(DocumentStatus.DRAFT, saved.getStatus());
        assertEquals(owner, saved.getCreatedBy());
        verify(repository).save(document);
    }

    /**
     * Kiểm thử tạo mới và nộp bài trực tiếp gán đúng chủ sở hữu và trạng thái SUBMITTED:
     * <ul>
     *   <li><b>Given:</b> Tài liệu mới được gửi nộp trực tiếp.</li>
     *   <li><b>When:</b> Gọi {@code service.submitNew(document, owner)}.</li>
     *   <li><b>Then:</b> Trạng thái lưu trữ là {@code SUBMITTED} và thuộc về {@code owner}.</li>
     * </ul>
     */
    // Test Case: UT76
    @Test
    @DisplayName("Tạo mới và nộp bài: Gán đúng tác giả và đặt trạng thái SUBMITTED")
    void submitNewAssignsOwnerAndSubmittedStatus() {
        DocumentRepository repository = mock(DocumentRepository.class);
        DocumentService service = new DocumentServiceImpl(repository);
        User owner = new User();
        owner.setId(1L);
        Document document = new Document();
        document.setStatus(DocumentStatus.PUBLISHED);
        when(repository.save(document)).thenReturn(document);

        Document saved = service.submitNew(document, owner);

        assertEquals(DocumentStatus.SUBMITTED, saved.getStatus());
        assertEquals(owner, saved.getCreatedBy());
        verify(repository).save(document);
    }

    /**
     * Kiểm thử Giảng viên nộp tài liệu vẫn phải đi qua quy trình kiểm duyệt học liệu:
     * <ul>
     *   <li><b>Given:</b> Tài khoản có vai trò Giảng viên/Thẩm định viên (ROLE_REVIEWER) nộp bài.</li>
     *   <li><b>When:</b> Gọi {@code service.submitNew(document, reviewer)}.</li>
     *   <li><b>Then:</b> Trạng thái bài viết vẫn là {@code SUBMITTED}, không được tự động xuất bản mà phải qua thẩm định khách quan.</li>
     * </ul>
     */
    // Test Case: UT13
    @Test
    @DisplayName("Quy trình công bằng: Giảng viên nộp tài liệu vẫn phải qua workflow duyệt (SUBMITTED)")
    void reviewerSubmissionMustStillEnterWorkflow() {
        DocumentRepository repository = mock(DocumentRepository.class);
        DocumentService service = new DocumentServiceImpl(repository);
        User reviewer = new User();
        reviewer.setId(1L);
        reviewer.setRoles(Set.of(new Role(RoleName.REVIEWER)));
        Document document = new Document();
        when(repository.save(document)).thenReturn(document);

        Document saved = service.submitNew(document, reviewer);

        assertEquals(DocumentStatus.SUBMITTED, saved.getStatus());
        assertEquals(reviewer, saved.getCreatedBy());
    }

    /**
     * Kiểm thử cập nhật bản nháp giữ nguyên trạng thái yêu cầu chỉnh sửa và tệp cũ khi không có tệp thay thế:
     * <ul>
     *   <li><b>Given:</b> Tài liệu đang ở trạng thái {@code REVISION_REQUIRED} kèm đường dẫn tệp cũ "old-file.pdf".</li>
     *   <li><b>When:</b> Cập nhật tiêu đề và mô tả mới mà không tải lên tệp mới.</li>
     *   <li><b>Then:</b> Giữ nguyên trạng thái {@code REVISION_REQUIRED}, cập nhật thông tin và bảo toàn đường dẫn tệp cũ.</li>
     * </ul>
     */
    // Test Case: ST10
    @Test
    @DisplayName("Cập nhật bản nháp: Bảo toàn trạng thái REVISION_REQUIRED và giữ nguyên file cũ khi không upload thay thế")
    void updateDraftPreservesRevisionStatusAndExistingFileWhenNoReplacementIsProvided() {
        DocumentRepository repository = mock(DocumentRepository.class);
        DocumentService service = new DocumentServiceImpl(repository);
        User owner = new User();
        owner.setId(1L);
        Document document = new Document();
        document.setId(10L);
        document.setCreatedBy(owner);
        document.setStatus(DocumentStatus.REVISION_REQUIRED);
        document.setFilePath("old-file.pdf");
        Document changes = new Document();
        changes.setTitle("Tiêu đề mới");
        changes.setDescription("Mô tả mới");
        when(repository.findByIdForUpdate(10L)).thenReturn(Optional.of(document));
        when(repository.save(document)).thenReturn(document);

        Document result = service.updateDraft(10L, changes, owner);

        assertEquals(DocumentStatus.REVISION_REQUIRED, result.getStatus());
        assertEquals("Tiêu đề mới", result.getTitle());
        assertEquals("Mô tả mới", result.getDescription());
        assertEquals("old-file.pdf", result.getFilePath());
        verify(repository).save(document);
    }

    /**
     * Kiểm thử từ chối cập nhật tài liệu đã được nộp duyệt và đang trong hàng đợi xử lý:
     * <ul>
     *   <li><b>Given:</b> Tài liệu đã nộp duyệt có trạng thái {@code SUBMITTED}.</li>
     *   <li><b>When:</b> Tác giả cố gắng gọi {@code updateDraft}.</li>
     *   <li><b>Then:</b> Ném ngoại lệ {@link InvalidStatusException} ngăn chặn việc sửa đổi dữ liệu khi đang được chấm.</li>
     * </ul>
     */
    // Test Case: IT99
    @Test
    @DisplayName("Tính toàn vẹn dữ liệu: Từ chối sửa đổi tài liệu khi đang trong trạng thái SUBMITTED")
    void updateDraftRejectsDocumentAlreadySubmittedForReview() {
        DocumentRepository repository = mock(DocumentRepository.class);
        DocumentService service = new DocumentServiceImpl(repository);
        User owner = new User();
        owner.setId(1L);
        Document document = new Document();
        document.setId(10L);
        document.setCreatedBy(owner);
        document.setStatus(DocumentStatus.SUBMITTED);
        when(repository.findByIdForUpdate(10L)).thenReturn(Optional.of(document));

        assertThrows(InvalidStatusException.class,
                () -> service.updateDraft(10L, new Document(), owner));
    }

    /**
     * Kiểm thử thay thế tệp tải lên sẽ tạo phiên bản kế tiếp và lưu mã băm Checksum toàn vẹn:
     * <ul>
     *   <li><b>Given:</b> Tài liệu đang có phiên bản số 1 và tải lên tệp thay thế "stored-v2.pdf".</li>
     *   <li><b>When:</b> Cập nhật bản nháp với tệp mới.</li>
     *   <li><b>Then:</b> Tạo bản ghi {@link DocumentVersion} mới có {@code versionNumber = 2}, lưu mã băm Checksum "abc123" và đánh dấu là phiên bản hiện hành.</li>
     * </ul>
     */
    // Test Case: IT11
    @Test
    @DisplayName("Quản lý phiên bản: Thay thế file tự động tạo Version kế tiếp và lưu vết Checksum toàn vẹn")
    void replacingFileCreatesNextVersionAndKeepsChecksum() {
        DocumentRepository repository = mock(DocumentRepository.class);
        DocumentVersionRepository versionRepository = mock(DocumentVersionRepository.class);
        FileStorageService storageService = mock(FileStorageService.class);
        DocumentService service = new DocumentServiceImpl(repository, versionRepository, storageService);
        User owner = new User();
        owner.setId(1L);
        Document document = new Document();
        document.setId(10L);
        document.setCreatedBy(owner);
        document.setStatus(DocumentStatus.DRAFT);
        DocumentVersion previous = new DocumentVersion();
        previous.setVersionNumber(1);
        Document changes = new Document();
        changes.setTitle("Bản hai");
        changes.setFileName("lecture-v2.pdf");
        changes.setFilePath("stored-v2.pdf");
        changes.setFileType("application/pdf");
        when(repository.findByIdForUpdate(10L)).thenReturn(Optional.of(document));
        when(repository.save(document)).thenReturn(document);
        when(versionRepository.findTopByDocumentIdOrderByVersionNumberDesc(10L)).thenReturn(Optional.of(previous));
        when(storageService.checksum("stored-v2.pdf")).thenReturn("abc123");

        service.updateDraft(10L, changes, owner);

        ArgumentCaptor<DocumentVersion> captor = ArgumentCaptor.forClass(DocumentVersion.class);
        verify(versionRepository).save(captor.capture());
        verify(versionRepository).clearCurrentVersion(10L);
        assertEquals(2, captor.getValue().getVersionNumber());
        assertEquals("stored-v2.pdf", captor.getValue().getFilePath());
        assertEquals("abc123", captor.getValue().getChecksum());
        assertEquals(true, captor.getValue().isCurrentVersion());
    }

    /**
     * Kiểm thử nộp lại tài liệu sau chỉnh sửa chuyển trạng thái sang RESUBMITTED:
     * <ul>
     *   <li><b>Given:</b> Tài liệu đang ở trạng thái yêu cầu chỉnh sửa {@code REVISION_REQUIRED}.</li>
     *   <li><b>When:</b> Tác giả hoàn tất chỉnh sửa và gọi {@code service.submit(10L, owner)}.</li>
     *   <li><b>Then:</b> Trạng thái tài liệu chuyển thành {@code RESUBMITTED}.</li>
     * </ul>
     */
    // Test Case: UT14
    @Test
    @DisplayName("Nộp lại tài liệu: Chuyển đổi trạng thái từ REVISION_REQUIRED sang RESUBMITTED")
    void resubmitMovesRevisionRequiredToResubmitted() {
        DocumentRepository repository = mock(DocumentRepository.class);
        DocumentService service = new DocumentServiceImpl(repository);
        User owner = new User();
        owner.setId(1L);
        Document document = new Document();
        document.setId(10L);
        document.setCreatedBy(owner);
        document.setStatus(DocumentStatus.REVISION_REQUIRED);
        when(repository.findByIdForUpdate(10L)).thenReturn(Optional.of(document));
        when(repository.save(document)).thenReturn(document);

        Document result = service.submit(10L, owner);

        assertEquals(DocumentStatus.RESUBMITTED, result.getStatus());
    }

    /**
     * Kiểm thử xóa bản nháp dọn dẹp toàn bộ các tệp tin vật lý trên ổ đĩa:
     * <ul>
     *   <li><b>Given:</b> Bản nháp có tệp chính "draft-main.pdf" và phiên bản lịch sử "draft-v1.pdf".</li>
     *   <li><b>When:</b> Chủ sở hữu thực hiện xóa bản nháp qua {@code service.deleteDraft(10L, owner)}.</li>
     *   <li><b>Then:</b> Xóa thực thể trong CSDL và gọi FileStorageService xóa sạch cả 2 tệp tin vật lý trên đĩa.</li>
     * </ul>
     */
    // Test Case: UT59
    @Test
    @DisplayName("Xóa bản nháp: Tự động dọn dẹp sạch toàn bộ tệp tin vật lý chính và các phiên bản con trên ổ đĩa")
    void deleteDraftDeletesPhysicalFilesOnDisk() {
        DocumentRepository repository = mock(DocumentRepository.class);
        DocumentVersionRepository versionRepository = mock(DocumentVersionRepository.class);
        FileStorageService storageService = mock(FileStorageService.class);
        DocumentService service = new DocumentServiceImpl(repository, versionRepository, storageService);

        User owner = new User();
        owner.setId(1L);
        Document document = new Document();
        document.setId(10L);
        document.setCreatedBy(owner);
        document.setStatus(DocumentStatus.DRAFT);
        document.setFilePath("draft-main.pdf");

        DocumentVersion v1 = new DocumentVersion();
        v1.setFilePath("draft-v1.pdf");
        when(repository.findByIdForUpdate(10L)).thenReturn(Optional.of(document));
        when(versionRepository.findByDocumentIdOrderByVersionNumberDesc(10L)).thenReturn(java.util.List.of(v1));

        service.deleteDraft(10L, owner);

        verify(repository).delete(document);
        verify(versionRepository).deleteByDocumentId(10L);
        verify(storageService).delete("draft-main.pdf");
        verify(storageService).delete("draft-v1.pdf");
    }
}
