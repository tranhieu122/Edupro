package com.hieu.edurepo.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hieu.edurepo.dto.ChatSessionDto;
import com.hieu.edurepo.dto.RagSource;
import com.hieu.edurepo.entity.ChatMessage;
import com.hieu.edurepo.entity.ChatSession;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.ChatScopeType;
import com.hieu.edurepo.enums.ChatSenderType;
import com.hieu.edurepo.enums.ChatSessionStatus;
import com.hieu.edurepo.exception.ResourceNotFoundException;
import com.hieu.edurepo.repository.ChatMessageRepository;
import com.hieu.edurepo.repository.ChatSessionRepository;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.UserRepository;
import com.hieu.edurepo.service.impl.ChatSessionServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Kiểm thử nghiệp vụ Quản lý Phiên và Tin nhắn trò chuyện AI (Chat Session Service Test).
 * <p>
 * Mục đích kiểm thử:
 * <ul>
 *   <li><b>Bảo vệ chống lỗ hổng IDOR (Insecure Direct Object Reference):</b> Đảm bảo người dùng B không thể đọc, sửa, xóa phiên chat của người dùng A.</li>
 *   <li><b>Xóa mềm (Soft Delete):</b> Chuyển trạng thái phiên sang DELETED thay vì xóa vật lý trong database, bảo toàn toàn vẹn dữ liệu.</li>
 *   <li><b>Sinh tiêu đề tất định (Deterministic Title Generation):</b> Tự động trích xuất 6-8 từ đầu từ câu hỏi để đặt tên phiên mà không tốn chi phí gọi LLM.</li>
 *   <li><b>Lưu trữ trích dẫn JSON:</b> Đảm bảo lưu đúng cấu trúc mảng trích dẫn nguồn RAG kèm số trang và chunkId.</li>
 *   <li><b>Tính Idempotent:</b> Chống lưu trùng lặp tin nhắn khi người dùng gửi lại cùng một clientMessageId.</li>
 * </ul>
 */
class ChatSessionServiceTest {

    private ChatSessionRepository sessionRepository;
    private ChatMessageRepository messageRepository;
    private UserRepository userRepository;
    private DocumentRepository documentRepository;
    private ObjectMapper objectMapper;
    private ChatSessionServiceImpl sessionService;

    private User userA;
    private User userB;

    @BeforeEach
    void setUp() {
        sessionRepository = mock(ChatSessionRepository.class);
        messageRepository = mock(ChatMessageRepository.class);
        userRepository = mock(UserRepository.class);
        documentRepository = mock(DocumentRepository.class);
        objectMapper = new ObjectMapper();

        sessionService = new ChatSessionServiceImpl(
                sessionRepository,
                messageRepository,
                userRepository,
                documentRepository,
                objectMapper
        );

        userA = new User();
        userA.setId(100L);
        userA.setUsername("userA");

        userB = new User();
        userB.setId(200L);
        userB.setUsername("userB");
    }

    /**
     * Kiểm thử chống lỗ hổng IDOR (Insecure Direct Object Reference):
     * <ul>
     *   <li><b>Given:</b> Phiên chat ID 1 thuộc quyền sở hữu của User A.</li>
     *   <li><b>When:</b> User B cố tình gọi các hàm lấy thông tin, xem tin nhắn, xóa hoặc sửa tên phiên chat này.</li>
     *   <li><b>Then:</b> Hệ thống ném {@link ResourceNotFoundException}, ngăn chặn hoàn toàn việc rò rỉ hoặc can thiệp dữ liệu trái phép.</li>
     * </ul>
     */
    // Test Case: UT18
    @Test
    @DisplayName("Chống IDOR: User B không thể truy cập, xem hoặc chỉnh sửa session của User A")
    void idorProtectionPreventsUserBAccessingUserASession() {
        Long sessionAId = 1L;
        // Session A thuộc User A, repository trả về rỗng khi tìm theo userId của User B
        when(sessionRepository.findByIdAndUserIdAndStatusNot(sessionAId, userB.getId(), ChatSessionStatus.DELETED))
                .thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () ->
                sessionService.getSession(sessionAId, userB.getId())
        );

        assertThrows(ResourceNotFoundException.class, () ->
                sessionService.getSessionMessages(sessionAId, userB.getId(), null)
        );

        assertThrows(ResourceNotFoundException.class, () ->
                sessionService.deleteSession(sessionAId, userB.getId())
        );

        assertThrows(ResourceNotFoundException.class, () ->
                sessionService.updateSessionTitle(sessionAId, userB.getId(), "Hacked Title")
        );
    }

    /**
     * Kiểm thử người dùng truy cập hợp lệ vào phiên chat của chính mình:
     * <ul>
     *   <li><b>Given:</b> Phiên chat ID 1 thuộc về User A với tiêu đề "Nghiên cứu Spring Boot".</li>
     *   <li><b>When:</b> User A gọi lấy thông tin phiên.</li>
     *   <li><b>Then:</b> Trả về {@link ChatSessionDto} với đúng tiêu đề và phạm vi (GLOBAL).</li>
     * </ul>
     */
    // Test Case: UT210
    @Test
    @DisplayName("User A truy cập hợp lệ session của chính mình thành công")
    void userAAccessesOwnSessionSuccessfully() {
        Long sessionAId = 1L;
        ChatSession sessionA = new ChatSession(userA, "Nghiên cứu Spring Boot", ChatScopeType.GLOBAL, null);
        sessionA.setId(sessionAId);

        when(sessionRepository.findByIdAndUserIdAndStatusNot(sessionAId, userA.getId(), ChatSessionStatus.DELETED))
                .thenReturn(Optional.of(sessionA));

        ChatSessionDto dto = sessionService.getSession(sessionAId, userA.getId());

        assertNotNull(dto);
        assertEquals("Nghiên cứu Spring Boot", dto.title());
        assertEquals("GLOBAL", dto.scopeType());
    }

    /**
     * Kiểm thử cơ chế Xóa mềm (Soft Delete) bảo toàn dữ liệu:
     * <ul>
     *   <li><b>Given:</b> Phiên chat đang ở trạng thái ACTIVE.</li>
     *   <li><b>When:</b> Gọi lệnh xóa phiên {@code deleteSession}.</li>
     *   <li><b>Then:</b> Trạng thái phiên chuyển sang DELETED và gọi save, không bao giờ gọi hàm delete vật lý.</li>
     * </ul>
     */
    // Test Case: UT208
    @Test
    @DisplayName("Xóa mềm phiên (Soft Delete): Trạng thái chuyển sang DELETED, không xóa vật lý khỏi database")
    void softDeleteSetsStatusToDeleted() {
        Long sessionAId = 1L;
        ChatSession sessionA = new ChatSession(userA, "Phiên cần xóa", ChatScopeType.GLOBAL, null);
        sessionA.setId(sessionAId);
        sessionA.setStatus(ChatSessionStatus.ACTIVE);

        when(sessionRepository.findByIdAndUserIdAndStatusNot(sessionAId, userA.getId(), ChatSessionStatus.DELETED))
                .thenReturn(Optional.of(sessionA));

        sessionService.deleteSession(sessionAId, userA.getId());

        ArgumentCaptor<ChatSession> captor = ArgumentCaptor.forClass(ChatSession.class);
        verify(sessionRepository).save(captor.capture());
        assertEquals(ChatSessionStatus.DELETED, captor.getValue().getStatus(), "Trạng thái phải chuyển thành DELETED");
        verify(sessionRepository, never()).delete(any());
        verify(sessionRepository, never()).deleteById(any());
    }

    /**
     * Kiểm thử thuật toán sinh tiêu đề tất định từ câu hỏi ban đầu:
     * <ul>
     *   <li><b>Given:</b> Câu hỏi dài của người dùng hoặc chuỗi rỗng/ký tự đặc biệt.</li>
     *   <li><b>When:</b> Gọi {@code generateTitleFromQuestion}.</li>
     *   <li><b>Then:</b> Trích xuất chính xác 6-8 từ đầu tiên làm tiêu đề, tự động gán 'Cuộc trò chuyện mới' khi câu hỏi rỗng.</li>
     * </ul>
     */
    // Test Case: UT30
    @Test
    @DisplayName("Sinh tiêu đề tất định từ câu hỏi ban đầu (trích xuất 6-8 từ đầu, không tốn token LLM)")
    void deterministicTitleGeneration() {
        String question = "   Làm thế nào để cấu hình Spring Security với OAuth2 và JWT trong Java 21?   ";
        String title = sessionService.generateTitleFromQuestion(question);

        assertNotNull(title);
        assertEquals("Làm thế nào để cấu hình Spring Security", title);
        assertTrue(title.length() <= 255);

        // Kiểm tra các trường hợp đặc biệt rỗng hoặc null
        assertEquals("Cuộc trò chuyện mới", sessionService.generateTitleFromQuestion(""));
        assertEquals("Cuộc trò chuyện mới", sessionService.generateTitleFromQuestion(null));
        assertEquals("Cuộc trò chuyện mới", sessionService.generateTitleFromQuestion("   ???   "));
    }

    /**
     * Kiểm thử lưu tin nhắn phản hồi của Assistant kèm mảng nguồn trích dẫn JSON:
     * <ul>
     *   <li><b>Given:</b> Phản hồi AI có chứa nguồn trích dẫn từ tài liệu PDF.</li>
     *   <li><b>When:</b> Gọi {@code saveAssistantMessage}.</li>
     *   <li><b>Then:</b> Lưu trữ thành công và trường {@code citationsJson} lưu đúng tên file và ID của chunk.</li>
     * </ul>
     */
    // Test Case: UT211
    @Test
    @DisplayName("Lưu câu trả lời của trợ lý kèm citations JSON chính xác để phục vụ Hover Preview")
    void saveAssistantMessageWithCitations() {
        Long sessionId = 10L;
        ChatSession session = new ChatSession(userA, "Hỏi RAG", ChatScopeType.GLOBAL, null);
        session.setId(sessionId);

        when(sessionRepository.findById(sessionId)).thenReturn(Optional.of(session));

        RagSource source = new RagSource(1, 15L, 428L, "spring-boot-ref.pdf", 0.95, "/repository/15", "Sample preview text", 0, 42);
        ChatMessage msg = new ChatMessage(session, ChatSenderType.ASSISTANT, "Trả lời [1]", "[{}]", "client-123");
        when(messageRepository.save(any(ChatMessage.class))).thenReturn(msg);

        ChatMessage saved = sessionService.saveAssistantMessage(sessionId, "Trả lời [1]", List.of(source), "client-123");

        assertNotNull(saved);
        ArgumentCaptor<ChatMessage> captor = ArgumentCaptor.forClass(ChatMessage.class);
        verify(messageRepository).save(captor.capture());
        assertTrue(captor.getValue().getCitationsJson().contains("spring-boot-ref.pdf"));
        assertTrue(captor.getValue().getCitationsJson().contains("428"));
    }

    /**
     * Kiểm thử tính Idempotent chống ghi nhận tin nhắn trùng lặp:
     * <ul>
     *   <li><b>Given:</b> Tin nhắn với {@code clientMessageId} đã tồn tại trong database.</li>
     *   <li><b>When:</b> Client gửi lại request với cùng {@code clientMessageId}.</li>
     *   <li><b>Then:</b> Trả về bản ghi đã lưu trước đó và không bao giờ gọi hàm save để ghi đè.</li>
     * </ul>
     */
    // Test Case: UT12
    @Test
    @DisplayName("Tính Idempotent: clientMessageId đã tồn tại thì không lưu trùng lặp")
    void idempotentMessageSave() {
        Long sessionId = 10L;
        String clientMsgId = "uuid-client-123";

        ChatMessage existing = new ChatMessage();
        existing.setId(99L);
        existing.setContent("Đã lưu trước đó");

        when(messageRepository.findBySessionIdAndClientMessageId(sessionId, clientMsgId))
                .thenReturn(Optional.of(existing));

        ChatMessage result = sessionService.saveUserMessage(sessionId, "Gửi lại", clientMsgId);

        assertEquals(99L, result.getId());
        verify(messageRepository, never()).save(any());
    }
}
