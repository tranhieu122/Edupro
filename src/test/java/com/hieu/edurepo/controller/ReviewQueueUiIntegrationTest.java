package com.hieu.edurepo.controller;

import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.Role;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.RoleRepository;
import com.hieu.edurepo.repository.UserRepository;
import com.hieu.edurepo.security.CustomUserPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Set;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class ReviewQueueUiIntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private RoleRepository roleRepository;
    @Autowired
    private DocumentRepository documentRepository;
    @Autowired
    private PasswordEncoder passwordEncoder;

    private CustomUserPrincipal reviewerPrincipal;
    private CustomUserPrincipal regularPrincipal;

    @BeforeEach
    void setUp() {
        Role reviewerRole = roleRepository.findByName(RoleName.REVIEWER).orElseGet(() -> {
            Role r = new Role(); r.setName(RoleName.REVIEWER); return roleRepository.save(r);
        });
        Role userRole = roleRepository.findByName(RoleName.USER).orElseGet(() -> {
            Role r = new Role(); r.setName(RoleName.USER); return roleRepository.save(r);
        });

        User reviewer = new User();
        reviewer.setUsername("rq_reviewer");
        reviewer.setFullName("Giảng viên Kiểm Duyệt");
        reviewer.setEmail("rq.reviewer@edurepo.local");
        reviewer.setPassword(passwordEncoder.encode("StrongPass123!"));
        reviewer.setEnabled(true);
        reviewer.setRoles(Set.of(reviewerRole));
        reviewer = userRepository.saveAndFlush(reviewer);
        reviewerPrincipal = CustomUserPrincipal.from(reviewer);

        User student = new User();
        student.setUsername("rq_student");
        student.setFullName("Sinh Viên Thường");
        student.setEmail("rq.student@edurepo.local");
        student.setPassword(passwordEncoder.encode("StrongPass123!"));
        student.setEnabled(true);
        student.setRoles(Set.of(userRole));
        student = userRepository.saveAndFlush(student);
        regularPrincipal = CustomUserPrincipal.from(student);

        Document doc = new Document();
        doc.setTitle("Giáo trình Kiến trúc Phần mềm Hiện đại");
        doc.setDescription("Tài liệu giảng dạy về Modular Monolith và Clean Architecture.");
        doc.setFileName("kien-truc-phan-mem.pdf");
        doc.setFilePath("kien-truc-phan-mem.pdf");
        doc.setFileType("application/pdf");
        doc.setFileSize(2_450_000L);
        doc.setStatus(DocumentStatus.SUBMITTED);
        doc.setSubmittedAt(LocalDateTime.now().minusDays(2));
        doc.setCreatedBy(student);
        documentRepository.saveAndFlush(doc);
    }

    @Test
    void reviewerSeesUpgradedQueueWorkspaceWithTabsKpisDensityAndRealtimeHooks() throws Exception {
        mockMvc.perform(get("/reviews/pending").with(user(reviewerPrincipal)))
                .andExpect(status().isOk())
                .andExpect(model().attributeExists("submittedOnlyCount", "resubmittedCount", "submittedCount", "underReviewCount", "approvedCount"))
                .andExpect(content().string(containsString("Hàng chờ kiểm duyệt")))
                .andExpect(content().string(containsString("review-status-tabs")))
                .andExpect(content().string(containsString("review-distribution-bar")))
                .andExpect(content().string(containsString("data-review-density-group")))
                .andExpect(content().string(containsString("data-live-region=\"review-queue\"")))
                .andExpect(content().string(containsString("data-review-list")))
                .andExpect(content().string(containsString("Giáo trình Kiến trúc Phần mềm Hiện đại")))
                .andExpect(content().string(containsString("queue-file-badge")));
    }

    @Test
    void regularUserCannotAccessReviewQueue() throws Exception {
        mockMvc.perform(get("/reviews/pending").with(user(regularPrincipal)))
                .andExpect(status().isForbidden());
    }
}
