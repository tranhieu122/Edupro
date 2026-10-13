package com.hieu.edurepo.service;

import com.hieu.edurepo.dto.DocumentAssistantContext;
import com.hieu.edurepo.dto.DocumentAssistantResponse;
import com.hieu.edurepo.entity.Category;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.dto.DocumentRatingSummary;
import com.hieu.edurepo.config.RagProperties;
import com.hieu.edurepo.dto.RagSearchResult;
import com.hieu.edurepo.entity.DocumentChunk;
import com.hieu.edurepo.repository.DocumentAssistantRepository;
import com.hieu.edurepo.repository.DocumentReviewRepository;
import com.hieu.edurepo.service.impl.DocumentAssistantServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Kiểm thử dịch vụ Trợ lý ảo tìm kiếm và giải đáp học liệu (Document Assistant Service Test).
 * <p>
 * Mục đích kiểm thử:
 * <ul>
 *   <li>Phân tích ý định người dùng (Intent Recognition): Chào hỏi (GREETING), ngoài phạm vi (OUT_OF_SCOPE), tìm theo tác giả, chủ đề, năm xuất bản, độ phổ biến hoặc mới nhất.</li>
 *   <li>Cơ chế chịu lỗi và đối sánh mờ: Xử lý từ viết tắt ("springboot"), lỗi chính tả nhẹ ("lap trinh wep"), và tiếng Việt không dấu ("co so du lieu").</li>
 *   <li>Định tuyến thông minh sang RAG Pipeline: Khi câu hỏi mang tính chất học thuật ("giúp ích gì..."), tự động kích hoạt truy xuất vector và LLM sinh câu trả lời chuyên sâu.</li>
 *   <li>Duy trì ngữ cảnh hội thoại đa lượt (Multi-turn Context): Kế thừa từ khóa và bộ lọc từ các lượt chat trước đó khi người dùng hỏi tiếp ("cái mới nhất thôi").</li>
 * </ul>
 */
class DocumentAssistantServiceTest {

    /**
     * Kiểm thử từ chối các tin nhắn rỗng hoặc vượt quá độ dài quy định trước khi truy vấn:
     * <ul>
     *   <li><b>Given:</b> Tin nhắn chỉ có khoảng trắng "   " hoặc chuỗi dài quá 200 ký tự.</li>
     *   <li><b>When:</b> Gọi {@code service.respond(message)}.</li>
     *   <li><b>Then:</b> Trả về phản hồi kiểu {@code INVALID_INPUT} và không thực hiện bất kỳ truy vấn CSDL nào.</li>
     * </ul>
     */
    // Test Case: UT190
    @Test
    @DisplayName("Từ chối tin nhắn rỗng hoặc quá dài (>200 ký tự) trước khi truy vấn cơ sở dữ liệu")
    void rejectsEmptyAndOverlongMessagesBeforeQuerying() {
        DocumentAssistantRepository repository = mock(DocumentAssistantRepository.class);
        DocumentAssistantService service = new DocumentAssistantServiceImpl(repository);

        assertEquals("INVALID_INPUT", service.respond("   ").type());
        assertEquals("INVALID_INPUT", service.respond("x".repeat(201)).type());
        verifyNoInteractions(repository);
    }

    /**
     * Kiểm thử xử lý lời chào hỏi và yêu cầu ngoài phạm vi học liệu mà không cần truy vấn DB:
     * <ul>
     *   <li><b>Given:</b> Câu chào "Xin chào!" hoặc yêu cầu ngoài phạm vi "Hãy viết code giúp tôi".</li>
     *   <li><b>When:</b> Trợ lý ảo tiếp nhận câu hỏi.</li>
     *   <li><b>Then:</b> Trả về kiểu {@code GREETING} kèm danh sách câu hỏi gợi ý, hoặc kiểu {@code OUT_OF_SCOPE}.</li>
     * </ul>
     */
    // Test Case: UT204
    @Test
    @DisplayName("Phản hồi lời chào và chặn yêu cầu ngoài phạm vi mà không cần truy vấn DB")
    void handlesGreetingAndOutOfScopeRequestWithoutQuerying() {
        DocumentAssistantRepository repository = mock(DocumentAssistantRepository.class);
        DocumentAssistantService service = new DocumentAssistantServiceImpl(repository);

        DocumentAssistantResponse greeting = service.respond("Xin chào!");
        DocumentAssistantResponse outOfScope = service.respond("Hãy viết code giúp tôi");

        assertEquals("GREETING", greeting.type());
        assertFalse(greeting.suggestions().isEmpty());
        assertEquals("OUT_OF_SCOPE", outOfScope.type());
        verifyNoInteractions(repository);
    }

    /**
     * Kiểm thử bóc tách ý định tìm kiếm tài liệu theo tên tác giả:
     * <ul>
     *   <li><b>Given:</b> Câu hỏi người dùng "Tìm tài liệu của Nguyễn Văn A".</li>
     *   <li><b>When:</b> Trợ lý ảo phân tích câu hỏi.</li>
     *   <li><b>Then:</b> Bóc tách đúng trường tác giả "Nguyễn Văn A", thực hiện tìm kiếm và trả về danh sách kết quả RESULTS.</li>
     * </ul>
     */
    // Test Case: ST65
    @Test
    @DisplayName("Bóc tách ý định tìm kiếm tài liệu theo tên tác giả")
    void parsesAuthorRequest() {
        DocumentAssistantRepository repository = mock(DocumentAssistantRepository.class);
        DocumentAssistantService service = new DocumentAssistantServiceImpl(repository);
        stubRelevant(repository, List.of(publishedDocument(12L, "Giáo trình Java")));
        stubSuggestions(repository, List.of("Công nghệ phần mềm"));

        DocumentAssistantResponse response = service.respond("Tìm tài liệu của Nguyễn Văn A");

        ArgumentCaptor<String> author = ArgumentCaptor.forClass(String.class);
        verify(repository).searchPublishedRelevant(anyString(), anyString(), author.capture(), anyString(),
                isNull(), any(Pageable.class));
        assertEquals("Nguyễn Văn A", author.getValue());
        assertEquals("Nguyễn Văn A", response.filters().get("author"));
        assertEquals("RESULTS", response.type());
        assertEquals("/repository/12", response.documents().getFirst().detailUrl());
    }

    /**
     * Kiểm thử bóc tách ý định tìm kiếm theo chủ đề môn học:
     * <ul>
     *   <li><b>Given:</b> Câu hỏi "Cho mình xem tài liệu môn cơ sở dữ liệu".</li>
     *   <li><b>When:</b> Trợ lý ảo tiếp nhận xử lý.</li>
     *   <li><b>Then:</b> Trích xuất chủ đề "cơ sở dữ liệu", gắn vào bộ lọc topic và tạo URL xem tất cả kết quả chuẩn hóa.</li>
     * </ul>
     */
    // Test Case: ST170
    @Test
    @DisplayName("Bóc tách ý định tìm kiếm tài liệu theo môn học / chủ đề")
    void parsesTopicRequest() {
        DocumentAssistantRepository repository = mock(DocumentAssistantRepository.class);
        DocumentAssistantService service = new DocumentAssistantServiceImpl(repository);
        stubRelevant(repository, List.of(publishedDocument(12L, "Nhập môn cơ sở dữ liệu")));
        stubSuggestions(repository, List.of("Công nghệ phần mềm"));

        DocumentAssistantResponse response = service.respond("Cho mình xem tài liệu môn cơ sở dữ liệu");

        ArgumentCaptor<String> topic = ArgumentCaptor.forClass(String.class);
        verify(repository).searchPublishedRelevant(anyString(), topic.capture(), anyString(), anyString(),
                isNull(), any(Pageable.class));
        assertEquals("cơ sở dữ liệu", topic.getValue());
        assertEquals("cơ sở dữ liệu", response.filters().get("topic"));
        assertTrue(response.allResultsUrl().contains("keyword=c%C6%A1%20s%E1%BB%9F%20d%E1%BB%AF%20li%E1%BB%87u"));
    }

    /**
     * Kiểm thử bóc tách ý định tìm tài liệu mới nhất và sắp xếp theo ngày xuất bản:
     * <ul>
     *   <li><b>Given:</b> Câu hỏi "Tài liệu Spring Boot mới nhất".</li>
     *   <li><b>When:</b> Trợ lý ảo tiếp nhận.</li>
     *   <li><b>Then:</b> Gán ý định LATEST, chế độ sắp xếp newest và cấu hình Sort theo {@code publishedAt} giảm dần.</li>
     * </ul>
     */
    // Test Case: UT20
    @Test
    @DisplayName("Bóc tách ý định tìm tài liệu mới nhất và kích hoạt sắp xếp giảm dần theo publishedAt")
    void parsesNewestRequestAndSortsByPublishedDate() {
        DocumentAssistantRepository repository = mock(DocumentAssistantRepository.class);
        DocumentAssistantService service = new DocumentAssistantServiceImpl(repository);
        stubStructured(repository, List.of(publishedDocument(15L, "Spring Boot mới nhất")), 1);
        stubSuggestions(repository, List.of());

        DocumentAssistantResponse response = service.respond("Tài liệu Spring Boot mới nhất");

        ArgumentCaptor<String> keyword = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(repository).searchPublishedStructured(keyword.capture(), anyString(), anyString(), anyString(),
                isNull(), pageable.capture());
        assertEquals("Spring Boot", keyword.getValue());
        assertEquals("LATEST", response.filters().get("intent"));
        assertEquals("newest", response.filters().get("sortMode"));
        assertTrue(pageable.getValue().getSort().getOrderFor("publishedAt").isDescending());
    }

    /**
     * Kiểm thử câu hỏi chung chung về tài liệu hiện có được diễn giải thành danh sách mới nhất:
     * <ul>
     *   <li><b>Given:</b> Câu hỏi tổng quan "tìm giáo trình tài liệu hiện có".</li>
     *   <li><b>When:</b> Trợ lý ảo xử lý câu hỏi.</li>
     *   <li><b>Then:</b> Tự động gán ý định LATEST với từ khóa trống để liệt kê tài liệu mới nhất hiện có.</li>
     * </ul>
     */
    // Test Case: ST28
    @Test
    @DisplayName("Câu hỏi tìm tài liệu hiện có được tự động định tuyến thành danh sách mới nhất")
    void treatsExistingDocumentsRequestAsNewestList() {
        DocumentAssistantRepository repository = mock(DocumentAssistantRepository.class);
        DocumentAssistantService service = new DocumentAssistantServiceImpl(repository);
        stubStructured(repository, List.of(publishedDocument(16L, "Giáo trình hiện có")), 1);
        stubSuggestions(repository, List.of());

        DocumentAssistantResponse response = service.respond("tìm giáo trình tài liệu hiện có");

        ArgumentCaptor<String> keyword = ArgumentCaptor.forClass(String.class);
        verify(repository).searchPublishedStructured(keyword.capture(), anyString(), anyString(), anyString(),
                isNull(), any(Pageable.class));
        assertEquals("", keyword.getValue());
        assertEquals("LATEST", response.filters().get("intent"));
        assertEquals("newest", response.filters().get("sortMode"));
    }

    /**
     * Kiểm thử bóc tách ý định lọc tài liệu theo ngôn ngữ tiếng Anh:
     * <ul>
     *   <li><b>Given:</b> Yêu cầu "tài liệu tiếng anh".</li>
     *   <li><b>When:</b> Trợ lý ảo phân tích ngôn ngữ.</li>
     *   <li><b>Then:</b> Gán mã ngôn ngữ {@code languageCode = "en"} và thực hiện lọc tương ứng trong kho tài liệu.</li>
     * </ul>
     */
    // Test Case: ST45
    @Test
    @DisplayName("Bóc tách ý định lọc học liệu theo ngôn ngữ tiếng Anh (en)")
    void parsesEnglishLanguageRequest() {
        DocumentAssistantRepository repository = mock(DocumentAssistantRepository.class);
        DocumentAssistantService service = new DocumentAssistantServiceImpl(repository);
        stubRelevant(repository, List.of(publishedDocument(17L, "English Java Guide")));
        stubSuggestions(repository, List.of());

        DocumentAssistantResponse response = service.respond("tài liệu tiếng anh");

        ArgumentCaptor<String> keyword = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> languageCode = ArgumentCaptor.forClass(String.class);
        verify(repository).searchPublishedRelevant(keyword.capture(), anyString(), anyString(),
                languageCode.capture(), isNull(), any(Pageable.class));
        assertEquals("", keyword.getValue());
        assertEquals("en", languageCode.getValue());
        assertEquals("en", response.filters().get("languageCode"));
    }

    /**
     * Kiểm thử bóc tách ý định tìm tài liệu phổ biến / xem nhiều nhất:
     * <ul>
     *   <li><b>Given:</b> Câu hỏi "Tài liệu nào được xem nhiều?".</li>
     *   <li><b>When:</b> Trợ lý ảo xử lý câu hỏi.</li>
     *   <li><b>Then:</b> Gán ý định POPULAR, chế độ sắp xếp popular và sắp xếp giảm dần theo {@code viewCount}.</li>
     * </ul>
     */
    // Test Case: ST95
    @Test
    @DisplayName("Bóc tách ý định tìm tài liệu phổ biến và sắp xếp theo lượt xem (viewCount) giảm dần")
    void parsesPopularRequestAndSortsByCountersWhenSupported() {
        DocumentAssistantRepository repository = mock(DocumentAssistantRepository.class);
        DocumentAssistantService service = new DocumentAssistantServiceImpl(repository);
        stubStructured(repository, List.of(publishedDocument(20L, "Tài liệu phổ biến")), 1);
        stubSuggestions(repository, List.of());

        DocumentAssistantResponse response = service.respond("Tài liệu nào được xem nhiều?");

        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(repository).searchPublishedStructured(anyString(), anyString(), anyString(), anyString(),
                isNull(), pageable.capture());
        assertEquals("POPULAR", response.filters().get("intent"));
        assertEquals("popular", response.filters().get("sortMode"));
        assertTrue(pageable.getValue().getSort().getOrderFor("viewCount").isDescending());
    }

    /**
     * Kiểm thử bóc tách năm xuất bản trong câu hỏi người dùng:
     * <ul>
     *   <li><b>Given:</b> Câu hỏi "Tìm giáo trình năm 2025".</li>
     *   <li><b>When:</b> Trích xuất tham số thời gian.</li>
     *   <li><b>Then:</b> Nhận diện chính xác năm xuất bản là 2025 và truyền vào bộ lọc repository.</li>
     * </ul>
     */
    // Test Case: ST41
    @Test
    @DisplayName("Bóc tách chính xác năm xuất bản từ câu hỏi tự nhiên của người dùng (2025)")
    void parsesPublicationYearRequest() {
        DocumentAssistantRepository repository = mock(DocumentAssistantRepository.class);
        DocumentAssistantService service = new DocumentAssistantServiceImpl(repository);
        stubRelevant(repository, List.of(publishedDocument(30L, "Giáo trình 2025")));
        stubSuggestions(repository, List.of());

        DocumentAssistantResponse response = service.respond("Tìm giáo trình năm 2025");

        ArgumentCaptor<Integer> year = ArgumentCaptor.forClass(Integer.class);
        verify(repository).searchPublishedRelevant(anyString(), anyString(), anyString(), anyString(),
                year.capture(), any(Pageable.class));
        assertEquals(2025, year.getValue());
        assertEquals("2025", response.filters().get("year"));
    }

    /**
     * Kiểm thử kế thừa từ khóa trong câu hỏi tiếp nối đa lượt (Multi-turn Follow-up):
     * <ul>
     *   <li><b>Given:</b> Ngữ cảnh lượt trước đang tìm kiếm "Java", người dùng hỏi tiếp "cái mới nhất thôi".</li>
     *   <li><b>When:</b> Trợ lý ảo tiếp nhận kèm đối tượng {@link DocumentAssistantContext}.</li>
     *   <li><b>Then:</b> Tự động giữ nguyên từ khóa "Java", kết hợp bộ lọc mới nhất (newest) và sắp xếp theo ngày xuất bản.</li>
     * </ul>
     */
    // Test Case: UT188
    @Test
    @DisplayName("Kế thừa từ khóa và ngữ cảnh từ lượt chat trước khi người dùng hỏi tiếp nối (Follow-up)")
    void appliesNewestFollowUpToPreviousKeyword() {
        DocumentAssistantRepository repository = mock(DocumentAssistantRepository.class);
        DocumentAssistantService service = new DocumentAssistantServiceImpl(repository);
        stubStructured(repository, List.of(publishedDocument(31L, "Java hiện đại")), 1);

        DocumentAssistantContext context = new DocumentAssistantContext("Java", "", "", "", null,
                "relevant", 0, "Nguyễn Văn A", "Công nghệ phần mềm");
        DocumentAssistantResponse response = service.respond("cái mới nhất thôi", context);

        ArgumentCaptor<String> keyword = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(repository).searchPublishedStructured(keyword.capture(), anyString(), anyString(), anyString(),
                isNull(), pageable.capture());
        assertEquals("Java", keyword.getValue());
        assertEquals("newest", response.context().sortMode());
        assertTrue(pageable.getValue().getSort().getOrderFor("publishedAt").isDescending());
    }

    /**
     * Kiểm thử tìm kiếm tiếng Việt không dấu bằng cơ chế đối sánh dự phòng nhẹ:
     * <ul>
     *   <li><b>Given:</b> Người dùng gõ "co so du lieu" không dấu trong khi CSDL chứa tài liệu "Nhập môn cơ sở dữ liệu".</li>
     *   <li><b>When:</b> Tìm kiếm trực tiếp trả về rỗng, kích hoạt fallback.</li>
     *   <li><b>Then:</b> Tìm thấy chính xác tài liệu tiếng Việt có dấu tương ứng.</li>
     * </ul>
     */
    // Test Case: UT21
    @Test
    @DisplayName("Tìm kiếm dự phòng hỗ trợ nhập liệu tiếng Việt không dấu chính xác")
    void findsVietnameseTextWithoutDiacriticsUsingLightweightFallback() {
        DocumentAssistantRepository repository = mock(DocumentAssistantRepository.class);
        DocumentAssistantService service = new DocumentAssistantServiceImpl(repository);
        stubRelevant(repository, List.of());
        when(repository.findPublishedCandidates(any(Pageable.class)))
                .thenReturn(List.of(publishedDocument(32L, "Nhập môn cơ sở dữ liệu")));

        DocumentAssistantResponse response = service.respond("co so du lieu");

        assertEquals("RESULTS", response.type());
        assertEquals("Nhập môn cơ sở dữ liệu", response.documents().getFirst().title());
    }

    /**
     * Kiểm thử mở rộng bí danh viết liền phổ biến ("springboot" -> "Spring Boot"):
     * <ul>
     *   <li><b>Given:</b> Người dùng gõ từ khóa viết liền không dấu cách "springboot".</li>
     *   <li><b>When:</b> Trợ lý ảo chuẩn hóa từ khóa.</li>
     *   <li><b>Then:</b> Tự động mở rộng thành "Spring Boot" để tìm kiếm chính xác và cung cấp các gợi ý liên quan.</li>
     * </ul>
     */
    // Test Case: UT94
    @Test
    @DisplayName("Tự động nhận diện và mở rộng từ khóa viết liền (springboot -> Spring Boot)")
    void expandsJoinedSpringBootAlias() {
        DocumentAssistantRepository repository = mock(DocumentAssistantRepository.class);
        DocumentAssistantService service = new DocumentAssistantServiceImpl(repository);
        stubRelevant(repository, List.of(publishedDocument(33L, "Spring Boot thực hành")));

        DocumentAssistantResponse response = service.respond("springboot");

        ArgumentCaptor<String> keyword = ArgumentCaptor.forClass(String.class);
        verify(repository).searchPublishedRelevant(keyword.capture(), anyString(), anyString(), anyString(),
                isNull(), any(Pageable.class));
        assertEquals("Spring Boot", keyword.getValue());
        assertFalse(response.documents().getFirst().actions().isEmpty());
        assertTrue(response.suggestions().stream().anyMatch(item -> item.contains("mới nhất")));
    }

    /**
     * Kiểm thử khả năng chịu lỗi đối với lỗi chính tả nhỏ ("lap trinh wep" -> "Lập trình web"):
     * <ul>
     *   <li><b>Given:</b> Câu truy vấn có lỗi gõ phím nhẹ "lap trinh wep".</li>
     *   <li><b>When:</b> Tìm kiếm ứng viên tài liệu.</li>
     *   <li><b>Then:</b> Trả về tài liệu "Lập trình web căn bản" nhờ thuật toán đối sánh mờ khoảng cách Levenshtein.</li>
     * </ul>
     */
    // Test Case: IT80
    @Test
    @DisplayName("Khả năng chịu lỗi: Nhận diện chính xác tài liệu dù người dùng gõ sai chính tả nhẹ")
    void toleratesASmallKeywordTypo() {
        DocumentAssistantRepository repository = mock(DocumentAssistantRepository.class);
        DocumentAssistantService service = new DocumentAssistantServiceImpl(repository);
        stubRelevant(repository, List.of());
        when(repository.findPublishedCandidates(any(Pageable.class)))
                .thenReturn(List.of(publishedDocument(34L, "Lập trình web căn bản")));

        DocumentAssistantResponse response = service.respond("lap trinh wep");

        assertEquals("RESULTS", response.type());
        assertEquals("Lập trình web căn bản", response.documents().getFirst().title());
    }

    /**
     * Kiểm thử khi không tìm thấy tài liệu nào khớp sẽ trả về thông báo và gợi ý các chủ đề liên quan:
     * <ul>
     *   <li><b>Given:</b> Câu hỏi về môn học chưa có tài liệu ("Tìm tài liệu lượng tử nâng cao").</li>
     *   <li><b>When:</b> Thực hiện truy vấn trong kho học liệu.</li>
     *   <li><b>Then:</b> Trả về kiểu NO_RESULTS, thông báo rõ ràng và đưa ra các chủ đề gợi ý có sẵn trong hệ thống ("Vật lý").</li>
     * </ul>
     */
    // Test Case: UT32
    @Test
    @DisplayName("Không tìm thấy kết quả: Cung cấp thông báo thân thiện và danh sách chủ đề học tập gợi ý")
    void noMatchReturnsSuggestions() {
        DocumentAssistantRepository repository = mock(DocumentAssistantRepository.class);
        DocumentAssistantService service = new DocumentAssistantServiceImpl(repository);
        when(repository.searchPublishedRelevant(anyString(), anyString(), anyString(), anyString(),
                any(), any(Pageable.class)))
                .thenAnswer(invocation -> new PageImpl<>(List.of(), invocation.getArgument(5), 0));
        stubSuggestions(repository, List.of("Vật lý", "Cơ học lượng tử"));

        DocumentAssistantResponse response = service.respond("Tìm tài liệu lượng tử nâng cao");

        assertEquals("NO_RESULTS", response.type());
        assertTrue(response.documents().isEmpty());
        assertFalse(response.hasMore());
        assertEquals("Mình chưa tìm thấy tài liệu phù hợp trong EduRepo.", response.message());
        assertTrue(response.suggestions().contains("Tìm tài liệu về Vật lý"));
    }

    /**
     * Kiểm thử xếp hạng tài liệu được đánh giá cao nhất dựa trên điểm đánh giá trung bình:
     * <ul>
     *   <li><b>Given:</b> Hai tài liệu: tài liệu A (3.5 sao) và tài liệu B (4.8 sao).</li>
     *   <li><b>When:</b> Người dùng hỏi "Tài liệu nào đánh giá cao nhất?".</li>
     *   <li><b>Then:</b> Gán ý định TOP_RATED và xếp tài liệu B lên vị trí đầu tiên kèm điểm đánh giá 4.8 sao.</li>
     * </ul>
     */
    // Test Case: ST75
    @Test
    @DisplayName("Xếp hạng tài liệu theo điểm đánh giá trung bình từ cao xuống thấp (TOP_RATED)")
    void ranksTopRatedDocumentsUsingVisibleReviewAverage() {
        DocumentAssistantRepository repository = mock(DocumentAssistantRepository.class);
        DocumentReviewRepository reviews = mock(DocumentReviewRepository.class);
        Document low = publishedDocument(40L, "Tài liệu ít sao");
        Document high = publishedDocument(41L, "Tài liệu nhiều sao");
        when(repository.findPublishedForRanking(any(), any(), any(), any(), any()))
                .thenReturn(List.of(low, high));
        when(reviews.findVisibleRatingSummaries(any())).thenReturn(List.of(
                new DocumentRatingSummary(low.getId(), 3.5, 4),
                new DocumentRatingSummary(high.getId(), 4.8, 6)));
        when(reviews.averageVisibleRating(high.getId())).thenReturn(4.8);
        when(reviews.countByDocumentIdAndHiddenFalse(high.getId())).thenReturn(6L);

        DocumentAssistantService service = new DocumentAssistantServiceImpl(repository, null, null, null, null, reviews);
        DocumentAssistantResponse response = service.respond("Tài liệu nào đánh giá cao nhất?");

        assertEquals("TOP_RATED", response.filters().get("intent"));
        assertEquals("Tài liệu nhiều sao", response.documents().getFirst().title());
        assertEquals(4.8, response.documents().getFirst().averageRating());
    }

    /**
     * Kiểm thử câu hỏi học thuật có tiền tố tìm kiếm tự động kích hoạt đường ống RAG và LLM:
     * <ul>
     *   <li><b>Given:</b> Câu hỏi bắt đầu bằng "Tìm tài liệu về..." nhưng chứa câu hỏi chuyên môn "giúp ích gì trong việc bảo vệ phần".</li>
     *   <li><b>When:</b> Trợ lý ảo phân tích tính chất học thuật của câu hỏi.</li>
     *   <li><b>Then:</b> Tự động kích hoạt luồng RAG, gọi OpenAI sinh lời giải đáp chi tiết kiểu RAG_ANSWER kèm tài liệu nguồn.</li>
     * </ul>
     */
    // Test Case: UT32
    @Test
    @DisplayName("Câu hỏi học thuật có tiền tố tìm kiếm tự động kích hoạt đường ống RAG và LLM")
    void academicQuestionWithSearchPrefixTriggersRagPipeline() {
        DocumentAssistantRepository repository = mock(DocumentAssistantRepository.class);
        RetrievalService retrievalService = mock(RetrievalService.class);
        ContextBuilder contextBuilder = mock(ContextBuilder.class);
        OpenAIService openAiService = mock(OpenAIService.class);
        RagProperties ragProperties = new RagProperties();
        ragProperties.setEnabled(true);

        Document doc = publishedDocument(6L, "Tài liệu hướng dẫn và tham khảo chính thức Spring Security");
        DocumentChunk chunk = new DocumentChunk(doc, 0, "Spring Security bảo vệ ứng dụng chống tấn công CSRF, quản lý xác thực và phân quyền.", null, 25);
        List<RagSearchResult> ragResults = List.of(new RagSearchResult(doc, chunk, 0.88));

        when(retrievalService.retrieve(anyString())).thenReturn(ragResults);
        when(contextBuilder.buildContext(anyString(), any())).thenReturn(
                new ContextBuilder.BuiltContext("System prompt", "User prompt", List.of()));
        when(openAiService.isAvailable()).thenReturn(true);
        when(openAiService.generateChatCompletion(anyString(), anyString()))
                .thenReturn("STATUS: ANSWERED\n\nSpring Security giúp ích rất lớn trong việc bảo vệ phần mềm bằng cách quản lý xác thực (Authentication), phân quyền (Authorization) và chống tấn công CSRF.");

        DocumentAssistantService service = new DocumentAssistantServiceImpl(
                repository, retrievalService, contextBuilder, openAiService, ragProperties, null, null);

        // Câu hỏi chính xác của người dùng: bắt đầu bằng "Tìm tài liệu về..." nhưng chứa câu hỏi học thuật "giúp ích gì trong việc bảo vệ phần"
        DocumentAssistantResponse response = service.respond("Tìm tài liệu về spring security giúp ích gì trong việc bảo vệ phần");

        assertEquals("RAG_ANSWER", response.type());
        assertTrue(response.message().contains("Spring Security giúp ích rất lớn"));
        assertFalse(response.message().startsWith("STATUS:"));
        assertEquals(1, response.documents().size());
        assertEquals("Tài liệu hướng dẫn và tham khảo chính thức Spring Security", response.documents().getFirst().title());
    }

    /**
     * Kiểm thử cơ chế dự phòng ngữ nghĩa (Semantic Fallback) khi tìm kiếm cấu trúc SQL không có kết quả:
     * <ul>
     *   <li><b>Given:</b> Tìm kiếm từ khóa theo SQL trả về rỗng nhưng trong kho có chunk vector tương đồng ngữ nghĩa cao.</li>
     *   <li><b>When:</b> Trợ lý ảo kích hoạt Semantic Fallback qua RetrievalService.</li>
     *   <li><b>Then:</b> Trả về kết quả phản hồi kiểu RAG_ANSWER và đính kèm tài liệu học liệu liên quan.</li>
     * </ul>
     */
    // Test Case: IT162
    @Test
    @DisplayName("Cơ chế dự phòng ngữ nghĩa (Semantic Fallback) khi tìm kiếm từ khóa SQL trả về rỗng")
    void semanticFallbackWhenStructuredSearchReturnsEmpty() {
        DocumentAssistantRepository repository = mock(DocumentAssistantRepository.class);
        RetrievalService retrievalService = mock(RetrievalService.class);
        ContextBuilder contextBuilder = mock(ContextBuilder.class);
        OpenAIService openAiService = mock(OpenAIService.class);

        // Giả lập tìm kiếm SQL theo metadata trả về rỗng (0 kết quả)
        when(repository.searchPublishedRelevant(anyString(), anyString(), anyString(), anyString(), any(), any(Pageable.class)))
                .thenAnswer(invocation -> new PageImpl<>(List.of(), invocation.getArgument(5), 0));
        when(repository.findPublishedCandidates(any(Pageable.class))).thenReturn(List.of());

        // Giả lập Semantic Retrieval tìm thấy tài liệu phù hợp từ vector chunks
        Document doc = publishedDocument(6L, "Spring Security Reference");
        DocumentChunk chunk = new DocumentChunk(doc, 0, "Nội dung bảo mật", null, 10);
        when(retrievalService.retrieve(anyString())).thenReturn(List.of(new RagSearchResult(doc, chunk, 0.75)));
        when(contextBuilder.buildContext(anyString(), any())).thenReturn(
                new ContextBuilder.BuiltContext("Prompt", "User", List.of()));
        when(openAiService.isAvailable()).thenReturn(true);
        when(openAiService.generateChatCompletion(anyString(), anyString()))
                .thenReturn("STATUS: ANSWERED\n\nĐây là câu trả lời qua Semantic Fallback.");

        DocumentAssistantService service = new DocumentAssistantServiceImpl(
                repository, retrievalService, contextBuilder, openAiService, null, null, null);

        // Câu hỏi không khớp SQL nhưng tìm thấy qua Semantic Vector Fallback
        DocumentAssistantResponse response = service.respond("spring security cơ chế bảo vệ");

        assertEquals("RAG_ANSWER", response.type());
        assertTrue(response.message().contains("Semantic Fallback"));
        assertEquals(1, response.documents().size());
    }

    private void stubRelevant(DocumentAssistantRepository repository, List<Document> documents) {
        when(repository.searchPublishedRelevant(anyString(), anyString(), anyString(), anyString(),
                any(), any(Pageable.class)))
                .thenAnswer(invocation -> new PageImpl<>(documents, invocation.getArgument(5), documents.size()));
    }

    private void stubStructured(DocumentAssistantRepository repository, List<Document> documents, long total) {
        when(repository.searchPublishedStructured(anyString(), anyString(), anyString(), anyString(),
                any(), any(Pageable.class)))
                .thenAnswer(invocation -> new PageImpl<>(documents, invocation.getArgument(5), total));
    }

    private void stubSuggestions(DocumentAssistantRepository repository, List<String> suggestions) {
        when(repository.suggestPublishedCategories(anyString(), any(Pageable.class))).thenReturn(suggestions);
    }

    @Test
    @DisplayName("Loại bỏ dấu chấm đầu câu và câu tiếng Nga trôi ngôn ngữ ở cuối phản hồi AI")
    void testStripAnswerStatusCleaning() {
        DocumentAssistantRepository repository = mock(DocumentAssistantRepository.class);
        DocumentAssistantServiceImpl service = new DocumentAssistantServiceImpl(repository);

        String rawLlmResponse = "STATUS: INSUFFICIENT. Kho học liệu EduRepo không chứa thông tin cụ thể về khái niệm \"âm tính giả\". "
                + "Tuy nhiên, trong bối cảnh IDPS, âm tính giả là False Negative. "
                + "Если есть что-то еще, о чем вы хотите поговорить или спросить, дайте знать!";

        String cleaned = service.stripAnswerStatus(rawLlmResponse);

        assertFalse(cleaned.startsWith("."));
        assertFalse(cleaned.contains("Kho học liệu EduRepo không chứa thông tin cụ thể"));
        assertTrue(cleaned.startsWith("Trong bối cảnh IDPS"));
        assertFalse(cleaned.contains("Если"));
        assertFalse(cleaned.contains("знать!"));
        assertTrue(cleaned.contains("âm tính giả là False Negative."));
    }

    private Document publishedDocument(Long id, String title) {
        Category category = new Category();
        category.setName("Công nghệ phần mềm");
        Document document = new Document();
        document.setId(id);
        document.setTitle(title);
        document.setSummary("Mô tả ngắn cho tài liệu");
        document.setAuthorName("Nguyễn Văn A");
        document.setCategory(category);
        document.setPublishedAt(LocalDateTime.of(2026, 9, 17, 10, 0));
        return document;
    }
}
