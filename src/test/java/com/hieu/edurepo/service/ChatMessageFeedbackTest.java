package com.hieu.edurepo.service;

import com.hieu.edurepo.dto.ChatFeedbackRequest;
import com.hieu.edurepo.entity.ChatMessageFeedback;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.FeedbackRating;
import com.hieu.edurepo.repository.ChatMessageFeedbackRepository;
import com.hieu.edurepo.repository.UserRepository;
import com.hieu.edurepo.service.impl.ChatMessageFeedbackServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Kiểm thử tính năng phản hồi chất lượng câu trả lời chatbot (Chat Message Feedback Test).
 * <p>
 * Mục đích kiểm thử:
 * <ul>
 *   <li>Ghi nhận đánh giá hữu ích (Thumbs Up / Down) của người dùng đối với từng tin nhắn trả lời của Trợ lý AI.</li>
 *   <li>Cơ chế cập nhật tại chỗ (Upsert): Khi người dùng đổi ý chuyển từ UP sang DOWN (hoặc ngược lại), hệ thống cập nhật bản ghi cũ thay vì tạo bản ghi trùng lặp.</li>
 *   <li>Kiểm tra tính hợp lệ của dữ liệu đầu vào: Từ chối yêu cầu khi thiếu mã định danh tin nhắn (messageId rỗng).</li>
 * </ul>
 */
class ChatMessageFeedbackTest {

    private ChatMessageFeedbackRepository feedbackRepository;
    private UserRepository userRepository;
    private ChatMessageFeedbackServiceImpl feedbackService;

    @BeforeEach
    void setUp() {
        feedbackRepository = mock(ChatMessageFeedbackRepository.class);
        userRepository = mock(UserRepository.class);
        feedbackService = new ChatMessageFeedbackServiceImpl(feedbackRepository, userRepository);
    }

    /**
     * Kiểm thử tạo mới phản hồi đánh giá khi người dùng chưa từng vote cho tin nhắn này:
     * <ul>
     *   <li><b>Given:</b> Tin nhắn mã "msg-123" chưa từng được người dùng ID=5L gửi phản hồi.</li>
     *   <li><b>When:</b> Gửi yêu cầu phản hồi Thumbs Up (FeedbackRating.UP).</li>
     *   <li><b>Then:</b> Khởi tạo đối tượng {@link ChatMessageFeedback} mới và lưu vào cơ sở dữ liệu.</li>
     * </ul>
     */
    // Test Case: UT216
    @Test
    @DisplayName("Tạo mới phản hồi khi chưa từng vote cho tin nhắn này")
    void createsNewFeedbackWhenNotVotedBefore() {
        User user = new User();
        user.setId(5L);
        when(userRepository.findById(5L)).thenReturn(Optional.of(user));
        when(feedbackRepository.findByMessageIdAndUserId("msg-123", 5L)).thenReturn(Optional.empty());
        when(feedbackRepository.save(any(ChatMessageFeedback.class))).thenAnswer(invocation -> invocation.getArgument(0));

        ChatFeedbackRequest request = new ChatFeedbackRequest("msg-123", FeedbackRating.UP, null, null);
        ChatMessageFeedback result = feedbackService.recordFeedback(request, 5L, "127.0.0.1");

        assertNotNull(result);
        assertEquals("msg-123", result.getMessageId());
        assertEquals(FeedbackRating.UP, result.getRating());
        assertEquals(user, result.getUser());
        verify(feedbackRepository).save(any(ChatMessageFeedback.class));
    }

    /**
     * Kiểm thử cập nhật lại đánh giá khi người dùng đổi vote (Upsert, không tạo bản ghi duplicate):
     * <ul>
     *   <li><b>Given:</b> Người dùng trước đó đã đánh giá Thumbs Up cho tin nhắn "msg-123".</li>
     *   <li><b>When:</b> Người dùng gửi lại đánh giá Thumbs Down kèm lý do "INACCURATE" và bình luận "Sai công thức".</li>
     *   <li><b>Then:</b> Bản ghi hiện có được cập nhật lại đánh giá DOWN, lưu lý do và bình luận mới mà không sinh thêm hàng mới.</li>
     * </ul>
     */
    // Test Case: UT216
    @Test
    @DisplayName("Cập nhật lại đánh giá khi người dùng đổi vote (Upsert, không tạo duplicate)")
    void updatesExistingFeedbackWhenUserChangesVote() {
        User user = new User();
        user.setId(5L);

        ChatMessageFeedback existing = new ChatMessageFeedback("msg-123", user, "127.0.0.1", FeedbackRating.UP, null, null);

        when(userRepository.findById(5L)).thenReturn(Optional.of(user));
        when(feedbackRepository.findByMessageIdAndUserId("msg-123", 5L)).thenReturn(Optional.of(existing));
        when(feedbackRepository.save(any(ChatMessageFeedback.class))).thenAnswer(invocation -> invocation.getArgument(0));

        ChatFeedbackRequest request = new ChatFeedbackRequest("msg-123", FeedbackRating.DOWN, "INACCURATE", "Sai công thức");
        ChatMessageFeedback updated = feedbackService.recordFeedback(request, 5L, "127.0.0.1");

        assertNotNull(updated);
        assertEquals(FeedbackRating.DOWN, updated.getRating());
        assertEquals("INACCURATE", updated.getReason());
        assertEquals("Sai công thức", updated.getComment());
    }

    /**
     * Kiểm thử từ chối yêu cầu phản hồi khi thiếu mã tin nhắn (messageId):
     * <ul>
     *   <li><b>Given:</b> Yêu cầu phản hồi chứa chuỗi {@code messageId} rỗng "".</li>
     *   <li><b>When:</b> Gọi {@code feedbackService.recordFeedback}.</li>
     *   <li><b>Then:</b> Ném ngoại lệ {@link IllegalArgumentException}.</li>
     * </ul>
     */
    // Test Case: UT14
    @Test
    @DisplayName("Từ chối request khi thiếu messageId")
    void rejectsWhenMessageIdIsMissing() {
        ChatFeedbackRequest request = new ChatFeedbackRequest("", FeedbackRating.UP, null, null);
        assertThrows(IllegalArgumentException.class, () -> feedbackService.recordFeedback(request, null, "127.0.0.1"));
    }
}
