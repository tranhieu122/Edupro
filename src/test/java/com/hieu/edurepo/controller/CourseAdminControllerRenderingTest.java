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

@SpringBootTest
@AutoConfigureMockMvc
class CourseAdminControllerRenderingTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private CourseRepository courseRepository;

    @Autowired
    private CategoryRepository categoryRepository;

    @Test
    @DisplayName("Nguoi dung chua dang nhap truy cap /admin/courses phai bi chuyen huong den trang login")
    void unauthenticatedAccessToAdminCoursesRedirectsToLogin() throws Exception {
        mockMvc.perform(get("/admin/courses"))
                .andExpect(status().is3xxRedirection());
    }

    @Test
    @DisplayName("Nguoi dung co role USER truy cap /admin/courses phai bi tu choi 403 Forbidden")
    @WithMockUser(roles = "USER")
    void userRoleAccessToAdminCoursesForbidden() throws Exception {
        mockMvc.perform(get("/admin/courses"))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("Admin truy cap /admin/courses render template admin/courses/index thanh cong khong loi lazy load")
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
