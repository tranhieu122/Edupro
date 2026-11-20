package com.hieu.edurepo.exception;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ui.ConcurrentModel;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Kiểm thử bộ xử lý ngoại lệ toàn cục (Global Exception Handler Test).
 * <p>
 * Mục đích kiểm thử:
 * <ul>
 *   <li>Xác minh việc ánh xạ ngoại lệ nghiệp vụ sang mã HTTP và trang giao diện lỗi tiếng Việt tương ứng.</li>
 *   <li>Kiểm tra ngoại lệ {@link InvalidStatusException} ánh xạ tới trang lỗi {@code error/400} kèm thông điệp chi tiết.</li>
 *   <li>Kiểm tra lỗi tải tệp vượt quá dung lượng cho phép ánh xạ tới trang lỗi {@code error/413} thân thiện với người dùng.</li>
 * </ul>
 */
class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    /**
     * Kiểm thử ánh xạ lỗi yêu cầu không hợp lệ (400) và tệp quá dung lượng (413):
     * <ul>
     *   <li><b>Given:</b> Ngoại lệ {@link InvalidStatusException} và lỗi tệp quá tải.</li>
     *   <li><b>When:</b> Bộ xử lý {@link GlobalExceptionHandler} tiếp nhận ngoại lệ.</li>
     *   <li><b>Then:</b> Trả về đúng tên view lỗi ("error/400", "error/413") và gán thông điệp giải thích vào model.</li>
     * </ul>
     */
    // Test Case: UT68
    @Test
    @DisplayName("Ngoại lệ nghiệp vụ và tệp quá lớn được điều hướng đúng trang lỗi 400 và 413 tương ứng")
    void badRequestAndOversizedUploadUseMatchingErrorPages() {
        ConcurrentModel badRequestModel = new ConcurrentModel();
        ConcurrentModel uploadModel = new ConcurrentModel();

        // 1. Kiểm tra lỗi 400 Bad Request
        assertEquals("error/400",
                handler.badRequest(new InvalidStatusException("Sai trạng thái"), badRequestModel),
                "Phải điều hướng về view error/400");
        assertEquals("Sai trạng thái", badRequestModel.getAttribute("message"),
                "Model phải lưu đúng thông điệp lỗi nghiệp vụ");

        // 2. Kiểm tra lỗi 413 Payload Too Large
        assertEquals("error/413", handler.uploadTooLarge(uploadModel),
                "Phải điều hướng về view error/413");
        assertEquals("Tệp tải lên vượt quá dung lượng tối đa 200 MB",
                uploadModel.getAttribute("message"),
                "Model phải chứa thông báo giới hạn 200MB rõ ràng");
    }

    @Test
    void unexpectedErrorClearsPartialHtmlBeforeErrorView() throws Exception {
        var response = new MockHttpServletResponse();
        response.getWriter().write("<main>partial");
        var model = new ConcurrentModel();

        assertEquals("error/500", handler.unexpected(new IllegalStateException("render failed"), model, response));
        assertEquals("", response.getContentAsString());
        assertEquals("Đã xảy ra lỗi. Vui lòng thử lại.", model.getAttribute("message"));
    }
}
