package com.hieu.edurepo.controller;

import com.hieu.edurepo.dto.DocumentForm;
import com.hieu.edurepo.entity.Category;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.Faculty;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.exception.FileStorageException;
import com.hieu.edurepo.repository.DepartmentRepository;
import com.hieu.edurepo.repository.FacultyRepository;
import com.hieu.edurepo.security.CustomUserPrincipal;
import com.hieu.edurepo.service.CategoryService;
import com.hieu.edurepo.service.DocumentService;
import com.hieu.edurepo.service.DocumentCoverService;
import com.hieu.edurepo.service.FileStorageService;
import com.hieu.edurepo.service.ReviewService;
import com.hieu.edurepo.service.UserService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.ui.ExtendedModelMap;
import org.springframework.ui.Model;
import org.springframework.data.domain.PageImpl;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.BindingResult;
import org.springframework.web.servlet.mvc.support.RedirectAttributesModelMap;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Kiểm thử đơn vị bộ điều hướng quản lý tài liệu cá nhân của tác giả (Document Controller Unit & Flow Test).
 * <p>
 * Đảm bảo các quy trình:
 * <ul>
 *   <li>Truy vấn danh sách tài liệu cá nhân gắn chặt với ID của người dùng đã xác thực.</li>
 *   <li>Xác thực dữ liệu danh mục (Category) và bộ môn (Department) trước khi thực hiện ghi tệp vật lý vào đĩa.</li>
 *   <li>Cơ chế bồi hoàn (Rollback/Cleanup): Tự động dọn dẹp tệp vật lý mới lưu nếu bước ghi database gặp lỗi bất ngờ.</li>
 *   <li>Bảo toàn dữ liệu lịch sử: Giữ lại tệp gốc khi tải lên phiên bản mới hoặc cập nhật thông tin không thay đổi tệp.</li>
 * </ul>
 */
class DocumentControllerTest {

    /**
     * Kiểm thử: Truy vấn tài liệu cá nhân ("Tài liệu của tôi") sử dụng chính xác ID người dùng đã xác thực.
     * <ul>
     *   <li><b>Given:</b> Tài khoản tác giả đã đăng nhập mang ID định danh là 7.</li>
     *   <li><b>When:</b> Gọi endpoint controller hiển thị danh sách tài liệu cá nhân myDocuments().</li>
     *   <li><b>Then:</b> Trả về view "documents/my-documents" và dịch vụ searchByOwner được gọi với đúng ID = 7.</li>
     * </ul>
     */
    // Test Case: IT18
    @Test
    @DisplayName("Truy vấn tài liệu cá nhân sử dụng chính xác ID người dùng đã xác thực")
    void myDocumentsUsesAuthenticatedUserId() {
        DocumentService documentService = mock(DocumentService.class);
        DocumentController controller = new DocumentController(
                documentService, mock(UserService.class), mock(CategoryService.class),
                mock(DepartmentRepository.class), mock(FacultyRepository.class), mock(FileStorageService.class), mock(ReviewService.class));
        User authenticatedUser = new User();
        authenticatedUser.setId(7L);
        authenticatedUser.setEmail("submitter@edurepo.local");
        authenticatedUser.setPassword("test-only");
        CustomUserPrincipal principal = CustomUserPrincipal.from(authenticatedUser);
        Model model = mock(Model.class);
        when(documentService.searchByOwner(org.mockito.ArgumentMatchers.eq(7L), org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.isNull(),
                org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.any()))
                .thenReturn(new PageImpl<>(List.of()));

        String view = controller.myDocuments(principal, model, "", null, null, null, null, 0);

        assertEquals("documents/my-documents", view);
        verify(documentService).searchByOwner(org.mockito.ArgumentMatchers.eq(7L), org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.isNull(),
                org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.any());
    }

    /**
     * Kiểm thử: Chặn lưu tệp vật lý khi bộ môn (Department) được chọn không tồn tại trong hệ thống.
     * <ul>
     *   <li><b>Given:</b> Dữ liệu form nộp tài liệu chứa departmentId = 999 không có trong cơ sở dữ liệu.</li>
     *   <li><b>When:</b> Người dùng gửi yêu cầu nộp tài liệu create().</li>
     *   <li><b>Then:</b> Quay trở về giao diện nhập liệu "documents/form" và tuyệt đối không lưu tệp vào ổ đĩa.</li>
     * </ul>
     */
    // Test Case: IT10
    @Test
    @DisplayName("Từ chối lưu tệp khi thông tin bộ môn không hợp lệ")
    void invalidDepartmentIsRejectedBeforeTheFileIsStored() {
        ControllerFixture fixture = new ControllerFixture();
        DocumentForm form = fixture.validForm();
        form.setDepartmentId(999L);
        when(fixture.departmentRepository.findById(999L)).thenReturn(Optional.empty());

        String view = fixture.controller.create(form, fixture.bindingResult(form), "submit", fixture.principal,
                new ExtendedModelMap(), new RedirectAttributesModelMap());

        assertEquals("documents/form", view);
        verify(fixture.fileStorageService, never()).store(form.getFile());
    }

    /**
     * Kiểm thử: Chặn lưu tệp vật lý khi danh mục tài liệu đã bị vô hiệu hóa (inactive).
     * <ul>
     *   <li><b>Given:</b> Form nộp tài liệu trỏ tới danh mục có trạng thái active = false.</li>
     *   <li><b>When:</b> Người dùng thực hiện gửi nộp tài liệu create().</li>
     *   <li><b>Then:</b> Yêu cầu bị từ chối, hiển thị lại form "documents/form" và không ghi tệp xuống hệ thống lưu trữ.</li>
     * </ul>
     */
    // Test Case: IT10
    @Test
    @DisplayName("Từ chối lưu tệp khi danh mục tài liệu đã ngừng hoạt động")
    void inactiveCategoryIsRejectedBeforeTheFileIsStored() {
        ControllerFixture fixture = new ControllerFixture();
        DocumentForm form = fixture.validForm();
        Category inactiveCategory = new Category();
        inactiveCategory.setId(1L);
        inactiveCategory.setName("Đã ngừng sử dụng");
        inactiveCategory.setActive(false);
        when(fixture.categoryService.findById(1L)).thenReturn(inactiveCategory);

        String view = fixture.controller.create(form, fixture.bindingResult(form), "submit", fixture.principal,
                new ExtendedModelMap(), new RedirectAttributesModelMap());

        assertEquals("documents/form", view);
        verify(fixture.fileStorageService, never()).store(form.getFile());
    }

    /**
     * Kiểm thử: Xử lý ngoại lệ lưu trữ tệp tin và trả về giao diện upload để người dùng thao tác lại.
     * <ul>
     *   <li><b>Given:</b> FileStorageService ném ngoại lệ FileStorageException (ví dụ sai định dạng tệp tin hoặc lỗi I/O).</li>
     *   <li><b>When:</b> Thực thi nộp tài liệu create().</li>
     *   <li><b>Then:</b> Ngoại lệ được kiểm soát an toàn, người dùng nhận lại view "documents/form" kèm thông báo lỗi.</li>
     * </ul>
     */
    // Test Case: IT03
    @Test
    @DisplayName("Bắt lỗi xác thực tệp lưu trữ và quay lại màn hình nộp tài liệu")
    void storageValidationErrorReturnsToTheUploadForm() {
        ControllerFixture fixture = new ControllerFixture();
        DocumentForm form = fixture.validForm();
        when(fixture.fileStorageService.store(form.getFile()))
                .thenThrow(new FileStorageException("Chỉ chấp nhận tệp PDF, DOC hoặc DOCX"));

        String view = fixture.controller.create(form, fixture.bindingResult(form), "submit", fixture.principal,
                new ExtendedModelMap(), new RedirectAttributesModelMap());

        assertEquals("documents/form", view);
    }

    /**
     * Kiểm thử: Dọn dẹp tệp vật lý đã lưu trên đĩa nếu bước lưu dữ liệu vào database thất bại.
     * <ul>
     *   <li><b>Given:</b> Tệp tin đã được lưu vật lý thành công với tên "stored.pdf", nhưng documentService.submitNew ném IllegalStateException.</li>
     *   <li><b>When:</b> Thực thi nộp tài liệu create().</li>
     *   <li><b>Then:</b> Ném ngoại lệ ra ngoài và verify chắc chắn rằng fileStorageService.delete("stored.pdf") đã được gọi để tránh rác ổ đĩa.</li>
     * </ul>
     */
    // Test Case: UT59
    @Test
    @DisplayName("Tự động xóa tệp vật lý vừa lưu nếu bước ghi database gặp lỗi")
    void failedDatabaseSaveRemovesTheStoredFile() {
        ControllerFixture fixture = new ControllerFixture();
        DocumentForm form = fixture.validForm();
        when(fixture.fileStorageService.store(form.getFile())).thenReturn("stored.pdf");
        when(fixture.documentService.submitNew(org.mockito.ArgumentMatchers.any(Document.class),
                org.mockito.ArgumentMatchers.any(User.class)))
                .thenThrow(new IllegalStateException("database failure"));

        assertThrows(IllegalStateException.class,
                () -> fixture.controller.create(form, fixture.bindingResult(form), "submit", fixture.principal,
                        new ExtendedModelMap(), new RedirectAttributesModelMap()));

        verify(fixture.fileStorageService).delete("stored.pdf");
    }

    @Test
    void uploadedManualCoverIsSavedWithDocumentAndPdfGenerationIsQueued() throws Exception {
        ControllerFixture fixture = new ControllerFixture();
        DocumentCoverService covers = mock(DocumentCoverService.class);
        fixture.controller.setCoverService(covers);
        DocumentForm form = fixture.validForm();
        form.setCoverFile(new MockMultipartFile("coverFile", "book.png", "image/png", new byte[]{1, 2, 3}));
        when(covers.storeManual(form.getCoverFile())).thenReturn("manual-00000000-0000-0000-0000-000000000001.jpg");

        assertEquals("redirect:/documents", fixture.controller.create(form, fixture.bindingResult(form), "submit",
                fixture.principal, new ExtendedModelMap(), new RedirectAttributesModelMap()));
        ArgumentCaptor<Document> saved = ArgumentCaptor.forClass(Document.class);
        verify(fixture.documentService).submitNew(saved.capture(), org.mockito.ArgumentMatchers.any(User.class));
        assertEquals("manual-00000000-0000-0000-0000-000000000001.jpg", saved.getValue().getManualCoverKey());
        verify(covers).enqueue("stored.pdf", "application/pdf");
    }

    @Test
    void invalidManualCoverCleansUpStoredPdf() throws Exception {
        ControllerFixture fixture = new ControllerFixture();
        DocumentCoverService covers = mock(DocumentCoverService.class);
        fixture.controller.setCoverService(covers);
        DocumentForm form = fixture.validForm();
        form.setCoverFile(new MockMultipartFile("coverFile", "invalid.png", "image/png", new byte[]{1, 2, 3}));
        when(covers.storeManual(form.getCoverFile())).thenThrow(new java.io.IOException("Ảnh bìa không hợp lệ"));

        assertEquals("documents/form", fixture.controller.create(form, fixture.bindingResult(form), "submit",
                fixture.principal, new ExtendedModelMap(), new RedirectAttributesModelMap()));
        verify(fixture.fileStorageService).delete("stored.pdf");
        verify(fixture.documentService, never()).submitNew(org.mockito.ArgumentMatchers.any(Document.class),
                org.mockito.ArgumentMatchers.any(User.class));
    }

    /**
     * Kiểm thử: Nộp tài liệu hợp lệ ghi nhận đầy đủ siêu dữ liệu (metadata) gắn với tác giả đã đăng nhập.
     * <ul>
     *   <li><b>Given:</b> Form nộp tài liệu đầy đủ các trường: tiêu đề, tác giả, mô tả và tệp đính kèm.</li>
     *   <li><b>When:</b> Người dùng thực hiện nộp tài liệu với action="submit".</li>
     *   <li><b>Then:</b> Redirect về danh sách tài liệu "redirect:/documents"; dữ liệu Document lưu vào DB khớp toàn bộ thông số metadata.</li>
     * </ul>
     */
    // Test Case: IT09
    @Test
    @DisplayName("Nộp tài liệu hợp lệ ghi nhận đầy đủ siêu dữ liệu gắn với tác giả")
    void validUploadPersistsExpectedMetadataForAuthenticatedOwner() {
        ControllerFixture fixture = new ControllerFixture();
        DocumentForm form = fixture.validForm();
        form.setAuthorName("Nhóm tác giả");
        form.setDescription("Mô tả tài liệu");

        String view = fixture.controller.create(form, fixture.bindingResult(form), "submit", fixture.principal,
                new ExtendedModelMap(), new RedirectAttributesModelMap());

        assertEquals("redirect:/documents", view);
        ArgumentCaptor<Document> captor = ArgumentCaptor.forClass(Document.class);
        verify(fixture.documentService).submitNew(
                captor.capture(), org.mockito.ArgumentMatchers.same(fixture.authenticatedUser));
        Document document = captor.getValue();
        assertEquals("Tài liệu hợp lệ", document.getTitle());
        assertEquals("Nhóm tác giả", document.getAuthorName());
        assertEquals("document.pdf", document.getFileName());
        assertEquals("stored.pdf", document.getFilePath());
        assertEquals("application/pdf", document.getFileType());
        assertEquals(form.getFile().getSize(), document.getFileSize());
        assertEquals(1L, document.getCategory().getId());
    }

    /**
     * Kiểm thử: Cho phép cập nhật tài liệu bị yêu cầu chỉnh sửa (REVISION_REQUIRED) mà không bắt buộc tải lại tệp.
     * <ul>
     *   <li><b>Given:</b> Tài liệu đang ở trạng thái REVISION_REQUIRED; người dùng cập nhật tiêu đề mới và để trống trường tệp (file = null).</li>
     *   <li><b>When:</b> Gọi endpoint cập nhật tài liệu update().</li>
     *   <li><b>Then:</b> Chuyển hướng về trang chi tiết "/documents/10", tiêu đề được đổi và tệp cũ "old-file.pdf" không bị xóa.</li>
     * </ul>
     */
    // Test Case: IT99
    @Test
    @DisplayName("Cho phép cập nhật thông tin tài liệu cần chỉnh sửa mà không đổi tệp đính kèm")
    void revisionRequestedDocumentCanBeUpdatedWithoutReplacingItsFile() {
        ControllerFixture fixture = new ControllerFixture();
        Document current = fixture.editableDocument(DocumentStatus.REVISION_REQUIRED);
        when(fixture.documentService.findById(10L)).thenReturn(current);
        DocumentForm form = fixture.validForm();
        form.setTitle("Tiêu đề sau chỉnh sửa");
        form.setFile(null);

        String view = fixture.controller.update(10L, form, fixture.bindingResult(form), fixture.principal,
                new ExtendedModelMap(), new RedirectAttributesModelMap());

        assertEquals("redirect:/documents/10", view);
        ArgumentCaptor<Document> captor = ArgumentCaptor.forClass(Document.class);
        verify(fixture.documentService).updateDraft(
                org.mockito.ArgumentMatchers.eq(10L), captor.capture(),
                org.mockito.ArgumentMatchers.same(fixture.authenticatedUser));
        assertEquals("Tiêu đề sau chỉnh sửa", captor.getValue().getTitle());
        assertEquals(null, captor.getValue().getFilePath());
        verify(fixture.fileStorageService, never()).delete("old-file.pdf");
    }

    /**
     * Kiểm thử: Khi thay thế tệp tin mới, hệ thống bảo tồn tệp cũ để duy trì lịch sử phiên bản.
     * <ul>
     *   <li><b>Given:</b> Tài liệu nháp hiện có tệp "old-file.pdf" và form đính kèm tệp phiên bản mới.</li>
     *   <li><b>When:</b> Người dùng gửi yêu cầu cập nhật tài liệu update().</li>
     *   <li><b>Then:</b> Dịch vụ updateDraft được kích hoạt lưu bản mới; tệp cũ "old-file.pdf" không bao giờ bị xóa khỏi đĩa.</li>
     * </ul>
     */
    // Test Case: IT11
    @Test
    @DisplayName("Bảo tồn tệp cũ để lưu vết lịch sử phiên bản khi tải lên tệp thay thế")
    void replacingAFileKeepsTheOldFileForVersionHistory() {
        ControllerFixture fixture = new ControllerFixture();
        Document current = fixture.editableDocument(DocumentStatus.DRAFT);
        when(fixture.documentService.findById(10L)).thenReturn(current);
        DocumentForm form = fixture.validForm();

        String view = fixture.controller.update(10L, form, fixture.bindingResult(form), fixture.principal,
                new ExtendedModelMap(), new RedirectAttributesModelMap());

        assertEquals("redirect:/documents/10", view);
        verify(fixture.documentService).updateDraft(
                org.mockito.ArgumentMatchers.eq(10L), org.mockito.ArgumentMatchers.any(Document.class),
                org.mockito.ArgumentMatchers.same(fixture.authenticatedUser));
        verify(fixture.fileStorageService, never()).delete("old-file.pdf");
    }

    /**
     * Kiểm thử: Nếu quá trình cập nhật tệp mới thất bại ở bước DB, chỉ xóa tệp mới và bảo vệ tệp gốc.
     * <ul>
     *   <li><b>Given:</b> Tệp mới "stored.pdf" đã lưu trên đĩa nhưng việc cập nhật database ném ngoại lệ.</li>
     *   <li><b>When:</b> Gọi endpoint update() tài liệu.</li>
     *   <li><b>Then:</b> Bắt lỗi, xóa dọn dẹp tệp mới "stored.pdf" và đảm bảo tệp cũ "old-file.pdf" vẫn nguyên vẹn.</li>
     * </ul>
     */
    // Test Case: UT12
    @Test
    @DisplayName("Chỉ xóa tệp mới tải lên nếu cập nhật database lỗi và bảo vệ tệp gốc")
    void failedReplacementUpdateDeletesOnlyTheNewlyStoredFile() {
        ControllerFixture fixture = new ControllerFixture();
        Document current = fixture.editableDocument(DocumentStatus.DRAFT);
        when(fixture.documentService.findById(10L)).thenReturn(current);
        when(fixture.documentService.updateDraft(
                org.mockito.ArgumentMatchers.eq(10L), org.mockito.ArgumentMatchers.any(Document.class),
                org.mockito.ArgumentMatchers.any(User.class)))
                .thenThrow(new IllegalStateException("database failure"));
        DocumentForm form = fixture.validForm();

        assertThrows(IllegalStateException.class,
                () -> fixture.controller.update(10L, form, fixture.bindingResult(form), fixture.principal,
                        new ExtendedModelMap(), new RedirectAttributesModelMap()));

        verify(fixture.fileStorageService).delete("stored.pdf");
        verify(fixture.fileStorageService, never()).delete("old-file.pdf");
    }

    private static final class ControllerFixture {
        private final DocumentService documentService = mock(DocumentService.class);
        private final UserService userService = mock(UserService.class);
        private final CategoryService categoryService = mock(CategoryService.class);
        private final DepartmentRepository departmentRepository = mock(DepartmentRepository.class);
        private final FacultyRepository facultyRepository = mock(FacultyRepository.class);
        private final FileStorageService fileStorageService = mock(FileStorageService.class);
        private final ReviewService reviewService = mock(ReviewService.class);
        private final DocumentController controller = new DocumentController(
                documentService, userService, categoryService, departmentRepository, facultyRepository,
                fileStorageService, reviewService);
        private final User authenticatedUser = authenticatedUser();
        private final CustomUserPrincipal principal = CustomUserPrincipal.from(authenticatedUser);

        private ControllerFixture() {
            Category category = new Category();
            category.setId(1L);
            category.setName("Công nghệ");
            category.setActive(true);
            when(categoryService.findById(1L)).thenReturn(category);
            when(categoryService.findActive()).thenReturn(List.of(category));
            Faculty faculty = new Faculty();
            faculty.setId(2L);
            faculty.setName("Khoa Công nghệ");
            faculty.setActive(true);
            when(facultyRepository.findById(2L)).thenReturn(Optional.of(faculty));
            when(facultyRepository.findByActiveTrueOrderByNameAsc()).thenReturn(List.of(faculty));
            com.hieu.edurepo.entity.Department department = new com.hieu.edurepo.entity.Department();
            department.setId(3L);
            department.setName("Bộ môn Phần mềm");
            department.setFaculty(faculty);
            department.setActive(true);
            when(departmentRepository.findById(3L)).thenReturn(Optional.of(department));
            when(departmentRepository.findByActiveTrueOrderByNameAsc()).thenReturn(List.of());
            when(userService.findById(7L)).thenReturn(authenticatedUser);
            when(fileStorageService.store(org.mockito.ArgumentMatchers.any())).thenReturn("stored.pdf");
        }

        private DocumentForm validForm() {
            DocumentForm form = new DocumentForm();
            form.setTitle("Tài liệu hợp lệ");
            form.setCategoryId(1L);
            form.setFacultyId(2L);
            form.setDepartmentId(3L);
            form.setFile(new MockMultipartFile(
                    "file", "document.pdf", "application/pdf", "content".getBytes()));
            return form;
        }

        private BindingResult bindingResult(DocumentForm form) {
            return new BeanPropertyBindingResult(form, "documentForm");
        }

        private Document editableDocument(DocumentStatus status) {
            Document document = new Document();
            document.setId(10L);
            document.setCreatedBy(authenticatedUser);
            document.setStatus(status);
            document.setTitle("Tiêu đề cũ");
            document.setFileName("old-file.pdf");
            document.setFilePath("old-file.pdf");
            document.setFileType("application/pdf");
            document.setFileSize(10L);
            return document;
        }

        private static User authenticatedUser() {
            User user = new User();
            user.setId(7L);
            user.setEmail("submitter@edurepo.local");
            user.setPassword("test-only");
            return user;
        }
    }
}
