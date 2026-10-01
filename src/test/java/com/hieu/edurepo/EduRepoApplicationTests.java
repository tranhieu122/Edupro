package com.hieu.edurepo;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.web.servlet.MultipartProperties;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.util.unit.DataSize;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Kiểm thử khởi động ngữ cảnh ứng dụng chính (Application Context Boot Test).
 * <p>
 * Mục đích kiểm thử:
 * <ul>
 *   <li>Xác minh toàn bộ các Spring Bean, Configuration Classes, Security Filter Chain và JPA Repositories
 *       được nạp thành công mà không gây lỗi xung đột ngữ cảnh (Context Failure).</li>
 *   <li>Kiểm tra cấu hình Multipart Upload nạp đúng giá trị giới hạn kích thước tệp tối đa (200MB) và request (201MB).</li>
 * </ul>
 */
@SpringBootTest
class EduRepoApplicationTests {

    @Autowired
    private MultipartProperties multipartProperties;

    /**
     * Kiểm thử tải Application Context:
     * <ul>
     *   <li><b>Given:</b> File cấu hình application.properties và toàn bộ component của dự án EduRepo.</li>
     *   <li><b>When:</b> SpringApplication khởi động môi trường kiểm thử.</li>
     *   <li><b>Then:</b> Khởi tạo thành công không ném ngoại lệ.</li>
     * </ul>
     */
    @Test
    @DisplayName("Kiểm tra khởi động thành công Application Context của hệ thống EduRepo")
    void contextLoads() {
        // Phương thức để trống: nếu context có bean lỗi thì SpringBootTest sẽ tự động fail trước khi vào test này
    }

    /**
     * Kiểm thử các tham số tải lên tệp tin (Multipart Upload Properties):
     * <ul>
     *   <li><b>Given:</b> Thuộc tính cấu hình MultipartProperties được inject tự động.</li>
     *   <li><b>When:</b> Đọc giới hạn max-file-size và max-request-size.</li>
     *   <li><b>Then:</b> Xác nhận max-file-size đạt chính xác 200MB và max-request-size đạt 201MB.</li>
     * </ul>
     */
    @Test
    @DisplayName("Kiểm tra giới hạn dung lượng tải lên tệp tin: max-file-size 200MB, max-request-size 201MB")
    void uploadSettingsAreLoaded() {
        assertEquals(DataSize.ofMegabytes(200), multipartProperties.getMaxFileSize(),
                "Dung lượng tối đa mỗi tệp phải là 200MB");
        assertEquals(DataSize.ofMegabytes(201), multipartProperties.getMaxRequestSize(),
                "Dung lượng tối đa mỗi request HTTP multipart phải là 201MB");
    }

}
