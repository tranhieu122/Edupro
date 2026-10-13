package com.hieu.edurepo.controller;

import com.hieu.edurepo.entity.Category;
import com.hieu.edurepo.entity.Course;
import com.hieu.edurepo.enums.CourseLevel;
import com.hieu.edurepo.enums.CourseStatus;
import com.hieu.edurepo.repository.CategoryRepository;
import com.hieu.edurepo.repository.CourseRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

/**
 * Kiểm thử hiển thị giao diện Quản trị Khóa học (Course Admin Controller Rendering Test).
 * <p>
 * Mục đích kiểm thử:
 * <ul>
 *   <li>Kiểm tra phân quyền bảo mật Spring Security trên URL quản trị {@code /admin/courses}.</li>
 *   <li>Đảm bảo người dùng chưa đăng nhập bị chuyển hướng về trang đăng nhập (/auth/login).</li>
 *   <li>Đảm bảo người dùng có vai trò USER bị từ chối truy cập với mã lỗi 403 Forbidden.</li>
 *   <li>Đảm bảo quản trị viên (ROLE_ADMIN) có thể render view Thymeleaf {@code admin/courses/index}
 *       thành công mà không gặp lỗi LazyInitializationException của Hibernate.</li>
 * </ul>
 */
@SpringBootTest
@AutoConfigureMockMvc
class CourseAdminControllerRenderingTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private CourseRepository courseRepository;

    @Autowired
    private CategoryRepository categoryRepository;

    /**
     * Kiểm thử truy cập ẩn danh (chưa đăng nhập) vào trang quản trị khóa học:
     * <ul>
     *   <li><b>Given:</b> Khách vãng lai chưa xác thực danh tính.</li>
     *   <li><b>When:</b> Gửi request GET tới endpoint {@code /admin/courses}.</li>
     *   <li><b>Then:</b> Spring Security chặn lại và chuyển hướng Redirect 3xx về trang đăng nhập.</li>
     * </ul>
     */
    // Test Case: IT92
    @Test
    @DisplayName("Người dùng chưa đăng nhập truy cập /admin/courses phải bị chuyển hướng đến trang login (302 Redirect)")
    void unauthenticatedAccessToAdminCoursesRedirectsToLogin() throws Exception {
        mockMvc.perform(get("/admin/courses"))
                .andExpect(status().is3xxRedirection());
    }

    /**
     * Kiểm thử người dùng thông thường cố tình truy cập vào trang quản trị:
     * <ul>
     *   <li><b>Given:</b> Tài khoản đăng nhập với vai trò {@code ROLE_USER}.</li>
     *   <li><b>When:</b> Gửi request GET tới endpoint {@code /admin/courses}.</li>
     *   <li><b>Then:</b> Nhận phản hồi HTTP 403 Forbidden, không lộ dữ liệu quản trị.</li>
     * </ul>
     */
    // Test Case: IT98
    @Test
    @DisplayName("Người dùng có role USER truy cập /admin/courses phải bị từ chối 403 Forbidden")
    @WithMockUser(roles = "USER")
    void userRoleAccessToAdminCoursesForbidden() throws Exception {
        mockMvc.perform(get("/admin/courses"))
                .andExpect(status().isForbidden());
    }

    /**
     * Kiểm thử quản trị viên truy cập và render view quản trị khóa học hoàn chỉnh:
     * <ul>
     *   <li><b>Given:</b> Tài khoản quản trị viên {@code ROLE_ADMIN}, cơ sở dữ liệu có danh mục và khóa học.</li>
     *   <li><b>When:</b> Gửi request GET tới {@code /admin/courses}.</li>
     *   <li><b>Then:</b> Trả về HTTP 200 OK, hiển thị đúng template {@code admin/courses/index}, 
     *       chứa các chuỗi tiêu đề tiếng Việt chuẩn và không bị lỗi Lazy Loading Hibernate.</li>
     * </ul>
     */
    // Test Case: IT64
    @Test
    @DisplayName("Admin truy cập /admin/courses render template admin/courses/index thành công không lỗi lazy load")
    @WithMockUser(roles = "ADMIN")
    void adminCanRenderCoursesIndexSuccessfully() throws Exception {
        Category cat = new Category();
        cat.setName("Khoa hoc CNTT Test " + System.currentTimeMillis());
        cat = categoryRepository.save(cat);

        Course c = new Course();
        c.setTitle("Khoa hoc Admin Test " + System.currentTimeMillis());
        c.setSlug("khoa-hoc-admin-test-" + System.currentTimeMillis());
        c.setStatus(CourseStatus.PUBLISHED);
        c.setLevel(CourseLevel.BEGINNER);
        c.setCategory(cat);
        c.setAuthorName("Giang vien Test");
        courseRepository.save(c);

        mockMvc.perform(get("/admin/courses"))
                .andExpect(status().isOk())
                .andExpect(view().name("admin/courses/index"))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("Quản lý khóa học trực tuyến")))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("Danh sách khóa học")));
    }
}
