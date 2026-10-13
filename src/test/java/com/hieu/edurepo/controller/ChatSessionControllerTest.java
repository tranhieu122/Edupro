package com.hieu.edurepo.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hieu.edurepo.dto.ChatMessageDto;
import com.hieu.edurepo.dto.ChatSessionDto;
import com.hieu.edurepo.dto.CreateChatSessionRequest;
import com.hieu.edurepo.dto.GuestMigrationRequest;
import com.hieu.edurepo.dto.UpdateChatSessionTitleRequest;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.security.CustomUserPrincipal;
import com.hieu.edurepo.service.ChatSessionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Kiểm thử REST API Quản lý Phiên trò chuyện AI (Chat Session Controller Test).
 * <p>
 * Mục đích kiểm thử:
 * <ul>
 *   <li>Xác minh các endpoint CRUD phiên chat của EduBot: lấy danh sách, tạo mới, xem tin nhắn, đổi tên, xóa phiên.</li>
 *   <li>Kiểm tra kiểm soát truy cập: Yêu cầu xác thực tài khoản (401 Unauthorized khi thiếu thông tin đăng nhập).</li>
 *   <li>Kiểm tra tính năng đặc biệt: Đồng bộ lịch sử chat từ tài khoản khách vãng lai (Guest Migration) sau khi đăng nhập.</li>
 * </ul>
 */
class ChatSessionControllerTest {

    private ChatSessionService chatSessionService;
    private MockMvc mvc;
    private ObjectMapper objectMapper;
    private Authentication auth;

    @BeforeEach
    void setUp() {
        chatSessionService = mock(ChatSessionService.class);
        objectMapper = new ObjectMapper();

        ChatSessionController controller = new ChatSessionController(chatSessionService);
        mvc = MockMvcBuilders.standaloneSetup(controller).build();

        User user = new User();
        user.setId(42L);
        user.setUsername("testuser");
        user.setEmail("test@edurepo.com");
        user.setPassword("password");
        user.setFullName("Test User");

        CustomUserPrincipal principal = CustomUserPrincipal.from(user);
        auth = new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities());
    }

    /**
     * Kiểm thử truy cập danh sách phiên chat khi chưa đăng nhập:
     * <ul>
     *   <li><b>Given:</b> Request không đính kèm thông tin Authentication.</li>
     *   <li><b>When:</b> Gửi request GET tới {@code /api/chat-sessions}.</li>
     *   <li><b>Then:</b> Trả về mã lỗi HTTP 401 Unauthorized.</li>
     * </ul>
     */
    // Test Case: IT192
    @Test
    @DisplayName("GET /api/chat-sessions: Trả về 401 Unauthorized khi chưa đăng nhập")
    void getSessionsUnauthorizedWhenNoAuth() throws Exception {
        mvc.perform(get("/api/chat-sessions"))
                .andExpect(status().isUnauthorized());
    }

    /**
     * Kiểm thử lấy danh sách phiên chat khi đã xác thực tài khoản:
     * <ul>
     *   <li><b>Given:</b> Người dùng hợp lệ (ID 42) đã đăng nhập và sở hữu phiên chat "Hỏi về Java 21".</li>
     *   <li><b>When:</b> Gửi request GET tới {@code /api/chat-sessions}.</li>
     *   <li><b>Then:</b> Trả về HTTP 200 OK kèm mảng JSON chứa thông tin phiên chat.</li>
     * </ul>
     */
    // Test Case: IT196
    @Test
    @DisplayName("GET /api/chat-sessions: Trả về danh sách phiên chat thành công khi đã xác thực")
    void getSessionsReturnsListWhenAuthenticated() throws Exception {
        ChatSessionDto dto = new ChatSessionDto(
                1L, "Hỏi về Java 21", "GLOBAL", null, null, "ACTIVE",
                LocalDateTime.now(), LocalDateTime.now(), null
        );
        when(chatSessionService.getUserSessions(eq(42L), any())).thenReturn(List.of(dto));

        mvc.perform(get("/api/chat-sessions").principal(auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(1))
                .andExpect(jsonPath("$[0].title").value("Hỏi về Java 21"));
    }

    /**
     * Kiểm thử tạo mới một phiên trò chuyện AI:
     * <ul>
     *   <li><b>Given:</b> Dữ liệu tạo phiên {@link CreateChatSessionRequest} với tiêu đề "Hỏi AI".</li>
     *   <li><b>When:</b> Gửi request POST tới {@code /api/chat-sessions}.</li>
     *   <li><b>Then:</b> Trả về HTTP 201 Created và thông tin phiên vừa tạo.</li>
     * </ul>
     */
    // Test Case: IT42
    @Test
    @DisplayName("POST /api/chat-sessions: Tạo mới phiên trò chuyện thành công (201 Created)")
    void createSessionSuccess() throws Exception {
        CreateChatSessionRequest request = new CreateChatSessionRequest("Hỏi AI", "GLOBAL", null, "Initial question");
        ChatSessionDto dto = new ChatSessionDto(
                2L, "Hỏi AI", "GLOBAL", null, null, "ACTIVE",
                LocalDateTime.now(), LocalDateTime.now(), null
        );
        when(chatSessionService.createSession(eq(42L), any())).thenReturn(dto);

        mvc.perform(post("/api/chat-sessions")
                        .principal(auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(2))
                .andExpect(jsonPath("$.title").value("Hỏi AI"));
    }

    /**
     * Kiểm thử lấy lịch sử các tin nhắn trong một phiên chat:
     * <ul>
     *   <li><b>Given:</b> Phiên chat ID 1 chứa tin nhắn người dùng "Java 21?".</li>
     *   <li><b>When:</b> Gửi request GET tới {@code /api/chat-sessions/1/messages}.</li>
     *   <li><b>Then:</b> Trả về HTTP 200 OK kèm danh sách tin nhắn chi tiết.</li>
     * </ul>
     */
    // Test Case: IT196
    @Test
    @DisplayName("GET /api/chat-sessions/{id}/messages: Trả về lịch sử tin nhắn trong phiên chat")
    void getSessionMessagesSuccess() throws Exception {
        ChatMessageDto msgDto = new ChatMessageDto(
                10L, 1L, "USER", "Java 21?", List.of(), null, "client-1", LocalDateTime.now()
        );
        when(chatSessionService.getSessionMessages(eq(1L), eq(42L), any())).thenReturn(List.of(msgDto));

        mvc.perform(get("/api/chat-sessions/1/messages").principal(auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(10))
                .andExpect(jsonPath("$[0].content").value("Java 21?"));
    }

    /**
     * Kiểm thử đổi tên tiêu đề phiên trò chuyện:
     * <ul>
     *   <li><b>Given:</b> Yêu cầu đổi tên phiên 1 thành "Tiêu đề mới".</li>
     *   <li><b>When:</b> Gửi request PATCH tới {@code /api/chat-sessions/1/title}.</li>
     *   <li><b>Then:</b> Trả về HTTP 200 OK với tiêu đề mới đã được cập nhật.</li>
     * </ul>
     */
    // Test Case: UT207
    @Test
    @DisplayName("PATCH /api/chat-sessions/{id}/title: Đổi tên phiên trò chuyện thành công")
    void updateSessionTitleSuccess() throws Exception {
        UpdateChatSessionTitleRequest request = new UpdateChatSessionTitleRequest("Tiêu đề mới");
        ChatSessionDto dto = new ChatSessionDto(
                1L, "Tiêu đề mới", "GLOBAL", null, null, "ACTIVE",
                LocalDateTime.now(), LocalDateTime.now(), null
        );
        when(chatSessionService.updateSessionTitle(1L, 42L, "Tiêu đề mới")).thenReturn(dto);

        mvc.perform(patch("/api/chat-sessions/1/title")
                        .principal(auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Tiêu đề mới"));
    }

    /**
     * Kiểm thử xóa phiên trò chuyện:
     * <ul>
     *   <li><b>Given:</b> Phiên chat ID 1 thuộc sở hữu của người dùng hiện tại.</li>
     *   <li><b>When:</b> Gửi request DELETE tới {@code /api/chat-sessions/1}.</li>
     *   <li><b>Then:</b> Trả về HTTP 200 OK và xác nhận phương thức xóa trong service được kích hoạt.</li>
     * </ul>
     */
    // Test Case: IT42
    @Test
    @DisplayName("DELETE /api/chat-sessions/{id}: Xóa phiên trò chuyện thành công")
    void deleteSessionSuccess() throws Exception {
        mvc.perform(delete("/api/chat-sessions/1").principal(auth))
                .andExpect(status().isOk());

        verify(chatSessionService).deleteSession(1L, 42L);
    }

    /**
     * Kiểm thử di chuyển và đồng bộ phiên chat từ khách vãng lai sau khi đăng nhập:
     * <ul>
     *   <li><b>Given:</b> Request chứa các phiên chat tạm thời của khách vãng lai trên trình duyệt.</li>
     *   <li><b>When:</b> Gửi request POST tới {@code /api/chat-sessions/import-guest}.</li>
     *   <li><b>Then:</b> Trả về HTTP 200 OK cùng số lượng phiên đã đồng bộ thành công vào tài khoản chính thức.</li>
     * </ul>
     */
    // Test Case: IT192
    @Test
    @DisplayName("POST /api/chat-sessions/import-guest: Đồng bộ phiên chat của khách vãng lai vào tài khoản thành công")
    void importGuestSessionsSuccess() throws Exception {
        GuestMigrationRequest request = new GuestMigrationRequest(List.of(
                new GuestMigrationRequest.GuestSessionItem("guest-1", "Tiêu đề khách", "GLOBAL", null, List.of())
        ));
        when(chatSessionService.migrateGuestSessions(eq(42L), any())).thenReturn(1);

        mvc.perform(post("/api/chat-sessions/import-guest")
                        .principal(auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.importedCount").value(1));
    }
}
