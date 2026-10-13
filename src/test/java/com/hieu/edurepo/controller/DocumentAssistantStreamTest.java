package com.hieu.edurepo.controller;

import com.hieu.edurepo.dto.ChatFeedbackRequest;
import com.hieu.edurepo.entity.ChatMessageFeedback;
import com.hieu.edurepo.enums.FeedbackRating;
import com.hieu.edurepo.security.DocumentAssistantRateLimiter;
import com.hieu.edurepo.service.ChatMessageFeedbackService;
import com.hieu.edurepo.service.DocumentAssistantService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Kiểm thử luồng truyền phát thời gian thực (SSE Streaming) và đánh giá tin nhắn trợ lý AI (Document Assistant Stream & Feedback Test).
 * <p>
 * Kiểm tra các endpoint:
 * <ul>
 *   <li>{@code /api/document-assistant/stream}: Truyền phát câu trả lời dạng Server-Sent Events (SSE) theo từng token.</li>
 *   <li>Phạm vi tài liệu hẹp (Scoped Document Q&A): Chuyển tiếp chính xác {@code scopedDocumentId} đến dịch vụ RAG.</li>
 *   <li>{@code /api/document-assistant/feedback}: Tiếp nhận và lưu trữ đánh giá hữu ích (Thumbs Up/Down) của người dùng.</li>
 * </ul>
 */
class DocumentAssistantStreamTest {

    private DocumentAssistantService assistantService;
    private DocumentAssistantRateLimiter rateLimiter;
    private ChatMessageFeedbackService feedbackService;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        assistantService = mock(DocumentAssistantService.class);
        rateLimiter = mock(DocumentAssistantRateLimiter.class);
        feedbackService = mock(ChatMessageFeedbackService.class);

        when(rateLimiter.tryAcquire(any())).thenReturn(true);

        DocumentAssistantController controller = new DocumentAssistantController(
                assistantService, rateLimiter, null, feedbackService);

        mvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    /**
     * Kiểm thử: Endpoint /stream khởi tạo thành công kết nối Server-Sent Events (SSE).
     * <ul>
     *   <li><b>Given:</b> Rate limiter cho phép yêu cầu và dịch vụ Assistant sẵn sàng tiếp nhận truy vấn.</li>
     *   <li><b>When:</b> Gửi yêu cầu GET tới "/api/document-assistant/stream" kèm nội dung câu hỏi "Cấu trúc dữ liệu là gì?".</li>
     *   <li><b>Then:</b> Trả về HTTP 200 OK và gọi phương thức {@code streamResponse} của assistantService để bắt đầu đẩy token.</li>
     * </ul>
     */
    // Test Case: IT183
    @Test
    @DisplayName("Endpoint /stream khởi tạo thành công kết nối Server-Sent Events (SSE)")
    void streamEndpointReturnsEventStream() throws Exception {
        mvc.perform(get("/api/document-assistant/stream")
                        .param("message", "Cấu trúc dữ liệu là gì?"))
                .andExpect(status().isOk());

        verify(assistantService).streamResponse(eq("Cấu trúc dữ liệu là gì?"), any(), any(), any(), any(), any());
    }

    /**
     * Kiểm thử: Endpoint /stream chuyển tiếp chính xác tham số scopedDocumentId khi hỏi đáp trong tài liệu cụ thể.
     * <ul>
     *   <li><b>Given:</b> Người dùng đang mở giao diện xem chi tiết tài liệu có ID = 55.</li>
     *   <li><b>When:</b> Gửi yêu cầu GET stream kèm tin nhắn "Định lý 1 là gì?" và scopedDocumentId="55".</li>
     *   <li><b>Then:</b> HTTP 200 OK và dịch vụ streamResponse nhận đúng tham số scopedDocumentId bằng 55L để cô lập ngữ cảnh tìm kiếm.</li>
     * </ul>
     */
    // Test Case: IT41
    @Test
    @DisplayName("Endpoint /stream chuyển tiếp chính xác scopedDocumentId khi hỏi đáp theo ngữ cảnh tài liệu")
    void streamEndpointForwardsScopedDocumentId() throws Exception {
        mvc.perform(get("/api/document-assistant/stream")
                        .param("message", "Định lý 1 là gì?")
                        .param("scopedDocumentId", "55"))
                .andExpect(status().isOk());

        verify(assistantService).streamResponse(eq("Định lý 1 là gì?"), any(), eq(55L), any(), any(), any());
    }

    /**
     * Kiểm thử: Endpoint /feedback tiếp nhận và ghi nhận đánh giá chất lượng phản hồi AI.
     * <ul>
     *   <li><b>Given:</b> Tin nhắn AI đã tạo mang messageId="msg-abc" và dịch vụ feedback ghi nhận thành công.</li>
     *   <li><b>When:</b> Gửi yêu cầu POST tới "/api/document-assistant/feedback" kèm payload JSON với rating UP (hài lòng).</li>
     *   <li><b>Then:</b> HTTP 200 OK và trả về JSON xác nhận status="SUCCESS", rating="UP".</li>
     * </ul>
     */
    // Test Case: IT44
    @Test
    @DisplayName("Endpoint /feedback ghi nhận đánh giá chất lượng phản hồi AI hợp lệ")
    void feedbackEndpointAcceptsValidVote() throws Exception {
        ChatMessageFeedback feedback = new ChatMessageFeedback("msg-abc", null, "127.0.0.1", FeedbackRating.UP, null, null);
        when(feedbackService.recordFeedback(any(ChatFeedbackRequest.class), any(), any())).thenReturn(feedback);

        String jsonPayload = """
                {
                    "messageId": "msg-abc",
                    "rating": "UP"
                }
                """;

        mvc.perform(post("/api/document-assistant/feedback")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonPayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUCCESS"))
                .andExpect(jsonPath("$.rating").value("UP"));
    }
}
