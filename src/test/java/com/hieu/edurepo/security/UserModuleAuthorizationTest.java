package com.hieu.edurepo.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Kiểm thử ma trận phân quyền phân hệ người dùng (User Module Authorization Test).
 * <p>
 * Mục đích kiểm thử:
 * <ul>
 *   <li>Đảm bảo người dùng thông thường (ROLE_USER) không thể truy cập trái phép trang đăng tải học liệu mới.</li>
 *   <li>Đảm bảo tác giả được cấp quyền (ROLE_SUBMITTER) có thể truy cập hợp lệ biểu mẫu đăng tải học liệu (/documents/new).</li>
 * </ul>
 */
@SpringBootTest
@AutoConfigureMockMvc
class UserModuleAuthorizationTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    @WithMockUser(roles = "USER")
    void regularUserGetsLibraryInsteadOfDashboard() throws Exception {
        mockMvc.perform(get("/dashboard"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/user/dashboard"));
        mockMvc.perform(get("/admin/dashboard"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("href=\"/dashboard\""))));
    }

    /**
     * Kiểm thử người dùng thông thường không được phép mở trang nộp học liệu:
     * <ul>
     *   <li><b>Given:</b> Người dùng xác thực với quyền {@code ROLE_USER}.</li>
     *   <li><b>When:</b> Gửi request GET tới {@code /documents/new}.</li>
     *   <li><b>Then:</b> Spring Security chặn lại với mã lỗi HTTP 403 Forbidden.</li>
     * </ul>
     */
    // Test Case: IT68
    @Test
    @DisplayName("Người dùng thường (ROLE_USER) không được phép mở trang đăng tải học liệu (403 Forbidden)")
    @WithMockUser(roles = "USER")
    void regularUserCannotOpenUploadPage() throws Exception {
        mockMvc.perform(get("/documents/new"))
                .andExpect(status().isForbidden());
    }

    /**
     * Kiểm thử người nộp bài hợp lệ mở được trang nộp học liệu:
     * <ul>
     *   <li><b>Given:</b> Người dùng có vai trò {@code ROLE_SUBMITTER}.</li>
     *   <li><b>When:</b> Gửi request GET tới {@code /documents/new}.</li>
     *   <li><b>Then:</b> Trả về HTTP 200 OK cho phép soạn thảo và nộp tài liệu.</li>
     * </ul>
     */
    // Test Case: IT68
    @Test
    @DisplayName("Tác giả nộp bài (ROLE_SUBMITTER) mở trang đăng tải học liệu thành công (200 OK)")
    @WithMockUser(roles = "SUBMITTER")
    void submitterCanStillOpenUploadPage() throws Exception {
        mockMvc.perform(get("/documents/new"))
                .andExpect(status().isOk());
    }
}
