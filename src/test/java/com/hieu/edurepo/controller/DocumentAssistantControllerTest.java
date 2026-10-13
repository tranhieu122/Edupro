package com.hieu.edurepo.controller;

import com.hieu.edurepo.dto.DocumentAssistantContext;
import com.hieu.edurepo.dto.DocumentAssistantResponse;
import com.hieu.edurepo.service.DocumentAssistantService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Kiểm thử đơn vị bộ điều hướng trợ lý AI và xử lý thị giác máy tính OCR (Document Assistant Controller Test).
 * <p>
 * Kiểm tra các tính năng cốt lõi:
 * <ul>
 *   <li>API REST JSON tìm kiếm học liệu và trả lời câu hỏi tự động.</li>
 *   <li>Bảo mật che giấu thông tin lỗi kỹ thuật (Information Leakage Prevention): Không để lộ cấu trúc bảng dữ liệu SQL khi gặp sự cố.</li>
 *   <li>Chuyển tiếp ngữ cảnh hội thoại đa lượt (Multi-turn Conversation Context).</li>
 *   <li>Kiểm soát tần suất truy vấn Rate Limiting (HTTP 429 Too Many Requests).</li>
 *   <li>Nhận diện ảnh thị giác (Vision OCR Endpoint): Xác thực Magic Bytes của tệp ảnh và trích xuất văn bản phục vụ hỏi đáp.</li>
 * </ul>
 */
class DocumentAssistantControllerTest {

    /**
     * Kiểm thử: Endpoint GET /api/document-assistant trả về cấu trúc JSON phản hồi tìm kiếm chuẩn.
     * <ul>
     *   <li><b>Given:</b> Dịch vụ Assistant trả về phản hồi loại NO_RESULTS khi không tìm thấy tài liệu phù hợp.</li>
     *   <li><b>When:</b> Gọi yêu cầu GET tới "/api/document-assistant" với từ khóa "Java".</li>
     *   <li><b>Then:</b> Trả về HTTP 200 OK, JSON chứa các trường type="NO_RESULTS", message và mảng documents.</li>
     * </ul>
     */
    // Test Case: IT41
    @Test
    @DisplayName("Endpoint tìm kiếm trả về cấu trúc JSON chuẩn khi truy vấn tài liệu")
    void exposesJsonSearchEndpoint() throws Exception {
        DocumentAssistantService service = mock(DocumentAssistantService.class);
        when(service.respond("Java")).thenReturn(DocumentAssistantResponse.message("NO_RESULTS", "Không có kết quả"));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new DocumentAssistantController(service)).build();

        mvc.perform(get("/api/document-assistant").param("message", "Java"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("NO_RESULTS"))
                .andExpect(jsonPath("$.message").value("Không có kết quả"))
                .andExpect(jsonPath("$.documents").isArray());
    }

    /**
     * Kiểm thử: Không để lộ chi tiết kỹ thuật hoặc câu lệnh SQL nhạy cảm khi dịch vụ trợ lý gặp lỗi ngoại lệ.
     * <ul>
     *   <li><b>Given:</b> Dịch vụ Assistant gặp sự cố ném ngoại lệ chứa câu lệnh nội bộ "select * from secret_table".</li>
     *   <li><b>When:</b> Controller thực thi tìm kiếm search("Java").</li>
     *   <li><b>Then:</b> Trả về thông báo lỗi chung thân thiện cho người dùng, ngăn ngừa rò rỉ thông tin kỹ thuật an ninh mạng.</li>
     * </ul>
     */
    // Test Case: IT49
    @Test
    @DisplayName("Che giấu chi tiết lỗi kỹ thuật và câu lệnh SQL khi xảy ra ngoại lệ nội bộ")
    void doesNotExposeTechnicalDetailsWhenSearchFails() {
        DocumentAssistantService service = mock(DocumentAssistantService.class);
        when(service.respond("Java")).thenThrow(new IllegalStateException("select * from secret_table"));
        DocumentAssistantController controller = new DocumentAssistantController(service);

        DocumentAssistantResponse response = controller.search("Java");

        assertEquals("ERROR", response.type());
        assertEquals("Hiện chưa thể tải danh sách tài liệu. Bạn vui lòng thử lại sau.", response.message());
    }

    /**
     * Kiểm thử: Chuyển tiếp ngữ cảnh hội thoại của phiên trước đó khi người dùng lọc tiếp kết quả.
     * <ul>
     *   <li><b>Given:</b> Tham số yêu cầu gửi kèm contextKeyword="Java" và contextSortMode="relevant".</li>
     *   <li><b>When:</b> Gửi yêu cầu GET tìm kiếm với câu hỏi "mới nhất thôi".</li>
     *   <li><b>Then:</b> Controller đóng gói ngữ cảnh thành DTO DocumentAssistantContext và chuyển tiếp chính xác đến dịch vụ.</li>
     * </ul>
     */
    // Test Case: IT188
    @Test
    @DisplayName("Chuyển tiếp đầy đủ ngữ cảnh hội thoại trước đó trong các truy vấn kế tiếp")
    void forwardsConversationContextWhenProvided() throws Exception {
        DocumentAssistantService service = mock(DocumentAssistantService.class);
        when(service.respond(org.mockito.ArgumentMatchers.eq("mới nhất thôi"),
                org.mockito.ArgumentMatchers.any(DocumentAssistantContext.class)))
                .thenReturn(DocumentAssistantResponse.message("RESULTS", "Đã lọc"));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new DocumentAssistantController(service)).build();

        mvc.perform(get("/api/document-assistant")
                        .param("message", "mới nhất thôi")
                        .param("contextKeyword", "Java")
                        .param("contextSortMode", "relevant"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("RESULTS"));

        verify(service).respond(org.mockito.ArgumentMatchers.eq("mới nhất thôi"),
                org.mockito.ArgumentMatchers.argThat(context -> context.keyword().equals("Java")));
    }

    /**
     * Kiểm thử: Trả về mã lỗi HTTP 429 (Too Many Requests) khi người dùng vượt quá ngưỡng tần suất gọi API.
     * <ul>
     *   <li><b>Given:</b> Rate limiter từ chối cấp phép (tryAcquire = false) và tính toán thời gian chờ thử lại là 45 giây.</li>
     *   <li><b>When:</b> Gửi yêu cầu GET tới API trợ lý tài liệu.</li>
     *   <li><b>Then:</b> Phản hồi mã lỗi HTTP 429, trường type="RATE_LIMITED" và thông báo hướng dẫn chờ 45 giây.</li>
     * </ul>
     */
    // Test Case: IT200
    @Test
    @DisplayName("Trả về mã lỗi HTTP 429 khi người dùng vượt quá hạn ngạch gọi API")
    void returnsTooManyRequestsWhenRateLimited() throws Exception {
        DocumentAssistantService service = mock(DocumentAssistantService.class);
        com.hieu.edurepo.security.DocumentAssistantRateLimiter rateLimiter = mock(com.hieu.edurepo.security.DocumentAssistantRateLimiter.class);
        when(rateLimiter.tryAcquire(org.mockito.ArgumentMatchers.anyString())).thenReturn(false);
        when(rateLimiter.getRetryAfterSeconds(org.mockito.ArgumentMatchers.anyString())).thenReturn(45L);

        MockMvc mvc = MockMvcBuilders.standaloneSetup(new DocumentAssistantController(service, rateLimiter)).build();

        mvc.perform(get("/api/document-assistant").param("message", "Spam query"))
                .andExpect(status().is(429))
                .andExpect(jsonPath("$.type").value("RATE_LIMITED"))
                .andExpect(jsonPath("$.answer").value(org.hamcrest.Matchers.containsString("45 giây")));
    }

    /**
     * Kiểm thử: Xử lý tệp hình ảnh tải lên thành công qua OCR và giải đáp câu hỏi tự động.
     * <ul>
     *   <li><b>Given:</b> Dịch vụ OCR nhận diện văn bản bài toán "Giải phương trình bậc 2: x^2 - 4 = 0" từ ảnh PNG hợp lệ.</li>
     *   <li><b>When:</b> Gửi yêu cầu POST multipart tới "/api/document-assistant/vision" kèm tệp ảnh PNG.</li>
     *   <li><b>Then:</b> Trả về HTTP 200 OK với type="ANSWER" và nội dung giải đáp chính xác "Nghiệm của phương trình là x = ±2".</li>
     * </ul>
     */
    // Test Case: ST26
    @Test
    @DisplayName("Xử lý ảnh tải lên qua OCR và giải đáp nội dung bài học thành công")
    void handlesVisionImageWithOcrSuccessfully() throws Exception {
        DocumentAssistantService service = mock(DocumentAssistantService.class);
        com.hieu.edurepo.service.OcrService ocrService = mock(com.hieu.edurepo.service.OcrService.class);
        when(ocrService.isAvailable()).thenReturn(true);
        when(ocrService.extractText(org.mockito.ArgumentMatchers.any(byte[].class)))
                .thenReturn("Giải phương trình bậc 2: x^2 - 4 = 0");
        when(service.respond(org.mockito.ArgumentMatchers.contains("Giải phương trình")))
                .thenReturn(DocumentAssistantResponse.message("ANSWER", "Nghiệm của phương trình là x = ±2"));

        com.hieu.edurepo.security.DocumentAssistantRateLimiter rateLimiter = mock(com.hieu.edurepo.security.DocumentAssistantRateLimiter.class);
        when(rateLimiter.tryAcquire(org.mockito.ArgumentMatchers.anyString())).thenReturn(true);

        DocumentAssistantController controller = new DocumentAssistantController(service, rateLimiter, ocrService);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller).build();

        // Chuẩn bị byte header PNG hợp lệ
        byte[] validPngBytes = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0, 1, 2, 3};
        org.springframework.mock.web.MockMultipartFile imageFile = new org.springframework.mock.web.MockMultipartFile(
                "image", "screenshot.png", "image/png", validPngBytes);

        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart("/api/document-assistant/vision")
                        .file(imageFile)
                        .param("message", "Nhờ bot giải bài này"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("ANSWER"))
                .andExpect(jsonPath("$.message").value("Nghiệm của phương trình là x = ±2"));
    }

    /**
     * Kiểm thử: Từ chối tệp tin giả mạo định dạng hình ảnh thông qua kiểm tra Magic Bytes (File Spoofing Defense).
     * <ul>
     *   <li><b>Given:</b> Tệp văn bản thuần nhưng được đặt tên giả mạo là fake.png với Content-Type "image/png".</li>
     *   <li><b>When:</b> Gửi tệp này tới endpoint "/api/document-assistant/vision".</li>
     *   <li><b>Then:</b> Trả về HTTP 400 Bad Request với mã lỗi UNSUPPORTED_MEDIA_TYPE.</li>
     * </ul>
     */
    // Test Case: ST182
    @Test
    @DisplayName("Từ chối tệp tin giả mạo định dạng ảnh thông qua kiểm tra Magic Bytes")
    void rejectsInvalidMagicBytesInVisionEndpoint() throws Exception {
        DocumentAssistantService service = mock(DocumentAssistantService.class);
        DocumentAssistantController controller = new DocumentAssistantController(service);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller).build();

        // Tệp văn bản giả mạo file png
        byte[] fakeBytes = "Hello this is a plain text file pretending to be png".getBytes();
        org.springframework.mock.web.MockMultipartFile fakeFile = new org.springframework.mock.web.MockMultipartFile(
                "image", "fake.png", "image/png", fakeBytes);

        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart("/api/document-assistant/vision")
                        .file(fakeFile))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("UNSUPPORTED_MEDIA_TYPE"));
    }

    /**
     * Kiểm thử: Trả về thông báo phù hợp khi hình ảnh không chứa văn bản và không có mô tả kèm theo.
     * <ul>
     *   <li><b>Given:</b> Tệp ảnh PNG hợp lệ nhưng là ảnh trắng (OCR không tìm thấy chữ nào) và không có caption.</li>
     *   <li><b>When:</b> Gửi yêu cầu nhận diện ảnh tới endpoint vision.</li>
     *   <li><b>Then:</b> Trả về HTTP 200 OK với type="NO_TEXT_FOUND" và thông báo hướng dẫn người dùng tải lại ảnh rõ nét hơn.</li>
     * </ul>
     */
    // Test Case: ST131
    @Test
    @DisplayName("Xử lý trường hợp ảnh hợp lệ nhưng không chứa ký tự văn bản nào")
    void returnsNoTextFoundWhenImageHasNoTextAndNoCaption() throws Exception {
        DocumentAssistantService service = mock(DocumentAssistantService.class);
        com.hieu.edurepo.service.OcrService ocrService = mock(com.hieu.edurepo.service.OcrService.class);
        when(ocrService.isAvailable()).thenReturn(true);
        when(ocrService.extractText(org.mockito.ArgumentMatchers.any(byte[].class))).thenReturn("");

        com.hieu.edurepo.security.DocumentAssistantRateLimiter rateLimiter = mock(com.hieu.edurepo.security.DocumentAssistantRateLimiter.class);
        when(rateLimiter.tryAcquire(org.mockito.ArgumentMatchers.anyString())).thenReturn(true);

        DocumentAssistantController controller = new DocumentAssistantController(service, rateLimiter, ocrService);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller).build();

        byte[] validPngBytes = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0};
        org.springframework.mock.web.MockMultipartFile blankImage = new org.springframework.mock.web.MockMultipartFile(
                "image", "blank.png", "image/png", validPngBytes);

        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart("/api/document-assistant/vision")
                        .file(blankImage))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("NO_TEXT_FOUND"))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("không nhận diện được chữ")));
    }
}
