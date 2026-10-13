package com.hieu.edurepo.service;

import com.hieu.edurepo.entity.ChatMessage;
import com.hieu.edurepo.enums.ChatSenderType;
import com.hieu.edurepo.repository.ChatMessageRepository;
import com.hieu.edurepo.service.impl.ConversationMemoryServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Kiểm thử bộ nhớ hội thoại trượt cho Trợ lý ảo AI (Conversation Memory Service Test).
 * <p>
 * Mục đích kiểm thử:
 * <ul>
 *   <li>Kiểm tra cơ chế cửa sổ trượt (Sliding Window Memory) giới hạn số lượt hội thoại gần nhất đưa vào ngữ cảnh LLM.</li>
 *   <li>Đảm bảo thứ tự hiển thị lịch sử chat đảo ngược chính xác từ DESC (mới nhất) sang ASC (theo trình tự thời gian tự nhiên).</li>
 *   <li>Kiểm tra việc cắt ngắn câu trả lời quá dài của Assistant để tiết kiệm token và tránh tràn context window.</li>
 * </ul>
 */
class ConversationMemoryServiceTest {

    private ChatMessageRepository chatMessageRepository;
    private ConversationMemoryService memoryService;

    @BeforeEach
    void setUp() {
        chatMessageRepository = mock(ChatMessageRepository.class);
        memoryService = new ConversationMemoryServiceImpl(chatMessageRepository);
    }

    /**
     * Kiểm tra trường hợp phiên chat mới chưa có tin nhắn nào:
     * <ul>
     *   <li><b>Given:</b> Session ID hợp lệ nhưng repository trả về danh sách rỗng.</li>
     *   <li><b>When:</b> Gọi lấy lịch sử hội thoại cho Prompt.</li>
     *   <li><b>Then:</b> Trả về chuỗi rỗng (""), không bị null hay ném lỗi ngoại lệ.</li>
     * </ul>
     */
    // Test Case: UT94
    @Test
    @DisplayName("Danh sách tin nhắn rỗng: Trả về chuỗi rỗng an toàn")
    void emptyListReturnsEmptyString() {
        when(chatMessageRepository.findTop10BySessionIdOrderByCreatedAtDesc(1L)).thenReturn(List.of());
        String result = memoryService.getConversationHistoryForPrompt(1L, 4);
        assertEquals("", result, "Lịch sử phải là chuỗi rỗng khi chưa có tin nhắn");
    }

    /**
     * Kiểm tra định dạng thứ tự hội thoại theo đúng tiến trình thời gian tự nhiên:
     * <ul>
     *   <li><b>Given:</b> Cơ sở dữ liệu trả về 4 tin nhắn gần nhất theo thứ tự thời gian giảm dần (DESC - mới nhất trước).</li>
     *   <li><b>When:</b> Bộ nhớ hội thoại xử lý và ghép chuỗi lịch sử.</li>
     *   <li><b>Then:</b> Chuỗi kết quả đảo ngược đúng trình tự: User hỏi trước -> Assistant trả lời sau.</li>
     * </ul>
     */
    // Test Case: UT212
    @Test
    @DisplayName("Định dạng lịch sử hội thoại theo đúng thứ tự thời gian tự nhiên (User trước, Assistant sau)")
    void formatsTurnsCorrectly() {
        Long sessionId = 1L;
        // Repository trả về tin nhắn mới nhất trước (DESC)
        List<ChatMessage> descList = List.of(
                new ChatMessage(null, ChatSenderType.ASSISTANT, "Java 21 giới thiệu Virtual Threads và Pattern Matching.", null, null),
                new ChatMessage(null, ChatSenderType.USER, "Java 21 có gì mới?", null, null),
                new ChatMessage(null, ChatSenderType.ASSISTANT, "Chào bạn! Tôi có thể giúp gì?", null, null),
                new ChatMessage(null, ChatSenderType.USER, "Xin chào AI", null, null)
        );

        when(chatMessageRepository.findTop10BySessionIdOrderByCreatedAtDesc(sessionId)).thenReturn(descList);

        String history = memoryService.getConversationHistoryForPrompt(sessionId, 4);

        assertTrue(history.contains("User: Xin chào AI"));
        assertTrue(history.contains("Assistant: Chào bạn! Tôi có thể giúp gì?"));
        assertTrue(history.contains("User: Java 21 có gì mới?"));
        assertTrue(history.contains("Assistant: Java 21 giới thiệu Virtual Threads và Pattern Matching."));
    }

    /**
     * Kiểm tra cơ chế tự động cắt ngắn câu trả lời quá dài của Assistant:
     * <ul>
     *   <li><b>Given:</b> Câu trả lời cũ của Assistant dài 600 ký tự.</li>
     *   <li><b>When:</b> Nạp vào bộ nhớ ngữ cảnh hội thoại.</li>
     *   <li><b>Then:</b> Câu trả lời bị cắt ngắn còn khoảng 450 ký tự kèm dấu ba chấm (…), tránh làm quá tải token.</li>
     * </ul>
     */
    // Test Case: UT211
    @Test
    @DisplayName("Tự động cắt ngắn câu trả lời quá dài của Assistant để tối ưu chi phí token LLM")
    void truncatesLongAssistantReplies() {
        Long sessionId = 1L;
        String longText = "A".repeat(600);
        List<ChatMessage> descList = List.of(
                new ChatMessage(null, ChatSenderType.ASSISTANT, longText, null, null),
                new ChatMessage(null, ChatSenderType.USER, "Giải thích chi tiết", null, null)
        );

        when(chatMessageRepository.findTop10BySessionIdOrderByCreatedAtDesc(sessionId)).thenReturn(descList);

        String history = memoryService.getConversationHistoryForPrompt(sessionId, 4);

        assertTrue(history.contains("User: Giải thích chi tiết"));
        assertTrue(history.contains("Assistant: " + "A".repeat(450) + "…"), "Phải cắt ngắn ở 450 ký tự kèm dấu …");
        assertFalse(history.contains("A".repeat(500)), "Không được chứa chuỗi nguyên bản 500 ký tự");
    }

    /**
     * Kiểm tra tuân thủ giới hạn cửa sổ trượt (Sliding Window Turn Limit):
     * <ul>
     *   <li><b>Given:</b> Hội thoại có 5 lượt (10 tin nhắn cả hỏi và đáp).</li>
     *   <li><b>When:</b> Cấu hình tối đa 3 lượt (maxTurns = 3).</li>
     *   <li><b>Then:</b> Lượt 1 và lượt 2 bị loại bỏ, chỉ giữ lại chính xác lượt 3, 4, 5 mới nhất.</li>
     * </ul>
     */
    // Test Case: UT212
    @Test
    @DisplayName("Tuân thủ nghiêm ngặt giới hạn cửa sổ trượt tối đa 3 lượt (6 tin nhắn)")
    void respectsTurnLimit() {
        Long sessionId = 1L;
        // 5 lượt (10 tin nhắn), mới nhất trước
        List<ChatMessage> descList = new ArrayList<>();
        for (int i = 5; i >= 1; i--) {
            descList.add(new ChatMessage(null, ChatSenderType.ASSISTANT, "Trả lời " + i, null, null));
            descList.add(new ChatMessage(null, ChatSenderType.USER, "Câu hỏi " + i, null, null));
        }

        when(chatMessageRepository.findTop10BySessionIdOrderByCreatedAtDesc(sessionId)).thenReturn(descList);

        // Giới hạn 3 lượt = 6 tin nhắn (lượt 3, 4, 5)
        String history = memoryService.getConversationHistoryForPrompt(sessionId, 3);

        // Lượt 1 và 2 phải bị cắt tỉa khỏi bộ nhớ
        assertFalse(history.contains("Câu hỏi 1"));
        assertFalse(history.contains("Trả lời 1"));
        assertFalse(history.contains("Câu hỏi 2"));
        assertFalse(history.contains("Trả lời 2"));

        // Lượt 3, 4, 5 phải có mặt đầy đủ
        assertTrue(history.contains("Câu hỏi 3"));
        assertTrue(history.contains("Trả lời 3"));
        assertTrue(history.contains("Câu hỏi 4"));
        assertTrue(history.contains("Trả lời 4"));
        assertTrue(history.contains("Câu hỏi 5"));
        assertTrue(history.contains("Trả lời 5"));
    }
}
