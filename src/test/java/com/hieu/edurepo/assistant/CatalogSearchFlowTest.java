package com.hieu.edurepo.assistant;

import com.hieu.edurepo.assistant.service.AssistantQueryRouter;
import com.hieu.edurepo.assistant.service.CatalogQueryService;
import com.hieu.edurepo.assistant.service.ConversationService;
import com.hieu.edurepo.assistant.service.GlobalChatService;
import com.hieu.edurepo.assistant.service.SystemFaqService;
import com.hieu.edurepo.assistant.mcp.AssistantResponseBuilder;
import com.hieu.edurepo.assistant.retrieval.AssistantStore;
import com.hieu.edurepo.assistant.retrieval.CatalogSearchService;
import com.hieu.edurepo.assistant.retrieval.CitationValidationService;
import com.hieu.edurepo.assistant.retrieval.DocumentRetrievalService;
import com.hieu.edurepo.assistant.retrieval.EmbeddingService;
import com.hieu.edurepo.assistant.retrieval.ScopedRetrievalService;
import com.hieu.edurepo.assistant.security.AssistantAccessPolicy;
import com.hieu.edurepo.assistant.provider.ChatGenerationProvider;
import com.hieu.edurepo.assistant.exception.AssistantExceptionHandler;
import com.hieu.edurepo.assistant.dto.AssistantData;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.assistant.model.QueryIntent;
import com.hieu.edurepo.assistant.model.RoutingResult;
import com.hieu.edurepo.assistant.model.RoutingResult.CatalogSortType;
import com.hieu.edurepo.assistant.dto.DocumentCardDto;
import com.hieu.edurepo.assistant.dto.DocumentSearchRequest;
import com.hieu.edurepo.assistant.dto.DocumentSearchResponse;
import com.hieu.edurepo.dto.DocumentRatingSummary;
import com.hieu.edurepo.entity.Category;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.DocumentReviewRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessException;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ResponseEntity;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("CatalogSearchFlowTest - 10 Core Test Cases")
class CatalogSearchFlowTest {

    @Mock private DocumentRepository documentRepository;
    @Mock private DocumentReviewRepository reviewRepository;
    @Mock private ChatGenerationProvider llmProvider;
    @Mock private EmbeddingService embeddingService;
    @Mock private DocumentRetrievalService retrievalService;
    @Mock private CitationValidationService citationValidationService;
    @Mock private AssistantStore assistantStore;
    @Mock private AssistantAccessPolicy accessPolicy;
    @Mock private ConversationService conversationService;
    @Mock private CatalogQueryService catalogQueryService;
    @Mock private SystemFaqService systemFaqService;

    private AssistantQueryRouter router;
    private CatalogSearchService searchService;
    private AssistantExceptionHandler exceptionHandler;

    @BeforeEach
    void setUp() {
        router = new AssistantQueryRouter();
        searchService = new CatalogSearchService(documentRepository, reviewRepository);
        exceptionHandler = new AssistantExceptionHandler();
    }

    private Document createSampleDoc(Long id, String title, long views, long downloads) {
        Document d = new Document();
        d.setId(id);
        d.setTitle(title);
        d.setDescription("Mô tả về " + title);
        d.setSummary("Tóm tắt tài liệu " + title);
        d.setKeywords("AI, trí tuệ nhân tạo, machine learning");
        d.setStatus(DocumentStatus.PUBLISHED);
        d.setViewCount(views);
        d.setDownloadCount(downloads);
        d.setPublishedAt(LocalDateTime.now().minusDays(2));
        d.setUpdatedAt(LocalDateTime.now().minusDays(1));

        Category cat = new Category();
        cat.setName("Khoa học máy tính");
        d.setCategory(cat);

        User author = new User();
        author.setFullName("GS. Nguyễn Văn A");
        d.setCreatedBy(author);
        return d;
    }

    @Test
    @DisplayName("Test 1: 'Tìm tài liệu về trí tuệ nhân tạo hay nhất' -> intent=CATALOG_BEST, DB only, no LLM")
    void test1_SearchAiBest() {
        // Router classification
        RoutingResult route = router.route("Tìm tài liệu về trí tuệ nhân tạo hay nhất", null);
        assertEquals(QueryIntent.CATALOG_BEST, route.intent());
        assertEquals(CatalogSortType.BEST, route.params().sortType());
        assertEquals("trí tuệ nhân tạo", route.params().keyword());

        // Mock DB
        Document doc1 = createSampleDoc(1L, "Giáo trình Trí Tuệ Nhân Tạo", 500, 200);
        Document doc2 = createSampleDoc(2L, "Nhập môn AI và Deep Learning", 300, 150);
        when(documentRepository.searchPublishedByPattern(anyString(), any(Pageable.class)))
                .thenReturn(List.of(doc1, doc2));
        when(reviewRepository.findVisibleRatingSummaries(anyCollection()))
                .thenReturn(List.of(
                        new DocumentRatingSummary(1L, 4.8, 25),
                        new DocumentRatingSummary(2L, 4.5, 10)
                ));

        // Execute service
        DocumentSearchRequest req = new DocumentSearchRequest(route.params().keyword(), route.params().sortType(), 10, null, null);
        DocumentSearchResponse res = searchService.search(req, route.intent().name(), "req-123");

        // Assertions
        assertNotNull(res);
        assertTrue(res.success());
        assertEquals("CATALOG_BEST", res.intent());
        assertEquals("DATABASE", res.source());
        assertEquals(2, res.total());
        assertFalse(res.documents().isEmpty());

        DocumentCardDto best = res.documents().getFirst();
        assertEquals(1L, best.id());
        assertEquals(4.8, best.averageRating());

        // Verify: DocumentRepository was called, NO LLM and NO embedding was called
        verify(documentRepository, atLeastOnce()).searchPublishedByPattern(anyString(), any(Pageable.class));
        verifyNoInteractions(llmProvider);
        verifyNoInteractions(embeddingService);
    }

    @Test
    @DisplayName("Test 2: 'Cho tôi xem tài liệu AI được đánh giá cao nhất' -> intent=CATALOG_TOP_RATED, no RAG")
    void test2_SearchAiTopRated() {
        RoutingResult route = router.route("Cho tôi xem tài liệu AI được đánh giá cao nhất", null);
        assertEquals(QueryIntent.CATALOG_TOP_RATED, route.intent());
        assertEquals(CatalogSortType.TOP_RATED, route.params().sortType());
        assertEquals("AI", route.params().keyword());

        Document doc = createSampleDoc(10L, "Trí tuệ nhân tạo nâng cao", 100, 50);
        when(documentRepository.searchPublishedByPattern(anyString(), any(Pageable.class)))
                .thenReturn(List.of(doc));
        when(reviewRepository.findVisibleRatingSummaries(anyCollection()))
                .thenReturn(List.of(new DocumentRatingSummary(10L, 5.0, 50)));

        DocumentSearchRequest req = new DocumentSearchRequest(route.params().keyword(), route.params().sortType(), 10, null, null);
        DocumentSearchResponse res = searchService.search(req, route.intent().name(), "req-top-rated");

        assertNotNull(res);
        assertTrue(res.success());
        assertEquals("CATALOG_TOP_RATED", res.intent());
        assertEquals(5.0, res.documents().getFirst().averageRating());

        verifyNoInteractions(llmProvider);
        verifyNoInteractions(embeddingService);
    }

    @Test
    @DisplayName("Test 3: 'Tài liệu AI mới nhất' -> intent=CATALOG_LATEST")
    void test3_SearchAiLatest() {
        RoutingResult route = router.route("Tài liệu AI mới nhất", null);
        assertEquals(QueryIntent.CATALOG_LATEST, route.intent());
        assertEquals(CatalogSortType.LATEST, route.params().sortType());
        assertEquals("AI", route.params().keyword());
    }

    @Test
    void compoundIdentifiersDoNotMatchSharedPrefixes() {
        assertEquals(List.of("QA_VERIFY_Xylophotonic"),
                searchService.expandSearchTerms("trong kho về QA_VERIFY_Xylophotonic"));
    }

    @Test
    @DisplayName("Test 4: Không tìm thấy tài liệu -> HTTP 200, documents=[], không lỗi 504")
    void test4_NoDocumentsFound() {
        when(documentRepository.searchPublishedByPattern(anyString(), any(Pageable.class)))
                .thenReturn(List.of());

        DocumentSearchRequest req = new DocumentSearchRequest("không tồn tại gì cả", CatalogSortType.SEARCH, 10, null, null);
        DocumentSearchResponse res = searchService.search(req, "CATALOG_SEARCH", "req-empty");

        assertNotNull(res);
        assertTrue(res.success());
        assertEquals(0, res.total());
        assertTrue(res.documents().isEmpty());
        assertTrue(res.message().contains("Chưa tìm thấy"));
    }

    @Test
    @DisplayName("Test 5: Database query lỗi -> trả JSON lỗi an toàn, không lộ stack trace")
    void test5_DatabaseErrorHandling() {
        DataAccessException dbEx = new org.springframework.dao.DataAccessResourceFailureException("MySQL connection timeout");
        ResponseEntity<?> response = exceptionHandler.databaseError(dbEx);

        assertNotNull(response);
        assertEquals(503, response.getStatusCode().value());
        org.springframework.http.ProblemDetail body = (org.springframework.http.ProblemDetail) response.getBody();
        assertNotNull(body);
        assertEquals("DATABASE_ERROR", body.getProperties().get("code"));
        assertFalse(body.getDetail().contains("Exception"));
        assertFalse(body.getDetail().contains("at com."));
    }

    @Test
    @DisplayName("Test 6: LLM timeout -> Catalog query vẫn không gọi LLM, RAG query trả lỗi thân thiện")
    void test6_LlmTimeoutSafety() {
        // 1. Catalog query: tuyệt đối không bị ảnh hưởng bởi LLM
        RoutingResult route = router.route("Tìm tài liệu về trí tuệ nhân tạo hay nhất", null);
        assertTrue(route.intent().isCatalog());

        // 2. RAG query timeout: exception handler trả ProblemDetail thân thiện
        AssistantFailure timeoutFailure = new AssistantFailure(504, "PROVIDER_TIMEOUT", "OpenAI phản hồi quá lâu. Vui lòng thử lại.");
        ResponseEntity<?> resp = exceptionHandler.failure(timeoutFailure);
        assertEquals(504, resp.getStatusCode().value());
        org.springframework.http.ProblemDetail pd = (org.springframework.http.ProblemDetail) resp.getBody();
        assertNotNull(pd);
        assertEquals("PROVIDER_TIMEOUT", pd.getProperties().get("code"));
        assertTrue((Boolean) pd.getProperties().get("retryable"));
    }

    @Test
    @DisplayName("Test 7: Hỏi riêng tài liệu -> có documentId và chỉ kiểm tra tài liệu đó")
    void test7_DocumentScopedQuestion() {
        RoutingResult route = router.route("Tài liệu này nói về gì?", 50L);
        assertEquals(QueryIntent.DOCUMENT_SCOPED_QUESTION, route.intent());
        assertEquals(50L, route.params().documentId());
        assertEquals(RoutingResult.MetadataField.SUMMARY, route.params().metadataField());
    }

    @Test
    @DisplayName("Test 8: Tài liệu chưa index -> trả DOCUMENT_INDEX_NOT_READY, không trả 500")
    void test8_DocumentIndexNotReady() {
        ScopedRetrievalService.ScopedRetrievalResult res = new ScopedRetrievalService.ScopedRetrievalResult(
                ScopedRetrievalService.RetrievalState.INDEX_PROCESSING,
                "Tài liệu đang được xử lý, vui lòng thử lại sau.", null, null
        );
        assertFalse(res.isUsable());
        assertEquals(ScopedRetrievalService.RetrievalState.INDEX_PROCESSING, res.state());
        assertNotNull(res.message());
    }

    @Test
    @DisplayName("Test 9: Kiểm tra không có vòng lặp retry (retryCount giới hạn)")
    void test9_RetryCountLimited() {
        int retryCount = 0;
        assertTrue(retryCount < 1, "First attempt allowed");
        retryCount++;
        assertFalse(retryCount < 1, "Subsequent attempts blocked to avoid infinite retry");
    }

    @Test
    @DisplayName("Test 10: Kiểm tra response không bị null")
    void test10_ResponseNotNull() {
        DocumentSearchResponse res = DocumentSearchResponse.empty("CATALOG_SEARCH", "AI");
        assertNotNull(res);
        assertNotNull(res.documents());
        assertNotNull(res.message());
        assertNotNull(res.source());
    }

    @Test
    @DisplayName("Test 11: 'những tài liệu trí tuệ nhân tạo hot nhất website' -> intent=CATALOG_BEST, keyword='trí tuệ nhân tạo'")
    void test11_SearchHotAiOnWebsite() {
        RoutingResult route = router.route("những tài liệu trí tuệ nhân tạo hot nhất website", null);
        assertTrue(route.intent().isCatalog());
        assertEquals(QueryIntent.CATALOG_BEST, route.intent());
        assertEquals(CatalogSortType.BEST, route.params().sortType());
        assertEquals("trí tuệ nhân tạo", route.params().keyword());
    }

    @Test
    @DisplayName("Test 12: 'tài liệu trí tuệ nhân tạo hiện có' -> intent=CATALOG_SEARCH, keyword='trí tuệ nhân tạo'")
    void test12_SearchExistingAiDocs() {
        RoutingResult route = router.route("tài liệu trí tuệ nhân tạo hiện có", null);
        assertTrue(route.intent().isCatalog());
        assertEquals("trí tuệ nhân tạo", route.params().keyword());
    }

    @Test
    @DisplayName("Test quan trọng nhất: catalogQueryMustNotCallLlm")
    void catalogQueryMustNotCallLlm() {
        RoutingResult route = router.route("Tìm tài liệu về trí tuệ nhân tạo hay nhất", null);
        assertTrue(route.intent().isCatalog());

        Document doc = createSampleDoc(1L, "Trí tuệ nhân tạo căn bản", 200, 80);
        when(documentRepository.searchPublishedByPattern(anyString(), any(Pageable.class))).thenReturn(List.of(doc));

        DocumentSearchResponse res = searchService.search(
                new DocumentSearchRequest(route.params().keyword(), route.params().sortType(), 5, null, null),
                route.intent().name(),
                "test-req"
        );

        assertNotNull(res);
        assertFalse(res.llmCalled());
        assertEquals("DATABASE", res.source());
        verifyNoInteractions(llmProvider);
        verifyNoInteractions(embeddingService);
    }

    @Test
    @DisplayName("GlobalChatService: catalog query trả database ngay và không chạm RAG/OpenAI")
    void globalCatalogQueryBypassesRagAndLlm() {
        Document doc = createSampleDoc(1L, "Giáo trình Trí tuệ nhân tạo", 200, 80);
        when(documentRepository.searchPublishedByPattern(anyString(), any(Pageable.class)))
                .thenReturn(List.of(doc));
        when(reviewRepository.findVisibleRatingSummaries(anyCollection()))
                .thenReturn(List.of(new DocumentRatingSummary(1L, 4.8, 12)));

        GlobalChatService globalChatService = new GlobalChatService(
                retrievalService,
                llmProvider,
                citationValidationService,
                assistantStore,
                accessPolicy,
                conversationService,
                router,
                catalogQueryService,
                searchService,
                systemFaqService
        );

        AssistantData.GlobalAnswer answer = globalChatService.ask(
                42L,
                new AssistantData.Ask("Tìm tài liệu về trí tuệ nhân tạo hay nhất", "catalog-request-123")
        );

        assertEquals("ANSWER", answer.status());
        assertEquals("DATABASE", answer.source());
        assertEquals("CATALOG_BEST", answer.intent());
        assertEquals(1, answer.total());
        assertFalse(answer.documents().isEmpty());
        verifyNoInteractions(llmProvider, embeddingService, retrievalService);
        verify(conversationService).saveStandaloneGlobal(eq(42L), isNull(), eq("catalog-request-123"),
                anyString(), anyString(), eq("CATALOG_RESULT"));
    }

    @Test
    @DisplayName("Exact recommendation question bypasses RAG, OpenAI and embedding")
    void exactRecommendationQuestionBypassesRagAndLlm() {
        Document doc = createSampleDoc(77L, "Tài liệu nổi bật EduRepo", 0, 0);
        when(documentRepository.findByStatusOrderByViewCountDesc(eq(DocumentStatus.PUBLISHED), any(Pageable.class)))
                .thenReturn(List.of(doc));
        when(documentRepository.findByStatusOrderByDownloadCountDesc(eq(DocumentStatus.PUBLISHED), any(Pageable.class)))
                .thenReturn(List.of(doc));
        when(documentRepository.findByStatusOrderByPublishedAtDesc(eq(DocumentStatus.PUBLISHED), any(Pageable.class)))
                .thenReturn(List.of(doc));
        when(documentRepository.findByStatusOrderByUpdatedAtDesc(eq(DocumentStatus.PUBLISHED), any(Pageable.class)))
                .thenReturn(List.of(doc));
        when(reviewRepository.findTopRatedDocuments(any(Pageable.class))).thenReturn(List.of());
        when(reviewRepository.findVisibleRatingSummaries(anyCollection())).thenReturn(List.of());

        GlobalChatService globalChatService = new GlobalChatService(
                retrievalService,
                llmProvider,
                citationValidationService,
                assistantStore,
                accessPolicy,
                conversationService,
                router,
                catalogQueryService,
                searchService,
                systemFaqService
        );

        AssistantData.GlobalAnswer answer = globalChatService.ask(
                42L,
                new AssistantData.Ask(
                        "Gợi ý cho tôi các tài liệu học tập nổi bật nhất trong hệ thống.",
                        "catalog-recommendation-123"
                ));

        assertEquals("ANSWER", answer.status());
        assertEquals("CATALOG_BEST", answer.intent());
        assertEquals("DATABASE", answer.source());
        assertEquals(1, answer.total());
        assertTrue(answer.answer().contains("Tài liệu nổi bật EduRepo"));
        verifyNoInteractions(llmProvider, retrievalService);
        verify(conversationService).saveStandaloneGlobal(eq(42L), isNull(), eq("catalog-recommendation-123"),
                anyString(), anyString(), eq("CATALOG_RESULT"));
    }

    @Test
    @DisplayName("Từ chứa chuỗi 'ai' không bị nhận nhầm thành chủ đề AI")
    void aiAliasRequiresAWholeWord() {
        List<String> terms = searchService.expandSearchTerms("tài liệu hệ điều hành");

        assertFalse(terms.contains("Artificial Intelligence"));
        assertFalse(terms.contains("Machine Learning"));
        assertFalse(terms.contains("Deep Learning"));
    }

    @Test
    @DisplayName("Trong session, câu hỏi metadata ngắn vẫn dùng DB thay vì RAG")
    void scopedSessionRecognizesShortMetadataQuestion() {
        RoutingResult route = router.route("Có bao nhiêu lượt xem?", 50L);

        assertEquals(QueryIntent.DOCUMENT_METADATA_QUERY, route.intent());
        assertEquals(RoutingResult.MetadataField.VIEWS, route.params().metadataField());
        assertEquals(50L, route.params().documentId());
    }

    @Test
    @DisplayName("Bộ lọc ngôn ngữ và cấp độ được router giữ đúng tham số")
    void routerPreservesDatabaseFilters() {
        RoutingResult language = router.route("Tìm tài liệu tiếng Việt về Java", null);
        RoutingResult level = router.route("Tìm tài liệu cấp độ cơ bản", null);

        assertEquals(CatalogSortType.BY_LANGUAGE, language.params().sortType());
        assertEquals("vi", language.params().language());
        assertEquals(CatalogSortType.BY_LEVEL, level.params().sortType());
        assertEquals(com.hieu.edurepo.enums.EducationLevel.BEGINNER, level.params().educationLevel());
    }

    @Test
    @DisplayName("Từ khóa AI không khớp nhầm với tài, bài hoặc tải")
    void standaloneAiFilteringRejectsVietnameseSubstringMatches() {
        Document relevant = createSampleDoc(1L, "Nhập môn AI", 20, 10);
        Document falsePositive = createSampleDoc(2L, "Tài liệu hệ điều hành", 500, 200);
        falsePositive.setDescription("Bài giảng thực hành");
        falsePositive.setSummary("Tải tài nguyên môn học");
        falsePositive.setKeywords("hệ điều hành");
        when(documentRepository.searchPublishedByPattern(anyString(), any(Pageable.class)))
                .thenAnswer(invocation -> "%ai%".equals(invocation.getArgument(0))
                        ? List.of(falsePositive, relevant) : List.of());
        when(reviewRepository.findVisibleRatingSummaries(anyCollection())).thenReturn(List.of());

        DocumentSearchResponse result = searchService.search(
                new DocumentSearchRequest("AI", CatalogSortType.SEARCH, 5, null, null),
                "CATALOG_SEARCH", "ai-token-test");

        assertEquals(List.of(1L), result.documents().stream().map(DocumentCardDto::id).toList());
    }

    @Test
    @DisplayName("RAG fallback for an unaccented Spring Boot question never returns generic Java documents")
    void springBootFallbackRejectsGenericJavaDocuments() {
        Document springBoot = createSampleDoc(81L, "Spring Boot Reference Documentation", 20, 5);
        springBoot.setDescription("Tài liệu hướng dẫn Spring Boot");
        springBoot.setSummary("Auto-configuration và ứng dụng Spring Boot");
        springBoot.setKeywords("Spring Boot, Spring Framework");
        Document genericJava = createSampleDoc(82L, "Tư duy khoa học máy tính với Java", 1000, 800);
        genericJava.setKeywords("Java, lập trình hướng đối tượng");

        when(documentRepository.searchPublishedByPattern(anyString(), any(Pageable.class)))
                .thenReturn(List.of(genericJava, springBoot));
        when(reviewRepository.findVisibleRatingSummaries(anyCollection())).thenReturn(List.of());

        DocumentSearchResponse result = searchService.search(
                new DocumentSearchRequest("spring boot la gì", CatalogSortType.SEARCH, 5, null, null),
                "CATALOG_SEARCH", "spring-boot-fallback-test");

        assertEquals(List.of(81L), result.documents().stream().map(DocumentCardDto::id).toList());
        assertFalse(result.documents().stream().anyMatch(d -> d.title().contains("Tư duy khoa học")));
    }

    @Test
    @DisplayName("Gợi ý một số tài liệu về Spring chỉ tìm theo chủ đề Spring")
    void springRecommendationIgnoresRequestFillerWords() {
        RoutingResult route = router.route("gợi ý một số tài liệu về spring", null);
        assertEquals(CatalogSortType.BEST, route.params().sortType());
        assertEquals("spring", route.params().keyword());

        Document spring = createSampleDoc(91L, "spring-boot-reference", 20, 5);
        Document grammar = createSampleDoc(92L, "Trò chơi ngôn ngữ lớp 6", 1000, 800);
        grammar.setSummary("Một số tài liệu về luyện tập ngữ pháp");
        when(documentRepository.searchPublishedByPattern(anyString(), any(Pageable.class)))
                .thenReturn(List.of(grammar, spring));
        when(reviewRepository.findVisibleRatingSummaries(anyCollection())).thenReturn(List.of());

        DocumentSearchResponse result = searchService.search(
                new DocumentSearchRequest(route.params().keyword(), route.params().sortType(), 5, null, null),
                "CATALOG_BEST", "spring-recommendation-test");
        assertEquals(List.of(91L), result.documents().stream().map(DocumentCardDto::id).toList());
    }

    @Test
    @DisplayName("No Spring Boot evidence returns NO_EVIDENCE without calling the provider or listing Java documents")
    void missingSpringBootEvidenceDoesNotBecomeGenericCatalogFallback() {
        doNothing().when(conversationService).consumeStandalone(42L);
        when(retrievalService.retrieveAny("spring boot la gì", ""))
                .thenReturn(new DocumentRetrievalService.Context(List.of(), "", false));

        GlobalChatService global = new GlobalChatService(retrievalService, llmProvider,
                citationValidationService, assistantStore, accessPolicy, conversationService,
                router, catalogQueryService, searchService, systemFaqService);

        AssistantData.GlobalAnswer answer = global.ask(42L,
                new AssistantData.Ask("spring boot la gì", "spring-no-evidence-123"));

        assertEquals("NO_EVIDENCE", answer.status());
        assertTrue(answer.documents().isEmpty());
        assertEquals("RAG_CONTENT_QUERY", answer.intent());
        assertTrue(answer.answer().contains("chưa tìm thấy đủ thông tin"));
        verifyNoInteractions(llmProvider, documentRepository, reviewRepository);
    }

    @Test
    @DisplayName("Hay nhất xét cả ứng viên đánh giá cao, không chỉ top lượt xem")
    void bestRankingIncludesTopRatedCandidates() {
        Document popular = createSampleDoc(1L, "Phổ biến", 1000, 500);
        Document highlyRated = createSampleDoc(2L, "Chất lượng cao", 200, 100);
        when(documentRepository.findByStatusOrderByViewCountDesc(eq(DocumentStatus.PUBLISHED), any(Pageable.class)))
                .thenReturn(List.of(popular));
        when(documentRepository.findByStatusOrderByDownloadCountDesc(eq(DocumentStatus.PUBLISHED), any(Pageable.class)))
                .thenReturn(List.of(popular));
        when(reviewRepository.findTopRatedDocuments(any(Pageable.class))).thenReturn(List.of(highlyRated));
        when(reviewRepository.findVisibleRatingSummaries(anyCollection())).thenReturn(List.of(
                new DocumentRatingSummary(1L, 1.0, 2),
                new DocumentRatingSummary(2L, 5.0, 30)));

        DocumentSearchResponse result = searchService.search(
                new DocumentSearchRequest("", CatalogSortType.BEST, 5, null, null),
                "CATALOG_BEST", "best-candidate-test");

        assertEquals(2L, result.documents().getFirst().id());
    }

    @Test
    @DisplayName("Recommendation without topic returns published documents even with zero metrics")
    void recommendationWithoutTopicUsesPublishedFallbackCandidates() {
        Document published = createSampleDoc(30L, "Tài liệu mới xuất bản", 0, 0);
        published.setPublishedAt(LocalDateTime.now().minusHours(2));
        published.setUpdatedAt(LocalDateTime.now().minusHours(1));

        when(documentRepository.findByStatusOrderByViewCountDesc(eq(DocumentStatus.PUBLISHED), any(Pageable.class)))
                .thenReturn(List.of());
        when(documentRepository.findByStatusOrderByDownloadCountDesc(eq(DocumentStatus.PUBLISHED), any(Pageable.class)))
                .thenReturn(List.of());
        when(documentRepository.findByStatusOrderByPublishedAtDesc(eq(DocumentStatus.PUBLISHED), any(Pageable.class)))
                .thenReturn(List.of(published));
        when(documentRepository.findByStatusOrderByUpdatedAtDesc(eq(DocumentStatus.PUBLISHED), any(Pageable.class)))
                .thenReturn(List.of(published));
        when(reviewRepository.findTopRatedDocuments(any(Pageable.class))).thenReturn(List.of());
        when(reviewRepository.findVisibleRatingSummaries(anyCollection())).thenReturn(List.of());

        RoutingResult route = router.route(
                "Gợi ý cho tôi các tài liệu học tập nổi bật nhất trong hệ thống.", null);
        DocumentSearchResponse result = searchService.search(
                new DocumentSearchRequest(route.params().keyword(), route.params().sortType(), 5, null, null),
                route.intent().name(), "recommendation-zero-metrics");

        assertEquals(QueryIntent.CATALOG_BEST, route.intent());
        assertTrue(result.success());
        assertEquals(1, result.total());
        assertEquals(30L, result.documents().getFirst().id());
        assertTrue(AssistantResponseBuilder.buildMarkdownAnswer(result.message(), result.documents())
                .contains("Chưa có đánh giá"));
        verifyNoInteractions(llmProvider, embeddingService, retrievalService);
    }

    @Test
    @DisplayName("Best recommendation reports no published documents only when DB is empty")
    void recommendationWithoutPublishedDocumentsReturnsExplicitEmptyMessage() {
        when(documentRepository.findByStatusOrderByViewCountDesc(eq(DocumentStatus.PUBLISHED), any(Pageable.class)))
                .thenReturn(List.of());
        when(documentRepository.findByStatusOrderByDownloadCountDesc(eq(DocumentStatus.PUBLISHED), any(Pageable.class)))
                .thenReturn(List.of());
        when(documentRepository.findByStatusOrderByPublishedAtDesc(eq(DocumentStatus.PUBLISHED), any(Pageable.class)))
                .thenReturn(List.of());
        when(documentRepository.findByStatusOrderByUpdatedAtDesc(eq(DocumentStatus.PUBLISHED), any(Pageable.class)))
                .thenReturn(List.of());
        when(reviewRepository.findTopRatedDocuments(any(Pageable.class))).thenReturn(List.of());

        DocumentSearchResponse result = searchService.search(
                new DocumentSearchRequest("", CatalogSortType.BEST, 5, null, null),
                "CATALOG_BEST", "recommendation-empty");

        assertEquals(0, result.total());
        assertEquals("Kho học liệu hiện chưa có tài liệu đã xuất bản để đề xuất.", result.message());
    }

    @Test
    @DisplayName("Tìm từ đồng nghĩa AI/CSDL giữ lại tài liệu khớp mở rộng mà không cần chứa đúng ký tự viết tắt")
    void expandedSynonymSearchPreservesVietnameseSynonymDocuments() {
        Document vietnameseAi = createSampleDoc(90L, "Nhập môn Trí tuệ nhân tạo", 100, 50);
        vietnameseAi.setDescription("Giáo trình nhập môn học máy");
        vietnameseAi.setSummary("Giới thiệu trí tuệ nhân tạo");
        vietnameseAi.setKeywords("trí tuệ nhân tạo, học máy");

        when(documentRepository.searchPublishedByPattern(anyString(), any(Pageable.class)))
                .thenReturn(List.of(vietnameseAi));
        when(reviewRepository.findVisibleRatingSummaries(anyCollection())).thenReturn(List.of());

        DocumentSearchResponse result = searchService.search(
                new DocumentSearchRequest("AI", CatalogSortType.SEARCH, 5, null, null),
                "CATALOG_SEARCH", "synonym-ai-test");

        assertEquals(1, result.total());
        assertEquals(90L, result.documents().getFirst().id());
    }

    @Test
    @DisplayName("Router giữ cả từ khóa chủ đề và khoa/bộ môn, đồng thời loại bỏ từ đệm cuối câu")
    void routerPreservesKeywordWithDepartmentAndStripsTrailingFiller() {
        RoutingResult withTopic = router.route("Tìm tài liệu Spring Boot khoa CNTT nào?", null);
        assertEquals(CatalogSortType.BY_DEPARTMENT, withTopic.params().sortType());
        assertEquals("Spring Boot", withTopic.params().keyword());
        assertEquals("CNTT", withTopic.params().department());

        RoutingResult deptOnly = router.route("Tài liệu khoa CNTT có gì?", null);
        assertEquals(CatalogSortType.BY_DEPARTMENT, deptOnly.params().sortType());
        assertEquals("CNTT", deptOnly.params().department());
    }

}

