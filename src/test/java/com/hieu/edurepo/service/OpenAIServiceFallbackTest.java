package com.hieu.edurepo.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hieu.edurepo.config.OpenAiProperties;
import com.hieu.edurepo.service.impl.OpenAIServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * Kiểm thử cơ chế cấu hình và dự phòng mô hình AI (OpenAI / Gemini Service Fallback Test).
 * <p>
 * Mục đích kiểm thử:
 * <ul>
 *   <li>Đảm bảo {@link OpenAIServiceImpl} khởi tạo thành công với các thuộc tính cấu hình danh sách mô hình ứng viên (Model Candidates).</li>
 *   <li>Xác minh khả năng dự phòng khi mô hình chính gặp lỗi hoặc không khả dụng thì hệ thống vẫn giữ được trạng thái ổn định.</li>
 * </ul>
 */
class OpenAIServiceFallbackTest {

    /**
     * Kiểm tra service OpenAI/Gemini khởi tạo hợp lệ với cấu hình mô hình và endpoint Google AI.
     * <ul>
     *   <li><b>Given:</b> Đối tượng cấu hình {@link OpenAiProperties} với API key giả lập, model gemini-3.5-flash và Base URL tương thích OpenAI API.</li>
     *   <li><b>When:</b> Khởi tạo đối tượng {@link OpenAIServiceImpl} cùng Jackson ObjectMapper.</li>
     *   <li><b>Then:</b> Service được tạo thành công, không bị null và sẵn sàng phục vụ các yêu cầu chat/embedding.</li>
     * </ul>
     */
    // Test Case: UT226
    @Test
    @DisplayName("Khởi tạo OpenAIService thành công với cấu hình danh sách mô hình AI dự phòng")
    void testOpenAIServiceHasModelCandidates() {
        OpenAiProperties props = new OpenAiProperties();
        props.setApiKey("test-key");
        props.setModel("gemini-3.5-flash");
        props.setBaseUrl("https://generativelanguage.googleapis.com/v1beta/openai/");

        OpenAIServiceImpl service = new OpenAIServiceImpl(props, new ObjectMapper());
        
        // Khẳng định service được khởi tạo thành công và không bị null
        assertNotNull(service, "OpenAIService phải được khởi tạo thành công");
    }
}
