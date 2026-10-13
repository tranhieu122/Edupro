package com.hieu.edurepo.controller;

import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.Role;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.RoleRepository;
import com.hieu.edurepo.repository.UserRepository;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Set;
import java.util.UUID;
import java.util.Objects;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Kiểm thử tính bền vững của phiên làm việc và bảo mật hiển thị tài liệu (Document Session Persistence Test).
 * <p>
 * Mục đích kiểm thử:
 * <ul>
 *   <li>Tài liệu đang chờ duyệt (SUBMITTED) luôn được giữ kín, không hiển thị trên kho tài liệu công khai (/repository).</li>
 *   <li>Tài liệu chờ duyệt hiển thị chính xác trong danh sách quản lý cá nhân (/documents) khi người dùng đăng nhập.</li>
 *   <li>Sau khi đăng xuất và đăng nhập lại ở một phiên mới, tài liệu vẫn được bảo toàn nguyên vẹn trong trang cá nhân của tác giả.</li>
 * </ul>
 */
@SpringBootTest
@AutoConfigureMockMvc
class DocumentSessionPersistenceTest {

    @Autowired MockMvc mockMvc;
    @Autowired RoleRepository roleRepository;
    @Autowired UserRepository userRepository;
    @Autowired DocumentRepository documentRepository;
    @Autowired PasswordEncoder passwordEncoder;

    /**
     * Kiểm thử tài liệu chờ duyệt không lộ ra công khai và xuất hiện trở lại sau khi đăng xuất/đăng nhập lại:
     * <ul>
     *   <li><b>Given:</b> Tài liệu ở trạng thái {@code SUBMITTED} thuộc quyền sở hữu của người dùng có quyền SUBMITTER.</li>
     *   <li><b>When:</b> Truy cập kho tài liệu công cộng, sau đó đăng nhập xem danh sách cá nhân, đăng xuất và đăng nhập lại phiên mới.</li>
     *   <li><b>Then:</b> Kho công khai không chứa tài liệu; cả 2 phiên đăng nhập đều hiển thị tài liệu trong danh sách quản lý của tác giả.</li>
     * </ul>
     */
    // Test Case: ST09
    @Test
    @DisplayName("Tài liệu chờ duyệt giữ kín đối với công chúng và bảo toàn hiển thị qua các phiên đăng nhập")
    void pendingDocumentStaysPrivateAndReappearsAfterLogoutAndLogin() throws Exception {
        String email = "session-" + UUID.randomUUID() + "@example.test";
        String password = "password123";
        String title = "Pending private persistence document";
        Role submitter = roleRepository.findByName(RoleName.SUBMITTER).orElseThrow();

        User user = new User();
        user.setUsername(email);
        user.setEmail(email);
        user.setFullName("Session Persistence");
        user.setPassword(passwordEncoder.encode(password));
        user.setRoles(Set.of(submitter));
        user = userRepository.saveAndFlush(user);

        Document document = new Document();
        document.setTitle(title);
        document.setStatus(DocumentStatus.SUBMITTED);
        document.setCreatedBy(user);
        document.setFileName("pending.pdf");
        document.setFilePath("pending.pdf");
        document.setFileType("application/pdf");
        document = documentRepository.saveAndFlush(document);

        try {
            mockMvc.perform(get("/repository"))
                    .andExpect(status().isOk())
                    .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString(title))));

            HttpSession firstSession = login(email, password);
            mockMvc.perform(get("/documents").session((org.springframework.mock.web.MockHttpSession) firstSession))
                    .andExpect(status().isOk())
                    .andExpect(content().string(org.hamcrest.Matchers.containsString(title)));

            mockMvc.perform(post("/logout").session((org.springframework.mock.web.MockHttpSession) firstSession).with(csrf()))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(redirectedUrl("/login?logout"));

            HttpSession secondSession = login(email, password);
            mockMvc.perform(get("/documents").session((org.springframework.mock.web.MockHttpSession) secondSession))
                    .andExpect(status().isOk())
                    .andExpect(content().string(org.hamcrest.Matchers.containsString(title)));
        }
        finally {
            documentRepository.deleteById(document.getId());
            userRepository.deleteById(user.getId());
        }
    }

    private HttpSession login(String email, String password) throws Exception {
        return Objects.requireNonNull(
                mockMvc.perform(post("/login")
                                .param("email", email)
                                .param("password", password)
                                .with(csrf()))
                        .andExpect(status().is3xxRedirection())
                        .andReturn()
                        .getRequest()
                        .getSession(false),
                "Expected a valid authenticated HTTP session after login");
    }
}
