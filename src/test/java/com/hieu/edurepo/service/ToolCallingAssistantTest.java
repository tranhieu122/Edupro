package com.hieu.edurepo.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hieu.edurepo.config.OpenAiProperties;
import com.hieu.edurepo.config.WeatherProperties;
import com.hieu.edurepo.dto.DocumentAssistantContext;
import com.hieu.edurepo.dto.DocumentAssistantResponse;
import com.hieu.edurepo.dto.RagSearchResult;
import com.hieu.edurepo.dto.RagSource;
import com.hieu.edurepo.dto.ToolChatResponse;
import com.hieu.edurepo.dto.ToolExecutionResult;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.repository.DocumentAssistantRepository;
import com.hieu.edurepo.service.impl.DocumentAssistantServiceImpl;
import com.hieu.edurepo.service.impl.TimeServiceImpl;
import com.hieu.edurepo.service.impl.ToolExecutorServiceImpl;
import com.hieu.edurepo.service.impl.WeatherServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * Kiểm thử tính năng gọi công cụ mở rộng của Trợ lý AI (Tool Calling Assistant Test).
 * <p>
 * Mục đích kiểm thử:
 * <ul>
 *   <li>Kiểm tra các công cụ tích hợp độc lập: Tra cứu múi giờ (TimeService) và tra cứu thời tiết (WeatherService).</li>
 *   <li>Xác thực định nghĩa schema Function Calling tương thích chuẩn OpenAI Tool Calling API (3 công cụ cốt lõi).</li>
 *   <li>Kiểm tra cơ chế điều phối và thực thi công cụ cục bộ (ToolExecutorService) với tham số JSON.</li>
 *   <li>Đánh giá khả năng phân luồng câu hỏi của Trợ lý ảo (DocumentAssistantService): đơn công cụ, đa công cụ và trích dẫn tài liệu học liệu (Citations).</li>
 * </ul>
 */
class ToolCallingAssistantTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    /**
     * Kiểm thử dịch vụ thời gian TimeService định dạng chuỗi giờ cho múi giờ chỉ định:
     * <ul>
     *   <li><b>Given:</b> Múi giờ chuẩn Việt Nam "Asia/Ho_Chi_Minh".</li>
     *   <li><b>When:</b> Gọi phương thức {@code timeService.getCurrentTime("Asia/Ho_Chi_Minh")}.</li>
     *   <li><b>Then:</b> Trả về chuỗi kết quả có chứa thông tin giờ, dấu hai chấm phân cách và tên múi giờ.</li>
     * </ul>
     */
    // Test Case: UT222
    @Test
    @DisplayName("TimeService: Trả về chuỗi thời gian định dạng chuẩn cho múi giờ Asia/Ho_Chi_Minh")
    void testTimeService() {
        TimeService timeService = new TimeServiceImpl();
        String result = timeService.getCurrentTime("Asia/Ho_Chi_Minh");

        assertNotNull(result);
        assertTrue(result.contains("Thời gian hiện tại") || result.contains("Giờ hiện tại") || result.contains(":"));
        assertTrue(result.contains("Asia/Ho_Chi_Minh"));
    }

    /**
     * Kiểm thử cơ chế dự phòng an toàn (Fallback) của WeatherService khi thiếu API key:
     * <ul>
     *   <li><b>Given:</b> Cấu hình WeatherProperties có chuỗi API key rỗng "".</li>
     *   <li><b>When:</b> Gọi phương thức {@code weatherService.getWeather("Hanoi")}.</li>
     *   <li><b>Then:</b> Không ném ngoại lệ kết nối, trả về thông điệp thời tiết dự phòng chứa thông tin địa danh Hà Nội.</li>
     * </ul>
     */
    // Test Case: UT225
    @Test
    @DisplayName("WeatherService: Trả về thông tin thời tiết dự phòng khi API key rỗng")
    void testWeatherServiceFallback() {
        WeatherProperties properties = new WeatherProperties();
        properties.setApiKey(""); // Không có API key
        WeatherService weatherService = new WeatherServiceImpl(properties, objectMapper);

        String result = weatherService.getWeather("Hanoi");
        assertNotNull(result);
        assertFalse(result.isBlank());
        assertTrue(result.contains("Hà Nội") || result.contains("Hanoi") || result.contains("thời tiết") || result.contains("nhiệt độ"));
    }

    /**
     * Kiểm thử tích hợp trực tiếp với OpenAI API khi có cấu hình biến môi trường:
     * <ul>
     *   <li><b>Given:</b> Biến môi trường OPENAI_API_KEY hợp lệ và mô hình ngôn ngữ lớn GPT.</li>
     *   <li><b>When:</b> Gửi yêu cầu hỏi thời tiết Hà Nội và chuyển giao ToolExecutorService.</li>
     *   <li><b>Then:</b> OpenAI phát hiện ý định gọi hàm get_weather, thực thi công cụ và trả về câu trả lời hoàn chỉnh.</li>
     * </ul>
     */
    // Test Case: UT44
    @Test
    @DisplayName("OpenAI Service: Gọi trực tiếp Tool Calling API thực tế khi có biến môi trường OPENAI_API_KEY")
    void testOpenAiToolCallingDirect() {
        String apiKey = System.getenv("OPENAI_API_KEY");
        org.junit.jupiter.api.Assumptions.assumeTrue(apiKey != null && !apiKey.isBlank(),
                "Skip test: OPENAI_API_KEY is not configured in environment");

        OpenAiProperties properties = new OpenAiProperties();
        properties.setApiKey(apiKey.trim());
        properties.setModel("gpt-5.6-luna");

        com.hieu.edurepo.service.impl.OpenAIServiceImpl openAi = new com.hieu.edurepo.service.impl.OpenAIServiceImpl(properties, objectMapper);

        WeatherProperties weatherProperties = new WeatherProperties();
        WeatherService weatherService = new WeatherServiceImpl(weatherProperties, objectMapper);
        TimeService timeService = new TimeServiceImpl();

        ToolExecutorService executor = new ToolExecutorServiceImpl(null, null, weatherService, timeService, objectMapper);

        ToolChatResponse response = openAi.generateChatWithTools(
                "Bạn là trợ lý ảo EduRepo. Khi người dùng hỏi thời tiết hãy gọi tool get_weather.",
                "Thời tiết Hà Nội hôm nay thế nào?",
                executor
        );

        assertNotNull(response);
        assertFalse(response.answer().isBlank());
        assertTrue(response.toolsUsed().contains("get_weather"));
    }

    /**
     * Kiểm thử danh sách định nghĩa công cụ (Tool Definitions) được khai báo đầy đủ:
     * <ul>
     *   <li><b>Given:</b> Khởi tạo ToolExecutorServiceImpl với đầy đủ các service phụ thuộc.</li>
     *   <li><b>When:</b> Lấy danh sách định nghĩa qua {@code executor.getToolDefinitions()}.</li>
     *   <li><b>Then:</b> Trả về chính xác 3 công cụ: search_documents, get_weather, và get_current_time.</li>
     * </ul>
     */
    // Test Case: UT44
    @Test
    @DisplayName("ToolExecutorService: Khai báo đầy đủ 3 công cụ (search_documents, get_weather, get_current_time)")
    void testToolDefinitions() {
        RetrievalService retrievalService = mock(RetrievalService.class);
        ContextBuilder contextBuilder = mock(ContextBuilder.class);
        WeatherService weatherService = mock(WeatherService.class);
        TimeService timeService = mock(TimeService.class);

        ToolExecutorService executor = new ToolExecutorServiceImpl(
                retrievalService, contextBuilder, weatherService, timeService, objectMapper);

        List<Map<String, Object>> tools = executor.getToolDefinitions();
        assertEquals(3, tools.size());

        List<String> toolNames = tools.stream()
                .map(t -> (Map<String, Object>) t.get("function"))
                .map(f -> (String) f.get("name"))
                .toList();

        assertTrue(toolNames.contains("search_documents"));
        assertTrue(toolNames.contains("get_weather"));
        assertTrue(toolNames.contains("get_current_time"));
    }

    /**
     * Kiểm thử thực thi các công cụ tiện ích get_weather và get_current_time qua JSON arguments:
     * <ul>
     *   <li><b>Given:</b> Chuỗi JSON tham số {@code {"city":"Danang"}} và {@code {"timezone":"Asia/Ho_Chi_Minh"}}.</li>
     *   <li><b>When:</b> Gọi {@code executor.executeTool(toolName, args)}.</li>
     *   <li><b>Then:</b> Trích xuất tham số JSON chính xác, gọi service tương ứng và trả về chuỗi kết quả mong đợi.</li>
     * </ul>
     */
    // Test Case: UT44
    @Test
    @DisplayName("ToolExecutorService: Phân tích JSON và thực thi chính xác get_weather và get_current_time")
    void testToolExecutionWeatherAndTime() {
        WeatherService weatherService = mock(WeatherService.class);
        when(weatherService.getWeather("Danang")).thenReturn("Thời tiết tại Danang: 28°C, Nắng nhẹ");

        TimeService timeService = mock(TimeService.class);
        when(timeService.getCurrentTime("Asia/Ho_Chi_Minh")).thenReturn("Giờ hiện tại: 10:30 (Asia/Ho_Chi_Minh)");

        ToolExecutorService executor = new ToolExecutorServiceImpl(
                null, null, weatherService, timeService, objectMapper);

        ToolExecutionResult weatherResult = executor.executeTool("get_weather", "{\"city\":\"Danang\"}");
        assertNotNull(weatherResult);
        assertEquals("Thời tiết tại Danang: 28°C, Nắng nhẹ", weatherResult.toolResultJson());

        ToolExecutionResult timeResult = executor.executeTool("get_current_time", "{\"timezone\":\"Asia/Ho_Chi_Minh\"}");
        assertNotNull(timeResult);
        assertEquals("Giờ hiện tại: 10:30 (Asia/Ho_Chi_Minh)", timeResult.toolResultJson());
    }

    /**
     * Kiểm thử công cụ tìm kiếm tài liệu search_documents và đóng gói danh sách nguồn trích dẫn:
     * <ul>
     *   <li><b>Given:</b> Câu truy vấn học liệu "Spring Boot" với tài liệu id=99 trong kho dữ liệu.</li>
     *   <li><b>When:</b> Gọi {@code executor.executeTool("search_documents", "{\"query\":\"Spring Boot\"}")}.</li>
     *   <li><b>Then:</b> Trả về {@link ToolExecutionResult} bao gồm danh sách nguồn RagSource và thực thể Document hợp lệ.</li>
     * </ul>
     */
    // Test Case: UT44
    @Test
    @DisplayName("ToolExecutorService: Thực thi search_documents và trích xuất danh sách nguồn RagSources")
    void testToolExecutionSearchDocuments() {
        RetrievalService retrievalService = mock(RetrievalService.class);
        ContextBuilder contextBuilder = mock(ContextBuilder.class);

        Document doc = new Document();
        doc.setId(99L);
        doc.setTitle("Giáo trình Spring Boot");

        RagSearchResult resultItem = new RagSearchResult(doc, null, 0.85);
        when(retrievalService.retrieve("Spring Boot")).thenReturn(List.of(resultItem));

        RagSource source = new RagSource(1, 99L, 101L, "Giáo trình Spring Boot", 0.85, "/repository/99", "Nội dung Spring Boot...", 0, 1);
        when(contextBuilder.buildContext(eq("Spring Boot"), any()))
                .thenReturn(new ContextBuilder.BuiltContext("System prompt", "User prompt", List.of(source)));

        ToolExecutorService executor = new ToolExecutorServiceImpl(
                retrievalService, contextBuilder, null, null, objectMapper);

        ToolExecutionResult toolResult = executor.executeTool("search_documents", "{\"query\":\"Spring Boot\"}");
        assertNotNull(toolResult);
        assertFalse(toolResult.sources().isEmpty());
        assertEquals(1, toolResult.sources().size());
        assertEquals(99L, toolResult.sources().get(0).documentId());
        assertFalse(toolResult.documents().isEmpty());
        assertEquals(99L, toolResult.documents().get(0).getId());
    }

    /**
     * Kiểm thử Trợ lý ảo tự động phân luồng câu hỏi thời tiết tới Tool Calling:
     * <ul>
     *   <li><b>Given:</b> Câu hỏi người dùng "Thời tiết Hà Nội hôm nay thế nào?".</li>
     *   <li><b>When:</b> Gọi phương thức {@code assistant.respond(...)}.</li>
     *   <li><b>Then:</b> Phản hồi trả về kiểu ASSISTANT_ANSWER và metadata bộ lọc ghi nhận tool get_weather đã được kích hoạt.</li>
     * </ul>
     */
    // Test Case: UT33
    @Test
    @DisplayName("DocumentAssistantService: Tự động phân luồng câu hỏi thời tiết tới Tool Calling")
    void testDocumentAssistantRoutesWeatherQuery() {
        DocumentAssistantRepository repository = mock(DocumentAssistantRepository.class);
        OpenAIService openAiService = mock(OpenAIService.class);
        ToolExecutorService toolExecutorService = mock(ToolExecutorService.class);

        when(openAiService.isAvailable()).thenReturn(true);
        when(openAiService.generateChatWithTools(anyString(), anyString(), any()))
                .thenReturn(new ToolChatResponse(
                        "Thời tiết Hà Nội hôm nay nhiều mây, nhiệt độ khoảng 26°C.",
                        List.of(),
                        List.of("get_weather"),
                        List.of()
                ));

        DocumentAssistantService assistant = new DocumentAssistantServiceImpl(
                repository, null, null, openAiService, null, null, toolExecutorService);

        DocumentAssistantResponse response = assistant.respond("Thời tiết Hà Nội hôm nay thế nào?");
        assertNotNull(response);
        assertEquals("ASSISTANT_ANSWER", response.type());
        assertTrue(response.message().contains("Thời tiết Hà Nội"));
        assertTrue(response.filters().containsKey("tools_used"));
        assertEquals("get_weather", response.filters().get("tools_used"));
    }

    /**
     * Kiểm thử Trợ lý ảo xử lý câu hỏi phức hợp đa công cụ (thời tiết + tài liệu) kèm nguồn trích dẫn:
     * <ul>
     *   <li><b>Given:</b> Câu hỏi phức hợp về thời tiết kết hợp tìm tài liệu Spring Security.</li>
     *   <li><b>When:</b> Gọi {@code assistant.respond(...)}.</li>
     *   <li><b>Then:</b> Trả về kiểu RAG_ANSWER, nội dung chứa ký hiệu trích dẫn [1] và danh sách nguồn kèm tài liệu chuẩn xác.</li>
     * </ul>
     */
    // Test Case: IT33
    @Test
    @DisplayName("DocumentAssistantService: Phân luồng câu hỏi đa công cụ (Weather + Documents) kèm trích dẫn Citations")
    void testDocumentAssistantMultiToolQueryWithCitations() {
        DocumentAssistantRepository repository = mock(DocumentAssistantRepository.class);
        OpenAIService openAiService = mock(OpenAIService.class);
        ToolExecutorService toolExecutorService = mock(ToolExecutorService.class);

        Document doc = new Document();
        doc.setId(10L);
        doc.setTitle("Kiến trúc Spring Security");

        RagSource source = new RagSource(1, 10L, 20L, "Kiến trúc Spring Security", 0.9, "/repository/10", "Spring Security hỗ trợ Authentication và Authorization", 0, 1);

        when(openAiService.isAvailable()).thenReturn(true);
        when(openAiService.generateChatWithTools(anyString(), anyString(), any()))
                .thenReturn(new ToolChatResponse(
                        "Thời tiết Hà Nội là 25°C. Về tài liệu, Spring Security là framework bảo mật cung cấp xác thực và phân quyền [1].",
                        List.of(source),
                        List.of("get_weather", "search_documents"),
                        List.of(doc)
                ));

        DocumentAssistantService assistant = new DocumentAssistantServiceImpl(
                repository, null, null, openAiService, null, null, toolExecutorService);

        DocumentAssistantResponse response = assistant.respond("Thời tiết Hà Nội hôm nay và tài liệu Spring Security");
        assertNotNull(response);
        assertEquals("RAG_ANSWER", response.type());
        assertTrue(response.message().contains("[1]"));
        assertFalse(response.sources().isEmpty());
        assertEquals(1, response.sources().size());
        assertEquals(10L, response.sources().get(0).documentId());
        assertFalse(response.documents().isEmpty());
        assertEquals(10L, response.documents().get(0).id());
    }
}
