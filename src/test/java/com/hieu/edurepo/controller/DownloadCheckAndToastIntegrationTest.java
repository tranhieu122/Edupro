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
import com.hieu.edurepo.service.FileStorageService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class DownloadCheckAndToastIntegrationTest {

    @Autowired MockMvc mockMvc;
    @Autowired DocumentRepository documentRepository;
    @Autowired UserRepository userRepository;
    @Autowired RoleRepository roleRepository;
    @Autowired FileStorageService fileStorageService;

    @Test
    @DisplayName("Preflight download công khai hợp lệ trả 200 JSON và không tăng downloadCount")
    void publicDownloadCheckSucceedsWithoutIncrementingCount() throws Exception {
        User owner = saveUser("dl-owner-" + UUID.randomUUID() + "@example.test", RoleName.SUBMITTER);
        String storedPath = fileStorageService.store(new MockMultipartFile(
                "file", "clean-guide.pdf", "application/pdf", "%PDF-1.4 sample".getBytes(StandardCharsets.UTF_8)));
        Document doc = saveDocument("Giáo trình Java hiện đại", DocumentStatus.PUBLISHED, owner, "clean-guide.pdf", storedPath);

        mockMvc.perform(get("/download/{id}/check", doc.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true))
                .andExpect(jsonPath("$.title").value("Giáo trình Java hiện đại"));

        Document reloaded = documentRepository.findById(doc.getId()).orElseThrow();
        assertEquals(0L, reloaded.getDownloadCount(), "Preflight check must not increment downloadCount");
    }

    @Test
    @DisplayName("Preflight download tài liệu chưa công bố trả 404 và không làm lộ tiêu đề")
    void unpublishedDocumentCheckReturns404WithoutLeakingTitle() throws Exception {
        User owner = saveUser("dl-draft-" + UUID.randomUUID() + "@example.test", RoleName.SUBMITTER);
        Document draft = saveDocument("Tài liệu mật chưa công bố", DocumentStatus.DRAFT, owner, "secret.pdf", "missing.pdf");

        mockMvc.perform(get("/download/{id}/check", draft.getId()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.ok").value(false))
                .andExpect(content().string(not(containsString("Tài liệu mật chưa công bố"))));
    }

    @Test
    @DisplayName("Preflight download khi tệp vật lý không tồn tại trả 404")
    void missingPhysicalFileCheckReturns404() throws Exception {
        User owner = saveUser("dl-missing-" + UUID.randomUUID() + "@example.test", RoleName.SUBMITTER);
        Document doc = saveDocument("Tài liệu lỗi tệp", DocumentStatus.PUBLISHED, owner, "missing.pdf", "non-existent-" + UUID.randomUUID() + ".pdf");

        mockMvc.perform(get("/download/{id}/check", doc.getId()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.ok").value(false));
    }

    @Test
    @DisplayName("Preflight download phiên bản cá nhân chặn người dùng khác bằng 403")
    void ownVersionCheckBlocksOtherUsersWith403() throws Exception {
        User owner = saveUser("dl-ver-owner-" + UUID.randomUUID() + "@example.test", RoleName.SUBMITTER);
        User other = saveUser("dl-ver-other-" + UUID.randomUUID() + "@example.test", RoleName.SUBMITTER);
        Document doc = saveDocument("Bản nháp riêng tư", DocumentStatus.DRAFT, owner, "draft.pdf", "draft.pdf");

        mockMvc.perform(get("/documents/{id}/versions/{vid}/download/check", doc.getId(), 1L)
                        .with(user(CustomUserPrincipal.from(other))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.ok").value(false));
    }

    @Test
    @DisplayName("Gửi đánh giá thành công gắn flash toast và request kế tiếp không còn flash toast")
    void reviewFlashToastIsPresentOnRedirectAndAbsentOnNextRequest() throws Exception {
        User reader = saveUser("toast-reader-" + UUID.randomUUID() + "@example.test", RoleName.USER);
        User owner = saveUser("toast-owner-" + UUID.randomUUID() + "@example.test", RoleName.SUBMITTER);
        Document doc = saveDocument("Tài liệu đánh giá", DocumentStatus.PUBLISHED, owner, "review.pdf", "review.pdf");

        mockMvc.perform(post("/document-reviews/{id}", doc.getId())
                        .param("rating", "5")
                        .param("comment", "Rất rõ ràng và dễ hiểu")
                        .with(user(CustomUserPrincipal.from(reader)))
                        .with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("toastType", "success"))
                .andExpect(flash().attribute("toastTitle", "Đánh giá thành công!"))
                .andExpect(flash().attribute("toastIcon", "check"));

        // A subsequent clean GET (simulating F5) must not carry stale flash toast data.
        mockMvc.perform(get("/repository/{id}", doc.getId())
                        .with(user(CustomUserPrincipal.from(reader))))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("data-flash-toast"))));
    }

    private User saveUser(String email, RoleName roleName) {
        Role role = roleRepository.findByName(roleName).orElseThrow();
        User user = new User();
        user.setUsername(email);
        user.setFullName("Người dùng kiểm thử");
        user.setEmail(email);
        user.setPassword("Password123");
        user.setRoles(Set.of(role));
        return userRepository.saveAndFlush(user);
    }

    private Document saveDocument(String title, DocumentStatus status, User owner, String fileName, String filePath) {
        Document document = new Document();
        document.setTitle(title);
        document.setStatus(status);
        document.setCreatedBy(owner);
        document.setFileName(fileName);
        document.setFilePath(filePath);
        document.setFileType("application/pdf");
        return documentRepository.saveAndFlush(document);
    }
}
