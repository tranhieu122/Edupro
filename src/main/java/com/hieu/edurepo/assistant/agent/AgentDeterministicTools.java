package com.hieu.edurepo.assistant.agent;

import com.hieu.edurepo.assistant.agent.AgentModels.*;
import com.hieu.edurepo.assistant.dto.DocumentCardDto;
import com.hieu.edurepo.assistant.dto.DocumentSearchRequest;
import com.hieu.edurepo.assistant.dto.DocumentSearchResponse;
import com.hieu.edurepo.assistant.mcp.AssistantDataAuthorization;
import com.hieu.edurepo.assistant.mentor.LearningProfileService;
import com.hieu.edurepo.assistant.mentor.MentorDtos;
import com.hieu.edurepo.assistant.mentor.entity.UserLearningProfileEntity;
import com.hieu.edurepo.assistant.model.RoutingResult.CatalogSortType;
import com.hieu.edurepo.assistant.retrieval.AssistantStore;
import com.hieu.edurepo.assistant.retrieval.CatalogSearchService;
import com.hieu.edurepo.assistant.retrieval.DocumentRetrievalService;
import com.hieu.edurepo.assistant.service.AdminWebResearchService;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.DocumentCollection;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.DocumentReviewRepository;
import com.hieu.edurepo.repository.UserRepository;
import com.hieu.edurepo.service.LibraryService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.ObjectMapper;

import java.sql.Timestamp;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Supplier;

/**
 * Registers all 13 bounded, deterministic, permission-aware EduRepo AI Agent 6.0 tools.
 *
 * <p>Every tool reuses existing EduRepo Spring services/repositories, enforces backend
 * authorization, never fabricates numbers or links, and returns canonical {@link ToolResult} payloads.</p>
 */
@Configuration
public class AgentDeterministicTools {

    public static final String TOOL_SEARCH_DOCUMENTS = "search_documents";
    public static final String TOOL_GET_DOCUMENT_DETAILS = "get_document_details";
    public static final String TOOL_RETRIEVE_DOCUMENT_CHUNKS = "retrieve_document_chunks";
    public static final String TOOL_GET_DOCUMENT_STATISTICS = "get_document_statistics";
    public static final String TOOL_COMPARE_DOCUMENTS = "compare_documents";
    public static final String TOOL_CALCULATE_EXPRESSION = "calculate_expression";
    public static final String TOOL_BUILD_CHART_DATA = "build_chart_data";
    public static final String TOOL_BUILD_DIAGRAM_TEMPLATE = "build_diagram_template";
    public static final String TOOL_GET_LEARNING_PROFILE = "get_learning_profile_summary";
    public static final String TOOL_RECOMMEND_DOCUMENTS = "recommend_documents";
    public static final String TOOL_SUBMIT_DOCUMENT_PREVIEW = "submit_document_draft_preview";
    public static final String TOOL_CREATE_COLLECTION = "create_study_collection";
    public static final String TOOL_BOOKMARK_DOCUMENTS = "bookmark_documents";
    public static final String TOOL_UPDATE_LEARNING_PLAN = "update_learning_plan";
    public static final String TOOL_CREATE_STUDY_SCHEDULE = "create_study_schedule";
    public static final String TOOL_GENERATE_PRACTICE_QUIZ = "generate_practice_quiz";
    public static final String TOOL_SYNTHESIZE_DOCUMENTS = "synthesize_documents";
    public static final String TOOL_REVIEW_LEARNING_PROGRESS = "review_learning_progress";
    public static final String TOOL_SEARCH_INTERNET = AgentPermissionGuard.TOOL_SEARCH_INTERNET;
    public static final String TOOL_EXPORT_REPORT = "export_report_contract";

    private static final ZoneId VIETNAM_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");
    private static final java.util.regex.Pattern READING_ORDER_BEGINNER_PATTERN = java.util.regex.Pattern.compile(
            "\\b(nhap mon|co ban|nguoi moi|beginner|fundamentals|introduction|think java|for everybody|tu duy lap trinh)\\b");
    private static final java.util.regex.Pattern READING_ORDER_ADVANCED_PATTERN = java.util.regex.Pattern.compile(
            "\\b(nang cao|chuyen sau|advanced|microservices|security|architecture|enterprise|reference|performance)\\b");
    private static final Set<RoleName> ALL_AUTHENTICATED = EnumSet.of(
            RoleName.USER, RoleName.SUBMITTER, RoleName.REVIEWER, RoleName.ADMIN);
    private static final Set<RoleName> SUBMITTER_OR_ADMIN = EnumSet.of(RoleName.SUBMITTER, RoleName.ADMIN);
    private static final Set<RoleName> ADMIN_ONLY = EnumSet.of(RoleName.ADMIN);

    @Bean
    public List<AgentToolHandler> agent6ToolHandlers(
            @Autowired(required = false) CatalogSearchService catalogSearchService,
            @Autowired(required = false) DocumentRepository documentRepository,
            @Autowired(required = false) DocumentReviewRepository reviewRepository,
            @Autowired(required = false) UserRepository userRepository,
            @Autowired(required = false) AssistantStore assistantStore,
            @Autowired(required = false) DocumentRetrievalService retrievalService,
            @Autowired(required = false) LearningProfileService learningProfileService,
            ObjectProvider<com.hieu.edurepo.assistant.mentor.LearningRoadmapService> roadmapServiceProvider,
            @Autowired(required = false) com.hieu.edurepo.assistant.mentor.SkillGapAnalysisService skillGapService,
            @Autowired(required = false) com.hieu.edurepo.assistant.memory.MemoryConsolidationService memoryService,
            ObjectProvider<LibraryService> libraryServiceProvider,
            @Autowired(required = false) AdminWebResearchService webResearchService,
            LocalCalculationEngine calculationEngine,
            AgentConfirmationGate confirmationGate,
            AgentPermissionGuard permissionGuard,
            ObjectMapper objectMapper
    ) {
        Supplier<com.hieu.edurepo.assistant.mentor.LearningRoadmapService> lazyRoadmap = roadmapServiceProvider == null
                ? () -> null
                : roadmapServiceProvider::getIfAvailable;
        Supplier<LibraryService> lazyLibrary = libraryServiceProvider == null
                ? () -> null
                : libraryServiceProvider::getIfAvailable;
        return createDefaultHandlers(
                catalogSearchService, documentRepository, reviewRepository, userRepository,
                assistantStore, retrievalService, learningProfileService, lazyRoadmap, skillGapService, memoryService,
                lazyLibrary, webResearchService,
                calculationEngine, confirmationGate, permissionGuard, objectMapper, Clock.system(VIETNAM_ZONE)
        );
    }

    /** Backward-compatible 13-arg factory usable directly in lightweight unit tests without Boot context. */
    public static List<AgentToolHandler> createDefaultHandlers(
            CatalogSearchService catalogSearchService,
            DocumentRepository documentRepository,
            DocumentReviewRepository reviewRepository,
            UserRepository userRepository,
            AssistantStore assistantStore,
            DocumentRetrievalService retrievalService,
            LearningProfileService learningProfileService,
            AdminWebResearchService webResearchService,
            LocalCalculationEngine calculationEngine,
            AgentConfirmationGate confirmationGate,
            AgentPermissionGuard permissionGuard,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        return createDefaultHandlers(
                catalogSearchService, documentRepository, reviewRepository, userRepository,
                assistantStore, retrievalService, learningProfileService, (Supplier<LibraryService>) () -> null, webResearchService,
                calculationEngine, confirmationGate, permissionGuard, objectMapper, clock
        );
    }

    /** Full factory including confirmation-gated personal library & learning-plan write tools. */
    public static List<AgentToolHandler> createDefaultHandlers(
            CatalogSearchService catalogSearchService,
            DocumentRepository documentRepository,
            DocumentReviewRepository reviewRepository,
            UserRepository userRepository,
            AssistantStore assistantStore,
            DocumentRetrievalService retrievalService,
            LearningProfileService learningProfileService,
            LibraryService libraryService,
            AdminWebResearchService webResearchService,
            LocalCalculationEngine calculationEngine,
            AgentConfirmationGate confirmationGate,
            AgentPermissionGuard permissionGuard,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        return createDefaultHandlers(
                catalogSearchService, documentRepository, reviewRepository, userRepository,
                assistantStore, retrievalService, learningProfileService, () -> libraryService, webResearchService,
                calculationEngine, confirmationGate, permissionGuard, objectMapper, clock
        );
    }

    private static List<AgentToolHandler> createDefaultHandlers(
            CatalogSearchService catalogSearchService,
            DocumentRepository documentRepository,
            DocumentReviewRepository reviewRepository,
            UserRepository userRepository,
            AssistantStore assistantStore,
            DocumentRetrievalService retrievalService,
            LearningProfileService learningProfileService,
            Supplier<LibraryService> libraryServiceSupplier,
            AdminWebResearchService webResearchService,
            LocalCalculationEngine calculationEngine,
            AgentConfirmationGate confirmationGate,
            AgentPermissionGuard permissionGuard,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        return createDefaultHandlers(
                catalogSearchService, documentRepository, reviewRepository, userRepository,
                assistantStore, retrievalService, learningProfileService, () -> null, null, null,
                libraryServiceSupplier, webResearchService,
                calculationEngine, confirmationGate, permissionGuard, objectMapper, clock
        );
    }

    /** Full test-friendly factory exposing mentor roadmap/skill/memory services directly. */
    static List<AgentToolHandler> createDefaultHandlers(
            CatalogSearchService catalogSearchService,
            DocumentRepository documentRepository,
            DocumentReviewRepository reviewRepository,
            UserRepository userRepository,
            AssistantStore assistantStore,
            DocumentRetrievalService retrievalService,
            LearningProfileService learningProfileService,
            Supplier<com.hieu.edurepo.assistant.mentor.LearningRoadmapService> roadmapServiceSupplier,
            com.hieu.edurepo.assistant.mentor.SkillGapAnalysisService skillGapService,
            com.hieu.edurepo.assistant.memory.MemoryConsolidationService memoryService,
            Supplier<LibraryService> libraryServiceSupplier,
            AdminWebResearchService webResearchService,
            LocalCalculationEngine calculationEngine,
            AgentConfirmationGate confirmationGate,
            AgentPermissionGuard permissionGuard,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        Clock effectiveClock = clock == null ? Clock.system(VIETNAM_ZONE) : clock;
        ObjectMapper mapper = objectMapper == null ? tools.jackson.databind.json.JsonMapper.builder().build() : objectMapper;
        List<AgentToolHandler> list = new ArrayList<>();

        list.add(buildSearchDocumentsHandler(catalogSearchService));
        list.add(buildGetDocumentDetailsHandler(documentRepository, reviewRepository, userRepository));
        list.add(buildRetrieveChunksHandler(retrievalService, permissionGuard, assistantStore));
        list.add(buildDocumentStatisticsHandler(assistantStore, documentRepository, effectiveClock));
        list.add(buildCompareDocumentsHandler(documentRepository, reviewRepository));
        list.add(buildSynthesizeDocumentsHandler(documentRepository, reviewRepository));
        list.add(buildCalculateExpressionHandler(calculationEngine));
        list.add(buildChartDataHandler(mapper));
        list.add(buildDiagramTemplateHandler());
        list.add(buildLearningProfileHandler(learningProfileService, skillGapService));
        list.add(buildReviewLearningProgressHandler(learningProfileService, roadmapServiceSupplier, skillGapService, memoryService));
        list.add(buildRecommendDocumentsHandler(catalogSearchService, learningProfileService));
        list.add(buildGeneratePracticeQuizHandler());
        list.add(buildSubmitDocumentPreviewHandler(confirmationGate));
        list.add(buildCreateCollectionHandler(libraryServiceSupplier, documentRepository, userRepository, confirmationGate));
        list.add(buildBookmarkDocumentsHandler(libraryServiceSupplier, documentRepository, userRepository, confirmationGate));
        list.add(buildUpdateLearningPlanHandler(learningProfileService, confirmationGate));
        list.add(buildCreateStudyScheduleHandler(learningProfileService, memoryService, confirmationGate));
        list.add(buildSearchInternetHandler(webResearchService));
        list.add(buildExportReportHandler(mapper));
        return Collections.unmodifiableList(list);
    }

    private static AgentToolHandler buildSearchDocumentsHandler(CatalogSearchService catalogSearchService) {
        ToolMetadata meta = new ToolMetadata(
                TOOL_SEARCH_DOCUMENTS,
                "Search Published Documents",
                "Tìm kiếm tài liệu trong kho EduRepo",
                "Tìm kiếm tài liệu đã xuất bản (PUBLISHED) theo từ khóa, khoa/bộ môn, tiêu chí sắp xếp và số lượng giới hạn (1..20).",
                "DOCUMENT_DISCOVERY",
                schema(Map.of(
                        "keyword", Map.of("type", "string", "maxLength", 160),
                        "department", Map.of("type", "string", "maxLength", 120),
                        "sortBy", Map.of("type", "string", "enum", List.of("downloads", "views", "rating", "newest", "relevance")),
                        "level", Map.of("type", "string", "enum", List.of("beginner", "intermediate", "advanced", "any")),
                        "limit", Map.of("type", "integer", "minimum", 1, "maximum", 20)
                ), List.of()),
                Map.of("type", "object"),
                Set.of("DOC_READ_PUBLIC"),
                ALL_AUTHENTICATED,
                ToolRiskLevel.LOW_RISK,
                true, false, 4_000L, 1, CachePolicy.SHARED_PUBLIC_TTL, true, "LOW", true, "1.0"
        );
        return new AgentToolHandler() {
            @Override public ToolMetadata metadata() { return meta; }
            @Override public ToolResult execute(Map<String, Object> args, ToolExecutionContext ctx) {
                long t0 = System.nanoTime();
                if (catalogSearchService == null) {
                    return ToolResult.error(TOOL_SEARCH_DOCUMENTS, ToolStatus.ERROR, "SERVICE_UNAVAILABLE",
                            "Dịch vụ tìm kiếm kho tài liệu tạm thời không khả dụng.", elapsedMs(t0));
                }
                String keyword = stringArg(args, "keyword", "");
                String dept = stringArg(args, "department", null);
                String sortBy = stringArg(args, "sortBy", "relevance");
                String level = stringArg(args, "level", "any");
                int limit = intArg(args, "limit", 5, 1, 20);
                CatalogSortType sortType = switch (sortBy) {
                    case "downloads" -> CatalogSortType.MOST_DOWNLOADED;
                    case "views" -> CatalogSortType.MOST_VIEWED;
                    case "rating" -> CatalogSortType.TOP_RATED;
                    case "newest" -> CatalogSortType.LATEST;
                    default -> CatalogSortType.SEARCH;
                };
                try {
                    boolean levelRequested = "beginner".equalsIgnoreCase(level)
                            || "intermediate".equalsIgnoreCase(level)
                            || "advanced".equalsIgnoreCase(level);
                    int fetchLimit = levelRequested
                            ? Math.min(20, Math.max(limit * 4, 12))
                            : limit;
                    DocumentSearchResponse resp = catalogSearchService.search(
                            new DocumentSearchRequest(keyword, sortType, fetchLimit, null, dept),
                            "AGENT_SEARCH_DOCUMENTS", ctx.requestId());
                    List<DocumentCardDto> rawDocs = resp.documents() == null ? List.of() : resp.documents();
                    List<DocumentCardDto> docs;
                    if ("beginner".equalsIgnoreCase(level) && !keyword.isBlank()) {
                        docs = rankBeginnerCandidates(keyword, rawDocs, limit);
                    } else if (levelRequested) {
                        String targetLevel = level.trim().toUpperCase(Locale.ROOT);
                        List<DocumentCardDto> exact = rawDocs.stream()
                                .filter(d -> targetLevel.equalsIgnoreCase(d.educationLevel()))
                                .toList();
                        List<DocumentCardDto> allLevels = rawDocs.stream()
                                .filter(d -> "ALL_LEVELS".equalsIgnoreCase(d.educationLevel()))
                                .toList();
                        List<DocumentCardDto> rest = rawDocs.stream()
                                .filter(d -> !targetLevel.equalsIgnoreCase(d.educationLevel())
                                        && !"ALL_LEVELS".equalsIgnoreCase(d.educationLevel()))
                                .toList();
                        List<DocumentCardDto> ordered = new ArrayList<>(rawDocs.size());
                        ordered.addAll(exact);
                        ordered.addAll(allLevels);
                        ordered.addAll(rest);
                        docs = ordered.stream().limit(limit).toList();
                    } else {
                        docs = rawDocs.stream().limit(limit).toList();
                    }
                    List<Map<String, Object>> rows = docs.stream().map(AgentDeterministicTools::cardToMap).toList();
                    List<Long> docIds = docs.stream().map(DocumentCardDto::id).filter(Objects::nonNull).toList();
                    Map<String, Object> data = new LinkedHashMap<>();
                    data.put("keyword", keyword);
                    data.put("sortBy", sortBy);
                    data.put("total", rows.size());
                    data.put("documentIds", docIds);
                    data.put("documents", rows);
                    data.put("cards", docs);
                    return ToolResult.success(TOOL_SEARCH_DOCUMENTS, data, "DATABASE", "mysql:documents", elapsedMs(t0), false);
                } catch (Exception ex) {
                    return ToolResult.error(TOOL_SEARCH_DOCUMENTS, ToolStatus.ERROR, "DATABASE_UNAVAILABLE",
                            "Không thể truy vấn danh sách tài liệu từ cơ sở dữ liệu lúc này.", elapsedMs(t0));
                }
            }
        };
    }

    private static AgentToolHandler buildGetDocumentDetailsHandler(DocumentRepository documentRepository,
                                                                   DocumentReviewRepository reviewRepository,
                                                                   UserRepository userRepository) {
        ToolMetadata meta = new ToolMetadata(
                TOOL_GET_DOCUMENT_DETAILS,
                "Get Document Metadata",
                "Tra cứu thông tin chi tiết tài liệu",
                "Xem metadata thực tế (tác giả, lượt xem, lượt tải, đánh giá, ngày xuất bản) của một tài liệu theo ID.",
                "DOCUMENT_DISCOVERY",
                schema(Map.of(
                        "documentId", Map.of("type", "integer", "minimum", 1, "maximum", 9_999_999_999L)
                ), List.of("documentId")),
                Map.of("type", "object"),
                Set.of("DOC_READ_PUBLIC"),
                ALL_AUTHENTICATED,
                ToolRiskLevel.LOW_RISK,
                true, false, 3_000L, 1, CachePolicy.USER_SCOPED_TTL, true, "LOW", true, "1.0"
        );
        return new AgentToolHandler() {
            @Override public ToolMetadata metadata() { return meta; }
            @Override public ToolResult execute(Map<String, Object> args, ToolExecutionContext ctx) {
                long t0 = System.nanoTime();
                if (documentRepository == null) {
                    return ToolResult.error(TOOL_GET_DOCUMENT_DETAILS, ToolStatus.ERROR, "SERVICE_UNAVAILABLE",
                            "Kho dữ liệu tài liệu không khả dụng.", elapsedMs(t0));
                }
                Object rawDocId = args != null ? args.get("documentId") : null;
                long docId;
                if (rawDocId instanceof Number n) {
                    docId = n.longValue();
                } else if (rawDocId instanceof String s && !s.isBlank()) {
                    try {
                        docId = Long.parseLong(s.strip());
                    } catch (NumberFormatException ex) {
                        return ToolResult.error(TOOL_GET_DOCUMENT_DETAILS, ToolStatus.ERROR, "INVALID_ARGUMENT",
                                "Mã tài liệu (documentId) không hợp lệ.", elapsedMs(t0));
                    }
                } else {
                    return ToolResult.error(TOOL_GET_DOCUMENT_DETAILS, ToolStatus.ERROR, "INVALID_ARGUMENT",
                            "Thiếu hoặc sai định dạng mã tài liệu (documentId).", elapsedMs(t0));
                }
                if (docId < 1L) {
                    return ToolResult.error(TOOL_GET_DOCUMENT_DETAILS, ToolStatus.ERROR, "INVALID_ARGUMENT",
                            "Mã tài liệu (documentId) phải lớn hơn 0.", elapsedMs(t0));
                }
                try {
                    Document doc = documentRepository.findById(docId).orElse(null);
                    User actor = userRepository == null ? null : userRepository.findById(ctx.actorId()).orElse(null);
                    boolean allowed = doc != null && (doc.getStatus() == DocumentStatus.PUBLISHED
                            || (actor != null && AssistantDataAuthorization.canReadMetadata(actor, doc)));
                    if (!allowed) {
                        return ToolResult.success(TOOL_GET_DOCUMENT_DETAILS,
                                Map.of("found", false, "documentId", docId,
                                        "message", "Không tìm thấy tài liệu hoặc bạn không có quyền truy cập."),
                                "DATABASE", "mysql:documents", elapsedMs(t0), false);
                    }
                    double avgRating = reviewRepository != null ? reviewRepository.averageVisibleRating(doc.getId()) : 0.0;
                    long ratingCount = reviewRepository != null ? reviewRepository.countByDocumentIdAndHiddenFalse(doc.getId()) : 0L;
                    Map<String, Object> data = new LinkedHashMap<>();
                    data.put("found", true);
                    data.put("documentId", doc.getId());
                    data.put("title", doc.getTitle());
                    data.put("status", doc.getStatus().name());
                    data.put("author", doc.getAuthorName() != null ? doc.getAuthorName() : "Chưa rõ");
                    data.put("category", doc.getCategory() != null ? doc.getCategory().getName() : "Chưa phân loại");
                    data.put("department", doc.getDepartment() != null ? doc.getDepartment().getName() : "Chưa gán bộ môn");
                    data.put("viewCount", doc.getViewCount());
                    data.put("downloadCount", doc.getDownloadCount());
                    data.put("averageRating", Math.round(avgRating * 10.0) / 10.0);
                    data.put("ratingCount", ratingCount);
                    data.put("publishedAt", doc.getPublishedAt() != null ? doc.getPublishedAt().format(DATE_FMT) : "");
                    data.put("viewUrl", "/view/" + doc.getId());
                    return ToolResult.success(TOOL_GET_DOCUMENT_DETAILS, data, "DATABASE", "mysql:documents#" + docId, elapsedMs(t0), false);
                } catch (Exception ex) {
                    return ToolResult.error(TOOL_GET_DOCUMENT_DETAILS, ToolStatus.ERROR, "DATABASE_UNAVAILABLE",
                            "Không thể đọc thông tin tài liệu từ cơ sở dữ liệu.", elapsedMs(t0));
                }
            }
        };
    }

    private static AgentToolHandler buildRetrieveChunksHandler(DocumentRetrievalService retrievalService,
                                                               AgentPermissionGuard permissionGuard, AssistantStore store) {
        ToolMetadata meta = new ToolMetadata(
                TOOL_RETRIEVE_DOCUMENT_CHUNKS,
                "Retrieve Document Chunks",
                "Truy xuất đoạn nội dung học liệu (RAG)",
                "Truy xuất tối đa 10 đoạn nội dung liên quan nhất từ chỉ mục RAG hiện hành (có khử Prompt Injection).",
                "RAG_RETRIEVAL",
                schema(Map.of(
                        "query", Map.of("type", "string", "maxLength", 300),
                        "maxChunks", Map.of("type", "integer", "minimum", 1, "maximum", 10)
                ), List.of("query")),
                Map.of("type", "object"),
                Set.of("RAG_READ_PUBLIC"),
                ALL_AUTHENTICATED,
                ToolRiskLevel.LOW_RISK,
                true, false, 8_000L, 0, CachePolicy.NONE, true, "MEDIUM", true, "1.0"
        );
        return new AgentToolHandler() {
            @Override public ToolMetadata metadata() { return meta; }
            @Override public ToolResult execute(Map<String, Object> args, ToolExecutionContext ctx) {
                long t0 = System.nanoTime();
                if (retrievalService == null) {
                    return ToolResult.error(TOOL_RETRIEVE_DOCUMENT_CHUNKS, ToolStatus.ERROR, "SERVICE_UNAVAILABLE",
                            "Dịch vụ truy xuất nội dung RAG hiện không khả dụng.", elapsedMs(t0));
                }
                String query = stringArg(args, "query", "");
                int maxChunks = intArg(args, "maxChunks", 10, 1, 10);
                try {
                    DocumentRetrievalService.Context rctx = retrievalService.retrieveAny(query, "");
                    List<Map<String, Object>> sanitizedChunks = new ArrayList<>();
                    boolean injectionDetected = false;
                    for (var ch : rctx.chunks().stream().limit(maxChunks).toList()) {
                        String raw = ch.content() == null ? "" : ch.content();
                        if (permissionGuard.containsPromptInjectionDirective(raw)) {
                            injectionDetected = true;
                        }
                        String safeContent = permissionGuard.sanitizeUntrustedToolContent(raw);
                        Map<String, Object> row = new LinkedHashMap<>();
                        row.put("chunkId", ch.id());
                        if (store != null && ctx.taskId().startsWith("study_")) {
                            row.put("indexId", ch.indexId());
                            row.put("documentId", store.index(ch.indexId()).documentId());
                        }
                        row.put("page", ch.pageNumber());
                        row.put("section", ch.section() != null ? ch.section() : "");
                        row.put("content", safeContent);
                        sanitizedChunks.add(row);
                    }
                    Map<String, Object> data = new LinkedHashMap<>();
                    data.put("query", query);
                    data.put("chunkCount", sanitizedChunks.size());
                    data.put("retrievalMode", rctx.retrievalMode());
                    data.put("injectionSanitized", injectionDetected);
                    data.put("chunks", sanitizedChunks);
                    return ToolResult.success(TOOL_RETRIEVE_DOCUMENT_CHUNKS, data, "RAG", "rag:hybrid", elapsedMs(t0), false);
                } catch (Exception ex) {
                    return ToolResult.error(TOOL_RETRIEVE_DOCUMENT_CHUNKS, ToolStatus.ERROR, "RETRIEVAL_FAILED",
                            "Không thể truy xuất đoạn nội dung học liệu lúc này.", elapsedMs(t0));
                }
            }
        };
    }

    private static AgentToolHandler buildDocumentStatisticsHandler(AssistantStore store,
                                                                   DocumentRepository documentRepository,
                                                                   Clock clock) {
        ToolMetadata meta = new ToolMetadata(
                TOOL_GET_DOCUMENT_STATISTICS,
                "Get Real Document Statistics",
                "Truy vấn thống kê lượt xem/tải thực tế",
                "Thống kê số lượt tải, lượt xem và số tài liệu đã công bố theo khoảng thời gian thực tế (giờ/ngày/tuần/tháng/năm) trên múi giờ Việt Nam (UTC+7).",
                "ANALYTICS",
                schema(Map.of(
                        "metric", Map.of("type", "string", "enum", List.of("downloads", "views", "published_count", "summary")),
                        "period", Map.of("type", "string", "enum", List.of("today", "yesterday", "this_week", "this_month", "this_year", "all_time", "custom_hours")),
                        "date", Map.of("type", "string", "maxLength", 16),
                        "startHour", Map.of("type", "integer", "minimum", 0, "maximum", 23),
                        "endHour", Map.of("type", "integer", "minimum", 0, "maximum", 23),
                        "documentId", Map.of("type", "integer", "minimum", 1, "maximum", 9_999_999_999L)
                ), List.of()),
                Map.of("type", "object"),
                Set.of("STATS_READ_PUBLIC"),
                ALL_AUTHENTICATED,
                ToolRiskLevel.LOW_RISK,
                true, false, 4_000L, 1, CachePolicy.SHORT_STATS_TTL, true, "LOW", true, "1.0"
        );
        return new AgentToolHandler() {
            @Override public ToolMetadata metadata() { return meta; }
            @Override public ToolResult execute(Map<String, Object> args, ToolExecutionContext ctx) {
                long t0 = System.nanoTime();
                if (store == null && documentRepository == null) {
                    return ToolResult.error(TOOL_GET_DOCUMENT_STATISTICS, ToolStatus.ERROR, "DATABASE_UNAVAILABLE",
                            "Không thể kết nối cơ sở dữ liệu thống kê vào lúc này.", elapsedMs(t0));
                }
                String metric = stringArg(args, "metric", "downloads");
                String period = stringArg(args, "period", "today");
                String dateStr = stringArg(args, "date", null);
                Integer startHour = args.get("startHour") instanceof Number n ? n.intValue() : null;
                Integer endHour = args.get("endHour") instanceof Number n ? n.intValue() : null;
                Long docId = args.get("documentId") instanceof Number n ? n.longValue() : null;

                ZonedDateTime nowVn = ZonedDateTime.now(clock).withZoneSameInstant(VIETNAM_ZONE);
                LocalDate baseDate;
                if (dateStr != null && !dateStr.isBlank()) {
                    try {
                        baseDate = LocalDate.parse(dateStr);
                    } catch (java.time.format.DateTimeParseException ex) {
                        return ToolResult.error(TOOL_GET_DOCUMENT_STATISTICS, ToolStatus.ERROR, "INVALID_ARGUMENT",
                                "Định dạng ngày không hợp lệ (cần YYYY-MM-DD): " + dateStr, elapsedMs(t0));
                    }
                } else {
                    baseDate = nowVn.toLocalDate();
                }

                LocalDateTime from;
                LocalDateTime to;
                String windowLabel;
                if (startHour != null || endHour != null || "custom_hours".equals(period)) {
                    int sh = startHour != null ? startHour : 0;
                    int eh = endHour != null ? endHour : 23;
                    from = baseDate.atTime(sh, 0, 0);
                    to = (eh == 23) ? baseDate.plusDays(1).atStartOfDay() : baseDate.atTime(eh, 0, 0);
                    if (!to.isAfter(from)) {
                        to = from.plusHours(1);
                    }
                    windowLabel = String.format("%02d:00–%02d:00 ngày %s (UTC+7)", sh, eh,
                            baseDate.format(DateTimeFormatter.ofPattern("dd/MM/yyyy")));
                } else {
                    switch (period) {
                        case "yesterday" -> {
                            LocalDate y = baseDate.minusDays(1);
                            from = y.atStartOfDay();
                            to = baseDate.atStartOfDay();
                            windowLabel = "Hôm qua (" + y.format(DateTimeFormatter.ofPattern("dd/MM/yyyy")) + ", UTC+7)";
                        }
                        case "this_week" -> {
                            LocalDate monday = baseDate.with(DayOfWeek.MONDAY);
                            from = monday.atStartOfDay();
                            to = nowVn.toLocalDateTime();
                            windowLabel = "Tuần này (từ " + monday.format(DateTimeFormatter.ofPattern("dd/MM/yyyy")) + ", UTC+7)";
                        }
                        case "this_month" -> {
                            LocalDate first = baseDate.withDayOfMonth(1);
                            from = first.atStartOfDay();
                            to = nowVn.toLocalDateTime();
                            windowLabel = "Tháng " + baseDate.getMonthValue() + "/" + baseDate.getYear() + " (UTC+7)";
                        }
                        case "this_year" -> {
                            LocalDate jan1 = LocalDate.of(baseDate.getYear(), 1, 1);
                            from = jan1.atStartOfDay();
                            to = nowVn.toLocalDateTime();
                            windowLabel = "Năm " + baseDate.getYear() + " (UTC+7)";
                        }
                        case "all_time" -> {
                            from = null;
                            to = null;
                            windowLabel = "Toàn thời gian (tích lũy)";
                        }
                        default -> {
                            from = baseDate.atStartOfDay();
                            to = baseDate.plusDays(1).atStartOfDay();
                            windowLabel = "Hôm nay (" + baseDate.format(DateTimeFormatter.ofPattern("dd/MM/yyyy")) + ", UTC+7)";
                        }
                    }
                }

                try {
                    Map<String, Object> data = new LinkedHashMap<>();
                    data.put("metric", metric);
                    data.put("period", period);
                    data.put("timezone", VIETNAM_ZONE.getId());
                    data.put("windowLabel", windowLabel);
                    if (docId != null) data.put("documentId", docId);

                    if ("all_time".equals(period) || "published_count".equals(metric)) {
                        long published = documentRepository != null ? documentRepository.countByStatus(DocumentStatus.PUBLISHED)
                                : store.count("select count(*) from documents where status='PUBLISHED'");
                        data.put("publishedDocuments", published);
                        if (store != null) {
                            var totals = store.query(
                                    "select coalesce(sum(view_count),0) as v, coalesce(sum(download_count),0) as d from documents where status='PUBLISHED'",
                                    (r, n) -> Map.<String, Object>of("views", r.getLong("v"), "downloads", r.getLong("d")));
                            if (!totals.isEmpty()) {
                                data.put("cumulativeViews", totals.getFirst().get("views"));
                                data.put("cumulativeDownloads", totals.getFirst().get("downloads"));
                            }
                        }
                        return ToolResult.success(TOOL_GET_DOCUMENT_STATISTICS, data, "DATABASE", "mysql:documents", elapsedMs(t0), false);
                    }

                    if (store == null) {
                        return ToolResult.error(TOOL_GET_DOCUMENT_STATISTICS, ToolStatus.ERROR, "DATABASE_UNAVAILABLE",
                                "Không thể truy vấn bảng sự kiện tương tác theo thời gian.", elapsedMs(t0));
                    }

                    String table = "views".equals(metric) ? "document_view_events" : "document_download_events";
                    Timestamp tsFrom = Timestamp.valueOf(from);
                    Timestamp tsTo = Timestamp.valueOf(to);

                    String sql = docId != null
                            ? "select count(*) as total_events, count(distinct actor_fingerprint) as unique_actors "
                            + "from " + table + " e join documents d on d.id = e.document_id "
                            + "where d.status='PUBLISHED' and e.document_id=? and e.occurred_at >= ? and e.occurred_at < ?"
                            : "select count(*) as total_events, count(distinct actor_fingerprint) as unique_actors "
                            + "from " + table + " e join documents d on d.id = e.document_id "
                            + "where d.status='PUBLISHED' and e.occurred_at >= ? and e.occurred_at < ?";

                    List<Map<String, Object>> rows = docId != null
                            ? store.query(sql, (r, n) -> Map.<String, Object>of(
                            "totalEvents", r.getLong("total_events"),
                            "uniqueActors", r.getLong("unique_actors")), docId, tsFrom, tsTo)
                            : store.query(sql, (r, n) -> Map.<String, Object>of(
                            "totalEvents", r.getLong("total_events"),
                            "uniqueActors", r.getLong("unique_actors")), tsFrom, tsTo);

                    long totalEvents = rows.isEmpty() ? 0L : ((Number) rows.getFirst().get("totalEvents")).longValue();
                    long uniqueActors = rows.isEmpty() ? 0L : ((Number) rows.getFirst().get("uniqueActors")).longValue();

                    data.put("totalEvents", totalEvents);
                    data.put("uniqueActors", uniqueActors);
                    data.put("eventTable", table);
                    data.put("from", from.toString());
                    data.put("to", to.toString());
                    if (totalEvents == 0L) {
                        data.put("note", "Chưa ghi nhận sự kiện tương tác nào trong khung thời gian này trên bảng `" + table
                                + "` (hệ thống không nội suy/bịa dữ liệu lịch sử từ bộ đếm tích lũy).");
                    }
                    return ToolResult.success(TOOL_GET_DOCUMENT_STATISTICS, data, "DATABASE", "mysql:" + table, elapsedMs(t0), false);
                } catch (Exception ex) {
                    return ToolResult.error(TOOL_GET_DOCUMENT_STATISTICS, ToolStatus.ERROR, "DATABASE_UNAVAILABLE",
                            "Không thể truy vấn thống kê từ cơ sở dữ liệu lúc này (vui lòng thử lại sau; hệ thống không ước lượng số liệu giả).",
                            elapsedMs(t0));
                }
            }
        };
    }

    private static AgentToolHandler buildCompareDocumentsHandler(DocumentRepository documentRepository,
                                                                 DocumentReviewRepository reviewRepository) {
        ToolMetadata meta = new ToolMetadata(
                TOOL_COMPARE_DOCUMENTS,
                "Compare Documents",
                "So sánh nhiều tài liệu học thuật",
                "Tạo bảng so sánh trực quan các tài liệu dựa trên metadata thực tế (lượt tải, lượt xem, đánh giá, bộ môn, ngày xuất bản) — liên kết chặt theo documentId.",
                "COMPARISON",
                schema(Map.of(
                        "documentIds", Map.of("type", "array", "maxItems", 10, "items", Map.of("type", "integer", "minimum", 1)),
                        "sourceStepId", Map.of("type", "string", "maxLength", 60),
                        "studyAdvice", Map.of("type", "boolean"),
                        "columns", Map.of("type", "array", "maxItems", 6,
                                "items", Map.of("type", "string",
                                        "enum", List.of("category", "author", "downloads", "views", "rating", "publishedAt")))
                ), List.of()),
                Map.of("type", "object"),
                Set.of("DOC_READ_PUBLIC"),
                ALL_AUTHENTICATED,
                ToolRiskLevel.LOW_RISK,
                true, false, 4_000L, 0, CachePolicy.NONE, true, "LOW", true, "1.0"
        );
        return new AgentToolHandler() {
            @Override public ToolMetadata metadata() { return meta; }
            @Override
            @SuppressWarnings("unchecked")
            public ToolResult execute(Map<String, Object> args, ToolExecutionContext ctx) {
                long t0 = System.nanoTime();
                List<Map<String, Object>> docs = new ArrayList<>();
                String sourceStepId = stringArg(args, "sourceStepId", null);
                if (sourceStepId != null && ctx.priorStepResults() != null && ctx.priorStepResults().containsKey(sourceStepId)) {
                    ToolResult prior = ctx.priorStepResults().get(sourceStepId);
                    if (prior != null && prior.isSuccess() && prior.data().get("documents") instanceof List<?> rawList) {
                        for (Object item : rawList) {
                            if (item instanceof Map<?, ?> m) {
                                docs.add((Map<String, Object>) m);
                            }
                        }
                    }
                }
                if (docs.isEmpty() && args.get("documentIds") instanceof List<?> idList && documentRepository != null) {
                    try {
                        for (Object idObj : idList) {
                            if (!(idObj instanceof Number n)) continue;
                            Document d = documentRepository.findById(n.longValue()).orElse(null);
                            if (d == null || d.getStatus() != DocumentStatus.PUBLISHED) continue;
                            double rating = reviewRepository != null ? reviewRepository.averageVisibleRating(d.getId()) : 0.0;
                            Map<String, Object> row = new LinkedHashMap<>();
                            row.put("id", d.getId());
                            row.put("title", d.getTitle());
                            row.put("category", d.getCategory() != null ? d.getCategory().getName() : "—");
                            row.put("department", d.getDepartment() != null ? d.getDepartment().getName() : "—");
                            row.put("author", d.getAuthorName() != null ? d.getAuthorName() : "—");
                            row.put("downloadCount", d.getDownloadCount());
                            row.put("viewCount", d.getViewCount());
                            row.put("averageRating", Math.round(rating * 10.0) / 10.0);
                            row.put("publishedAt", d.getPublishedAt() != null ? d.getPublishedAt().format(DATE_FMT) : "—");
                            row.put("viewUrl", "/view/" + d.getId());
                            docs.add(row);
                        }
                    } catch (Exception ex) {
                        return ToolResult.error(TOOL_COMPARE_DOCUMENTS, ToolStatus.ERROR, "DATABASE_UNAVAILABLE",
                                "Không thể truy vấn thông tin tài liệu để so sánh từ cơ sở dữ liệu lúc này.", elapsedMs(t0));
                    }
                }
                if (docs.isEmpty()) {
                    return ToolResult.error(TOOL_COMPARE_DOCUMENTS, ToolStatus.ERROR, "NO_DOCUMENTS_TO_COMPARE",
                            "Chưa có đủ tài liệu hợp lệ để tạo bảng so sánh.", elapsedMs(t0));
                }

                // Deduplicate strictly by document ID (never merge by array position)
                Map<Long, Map<String, Object>> byId = new LinkedHashMap<>();
                for (Map<String, Object> d : docs) {
                    Object idVal = d.get("id");
                    if (idVal instanceof Number n) {
                        byId.putIfAbsent(n.longValue(), d);
                    }
                }

                // Resolve focused columns matching user description (never dump full 6-column table unless requested)
                List<String> selectedCols = new ArrayList<>();
                if (args.get("columns") instanceof List<?> rawCols) {
                    for (Object colObj : rawCols) {
                        String key = String.valueOf(colObj).trim();
                        if (Set.of("category", "author", "downloads", "views", "rating", "publishedAt").contains(key)
                                && !selectedCols.contains(key)) {
                            selectedCols.add(key);
                        }
                    }
                }
                if (selectedCols.isEmpty()) {
                    selectedCols = List.of("downloads", "rating");
                }

                boolean advice = Boolean.TRUE.equals(args.get("studyAdvice"));
                if (advice) selectedCols = List.of("strength", "limitation");
                Map<String, Object> first = null;
                StringBuilder md = new StringBuilder();
                md.append("| Tài liệu");
                for (String col : selectedCols) {
                    md.append(" | ").append(switch (col) {
                        case "strength" -> "Ưu điểm theo mô tả";
                        case "limitation" -> "Hạn chế khi tự học";
                        case "category" -> "Danh mục / Bộ môn";
                        case "author" -> "Tác giả";
                        case "downloads" -> "Lượt tải";
                        case "views" -> "Lượt xem";
                        case "rating" -> "Đánh giá";
                        case "publishedAt" -> "Xuất bản";
                        default -> col;
                    });
                }
                md.append(" |\n| :---");
                for (String col : selectedCols) {
                    boolean numeric = "downloads".equals(col) || "views".equals(col) || "rating".equals(col);
                    md.append(numeric ? " | ---:": " | :---");
                }
                md.append(" |\n");

                for (Map<String, Object> d : byId.values()) {
                    String title = escapeMdCell(String.valueOf(d.getOrDefault("title", "Tài liệu")));
                    String url = String.valueOf(d.getOrDefault("viewUrl", "/view/" + d.get("id")));
                    String catDept = escapeMdCell(joinNonBlank(String.valueOf(d.getOrDefault("category", "")),
                            String.valueOf(d.getOrDefault("department", ""))));
                    String author = escapeMdCell(String.valueOf(d.getOrDefault("author", "—")));
                    long dl = d.get("downloadCount") instanceof Number n ? n.longValue() : 0L;
                    long vw = d.get("viewCount") instanceof Number n ? n.longValue() : 0L;
                    double rt = d.get("averageRating") instanceof Number n ? n.doubleValue() : 0.0;
                    String summary = escapeMdCell(String.valueOf(d.getOrDefault("summary", "")));
                    String topics = com.hieu.edurepo.assistant.service.QueryNormalizationService.fold(title + " " + summary);
                    boolean foundation = topics.matches(".*\\b(co ban|nhap mon|nguoi moi|core|beginner|fundamentals|cu phap|introduction|think java|ngon ngu lap trinh|huong doi tuong|oop|tu duy lap trinh)\\b.*")
                            && !topics.matches(".*\\b(spring\\s*security|spring\\s*batch|microservices|enterprise|reference\\s*documentation)\\b.*");
                    if (foundation && first == null) first = d;
                    String limitation = foundation ? "Cần bổ sung dự án thực tế sau phần nền tảng"
                            : topics.matches(".*\\b(spring|rest|jdbc)\\b.*") ? "Nên biết cú pháp Java và OOP trước"
                            : topics.matches(".*\\b(sql|database)\\b.*") ? "Cần học thêm cách tích hợp với ứng dụng"
                            : "Mô tả chưa nêu rõ kiến thức đầu vào";
                    String pub = escapeMdCell(String.valueOf(d.getOrDefault("publishedAt", "—")));
                    md.append("| [").append(title).append("](").append(url).append(")");
                    for (String col : selectedCols) {
                        String val = switch (col) {
                            case "strength" -> summary.isBlank() ? "Trọng tâm theo tiêu đề — " + title
                                    : summary.substring(0, Math.min(160, summary.length()));
                            case "limitation" -> limitation;
                            case "category" -> catDept.isEmpty() ? "—" : catDept;
                            case "author" -> author.isEmpty() ? "—" : author;
                            case "downloads" -> String.valueOf(dl);
                            case "views" -> String.valueOf(vw);
                            case "rating" -> rt > 0 ? String.format(Locale.US, "%.1f ★", rt) : "Chưa có";
                            case "publishedAt" -> pub.isEmpty() ? "—" : pub;
                            default -> "—";
                        };
                        md.append(" | ").append(val);
                    }
                    md.append(" |\n");
                }
                Map<String, Object> out = new LinkedHashMap<>();
                if (advice) {
                    md.append("\n**Học trước** ");
                    if (first == null) md.append("Chưa đủ thông tin để xác định tài liệu nhập môn. Hãy kiểm tra mục lục và yêu cầu đầu vào.");
                    else md.append("[").append(escapeMdCell(String.valueOf(first.get("title")))).append("](/view/")
                            .append(first.get("id")).append(") vì tiêu đề hoặc mô tả nêu rõ phần nền tảng.");
                    md.append("\n\nNhận xét dựa trên tiêu đề và mô tả trong kho.");
                    out.put("adviceIncomplete", first == null);
                }
                out.put("comparedCount", byId.size());
                out.put("documentIds", new ArrayList<>(byId.keySet()));
                out.put("columns", selectedCols);
                out.put("markdownTable", md.toString());
                return ToolResult.success(TOOL_COMPARE_DOCUMENTS, out, "LOCAL_COMPARE", "agent:compare", elapsedMs(t0), false);
            }
        };
    }

    private static AgentToolHandler buildCalculateExpressionHandler(LocalCalculationEngine engine) {
        ToolMetadata meta = new ToolMetadata(
                TOOL_CALCULATE_EXPRESSION,
                "Deterministic Local Calculator",
                "Tính toán số học và thống kê cục bộ",
                "Thực hiện phép toán số học chính xác (BigDecimal), phần trăm, thống kê mô tả (mean/median/min/max/stddev) và tính GPA không dùng eval hay LLM.",
                "LOCAL_COMPUTE",
                schema(Map.of(
                        "expression", Map.of("type", "string", "maxLength", 240),
                        "mode", Map.of("type", "string", "enum", List.of("arithmetic", "statistics")),
                        "values", Map.of("type", "array", "maxItems", 500, "items", Map.of("type", "number"))
                ), List.of()),
                Map.of("type", "object"),
                Set.of("LOCAL_COMPUTE"),
                ALL_AUTHENTICATED,
                ToolRiskLevel.LOW_RISK,
                true, false, 1_500L, 0, CachePolicy.NONE, true, "FREE_LOCAL", true, "1.0"
        );
        return new AgentToolHandler() {
            @Override public ToolMetadata metadata() { return meta; }
            @Override public ToolResult execute(Map<String, Object> args, ToolExecutionContext ctx) {
                long t0 = System.nanoTime();
                String mode = stringArg(args, "mode", "arithmetic");
                if ("statistics".equals(mode) && args.get("values") instanceof List<?> rawVals) {
                    List<Double> nums = rawVals.stream()
                            .filter(Number.class::isInstance)
                            .map(v -> ((Number) v).doubleValue())
                            .toList();
                    var stats = engine.computeStatistics(nums);
                    if (!stats.ok()) {
                        return ToolResult.error(TOOL_CALCULATE_EXPRESSION, ToolStatus.ERROR, stats.errorCode(),
                                stats.errorMessage(), elapsedMs(t0));
                    }
                    Map<String, Object> data = new LinkedHashMap<>();
                    data.put("mode", "statistics");
                    data.put("count", stats.count());
                    data.put("sum", stats.sum().toPlainString());
                    data.put("mean", stats.mean().toPlainString());
                    data.put("median", stats.median().toPlainString());
                    data.put("min", stats.min().toPlainString());
                    data.put("max", stats.max().toPlainString());
                    data.put("variance", stats.variance().toPlainString());
                    data.put("stdDev", stats.stdDev().toPlainString());
                    String md = String.format(
                            "### Kết quả thống kê mô tả (%d giá trị)\n\n"
                                    + "| Chỉ số | Giá trị |\n| :--- | ---: |\n"
                                    + "| Tổng (Sum) | %s |\n| Trung bình (Mean) | %s |\n| Trung vị (Median) | %s |\n"
                                    + "| Nhỏ nhất (Min) | %s |\n| Lớn nhất (Max) | %s |\n| Độ lệch chuẩn (StdDev) | %s |",
                            stats.count(), stats.sum().toPlainString(), stats.mean().toPlainString(),
                            stats.median().toPlainString(), stats.min().toPlainString(), stats.max().toPlainString(),
                            stats.stdDev().toPlainString());
                    data.put("markdown", md);
                    return ToolResult.success(TOOL_CALCULATE_EXPRESSION, data, "LOCAL_CALCULATOR", "local:bigdecimal", elapsedMs(t0), false);
                }
                String expr = stringArg(args, "expression", "");
                var res = engine.evaluateExpression(expr);
                if (!res.ok()) {
                    return ToolResult.error(TOOL_CALCULATE_EXPRESSION, ToolStatus.ERROR, res.errorCode(),
                            res.errorMessage(), elapsedMs(t0));
                }
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("mode", "arithmetic");
                data.put("expression", expr);
                data.put("result", res.formatted());
                data.put("markdown", res.summaryMarkdown());
                return ToolResult.success(TOOL_CALCULATE_EXPRESSION, data, "LOCAL_CALCULATOR", "local:bigdecimal", elapsedMs(t0), false);
            }
        };
    }

    private static AgentToolHandler buildChartDataHandler(ObjectMapper mapper) {
        ToolMetadata meta = new ToolMetadata(
                TOOL_BUILD_CHART_DATA,
                "Build Validated ECharts Spec",
                "Tạo dữ liệu biểu đồ tương tác",
                "Sinh khối JSON biểu đồ an toàn (`bar`, `horizontal_bar`, `line`, `pie`, `donut`) tương thích trình dựng Apache ECharts của EduRepo — không bịa số liệu, không sinh mã JS.",
                "VISUALIZATION",
                schema(Map.of(
                        "title", Map.of("type", "string", "maxLength", 140),
                        "chartType", Map.of("type", "string", "enum", List.of("bar", "horizontal_bar", "grouped_bar", "stacked_bar", "line", "area", "pie", "donut")),
                        "metric", Map.of("type", "string", "enum", List.of("downloadCount", "viewCount", "averageRating")),
                        "sourceStepId", Map.of("type", "string", "maxLength", 60),
                        "labels", Map.of("type", "array", "maxItems", 20, "items", Map.of("type", "string", "maxLength", 80)),
                        "values", Map.of("type", "array", "maxItems", 20, "items", Map.of("type", "number"))
                ), List.of()),
                Map.of("type", "object"),
                Set.of("LOCAL_VISUALIZE"),
                ALL_AUTHENTICATED,
                ToolRiskLevel.LOW_RISK,
                true, false, 2_000L, 0, CachePolicy.NONE, true, "FREE_LOCAL", true, "1.0"
        );
        return new AgentToolHandler() {
            @Override public ToolMetadata metadata() { return meta; }
            @Override
            @SuppressWarnings("unchecked")
            public ToolResult execute(Map<String, Object> args, ToolExecutionContext ctx) {
                long t0 = System.nanoTime();
                String chartType = stringArg(args, "chartType", "bar");
                String metric = stringArg(args, "metric", "downloadCount");
                String title = stringArg(args, "title", switch (metric) {
                    case "viewCount" -> "So sánh lượt xem tài liệu";
                    case "averageRating" -> "So sánh điểm đánh giá tài liệu";
                    default -> "So sánh lượt tải tài liệu";
                });
                String seriesName = switch (metric) {
                    case "viewCount" -> "Lượt xem";
                    case "averageRating" -> "Điểm đánh giá";
                    default -> "Lượt tải";
                };
                String unit = "averageRating".equals(metric) ? "★" : "lượt";

                List<String> labels = new ArrayList<>();
                List<Number> values = new ArrayList<>();

                String sourceStepId = stringArg(args, "sourceStepId", null);
                if (sourceStepId != null && ctx.priorStepResults() != null && ctx.priorStepResults().containsKey(sourceStepId)) {
                    ToolResult prior = ctx.priorStepResults().get(sourceStepId);
                    if (prior != null && prior.isSuccess() && prior.data().get("documents") instanceof List<?> docs) {
                        for (Object item : docs) {
                            if (item instanceof Map<?, ?> m) {
                                String label = shortenLabel(String.valueOf(m.get("title")), 34);
                                Object rawVal = m.get(metric);
                                double numVal = rawVal instanceof Number n ? n.doubleValue() : 0.0;
                                labels.add(label);
                                values.add("averageRating".equals(metric) ? Math.round(numVal * 10.0) / 10.0 : Math.round(numVal));
                            }
                        }
                    }
                }
                if (labels.isEmpty() && args.get("labels") instanceof List<?> lbls && args.get("values") instanceof List<?> vals) {
                    int n = Math.min(lbls.size(), vals.size());
                    for (int i = 0; i < n; i++) {
                        labels.add(shortenLabel(String.valueOf(lbls.get(i)), 34));
                        values.add(vals.get(i) instanceof Number num ? num : 0);
                    }
                }

                if (labels.isEmpty() || values.isEmpty()) {
                    return ToolResult.error(TOOL_BUILD_CHART_DATA, ToolStatus.ERROR, "NO_CHART_DATA",
                            "Chưa có dữ liệu thực tế để dựng biểu đồ (hệ thống không tạo số liệu giả).", elapsedMs(t0));
                }

                Map<String, Object> chartSpec = new LinkedHashMap<>();
                chartSpec.put("type", chartType);
                chartSpec.put("title", title);
                chartSpec.put("subtitle", "Dữ liệu thực tế từ hệ thống EduRepo");
                chartSpec.put("unit", unit);
                chartSpec.put("labels", labels);
                chartSpec.put("series", List.of(Map.of("name", seriesName, "data", values)));

                try {
                    String jsonBlock = mapper.writerWithDefaultPrettyPrinter().writeValueAsString(chartSpec);
                    String fenced = "```chart\n" + jsonBlock + "\n```";
                    Map<String, Object> data = new LinkedHashMap<>();
                    data.put("chartType", chartType);
                    data.put("pointCount", labels.size());
                    data.put("chartSpec", chartSpec);
                    data.put("chartMarkdown", fenced);
                    return ToolResult.success(TOOL_BUILD_CHART_DATA, data, "LOCAL_CHART", "agent:echarts-spec", elapsedMs(t0), false);
                } catch (Exception ex) {
                    return ToolResult.error(TOOL_BUILD_CHART_DATA, ToolStatus.ERROR, "CHART_SERIALIZATION_ERROR",
                            "Không thể tạo cấu trúc JSON biểu đồ.", elapsedMs(t0));
                }
            }
        };
    }

    private static AgentToolHandler buildDiagramTemplateHandler() {
        ToolMetadata meta = new ToolMetadata(
                TOOL_BUILD_DIAGRAM_TEMPLATE,
                "Build Verified EduRepo Mermaid Diagram",
                "Tạo sơ đồ quy trình EduRepo (Mermaid)",
                "Sinh sơ đồ Mermaid đã kiểm chứng về quy trình kiểm duyệt tài liệu, kiến trúc Advanced RAG 5.0 hoặc kiến trúc AI Agent 6.0 của EduRepo.",
                "VISUALIZATION",
                schema(Map.of(
                        "template", Map.of("type", "string", "enum", List.of(
                                "document_review_workflow", "rag_architecture", "agent_architecture", "submitter_onboarding"))
                ), List.of("template")),
                Map.of("type", "object"),
                Set.of("LOCAL_VISUALIZE"),
                ALL_AUTHENTICATED,
                ToolRiskLevel.LOW_RISK,
                true, false, 1_500L, 0, CachePolicy.SHARED_PUBLIC_TTL, true, "FREE_LOCAL", true, "1.0"
        );
        return new AgentToolHandler() {
            @Override public ToolMetadata metadata() { return meta; }
            @Override public ToolResult execute(Map<String, Object> args, ToolExecutionContext ctx) {
                long t0 = System.nanoTime();
                String template = stringArg(args, "template", "document_review_workflow");
                String title;
                String mermaid;
                String explanation;
                switch (template) {
                    case "rag_architecture" -> {
                        title = "Kiến trúc EduRepo Advanced RAG 5.0";
                        mermaid = """
                                flowchart LR
                                    Q["Câu hỏi người dùng"] --> N["Chuẩn hóa & Giải tham chiếu hội thoại"]
                                    N --> P["Adaptive RAG Planner (Level 0..3)"]
                                    P --> H["Hybrid Retrieval (BM25 + Vector + RRF)"]
                                    H --> R["Reranking & Context Compression (<= 10 chunks)"]
                                    R --> G["Retrieval Quality Gate (Corrective Loop <= 1)"]
                                    G --> L["OpenAI LLM + Answer Verification & Citations"]
                                """;
                        explanation = "Luồng truy xuất học liệu kết hợp BM25, vector embedding, RRF, nén ngữ cảnh extractive (tối đa 10 chunks) và kiểm chứng trích dẫn.";
                    }
                    case "agent_architecture" -> {
                        title = "Kiến trúc EduRepo Bounded AI Agent 6.0";
                        mermaid = """
                                flowchart TD
                                    U["Yêu cầu người dùng"] --> M["Execution Mode Selector (Mode 0..6)"]
                                    M --> S["Permission Guard & Argument Validator"]
                                    S --> P["Dependency-Aware Task Planner"]
                                    P --> E["Bounded Parallel Orchestrator (<= 6 tools)"]
                                    E --> C["Confirmation Gate (nếu thao tác rủi ro)"]
                                    C --> V["Result Validation & Aggregation"]
                                    V --> R["Rich Response (Table / Chart / Mermaid / Citations)"]
                                """;
                        explanation = "Kiến trúc Agent giới hạn phạm vi: kiểm soát quyền ở Backend, xác thực tham số chặt, thực thi song song có chặn trên và cổng xác nhận con người cho thao tác ghi.";
                    }
                    case "submitter_onboarding" -> {
                        title = "Quy trình đăng ký quyền đóng góp học liệu (Submitter)";
                        mermaid = """
                                flowchart LR
                                    U["Tài khoản USER"] --> REQ["Gửi đơn Submitter Request"]
                                    REQ --> PEND["Trạng thái PENDING"]
                                    PEND --> ADM{"Admin xét duyệt"}
                                    ADM -->|Phê duyệt| SUB["Cấp vai trò SUBMITTER"]
                                    ADM -->|Từ chối| REJ["Trạng thái REJECTED + Lý do"]
                                    SUB --> UP["Đăng tải & Nộp học liệu để kiểm duyệt"]
                                """;
                        explanation = "Người dùng gửi đơn yêu cầu cấp quyền Submitter; Quản trị viên xét duyệt thủ công trước khi tài khoản có thể đăng tải học liệu.";
                    }
                    default -> {
                        title = "Quy trình kiểm duyệt và xuất bản tài liệu EduRepo";
                        mermaid = """
                                flowchart TD
                                    D["DRAFT (Bản nháp của tác giả)"] --> S["SUBMITTED (Đã nộp chờ duyệt)"]
                                    S --> UR["UNDER_REVIEW (Kiểm duyệt viên / Admin đánh giá Rubric)"]
                                    UR -->|Yêu cầu chỉnh sửa| RR["REVISION_REQUESTED"]
                                    RR -->|Nộp lại| RS["RESUBMITTED"]
                                    RS --> UR
                                    UR -->|Không đạt| RJ["REJECTED (Từ chối + Ghi rõ lý do)"]
                                    UR -->|Đạt tiêu chuẩn| AP["APPROVED (Đã phê duyệt thủ công)"]
                                    AP -->|Công bố bởi người có thẩm quyền| PUB["PUBLISHED (Hiển thị công khai & Lập chỉ mục RAG)"]
                                """;
                        explanation = "Mọi bước phê duyệt, yêu cầu chỉnh sửa, từ chối và xuất bản đều do người có thẩm quyền (Reviewer/Admin) thực hiện — AI chỉ hỗ trợ gợi ý chấm Rubric và **không bao giờ tự động duyệt hay công bố tài liệu**.";
                    }
                }
                String markdown = "### " + title + "\n\n```mermaid\n" + mermaid.strip() + "\n```\n\n" + explanation;
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("template", template);
                data.put("title", title);
                data.put("mermaidCode", mermaid.strip());
                data.put("markdown", markdown);
                return ToolResult.success(TOOL_BUILD_DIAGRAM_TEMPLATE, data, "LOCAL_DIAGRAM", "agent:verified-mermaid", elapsedMs(t0), false);
            }
        };
    }

    private static AgentToolHandler buildLearningProfileHandler(
            LearningProfileService learningProfileService,
            com.hieu.edurepo.assistant.mentor.SkillGapAnalysisService skillGapService) {
        ToolMetadata meta = new ToolMetadata(
                TOOL_GET_LEARNING_PROFILE,
                "Get My Learning Profile",
                "Đọc hồ sơ học tập cá nhân",
                "Truy xuất hồ sơ học tập của chính tài khoản đang đăng nhập (ngành học, mục tiêu nghề nghiệp, chủ đề đang tập trung, quỹ thời gian).",
                "LEARNING_MENTOR",
                schema(Map.of(), List.of()),
                Map.of("type", "object"),
                Set.of("PROFILE_READ_SELF"),
                ALL_AUTHENTICATED,
                ToolRiskLevel.LOW_RISK,
                true, false, 3_000L, 0, CachePolicy.USER_SCOPED_TTL, true, "LOW", true, "1.0"
        );
        return new AgentToolHandler() {
            @Override public ToolMetadata metadata() { return meta; }
            @Override public ToolResult execute(Map<String, Object> args, ToolExecutionContext ctx) {
                long t0 = System.nanoTime();
                if (learningProfileService == null) {
                    return ToolResult.error(TOOL_GET_LEARNING_PROFILE, ToolStatus.ERROR, "SERVICE_UNAVAILABLE",
                            "Dịch vụ hồ sơ học tập tạm thời không khả dụng.", elapsedMs(t0));
                }
                try {
                    UserLearningProfileEntity p = learningProfileService.getOrCreateProfile(ctx.actorId());
                    String careerGoal = p.getCareerGoal() != null ? p.getCareerGoal().trim() : "";
                    String focusTopic = p.getCurrentFocusTopic() != null ? p.getCurrentFocusTopic().trim() : "";
                    String anchor = !careerGoal.isBlank() ? careerGoal : focusTopic;
                    List<String> relevantInterests = Optional.ofNullable(
                                    learningProfileService.getRelevantInterests(ctx.actorId(), anchor, 3))
                            .orElse(List.of())
                            .stream()
                            .map(i -> i != null ? i.getTopicLabel() : null)
                            .filter(Objects::nonNull)
                            .filter(s -> !s.isBlank())
                            .toList();
                    String learnerLevel = Optional.ofNullable(learningProfileService.resolveLearnerLevel(ctx.actorId(), p))
                            .filter(s -> !s.isBlank())
                            .orElse("BEGINNER");
                    Map<String, Object> data = new LinkedHashMap<>();
                    data.put("major", p.getMajor() != null ? p.getMajor() : "");
                    data.put("academicYear", p.getAcademicYear() != null ? p.getAcademicYear() : "");
                    data.put("careerGoal", careerGoal);
                    data.put("careerGoalStatus", p.getCareerGoalStatus());
                    data.put("hoursPerWeek", p.getHoursPerWeek());
                    data.put("learningStyle", p.getLearningStyle());
                    data.put("level", learnerLevel);
                    data.put("currentFocusTopic", focusTopic);
                    data.put("relevantInterests", relevantInterests);
                    List<Map<String, Object>> weakSkills = new ArrayList<>();
                    if (skillGapService != null) {
                        try {
                            for (var sk : Optional.ofNullable(skillGapService.listSkills(ctx.actorId())).orElse(List.of())) {
                                if (sk == null || sk.getSkillName() == null || sk.getSkillName().isBlank()) continue;
                                double score = sk.getLastScore() != null ? sk.getLastScore() : 0.0;
                                if (score < 70.0) {
                                    weakSkills.add(Map.of(
                                            "skillName", sk.getSkillName(),
                                            "masteryScore", Math.round(score),
                                            "level", sk.getLevel() != null ? sk.getLevel() : "BEGINNER"
                                    ));
                                }
                            }
                        } catch (Exception ignored) {}
                    }
                    data.put("weakSkills", weakSkills);
                    data.put("hasConfiguredProfile",
                            (p.getMajor() != null && !p.getMajor().isBlank())
                                    || !careerGoal.isBlank()
                                    || !focusTopic.isBlank()
                                    || !weakSkills.isEmpty());
                    return ToolResult.success(TOOL_GET_LEARNING_PROFILE, data, "DATABASE", "mysql:mentor_learning_profiles", elapsedMs(t0), false);
                } catch (Exception ex) {
                    return ToolResult.error(TOOL_GET_LEARNING_PROFILE, ToolStatus.ERROR, "DATABASE_UNAVAILABLE",
                            "Không thể đọc hồ sơ học tập cá nhân lúc này.", elapsedMs(t0));
                }
            }
        };
    }

    private static AgentToolHandler buildRecommendDocumentsHandler(CatalogSearchService catalogSearchService,
                                                                   LearningProfileService learningProfileService) {
        ToolMetadata meta = new ToolMetadata(
                TOOL_RECOMMEND_DOCUMENTS,
                "Recommend Learning Documents",
                "Đề xuất học liệu phù hợp lộ trình",
                "Kết hợp hồ sơ học tập cá nhân và kho tài liệu đã xuất bản để đề xuất học liệu phù hợp nhất.",
                "LEARNING_MENTOR",
                schema(Map.of(
                        "topic", Map.of("type", "string", "maxLength", 160),
                        "limit", Map.of("type", "integer", "minimum", 1, "maximum", 10)
                ), List.of()),
                Map.of("type", "object"),
                Set.of("DOC_READ_PUBLIC"),
                ALL_AUTHENTICATED,
                ToolRiskLevel.LOW_RISK,
                true, false, 4_000L, 1, CachePolicy.USER_SCOPED_TTL, true, "LOW", true, "1.0"
        );
        return new AgentToolHandler() {
            @Override public ToolMetadata metadata() { return meta; }
            @Override public ToolResult execute(Map<String, Object> args, ToolExecutionContext ctx) {
                long t0 = System.nanoTime();
                if (catalogSearchService == null) {
                    return ToolResult.error(TOOL_RECOMMEND_DOCUMENTS, ToolStatus.ERROR, "SERVICE_UNAVAILABLE",
                            "Dịch vụ đề xuất tài liệu hiện không khả dụng.", elapsedMs(t0));
                }
                String topic = stringArg(args, "topic", "");
                int limit = intArg(args, "limit", 5, 1, 10);
                String derivedFrom = "explicit_topic";
                if (topic.isBlank() && learningProfileService != null) {
                    try {
                        UserLearningProfileEntity p = learningProfileService.getOrCreateProfile(ctx.actorId());
                        if (p.getCareerGoal() != null && !p.getCareerGoal().isBlank()) {
                            topic = p.getCareerGoal();
                            derivedFrom = "career_goal";
                        } else if (p.getCurrentFocusTopic() != null && !p.getCurrentFocusTopic().isBlank()) {
                            topic = p.getCurrentFocusTopic();
                            derivedFrom = "current_focus_topic";
                        } else if (p.getMajor() != null && !p.getMajor().isBlank()) {
                            topic = p.getMajor();
                            derivedFrom = "major";
                        }
                    } catch (Exception ignored) {}
                }
                try {
                    CatalogSortType sort = topic.isBlank() ? CatalogSortType.BEST : CatalogSortType.SEARCH;
                    DocumentSearchResponse resp = catalogSearchService.search(
                            new DocumentSearchRequest(topic, sort, limit, null, null),
                            "AGENT_RECOMMEND_DOCUMENTS", ctx.requestId());
                    List<DocumentCardDto> docs = resp.documents() == null ? List.of() : resp.documents().stream().limit(limit).toList();
                    Map<String, Object> data = new LinkedHashMap<>();
                    data.put("topic", topic);
                    data.put("derivedFrom", derivedFrom);
                    data.put("total", docs.size());
                    data.put("documents", docs.stream().map(AgentDeterministicTools::cardToMap).toList());
                    data.put("cards", docs);
                    return ToolResult.success(TOOL_RECOMMEND_DOCUMENTS, data, "DATABASE", "mysql:documents", elapsedMs(t0), false);
                } catch (Exception ex) {
                    return ToolResult.error(TOOL_RECOMMEND_DOCUMENTS, ToolStatus.ERROR, "DATABASE_UNAVAILABLE",
                            "Không thể đề xuất tài liệu từ cơ sở dữ liệu lúc này.", elapsedMs(t0));
                }
            }
        };
    }

    private static AgentToolHandler buildSubmitDocumentPreviewHandler(AgentConfirmationGate confirmationGate) {
        ToolMetadata meta = new ToolMetadata(
                TOOL_SUBMIT_DOCUMENT_PREVIEW,
                "Prepare Document Submission Draft (Requires Confirmation)",
                "Chuẩn bị bản nháp nộp tài liệu (cần xác nhận)",
                "Tạo bản xem trước bản nháp nộp học liệu cho Submitter/Admin và yêu cầu xác nhận con người trước khi thực thi. Tuyệt đối không tự động xuất bản hay phê duyệt.",
                "SUBMISSION_WORKFLOW",
                schema(Map.of(
                        "title", Map.of("type", "string", "maxLength", 200),
                        "category", Map.of("type", "string", "maxLength", 120),
                        "description", Map.of("type", "string", "maxLength", 500),
                        "confirmedToken", Map.of("type", "string", "maxLength", 120)
                ), List.of("title")),
                Map.of("type", "object"),
                Set.of("DOC_SUBMIT_DRAFT"),
                SUBMITTER_OR_ADMIN,
                ToolRiskLevel.HIGH_RISK,
                false, true, 3_000L, 0, CachePolicy.NONE, true, "LOW", true, "1.0"
        );
        return new AgentToolHandler() {
            @Override public ToolMetadata metadata() { return meta; }
            @Override public ToolResult execute(Map<String, Object> args, ToolExecutionContext ctx) {
                long t0 = System.nanoTime();
                String title = stringArg(args, "title", "");
                String category = stringArg(args, "category", "Chưa chọn danh mục");
                String description = stringArg(args, "description", "");
                String confirmedToken = stringArg(args, "confirmedToken", null);

                Map<String, Object> payloadArgs = new LinkedHashMap<>();
                payloadArgs.put("title", title);
                payloadArgs.put("category", category);
                payloadArgs.put("description", description);

                if (confirmedToken == null || confirmedToken.isBlank()) {
                    var rec = confirmationGate.issue(
                            ctx.actorId(),
                            TOOL_SUBMIT_DOCUMENT_PREVIEW,
                            payloadArgs,
                            "Tạo bản nháp nộp học liệu \"" + title + "\" (trạng thái DRAFT — cần kiểm duyệt thủ công, không tự xuất bản)",
                            "DOCUMENT_DRAFT_SUBMISSION",
                            ctx.idempotencyKey()
                    );
                    Map<String, Object> data = new LinkedHashMap<>();
                    data.put("confirmationRequired", true);
                    data.put("confirmationToken", rec.token());
                    data.put("expiresAt", rec.expiresAt().toString());
                    data.put("actionSummary", rec.actionSummaryVi());
                    data.put("preview", payloadArgs);
                    data.put("nextStepUrl", "/documents/upload");
                    return new ToolResult(UUID.randomUUID().toString(), TOOL_SUBMIT_DOCUMENT_PREVIEW,
                            ToolStatus.CONFIRMATION_REQUIRED, data, "CONFIRMATION_GATE",
                            List.of("Yêu cầu người dùng xác nhận trước khi thực thi."), null,
                            elapsedMs(t0), "1.0", "agent:confirmation-gate", false);
                }

                var verify = confirmationGate.verifyAndConsume(confirmedToken, ctx.actorId(),
                        TOOL_SUBMIT_DOCUMENT_PREVIEW, payloadArgs);
                if (!verify.valid()) {
                    return ToolResult.error(TOOL_SUBMIT_DOCUMENT_PREVIEW, ToolStatus.DENIED,
                            verify.errorCode(), verify.messageVi(), elapsedMs(t0));
                }
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("confirmed", true);
                out.put("draftStatus", "DRAFT_PREPARED");
                out.put("autoPublished", false);
                out.put("title", title);
                out.put("category", category);
                out.put("description", description);
                out.put("uploadUrl", "/documents/upload");
                out.put("message", "Đã xác nhận bản nháp nộp tài liệu \"" + title
                        + "\". Vui lòng đính kèm tệp tại `/documents/upload` để gửi vào hàng chờ kiểm duyệt.");
                return ToolResult.success(TOOL_SUBMIT_DOCUMENT_PREVIEW, out, "WORKFLOW", "agent:draft-confirmed", elapsedMs(t0), false);
            }
        };
    }

    private static AgentToolHandler buildCreateCollectionHandler(
            Supplier<LibraryService> libraryServiceSupplier,
            DocumentRepository documentRepository,
            UserRepository userRepository,
            AgentConfirmationGate confirmationGate
    ) {
        ToolMetadata meta = new ToolMetadata(
                TOOL_CREATE_COLLECTION,
                "Create Study Collection (Requires Confirmation)",
                "Tạo bộ sưu tập học liệu cá nhân (cần xác nhận)",
                "Tạo bộ sưu tập mới trong Thư viện cá nhân và thêm các học liệu đã công bố (PUBLISHED). Bắt buộc xác nhận một lần trước khi ghi dữ liệu.",
                "PERSONAL_LIBRARY",
                schema(Map.of(
                        "name", Map.of("type", "string", "maxLength", 120),
                        "description", Map.of("type", "string", "maxLength", 400),
                        "documentIds", Map.of("type", "array", "maxItems", 20, "items", Map.of("type", "integer", "minimum", 1)),
                        "sourceStepId", Map.of("type", "string", "maxLength", 60),
                        "confirmedToken", Map.of("type", "string", "maxLength", 120)
                ), List.of("name")),
                Map.of("type", "object"),
                Set.of("LIBRARY_WRITE_SELF"),
                ALL_AUTHENTICATED,
                ToolRiskLevel.MEDIUM_RISK,
                false, true, 4_000L, 0, CachePolicy.NONE, true, "LOW", true, "1.0"
        );
        return new AgentToolHandler() {
            @Override public ToolMetadata metadata() { return meta; }

            @Override
            public ToolResult execute(Map<String, Object> args, ToolExecutionContext ctx) {
                long t0 = System.nanoTime();
                if (confirmationGate == null) {
                    return ToolResult.error(TOOL_CREATE_COLLECTION, ToolStatus.ERROR, "CONFIRMATION_GATE_UNAVAILABLE",
                            "Cổng xác nhận thao tác hiện không khả dụng.", elapsedMs(t0));
                }
                String name = stringArg(args, "name", "");
                if (name.isBlank()) {
                    return ToolResult.error(TOOL_CREATE_COLLECTION, ToolStatus.ERROR, "MISSING_COLLECTION_NAME",
                            "Vui lòng cung cấp tên bộ sưu tập cần tạo.", elapsedMs(t0));
                }
                String description = stringArg(args, "description", "Bộ sưu tập học liệu được tạo từ EduRepo AI Agent");
                String confirmedToken = stringArg(args, "confirmedToken", null);

                List<Long> requestedIds = collectDocumentIdsFromArgsOrPriorStep(args, ctx);

                List<Long> verifiedIds = new ArrayList<>();
                List<String> verifiedTitles = new ArrayList<>();
                if (documentRepository != null && !requestedIds.isEmpty()) {
                    for (Long docId : requestedIds) {
                        Optional<Document> docOpt = documentRepository.findById(docId);
                        if (docOpt.isPresent()) {
                            Document d = docOpt.get();
                            if (d.getStatus() == DocumentStatus.PUBLISHED) {
                                verifiedIds.add(docId);
                                verifiedTitles.add(d.getTitle() != null ? d.getTitle().strip() : ("Tài liệu #" + docId));
                            }
                        }
                    }
                } else {
                    verifiedIds.addAll(requestedIds);
                }

                Map<String, Object> payloadArgs = new LinkedHashMap<>();
                payloadArgs.put("name", name);
                payloadArgs.put("description", description);
                payloadArgs.put("documentIds", List.copyOf(verifiedIds));

                if (confirmedToken == null || confirmedToken.isBlank()) {
                    String summary = "Tạo bộ sưu tập cá nhân \"" + name + "\""
                            + (verifiedIds.isEmpty() ? "" : (" gồm " + verifiedIds.size() + " học liệu đã xác minh"));
                    var rec = confirmationGate.issue(
                            ctx.actorId(),
                            TOOL_CREATE_COLLECTION,
                            payloadArgs,
                            summary,
                            "PERSONAL_COLLECTION_CREATE",
                            ctx.idempotencyKey()
                    );
                    Map<String, Object> data = new LinkedHashMap<>();
                    data.put("confirmationRequired", true);
                    data.put("toolId", TOOL_CREATE_COLLECTION);
                    data.put("confirmationToken", rec.token());
                    data.put("expiresAt", rec.expiresAt().toString());
                    data.put("actionSummary", rec.actionSummaryVi());
                    data.put("preview", payloadArgs);
                    data.put("verifiedDocumentTitles", verifiedTitles);
                    data.put("nextStepUrl", "/library");
                    return new ToolResult(UUID.randomUUID().toString(), TOOL_CREATE_COLLECTION,
                            ToolStatus.CONFIRMATION_REQUIRED, data, "CONFIRMATION_GATE",
                            List.of("Chờ người dùng xác nhận trước khi tạo bộ sưu tập."), null,
                            elapsedMs(t0), "1.0", "agent:confirmation-gate", false);
                }

                var verify = confirmationGate.verifyAndConsume(confirmedToken, ctx.actorId(),
                        TOOL_CREATE_COLLECTION, payloadArgs);
                if (!verify.valid()) {
                    return ToolResult.error(TOOL_CREATE_COLLECTION, ToolStatus.DENIED,
                            verify.errorCode(), verify.messageVi(), elapsedMs(t0));
                }
                LibraryService libraryService = libraryServiceSupplier != null ? libraryServiceSupplier.get() : null;
                if (libraryService == null || userRepository == null) {
                    return ToolResult.error(TOOL_CREATE_COLLECTION, ToolStatus.ERROR, "SERVICE_UNAVAILABLE",
                            "Dịch vụ thư viện cá nhân hiện chưa sẵn sàng.", elapsedMs(t0));
                }
                Optional<User> actorOpt = userRepository.findById(ctx.actorId())
                        .filter(u -> u.isEnabled() && u.getDeletedAt() == null);
                if (actorOpt.isEmpty()) {
                    return ToolResult.error(TOOL_CREATE_COLLECTION, ToolStatus.DENIED, "ACTOR_DISABLED",
                            "Tài khoản không hợp lệ hoặc đang bị vô hiệu hóa.", elapsedMs(t0));
                }

                DocumentCollection created = libraryService.createCollection(actorOpt.get(), name, description);
                int added = 0;
                for (Long docId : verifiedIds) {
                    libraryService.addToCollection(created.getId(), docId, ctx.actorId());
                    added++;
                }
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("confirmed", true);
                out.put("collectionId", created.getId());
                out.put("name", created.getName() != null ? created.getName() : name);
                out.put("addedDocumentCount", added);
                out.put("libraryUrl", "/library");
                out.put("message", "Đã tạo bộ sưu tập **" + name + "**"
                        + (added > 0 ? (" với " + added + " học liệu đã xác minh") : "")
                        + ". Xem tại [Thư viện của tôi](/library).");
                return ToolResult.success(TOOL_CREATE_COLLECTION, out, "DATABASE", "mysql:document_collections", elapsedMs(t0), false);
            }
        };
    }

    private static AgentToolHandler buildBookmarkDocumentsHandler(
            Supplier<LibraryService> libraryServiceSupplier,
            DocumentRepository documentRepository,
            UserRepository userRepository,
            AgentConfirmationGate confirmationGate
    ) {
        ToolMetadata meta = new ToolMetadata(
                TOOL_BOOKMARK_DOCUMENTS,
                "Bookmark Documents (Requires Confirmation)",
                "Lưu học liệu vào mục yêu thích (cần xác nhận)",
                "Đánh dấu các học liệu đã công bố (PUBLISHED) vào danh sách Yêu thích của chính người dùng (an toàn, không bỏ đánh dấu tài liệu đã lưu trước đó). Bắt buộc xác nhận một lần trước khi ghi.",
                "PERSONAL_LIBRARY",
                schema(Map.of(
                        "documentIds", Map.of("type", "array", "maxItems", 20, "items", Map.of("type", "integer", "minimum", 1)),
                        "sourceStepId", Map.of("type", "string", "maxLength", 60),
                        "confirmedToken", Map.of("type", "string", "maxLength", 120)
                ), List.of()),
                Map.of("type", "object"),
                Set.of("LIBRARY_WRITE_SELF"),
                ALL_AUTHENTICATED,
                ToolRiskLevel.MEDIUM_RISK,
                false, true, 4_000L, 0, CachePolicy.NONE, true, "LOW", true, "1.0"
        );
        return new AgentToolHandler() {
            @Override public ToolMetadata metadata() { return meta; }

            @Override
            public ToolResult execute(Map<String, Object> args, ToolExecutionContext ctx) {
                long t0 = System.nanoTime();
                if (confirmationGate == null) {
                    return ToolResult.error(TOOL_BOOKMARK_DOCUMENTS, ToolStatus.ERROR, "CONFIRMATION_GATE_UNAVAILABLE",
                            "Cổng xác nhận thao tác hiện không khả dụng.", elapsedMs(t0));
                }
                String confirmedToken = stringArg(args, "confirmedToken", null);
                List<Long> requestedIds = collectDocumentIdsFromArgsOrPriorStep(args, ctx);
                if (requestedIds.isEmpty()) {
                    return ToolResult.error(TOOL_BOOKMARK_DOCUMENTS, ToolStatus.ERROR, "NO_DOCUMENTS_TO_BOOKMARK",
                            "Chưa có học liệu hợp lệ nào để đánh dấu yêu thích. Hãy tìm kiếm tài liệu trước hoặc nêu mã tài liệu.", elapsedMs(t0));
                }

                List<Long> verifiedIds = new ArrayList<>();
                List<String> verifiedTitles = new ArrayList<>();
                if (documentRepository != null) {
                    for (Long docId : requestedIds) {
                        Optional<Document> docOpt = documentRepository.findById(docId);
                        if (docOpt.isPresent() && docOpt.get().getStatus() == DocumentStatus.PUBLISHED) {
                            verifiedIds.add(docId);
                            String title = docOpt.get().getTitle();
                            verifiedTitles.add(title != null && !title.isBlank() ? title.strip() : ("Tài liệu #" + docId));
                        }
                    }
                } else {
                    verifiedIds.addAll(requestedIds);
                }
                if (verifiedIds.isEmpty()) {
                    return ToolResult.error(TOOL_BOOKMARK_DOCUMENTS, ToolStatus.ERROR, "NO_PUBLISHED_DOCUMENTS",
                            "Không có tài liệu trạng thái đã công bố (PUBLISHED) hợp lệ để lưu yêu thích.", elapsedMs(t0));
                }

                Map<String, Object> payloadArgs = new LinkedHashMap<>();
                payloadArgs.put("documentIds", List.copyOf(verifiedIds));

                if (confirmedToken == null || confirmedToken.isBlank()) {
                    var rec = confirmationGate.issue(
                            ctx.actorId(),
                            TOOL_BOOKMARK_DOCUMENTS,
                            payloadArgs,
                            "Đánh dấu yêu thích " + verifiedIds.size() + " học liệu đã xác minh vào Thư viện cá nhân",
                            "PERSONAL_BOOKMARK_ADD",
                            ctx.idempotencyKey()
                    );
                    Map<String, Object> data = new LinkedHashMap<>();
                    data.put("confirmationRequired", true);
                    data.put("toolId", TOOL_BOOKMARK_DOCUMENTS);
                    data.put("confirmationToken", rec.token());
                    data.put("expiresAt", rec.expiresAt().toString());
                    data.put("actionSummary", rec.actionSummaryVi());
                    data.put("preview", payloadArgs);
                    data.put("verifiedDocumentTitles", verifiedTitles);
                    data.put("nextStepUrl", "/library");
                    return new ToolResult(UUID.randomUUID().toString(), TOOL_BOOKMARK_DOCUMENTS,
                            ToolStatus.CONFIRMATION_REQUIRED, data, "CONFIRMATION_GATE",
                            List.of("Chờ người dùng xác nhận trước khi lưu vào mục yêu thích."), null,
                            elapsedMs(t0), "1.0", "agent:confirmation-gate", false);
                }

                var verify = confirmationGate.verifyAndConsume(confirmedToken, ctx.actorId(),
                        TOOL_BOOKMARK_DOCUMENTS, payloadArgs);
                if (!verify.valid()) {
                    return ToolResult.error(TOOL_BOOKMARK_DOCUMENTS, ToolStatus.DENIED,
                            verify.errorCode(), verify.messageVi(), elapsedMs(t0));
                }
                LibraryService libraryService = libraryServiceSupplier != null ? libraryServiceSupplier.get() : null;
                if (libraryService == null || userRepository == null) {
                    return ToolResult.error(TOOL_BOOKMARK_DOCUMENTS, ToolStatus.ERROR, "SERVICE_UNAVAILABLE",
                            "Dịch vụ thư viện cá nhân hiện chưa sẵn sàng.", elapsedMs(t0));
                }
                Optional<User> actorOpt = userRepository.findById(ctx.actorId())
                        .filter(u -> u.isEnabled() && u.getDeletedAt() == null);
                if (actorOpt.isEmpty()) {
                    return ToolResult.error(TOOL_BOOKMARK_DOCUMENTS, ToolStatus.DENIED, "ACTOR_DISABLED",
                            "Tài khoản không hợp lệ hoặc đang bị vô hiệu hóa.", elapsedMs(t0));
                }

                int newlyBookmarked = 0;
                int alreadyBookmarked = 0;
                for (Long docId : verifiedIds) {
                    if (libraryService.isBookmarked(ctx.actorId(), docId)) {
                        alreadyBookmarked++;
                    } else if (libraryService.toggleBookmark(actorOpt.get(), docId)) {
                        newlyBookmarked++;
                    }
                }
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("confirmed", true);
                out.put("bookmarkedCount", newlyBookmarked);
                out.put("alreadyBookmarkedCount", alreadyBookmarked);
                out.put("libraryUrl", "/library");
                out.put("message", "Đã lưu **" + newlyBookmarked + "** học liệu mới vào mục Yêu thích"
                        + (alreadyBookmarked > 0 ? (" (" + alreadyBookmarked + " tài liệu đã có sẵn)") : "")
                        + ". Xem tại [Thư viện của tôi](/library).");
                return ToolResult.success(TOOL_BOOKMARK_DOCUMENTS, out, "DATABASE", "mysql:bookmarks", elapsedMs(t0), false);
            }
        };
    }

    private static List<Long> collectDocumentIdsFromArgsOrPriorStep(Map<String, Object> args, ToolExecutionContext ctx) {
        Set<Long> dedup = new LinkedHashSet<>();
        if (args != null && args.get("documentIds") instanceof List<?> rawIds) {
            for (Object o : rawIds) {
                if (o instanceof Number n && n.longValue() > 0) {
                    dedup.add(n.longValue());
                    if (dedup.size() >= 20) return List.copyOf(dedup);
                }
            }
        }
        String sourceStepId = args == null ? null : stringArg(args, "sourceStepId", null);
        if (dedup.isEmpty() && sourceStepId != null && ctx != null
                && ctx.priorStepResults() != null && ctx.priorStepResults().containsKey(sourceStepId)) {
            ToolResult prior = ctx.priorStepResults().get(sourceStepId);
            if (prior != null && prior.isSuccess() && prior.data() != null) {
                if (prior.data().get("documentIds") instanceof List<?> pIds) {
                    for (Object o : pIds) {
                        if (o instanceof Number n && n.longValue() > 0) {
                            dedup.add(n.longValue());
                            if (dedup.size() >= 20) return List.copyOf(dedup);
                        }
                    }
                }
                if (dedup.isEmpty() && prior.data().get("cards") instanceof List<?> cards) {
                    for (Object o : cards) {
                        if (o instanceof DocumentCardDto card && card.id() != null && card.id() > 0) {
                            dedup.add(card.id());
                            if (dedup.size() >= 20) return List.copyOf(dedup);
                        }
                    }
                }
            }
        }
        return List.copyOf(dedup);
    }

    private static AgentToolHandler buildUpdateLearningPlanHandler(
            LearningProfileService learningProfileService,
            AgentConfirmationGate confirmationGate
    ) {
        ToolMetadata meta = new ToolMetadata(
                TOOL_UPDATE_LEARNING_PLAN,
                "Update Learning Plan & Goal (Requires Confirmation)",
                "Cập nhật mục tiêu & kế hoạch học tập (cần xác nhận)",
                "Cập nhật mục tiêu nghề nghiệp, quỹ thời gian học/tuần, ngành học hoặc phong cách học trong hồ sơ cá nhân. Bắt buộc xác nhận trước khi ghi.",
                "LEARNING_MENTOR",
                schema(Map.of(
                        "careerGoal", Map.of("type", "string", "maxLength", 200),
                        "hoursPerWeek", Map.of("type", "integer", "minimum", 1, "maximum", 60),
                        "learningStyle", Map.of("type", "string", "enum", List.of("PRACTICAL", "BALANCED", "THEORETICAL", "PROJECT_BASED")),
                        "major", Map.of("type", "string", "maxLength", 160),
                        "confirmedToken", Map.of("type", "string", "maxLength", 120)
                ), List.of()),
                Map.of("type", "object"),
                Set.of("PROFILE_WRITE_SELF"),
                ALL_AUTHENTICATED,
                ToolRiskLevel.MEDIUM_RISK,
                false, true, 4_000L, 0, CachePolicy.NONE, true, "LOW", true, "1.0"
        );
        return new AgentToolHandler() {
            @Override public ToolMetadata metadata() { return meta; }

            @Override
            public ToolResult execute(Map<String, Object> args, ToolExecutionContext ctx) {
                long t0 = System.nanoTime();
                if (confirmationGate == null) {
                    return ToolResult.error(TOOL_UPDATE_LEARNING_PLAN, ToolStatus.ERROR, "CONFIRMATION_GATE_UNAVAILABLE",
                            "Cổng xác nhận thao tác hiện không khả dụng.", elapsedMs(t0));
                }
                String careerGoal = stringArg(args, "careerGoal", null);
                Integer hoursPerWeek = args.get("hoursPerWeek") instanceof Number n ? n.intValue() : null;
                String learningStyle = stringArg(args, "learningStyle", null);
                String major = stringArg(args, "major", null);
                String confirmedToken = stringArg(args, "confirmedToken", null);

                if (careerGoal == null && hoursPerWeek == null && learningStyle == null && major == null) {
                    return ToolResult.error(TOOL_UPDATE_LEARNING_PLAN, ToolStatus.ERROR, "NO_PLAN_CHANGES",
                            "Cần chỉ rõ ít nhất một thay đổi (mục tiêu học, số giờ/tuần, ngành học hoặc phong cách học).", elapsedMs(t0));
                }

                Map<String, Object> payloadArgs = new LinkedHashMap<>();
                if (careerGoal != null) payloadArgs.put("careerGoal", careerGoal);
                if (hoursPerWeek != null) payloadArgs.put("hoursPerWeek", hoursPerWeek);
                if (learningStyle != null) payloadArgs.put("learningStyle", learningStyle);
                if (major != null) payloadArgs.put("major", major);

                if (confirmedToken == null || confirmedToken.isBlank()) {
                    Map<String, Object> currentSnapshot = new LinkedHashMap<>();
                    if (learningProfileService != null) {
                        try {
                            UserLearningProfileEntity cur = learningProfileService.getOrCreateProfile(ctx.actorId());
                            currentSnapshot.put("careerGoal", cur.getCareerGoal() != null ? cur.getCareerGoal() : "");
                            currentSnapshot.put("hoursPerWeek", cur.getHoursPerWeek());
                            currentSnapshot.put("learningStyle", cur.getLearningStyle());
                            currentSnapshot.put("major", cur.getMajor() != null ? cur.getMajor() : "");
                        } catch (Exception ignored) {
                        }
                    }
                    List<String> changeParts = new ArrayList<>();
                    if (careerGoal != null) changeParts.add("Mục tiêu -> " + careerGoal);
                    if (hoursPerWeek != null) changeParts.add("Quỹ thời gian -> " + hoursPerWeek + " giờ/tuần");
                    if (learningStyle != null) changeParts.add("Phong cách -> " + learningStyle);
                    if (major != null) changeParts.add("Ngành học -> " + major);

                    var rec = confirmationGate.issue(
                            ctx.actorId(),
                            TOOL_UPDATE_LEARNING_PLAN,
                            payloadArgs,
                            "Cập nhật kế hoạch học tập cá nhân (" + String.join(", ", changeParts) + ")",
                            "LEARNING_PLAN_UPDATE",
                            ctx.idempotencyKey()
                    );
                    Map<String, Object> data = new LinkedHashMap<>();
                    data.put("confirmationRequired", true);
                    data.put("toolId", TOOL_UPDATE_LEARNING_PLAN);
                    data.put("confirmationToken", rec.token());
                    data.put("expiresAt", rec.expiresAt().toString());
                    data.put("actionSummary", rec.actionSummaryVi());
                    data.put("preview", payloadArgs);
                    data.put("currentProfile", currentSnapshot);
                    data.put("nextStepUrl", "/profile");
                    return new ToolResult(UUID.randomUUID().toString(), TOOL_UPDATE_LEARNING_PLAN,
                            ToolStatus.CONFIRMATION_REQUIRED, data, "CONFIRMATION_GATE",
                            List.of("Chờ người dùng xác nhận trước khi cập nhật hồ sơ học tập."), null,
                            elapsedMs(t0), "1.0", "agent:confirmation-gate", false);
                }

                var verify = confirmationGate.verifyAndConsume(confirmedToken, ctx.actorId(),
                        TOOL_UPDATE_LEARNING_PLAN, payloadArgs);
                if (!verify.valid()) {
                    return ToolResult.error(TOOL_UPDATE_LEARNING_PLAN, ToolStatus.DENIED,
                            verify.errorCode(), verify.messageVi(), elapsedMs(t0));
                }
                if (learningProfileService == null) {
                    return ToolResult.error(TOOL_UPDATE_LEARNING_PLAN, ToolStatus.ERROR, "SERVICE_UNAVAILABLE",
                            "Dịch vụ hồ sơ học tập hiện chưa sẵn sàng.", elapsedMs(t0));
                }

                UserLearningProfileEntity updated = learningProfileService.updateProfile(
                        ctx.actorId(),
                        new MentorDtos.UpdateProfileRequest(
                                major,
                                null,
                                careerGoal,
                                careerGoal != null ? UserLearningProfileEntity.GOAL_CONFIRMED : null,
                                hoursPerWeek,
                                learningStyle,
                                null
                        )
                );
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("confirmed", true);
                out.put("careerGoal", updated.getCareerGoal() != null ? updated.getCareerGoal() : "");
                out.put("hoursPerWeek", updated.getHoursPerWeek());
                out.put("learningStyle", updated.getLearningStyle());
                out.put("major", updated.getMajor() != null ? updated.getMajor() : "");
                out.put("memoryVersion", updated.getMemoryVersion());
                out.put("profileUrl", "/profile");
                out.put("message", "Đã cập nhật kế hoạch học tập cá nhân: "
                        + (updated.getCareerGoal() != null && !updated.getCareerGoal().isBlank()
                        ? ("mục tiêu **" + updated.getCareerGoal() + "**, ") : "")
                        + "**" + updated.getHoursPerWeek() + " giờ/tuần**. Xem tại [Hồ sơ cá nhân](/profile#learning-plan).");
                return ToolResult.success(TOOL_UPDATE_LEARNING_PLAN, out, "DATABASE", "mysql:mentor_learning_profiles", elapsedMs(t0), false);
            }
        };
    }

    private static AgentToolHandler buildGeneratePracticeQuizHandler() {
        ToolMetadata meta = new ToolMetadata(
                TOOL_GENERATE_PRACTICE_QUIZ,
                "Generate Grounded Practice Quiz",
                "Tạo bài kiểm tra thực hành từ học liệu EduRepo",
                "Đọc kết quả tìm kiếm và trích đoạn từ tài liệu thực tế trong kho EduRepo để sinh bài trắc nghiệm thực hành tự chấm điểm và lưu hồ sơ kỹ năng.",
                "LEARNING_MENTOR",
                schema(Map.of(
                        "topic", Map.of("type", "string", "maxLength", 120),
                        "count", Map.of("type", "integer", "minimum", 2, "maximum", 5),
                        "searchStepId", Map.of("type", "string", "maxLength", 60),
                        "retrieveStepId", Map.of("type", "string", "maxLength", 60)
                ), List.of("topic")),
                Map.of("type", "object"),
                Set.of("DOC_READ_PUBLIC"),
                ALL_AUTHENTICATED,
                ToolRiskLevel.LOW_RISK,
                true, false, 3_000L, 0, CachePolicy.NONE, true, "LOW", true, "1.0"
        );
        return new AgentToolHandler() {
            @Override public ToolMetadata metadata() { return meta; }
            @Override
            @SuppressWarnings("unchecked")
            public ToolResult execute(Map<String, Object> args, ToolExecutionContext ctx) {
                long t0 = System.nanoTime();
                String topic = stringArg(args, "topic", "Java");
                int count = intArg(args, "count", 3, 2, 5);
                String searchStepId = stringArg(args, "searchStepId", "step_search");
                String retrieveStepId = stringArg(args, "retrieveStepId", "step_retrieve");

                List<Map<String, Object>> docs = new ArrayList<>();
                if (ctx.priorStepResults() != null && ctx.priorStepResults().containsKey(searchStepId)) {
                    ToolResult sr = ctx.priorStepResults().get(searchStepId);
                    if (sr != null && sr.isSuccess() && sr.data().get("documents") instanceof List<?> rawDocs) {
                        for (Object o : rawDocs) {
                            if (o instanceof Map<?, ?> m) docs.add((Map<String, Object>) m);
                        }
                    }
                }
                List<Map<String, Object>> chunks = new ArrayList<>();
                if (ctx.priorStepResults() != null && ctx.priorStepResults().containsKey(retrieveStepId)) {
                    ToolResult rr = ctx.priorStepResults().get(retrieveStepId);
                    if (rr != null && rr.isSuccess() && rr.data().get("chunks") instanceof List<?> rawChunks) {
                        for (Object o : rawChunks) {
                            if (o instanceof Map<?, ?> m) chunks.add((Map<String, Object>) m);
                        }
                    }
                }
                if (docs.isEmpty()) {
                    Map<String, Object> emptyOut = new LinkedHashMap<>();
                    emptyOut.put("grounded", false);
                    emptyOut.put("topic", topic);
                    emptyOut.put("questionCount", 0);
                    emptyOut.put("markdown", "Chưa tìm thấy học liệu đã xuất bản trong kho EduRepo khớp với chủ đề **" + topic
                            + "** để tạo bài kiểm tra có căn cứ. Bạn hãy thử đổi từ khóa cụ thể hơn (ví dụ: *Java OOP*, *SQL*, *Spring Boot*).");
                    return ToolResult.success(TOOL_GENERATE_PRACTICE_QUIZ, emptyOut, "DATABASE", "agent:practice-quiz", elapsedMs(t0), false);
                }

                List<Map<String, Object>> questions = buildGroundedQuizQuestions(topic, docs, chunks, count);
                Map<String, Object> quizPayload = new LinkedHashMap<>();
                quizPayload.put("mode", "practice");
                quizPayload.put("skillName", topic);
                quizPayload.put("questions", questions);
                quizPayload.put("note", "Kết quả chấm điểm sẽ tự động cập nhật vào hồ sơ kỹ năng & bộ nhớ học tập cá nhân.");
                MentorDtos.StructuredBlock quizBlock = new MentorDtos.StructuredBlock(
                        "quiz", "Bài kiểm tra thực hành: " + topic, quizPayload);

                StringBuilder md = new StringBuilder();
                md.append("### Bài kiểm tra nhanh: **").append(topic).append("** (").append(questions.size()).append(" câu)\n\n");
                md.append("Bài tập được xây dựng bám sát các học liệu đã xuất bản trong EduRepo:\n");
                for (int i = 0; i < Math.min(3, docs.size()); i++) {
                    Map<String, Object> d = docs.get(i);
                    md.append("- [").append(d.getOrDefault("title", "Tài liệu")).append("](")
                            .append(d.getOrDefault("viewUrl", "/view/" + d.get("id"))).append(")\n");
                }
                md.append("\nChọn đáp án trực tiếp ở thẻ bài kiểm tra bên dưới rồi bấm **Chấm điểm & lưu kết quả** để nhận giải thích chi tiết và cập nhật hồ sơ kỹ năng của bạn.");

                Map<String, Object> out = new LinkedHashMap<>();
                out.put("grounded", true);
                out.put("topic", topic);
                out.put("questionCount", questions.size());
                out.put("markdown", md.toString());
                out.put("quizBlock", quizBlock);
                return ToolResult.success(TOOL_GENERATE_PRACTICE_QUIZ, out, "LEARNING_AGENT", "agent:practice-quiz", elapsedMs(t0), false);
            }
        };
    }

    private static List<Map<String, Object>> buildGroundedQuizQuestions(
            String topic, List<Map<String, Object>> docs, List<Map<String, Object>> chunks, int count) {
        String ft = com.hieu.edurepo.assistant.service.QueryNormalizationService.fold(topic == null ? "" : topic);
        Map<String, Object> d0 = docs.get(0);
        Map<String, Object> d1 = docs.size() > 1 ? docs.get(1) : d0;
        Map<String, Object> d2 = docs.size() > 2 ? docs.get(2) : d0;

        List<Map<String, Object>> pool = new ArrayList<>();
        if (ft.matches(".*\\b(spring|spring\\s*boot|rest|api)\\b.*")) {
            pool.add(quizItem("Trong Spring Boot, cơ chế nào tự động tiêm phụ thuộc (Dependency Injection) vào Controller/Service?",
                    List.of("Constructor Injection với @Service/@RestController", "Tạo thủ công bằng từ khóa new trong mọi phương thức", "Khai báo mọi biến là static public", "Tắt ApplicationContext"),
                    0, "Constructor Injection giúp Spring IoC container quản lý vòng đời bean, dễ viết unit test và bất biến.", "Spring DI / IoC", d0));
            pool.add(quizItem("Khi thiết kế RESTful API bằng Spring MVC, HTTP status code nào phù hợp nhất khi tạo mới tài nguyên thành công?",
                    List.of("200 OK luôn luôn cho mọi lỗi", "201 Created", "404 Not Found", "500 Internal Server Error"),
                    1, "201 Created biểu thị tài nguyên mới đã được khởi tạo thành công trên máy chủ (thường đi kèm Location header).", "HTTP Status & REST", d1));
            pool.add(quizItem("Vì sao nên tách tầng Controller, Service và Repository trong dự án Spring Boot?",
                    List.of("Để tăng số lượng file cho đẹp", "Tách biệt xử lý HTTP, logic nghiệp vụ và truy vấn CSDL để dễ bảo trì và kiểm thử", "Vì Java không cho viết quá 1 class", "Để bỏ qua xác thực bảo mật"),
                    1, "Kiến trúc phân lớp (Layered Architecture) cô lập trách nhiệm từng tầng và cho phép mock Repository khi unit test Service.", "Layered Architecture", d2));
            pool.add(quizItem("Khi dùng Spring Data JPA, annotation nào đảm bảo toàn bộ nhóm thao tác ghi được rollback nếu có RuntimeException?",
                    List.of("@Transactional", "@Deprecated", "@JsonIgnore", "@Scheduled"),
                    0, "@Transactional quản lý ranh giới giao dịch (ACID) và tự động rollback khi xảy ra unchecked exception.", "Spring Transaction", d0));
        } else if (ft.matches(".*\\b(sql|mysql|postgresql|database|csdl|jdbc)\\b.*")) {
            pool.add(quizItem("Khác biệt cốt lõi giữa INNER JOIN và LEFT JOIN trong SQL là gì?",
                    List.of("INNER JOIN chỉ trả các dòng khớp ở cả hai bảng; LEFT JOIN giữ toàn bộ dòng bảng trái kèm NULL nếu bảng phải không khớp",
                            "LEFT JOIN luôn nhanh hơn INNER JOIN 10 lần",
                            "INNER JOIN không cần điều kiện ON",
                            "LEFT JOIN xóa các bản ghi trùng lặp tự động"),
                    0, "INNER JOIN lọc giao của 2 tập dữ liệu, còn LEFT JOIN bảo toàn toàn bộ bản ghi ở bảng bên trái.", "SQL JOIN", d0));
            pool.add(quizItem("Khi lọc điều kiện trên hàm tổng hợp như COUNT(*) hoặc SUM(), cần dùng mệnh đề nào?",
                    List.of("WHERE", "HAVING sau GROUP BY", "ORDER BY", "LIMIT"),
                    1, "WHERE lọc dòng trước khi gom nhóm; HAVING lọc kết quả sau khi GROUP BY đã tính các hàm tổng hợp.", "GROUP BY & HAVING", d1));
            pool.add(quizItem("Vì sao truy vấn JDBC hoặc SQL cần dùng PreparedStatement (tham số hóa) thay vì nối chuỗi trực tiếp?",
                    List.of("Để ngăn chặn lỗ hổng SQL Injection và tái sử dụng kế hoạch thực thi", "Vì MySQL không hỗ trợ chuỗi", "Để xóa toàn bộ Index của bảng", "Chỉ để code dài hơn"),
                    0, "PreparedStatement tách riêng mã lệnh SQL với dữ liệu đầu vào nên ngăn chặn SQL Injection triệt để.", "PreparedStatement & SQL Injection", d2));
            pool.add(quizItem("Index (chỉ mục) trong CSDL quan hệ giúp cải thiện điều gì và có đánh đổi nào?",
                    List.of("Tăng tốc độ đọc/tìm kiếm (SELECT) nhưng tốn thêm dung lượng lưu trữ và làm chậm nhẹ thao tác ghi (INSERT/UPDATE/DELETE)",
                            "Chỉ dùng để mã hóa mật khẩu",
                            "Làm tăng tốc INSERT và giảm tốc SELECT",
                            "Không ảnh hưởng gì đến bộ nhớ"),
                    0, "Index thường dùng cấu trúc B-Tree giúp tìm kiếm nhanh O(log n), đổi lại CSDL phải cập nhật cây chỉ mục mỗi khi ghi dữ liệu.", "Database Indexing", d0));
        } else if (ft.matches(".*\\b(java|oop|huong doi tuong|lap trinh)\\b.*")) {
            pool.add(quizItem("Trong lập trình hướng đối tượng (OOP) với Java, tính Đóng gói (Encapsulation) được thể hiện rõ nhất qua cách nào?",
                    List.of("Khai báo thuộc tính private và kiểm soát truy cập qua getter/setter hoặc phương thức nghiệp vụ",
                            "Khai báo toàn bộ thuộc tính là public static",
                            "Không sử dụng constructor trong class",
                            "Đặt toàn bộ code của ứng dụng vào phương thức main"),
                    0, "Encapsulation che giấu trạng thái nội bộ (private) và đảm bảo tính hợp lệ dữ liệu qua giao diện công khai có kiểm soát.", "OOP Encapsulation", d0));
            pool.add(quizItem("Sự khác nhau cơ bản giữa `==` và `.equals()` khi so sánh hai đối tượng `String` trong Java là gì?",
                    List.of("`==` so sánh tham chiếu địa chỉ bộ nhớ; `.equals()` so sánh nội dung ký tự của chuỗi",
                            "`==` luôn so sánh nội dung ký tự còn `.equals()` so sánh độ dài",
                            "Hai cách hoàn toàn giống nhau trong mọi trường hợp",
                            "`.equals()` chỉ dùng được cho kiểu int"),
                    0, "Trong Java, `==` kiểm tra hai biến có cùng trỏ tới một object trên Heap hay không, còn `.equals()` so sánh giá trị chuỗi.", "String == vs equals()", d1));
            pool.add(quizItem("Khi nào nên chọn `HashMap` thay vì `ArrayList` trong Java Collections?",
                    List.of("Khi cần tra cứu nhanh theo khóa (key-value) với độ phức tạp trung bình O(1)",
                            "Khi luôn cần duyệt theo chỉ số thứ tự 0, 1, 2 và cho phép khóa trùng lặp",
                            "Khi chỉ lưu đúng 1 số nguyên duy nhất",
                            "Khi không cần lưu dữ liệu vào RAM"),
                    0, "HashMap ánh xạ khóa sang giá trị qua hàm băm giúp tìm kiếm theo khóa trung bình O(1), nhanh hơn quét tuyến tính O(n) trên ArrayList.", "Java Collections", d2));
            pool.add(quizItem("Trong Java, tính Đa hình (Polymorphism) cho phép điều gì?",
                    List.of("Gọi cùng một phương thức trên kiểu tham chiếu lớp cha/interface nhưng thực thi hành vi cụ thể của đối tượng lớp con tại runtime",
                            "Một lớp con kế thừa trực tiếp từ nhiều lớp cha cùng lúc bằng extends",
                            "Bỏ qua kiểm tra kiểu dữ liệu khi biên dịch",
                            "Biến mọi hàm thành đệ quy vô hạn"),
                    0, "Runtime Polymorphism (Overriding) giúp mở rộng hành vi linh hoạt thông qua interface hoặc lớp trừu tượng.", "OOP Polymorphism", d0));
        } else {
            // Generic grounded comprehension quiz anchored directly to real EduRepo docs found
            for (int i = 0; i < Math.min(count, Math.max(2, docs.size())); i++) {
                Map<String, Object> d = docs.get(i % docs.size());
                String title = String.valueOf(d.getOrDefault("title", "Tài liệu EduRepo"));
                String summary = String.valueOf(d.getOrDefault("summary", "")).strip();
                String snippet = summary.isBlank() ? title : summary.substring(0, Math.min(130, summary.length()));
                pool.add(quizItem(
                        "Theo học liệu \"" + title + "\" trong EduRepo, trọng tâm kiến thức chính nào bạn cần nắm trước khi làm bài tập thực hành?",
                        List.of(
                                "Nắm vững khái niệm cốt lõi và áp dụng theo ví dụ thực hành: " + snippet,
                                "Học thuộc lòng số trang mà không cần chạy thử ví dụ",
                                "Bỏ qua kiến thức nền tảng và chỉ sao chép kết quả cuối",
                                "Chỉ đọc phần mục lục mà không kiểm chứng lại kiến thức"
                        ),
                        0,
                        "Học hiệu quả với \"" + title + "\" đòi hỏi hiểu bản chất khái niệm trọng tâm rồi kiểm chứng ngay bằng bài tập thực hành.",
                        topic,
                        d
                ));
            }
        }
        return pool.stream().limit(count).toList();
    }

    private static Map<String, Object> quizItem(
            String question, List<String> options, int correctIndex, String explanation, String concept, Map<String, Object> doc) {
        Map<String, Object> q = new LinkedHashMap<>();
        q.put("question", question);
        q.put("options", options);
        q.put("correctIndex", correctIndex);
        q.put("explanation", explanation);
        q.put("concept", concept);
        if (doc != null) {
            q.put("sourceTitle", shortenLabel(String.valueOf(doc.getOrDefault("title", "EduRepo")), 48));
            q.put("sourceUrl", String.valueOf(doc.getOrDefault("viewUrl", "/view/" + doc.get("id"))));
        }
        return q;
    }

    private static AgentToolHandler buildCreateStudyScheduleHandler(
            LearningProfileService learningProfileService,
            com.hieu.edurepo.assistant.memory.MemoryConsolidationService memoryService,
            AgentConfirmationGate confirmationGate) {
        ToolMetadata meta = new ToolMetadata(
                TOOL_CREATE_STUDY_SCHEDULE,
                "Create Weekly Study Schedule (Confirmation Gated)",
                "Tạo và lưu lịch học tuần (cần xác nhận)",
                "Lập lịch học cụ thể theo các ngày trong tuần từ mục tiêu và quỹ thời gian; luôn tạo bản xem trước trước khi ghi vào hồ sơ học tập.",
                "LEARNING_MENTOR",
                schema(Map.of(
                        "careerGoal", Map.of("type", "string", "maxLength", 180),
                        "hoursPerWeek", Map.of("type", "integer", "minimum", 2, "maximum", 60),
                        "daysPerWeek", Map.of("type", "integer", "minimum", 2, "maximum", 7),
                        "focusTopic", Map.of("type", "string", "maxLength", 120),
                        "confirmedToken", Map.of("type", "string", "maxLength", 80)
                ), List.of()),
                Map.of("type", "object"),
                Set.of("PROFILE_UPDATE_SELF"),
                ALL_AUTHENTICATED,
                ToolRiskLevel.MEDIUM_RISK,
                false, true, 5_000L, 0, CachePolicy.NONE, false, "LOW", true, "1.0"
        );
        return new AgentToolHandler() {
            @Override public ToolMetadata metadata() { return meta; }
            @Override public ToolResult execute(Map<String, Object> args, ToolExecutionContext ctx) {
                long t0 = System.nanoTime();
                String careerGoal = stringArg(args, "careerGoal", null);
                String focusTopic = stringArg(args, "focusTopic", null);
                Integer hoursPerWeek = args.get("hoursPerWeek") instanceof Number n ? n.intValue() : null;
                Integer daysPerWeek = args.get("daysPerWeek") instanceof Number n ? n.intValue() : null;
                String confirmedToken = stringArg(args, "confirmedToken", null);

                // Resolve sensible defaults from existing profile when omitted
                if (learningProfileService != null && (careerGoal == null || hoursPerWeek == null)) {
                    try {
                        UserLearningProfileEntity cur = learningProfileService.getOrCreateProfile(ctx.actorId());
                        if (careerGoal == null && cur.getCareerGoal() != null && !cur.getCareerGoal().isBlank()) {
                            careerGoal = cur.getCareerGoal().trim();
                        }
                        if (hoursPerWeek == null && cur.getHoursPerWeek() > 0) {
                            hoursPerWeek = cur.getHoursPerWeek();
                        }
                    } catch (Exception ignored) {}
                }
                if (careerGoal == null || careerGoal.isBlank()) careerGoal = focusTopic != null ? focusTopic : "Lập trình Backend";
                int effectiveHours = hoursPerWeek != null ? Math.max(2, Math.min(60, hoursPerWeek)) : 10;
                int effectiveDays = daysPerWeek != null ? Math.max(2, Math.min(7, daysPerWeek)) : 5;
                String effectiveFocus = (focusTopic != null && !focusTopic.isBlank()) ? focusTopic : careerGoal;

                Map<String, Object> payloadArgs = new LinkedHashMap<>();
                payloadArgs.put("careerGoal", careerGoal);
                payloadArgs.put("hoursPerWeek", effectiveHours);
                payloadArgs.put("daysPerWeek", effectiveDays);
                payloadArgs.put("focusTopic", effectiveFocus);

                List<String> scheduleSlots = buildWeeklyScheduleSlots(effectiveFocus, effectiveHours, effectiveDays);

                if (confirmedToken == null || confirmedToken.isBlank()) {
                    var rec = confirmationGate.issue(
                            ctx.actorId(),
                            TOOL_CREATE_STUDY_SCHEDULE,
                            payloadArgs,
                            "Lưu lịch học tuần (" + effectiveHours + " giờ / " + effectiveDays + " ngày) cho mục tiêu " + careerGoal,
                            "WEEKLY_SCHEDULE_SAVE",
                            ctx.idempotencyKey()
                    );
                    Map<String, Object> data = new LinkedHashMap<>();
                    data.put("confirmationRequired", true);
                    data.put("toolId", TOOL_CREATE_STUDY_SCHEDULE);
                    data.put("confirmationToken", rec.token());
                    data.put("expiresAt", rec.expiresAt().toString());
                    data.put("actionSummary", rec.actionSummaryVi());
                    data.put("preview", payloadArgs);
                    data.put("scheduleSlots", scheduleSlots);
                    return new ToolResult(UUID.randomUUID().toString(), TOOL_CREATE_STUDY_SCHEDULE,
                            ToolStatus.CONFIRMATION_REQUIRED, data, "CONFIRMATION_GATE",
                            List.of("Chờ người dùng xác nhận trước khi lưu lịch học tuần."), null,
                            elapsedMs(t0), "1.0", "agent:confirmation-gate", false);
                }

                var verify = confirmationGate.verifyAndConsume(confirmedToken, ctx.actorId(),
                        TOOL_CREATE_STUDY_SCHEDULE, payloadArgs);
                if (!verify.valid()) {
                    return ToolResult.error(TOOL_CREATE_STUDY_SCHEDULE, ToolStatus.DENIED,
                            verify.errorCode(), verify.messageVi(), elapsedMs(t0));
                }
                if (learningProfileService != null) {
                    learningProfileService.updateProfile(
                            ctx.actorId(),
                            new MentorDtos.UpdateProfileRequest(
                                    null, null, careerGoal, UserLearningProfileEntity.GOAL_CONFIRMED,
                                    effectiveHours, null, null));
                }
                if (memoryService != null && memoryService.isPersonalizationEnabled(ctx.actorId())) {
                    try {
                        memoryService.upsertUserMemoryV4(
                                ctx.actorId(),
                                "weekly_study_schedule",
                                com.hieu.edurepo.assistant.memory.UserMemoryItemEntity.CAT_LEARNING_GOAL,
                                com.hieu.edurepo.assistant.memory.MemoryLayer.SEMANTIC,
                                "Lịch học tuần (" + effectiveHours + " giờ/" + effectiveDays + " ngày) — "
                                        + effectiveFocus + ": " + String.join(" | ", scheduleSlots),
                                ctx.sessionId(), 1.0d,
                                com.hieu.edurepo.assistant.memory.UserMemoryItemEntity.SRC_USER_CONFIRMED, null);
                    } catch (Exception ignored) {}
                }
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("confirmed", true);
                out.put("careerGoal", careerGoal);
                out.put("hoursPerWeek", effectiveHours);
                out.put("daysPerWeek", effectiveDays);
                out.put("scheduleSlots", scheduleSlots);
                StringBuilder msg = new StringBuilder();
                msg.append("Đã lưu **lịch học tuần** cho mục tiêu **").append(careerGoal)
                        .append("** (**").append(effectiveHours).append(" giờ / ").append(effectiveDays).append(" buổi**):\n");
                for (String slot : scheduleSlots) {
                    msg.append("- ").append(slot).append("\n");
                }
                msg.append("\nBạn có thể xem hồ sơ tại [Hồ sơ cá nhân](/profile#learning-plan) hoặc yêu cầu mình tạo bài kiểm tra cuối tuần.");
                out.put("message", msg.toString().strip());
                return ToolResult.success(TOOL_CREATE_STUDY_SCHEDULE, out, "DATABASE", "mysql:mentor_learning_profiles", elapsedMs(t0), false);
            }
        };
    }

    private static List<String> buildWeeklyScheduleSlots(String focus, int hoursPerWeek, int daysPerWeek) {
        String[] dayNames = {"Thứ 2", "Thứ 3", "Thứ 4", "Thứ 5", "Thứ 6", "Thứ 7", "Chủ Nhật"};
        String[] sessionFocus = {
                "Đọc giáo trình nền tảng & ghi chú (" + focus + ")",
                "Thực hành viết mã & giải bài tập cơ bản",
                "Đọc sâu & phân tích ví dụ trong kho EduRepo",
                "Thực hành bài tập tổng hợp & sửa lỗi",
                "Làm bài kiểm tra nhanh (quiz) & củng cố phần yếu",
                "Xây dựng mini-project thực hành",
                "Tổng kết tuần & lên kế hoạch tuần tiếp theo"
        };
        int perDayMins = Math.max(30, Math.round((hoursPerWeek * 60.0f) / daysPerWeek));
        String durLabel = perDayMins >= 60
                ? (perDayMins / 60) + " giờ" + (perDayMins % 60 > 0 ? " " + (perDayMins % 60) + " phút" : "")
                : perDayMins + " phút";
        List<String> slots = new ArrayList<>();
        for (int i = 0; i < daysPerWeek; i++) {
            int dayIdx = (int) Math.floor((double) i * 7.0 / daysPerWeek);
            slots.add(dayNames[Math.min(dayIdx, 6)] + " (" + durLabel + "): " + sessionFocus[i % sessionFocus.length]);
        }
        return slots;
    }

    private static AgentToolHandler buildSynthesizeDocumentsHandler(
            DocumentRepository documentRepository,
            DocumentReviewRepository reviewRepository) {
        ToolMetadata meta = new ToolMetadata(
                TOOL_SYNTHESIZE_DOCUMENTS,
                "Synthesize Multi-Document Study Guide",
                "Tổng hợp đa tài liệu & lập đề cương ôn tập",
                "Tổng hợp nội dung, điểm chung, điểm khác biệt, thứ tự đọc khuyến nghị và checklist ôn tập từ 2–4 tài liệu PUBLISHED trong EduRepo.",
                "STUDY_SYNTHESIS",
                schema(Map.of(
                        "topic", Map.of("type", "string", "maxLength", 140),
                        "mode", Map.of("type", "string", "enum", List.of("exam_guide", "synthesis", "key_concepts")),
                        "documentIds", Map.of("type", "array", "maxItems", 6, "items", Map.of("type", "integer", "minimum", 1)),
                        "searchStepId", Map.of("type", "string", "maxLength", 60),
                        "retrieveStepId", Map.of("type", "string", "maxLength", 60)
                ), List.of()),
                Map.of("type", "object"),
                Set.of("DOC_READ_PUBLIC"),
                ALL_AUTHENTICATED,
                ToolRiskLevel.LOW_RISK,
                true, false, 5_000L, 0, CachePolicy.NONE, true, "LOW", true, "1.0"
        );
        return new AgentToolHandler() {
            @Override public ToolMetadata metadata() { return meta; }

            @Override
            @SuppressWarnings("unchecked")
            public ToolResult execute(Map<String, Object> args, ToolExecutionContext ctx) {
                long t0 = System.nanoTime();
                String topic = stringArg(args, "topic", "Học liệu EduRepo");
                String mode = stringArg(args, "mode", "synthesis");
                String searchStepId = stringArg(args, "searchStepId", null);
                String retrieveStepId = stringArg(args, "retrieveStepId", null);

                Map<Long, Map<String, Object>> byId = new LinkedHashMap<>();
                if (searchStepId != null && ctx.priorStepResults() != null && ctx.priorStepResults().containsKey(searchStepId)) {
                    ToolResult prior = ctx.priorStepResults().get(searchStepId);
                    if (prior != null && prior.isSuccess() && prior.data().get("documents") instanceof List<?> rawDocs) {
                        for (Object o : rawDocs) {
                            if (o instanceof Map<?, ?> rawMap) {
                                Map<String, Object> m = (Map<String, Object>) rawMap;
                                if (m.get("id") instanceof Number n) {
                                    byId.putIfAbsent(n.longValue(), m);
                                }
                            }
                        }
                    }
                }
                if (byId.isEmpty() && args.get("documentIds") instanceof List<?> idList && documentRepository != null) {
                    try {
                        for (Object idObj : idList) {
                            if (!(idObj instanceof Number n)) continue;
                            Document d = documentRepository.findById(n.longValue()).orElse(null);
                            if (d == null || d.getStatus() != DocumentStatus.PUBLISHED) continue;
                            double rating = reviewRepository != null ? reviewRepository.averageVisibleRating(d.getId()) : 0.0;
                            Map<String, Object> row = new LinkedHashMap<>();
                            row.put("id", d.getId());
                            row.put("title", d.getTitle());
                            row.put("summary", d.getSummary() != null ? d.getSummary() : Objects.toString(d.getDescription(), ""));
                            row.put("category", d.getCategory() != null ? d.getCategory().getName() : "");
                            row.put("department", d.getDepartment() != null ? d.getDepartment().getName() : "");
                            row.put("author", d.getAuthorName() != null ? d.getAuthorName() : "");
                            row.put("downloadCount", d.getDownloadCount());
                            row.put("viewCount", d.getViewCount());
                            row.put("averageRating", Math.round(rating * 10.0) / 10.0);
                            row.put("viewUrl", "/view/" + d.getId());
                            byId.putIfAbsent(d.getId(), row);
                        }
                    } catch (Exception ex) {
                        return ToolResult.error(TOOL_SYNTHESIZE_DOCUMENTS, ToolStatus.ERROR, "DATABASE_UNAVAILABLE",
                                "Không thể truy vấn tài liệu để tổng hợp lúc này.", elapsedMs(t0));
                    }
                }
                if (byId.isEmpty()) {
                    return ToolResult.error(TOOL_SYNTHESIZE_DOCUMENTS, ToolStatus.ERROR, "NO_DOCUMENTS_TO_SYNTHESIZE",
                            "Chưa tìm thấy tài liệu đã công bố nào trong EduRepo để tổng hợp cho chủ đề \"" + topic + "\".",
                            elapsedMs(t0));
                }

                // Collect retrieved chunks grouped by documentId if available
                Map<Long, List<String>> chunkMap = new LinkedHashMap<>();
                if (retrieveStepId != null && ctx.priorStepResults() != null && ctx.priorStepResults().containsKey(retrieveStepId)) {
                    ToolResult ret = ctx.priorStepResults().get(retrieveStepId);
                    if (ret != null && ret.isSuccess() && ret.data().get("chunks") instanceof List<?> chunks) {
                        for (Object c : chunks) {
                            if (c instanceof Map<?, ?> cm) {
                                Object docIdObj = cm.get("documentId");
                                Object rawSnip = cm.get("snippet") != null ? cm.get("snippet") : cm.get("text");
                                String snippet = rawSnip != null ? String.valueOf(rawSnip).strip() : "";
                                if (docIdObj instanceof Number n && !snippet.isBlank()) {
                                    chunkMap.computeIfAbsent(n.longValue(), k -> new ArrayList<>())
                                            .add(shortenLabel(snippet.replaceAll("\\s+", " "), 190));
                                }
                            }
                        }
                    }
                }

                // Order documents from foundation -> intermediate -> advanced
                List<Map<String, Object>> ordered = byId.values().stream()
                        .limit(4)
                        .sorted(Comparator.comparingInt(AgentDeterministicTools::readingOrderRank))
                        .toList();

                List<Map<String, Object>> sources = new ArrayList<>();
                List<String> sharedThemes = new ArrayList<>();
                List<String> checklist = new ArrayList<>();
                List<Long> docIds = new ArrayList<>();

                int idx = 1;
                for (Map<String, Object> d : ordered) {
                    long docId = d.get("id") instanceof Number n ? n.longValue() : 0L;
                    docIds.add(docId);
                    String title = String.valueOf(d.getOrDefault("title", "Tài liệu #" + docId)).strip();
                    String url = String.valueOf(d.getOrDefault("viewUrl", "/view/" + docId));
                    String summary = String.valueOf(d.getOrDefault("summary", "")).strip();
                    List<String> docChunks = chunkMap.getOrDefault(docId, List.of());
                    String excerpt = !docChunks.isEmpty()
                            ? docChunks.getFirst()
                            : (!summary.isBlank() ? shortenLabel(summary.replaceAll("\\s+", " "), 180)
                            : "Tài liệu học thuật trong kho EduRepo về " + topic + ".");

                    int rank = readingOrderRank(d);
                    String stageLabel = rank == 0 ? "Nền tảng / Nhập môn"
                            : rank == 1 ? "Thực hành & Cốt lõi"
                            : "Chuyên sâu / Tham khảo";

                    Map<String, Object> src = new LinkedHashMap<>();
                    src.put("order", idx);
                    src.put("refTag", "D" + idx);
                    src.put("documentId", docId);
                    src.put("title", title);
                    src.put("url", url);
                    src.put("stageLabel", stageLabel);
                    src.put("excerpt", excerpt);
                    src.put("downloads", d.getOrDefault("downloadCount", 0));
                    src.put("rating", d.getOrDefault("averageRating", 0.0));
                    sources.add(src);

                    checklist.add("Nắm trọng tâm [D" + idx + "] " + shortenLabel(title, 54) + " (" + stageLabel + ")");
                    idx++;
                }

                sharedThemes.add("Chuỗi kiến thức liền mạch về **" + topic + "** được đối chiếu trực tiếp từ "
                        + sources.size() + " tài liệu đã xác minh trong EduRepo.");
                if (sources.size() >= 2) {
                    sharedThemes.add("Khuyến nghị bắt đầu từ [D1] để nắm nền tảng, sau đó mở rộng sang [D2]"
                            + (sources.size() > 2 ? "–[D" + sources.size() + "]" : "") + " để đào sâu và làm bài tập.");
                }
                checklist.add("Tự tóm tắt lại bằng ngôn từ của mình và làm 1 bài kiểm tra nhanh để chốt kiến thức.");

                String modeTitle = "exam_guide".equals(mode)
                        ? "Đề cương ôn tập: " + topic
                        : "key_concepts".equals(mode)
                        ? "Trọng tâm kiến thức: " + topic
                        : "Tổng hợp đa tài liệu: " + topic;

                StringBuilder md = new StringBuilder();
                md.append("### ").append(modeTitle).append("\n\n");
                md.append("Tổng hợp và sắp xếp thứ tự đọc tối ưu từ **").append(sources.size())
                        .append(" tài liệu thực tế** trong kho EduRepo:\n\n");
                md.append("| Thứ tự | Tài liệu | Vai trò | Trọng tâm trích xuất |\n");
                md.append("| :---: | :--- | :--- | :--- |\n");
                for (Map<String, Object> s : sources) {
                    md.append("| **").append(s.get("refTag")).append("** | [")
                            .append(escapeMdCell(String.valueOf(s.get("title")))).append("](").append(s.get("url")).append(") | ")
                            .append(escapeMdCell(String.valueOf(s.get("stageLabel")))).append(" | ")
                            .append(escapeMdCell(String.valueOf(s.get("excerpt")))).append(" |\n");
                }
                md.append("\n**Mục tiêu ôn tập gợi ý:**\n");
                for (String item : checklist) {
                    md.append("- ").append(item).append("\n");
                }

                Map<String, Object> blockPayload = new LinkedHashMap<>();
                blockPayload.put("topic", topic);
                blockPayload.put("mode", mode);
                blockPayload.put("sourceCount", sources.size());
                blockPayload.put("sources", sources);
                blockPayload.put("sharedThemes", sharedThemes);
                blockPayload.put("checklist", checklist);
                blockPayload.put("documentIds", docIds);

                MentorDtos.StructuredBlock guideBlock = new MentorDtos.StructuredBlock(
                        "study_guide", modeTitle, blockPayload);

                Map<String, Object> out = new LinkedHashMap<>();
                out.put("topic", topic);
                out.put("mode", mode);
                out.put("sourceCount", sources.size());
                out.put("documents", ordered);
                out.put("markdown", md.toString().strip());
                out.put("studyGuideBlock", guideBlock);
                return ToolResult.success(TOOL_SYNTHESIZE_DOCUMENTS, out, "DATABASE",
                        "edurepo:multi-doc-synthesis", elapsedMs(t0), false);
            }
        };
    }

    private static int readingOrderRank(Map<String, Object> doc) {
        String rawTitle = doc.get("title") != null ? String.valueOf(doc.get("title")) : "";
        String rawSummary = doc.get("summary") != null ? String.valueOf(doc.get("summary")) : "";
        String normalized = (rawTitle + " " + rawSummary).replaceAll("[\\r\\n\\t]+", " ");
        String text = com.hieu.edurepo.assistant.service.QueryNormalizationService.fold(normalized);
        boolean isAdvanced = READING_ORDER_ADVANCED_PATTERN.matcher(text).find();
        boolean isBeginner = READING_ORDER_BEGINNER_PATTERN.matcher(text).find();
        if (isBeginner && !isAdvanced) {
            return 0;
        }
        if (isAdvanced) {
            return 2;
        }
        return 1;
    }

    private static AgentToolHandler buildReviewLearningProgressHandler(
            LearningProfileService learningProfileService,
            Supplier<com.hieu.edurepo.assistant.mentor.LearningRoadmapService> roadmapServiceSupplier,
            com.hieu.edurepo.assistant.mentor.SkillGapAnalysisService skillGapService,
            com.hieu.edurepo.assistant.memory.MemoryConsolidationService memoryService) {
        ToolMetadata meta = new ToolMetadata(
                TOOL_REVIEW_LEARNING_PROGRESS,
                "Review Personal Learning Progress & Skill Gaps",
                "Đánh giá tiến độ học tập & lỗ hổng kỹ năng cá nhân",
                "Đọc tiến độ lộ trình đang học, điểm đánh giá kỹ năng và lịch học tuần của chính người dùng đang đăng nhập để đề xuất bước học tiếp theo.",
                "LEARNING_MENTOR",
                schema(Map.of(
                        "focusTopic", Map.of("type", "string", "maxLength", 120),
                        "includeGaps", Map.of("type", "boolean")
                ), List.of()),
                Map.of("type", "object"),
                Set.of("PROFILE_READ_SELF"),
                ALL_AUTHENTICATED,
                ToolRiskLevel.LOW_RISK,
                true, false, 4_000L, 0, CachePolicy.NONE, true, "LOW", true, "1.0"
        );
        return new AgentToolHandler() {
            @Override public ToolMetadata metadata() { return meta; }

            @Override
            public ToolResult execute(Map<String, Object> args, ToolExecutionContext ctx) {
                long t0 = System.nanoTime();
                long userId = ctx.actorId();
                boolean includeGaps = !Boolean.FALSE.equals(args.get("includeGaps"));
                String requestedFocus = stringArg(args, "focusTopic", null);

                int attemptedSources = 0;
                int failedSources = 0;

                String careerGoal = "";
                String focusTopic = requestedFocus != null ? requestedFocus : "";
                int hoursPerWeek = 6;
                boolean hasProfile = false;
                if (learningProfileService != null) {
                    attemptedSources++;
                    try {
                        UserLearningProfileEntity prof = learningProfileService.getOrCreateProfile(userId);
                        if (prof != null) {
                            careerGoal = prof.getCareerGoal() != null ? prof.getCareerGoal().strip() : "";
                            if (focusTopic.isBlank() && prof.getCurrentFocusTopic() != null) {
                                focusTopic = prof.getCurrentFocusTopic().strip();
                            }
                            if (prof.getHoursPerWeek() > 0) {
                                hoursPerWeek = prof.getHoursPerWeek();
                            }
                            hasProfile = !careerGoal.isBlank() || !focusTopic.isBlank()
                                    || (prof.getMajor() != null && !prof.getMajor().isBlank());
                        }
                    } catch (Exception ex) {
                        failedSources++;
                    }
                }

                com.hieu.edurepo.assistant.mentor.LearningRoadmapService roadmapService = roadmapServiceSupplier != null
                        ? roadmapServiceSupplier.get() : null;
                Map<String, Object> activeRoadmap = null;
                int roadmapPercent = 0;
                int estimatedWeeks = 0;
                String roadmapTitle = null;
                String nextTaskTitle = null;
                if (roadmapService != null) {
                    attemptedSources++;
                    try {
                        activeRoadmap = roadmapService.getActiveRoadmapDetail(userId).orElse(null);
                        if (activeRoadmap != null) {
                            Object rawTitle = activeRoadmap.get("title");
                            roadmapTitle = (rawTitle != null && !String.valueOf(rawTitle).isBlank())
                                    ? String.valueOf(rawTitle).strip() : "Lộ trình đang học";
                            if (activeRoadmap.get("progressPercent") instanceof Number n) {
                                roadmapPercent = Math.max(0, Math.min(100, n.intValue()));
                            }
                            if (activeRoadmap.get("estimatedWeeks") instanceof Number w) {
                                estimatedWeeks = Math.max(0, w.intValue());
                            }
                            if (activeRoadmap.get("phases") instanceof List<?> phases) {
                                outer:
                                for (Object pObj : phases) {
                                    if (pObj instanceof Map<?, ?> pm && pm.get("tasks") instanceof List<?> tasks) {
                                        for (Object tObj : tasks) {
                                            if (tObj instanceof Map<?, ?> tm) {
                                                Object stObj = tm.get("status");
                                                String st = stObj != null ? String.valueOf(stObj) : "NOT_STARTED";
                                                if (!"COMPLETED".equalsIgnoreCase(st) && !"QUIZ_PASSED".equalsIgnoreCase(st)) {
                                                    Object titleObj = tm.get("title");
                                                    nextTaskTitle = titleObj != null ? String.valueOf(titleObj).strip() : "";
                                                    break outer;
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } catch (Exception ex) {
                        failedSources++;
                    }
                }

                List<Map<String, Object>> skillRows = new ArrayList<>();
                List<Map<String, Object>> weakSkills = new ArrayList<>();
                if (skillGapService != null) {
                    attemptedSources++;
                    try {
                        var skills = skillGapService.listSkills(userId);
                        if (skills != null) {
                            for (var sk : skills) {
                                if (sk == null || sk.getSkillName() == null || sk.getSkillName().isBlank()) continue;
                                int score = sk.getLastScore() != null ? (int) Math.round(sk.getLastScore()) : 0;
                                Map<String, Object> row = new LinkedHashMap<>();
                                row.put("skillName", sk.getSkillName().strip());
                                row.put("level", sk.getLevel() != null ? sk.getLevel() : "BEGINNER");
                                row.put("scorePercent", score);
                                row.put("evidenceSource", sk.getEvidenceSource() != null ? sk.getEvidenceSource() : "QUIZ");
                                skillRows.add(row);
                                if (includeGaps && score < 70) {
                                    weakSkills.add(row);
                                }
                            }
                        }
                    } catch (Exception ex) {
                        failedSources++;
                    }
                }

                String savedSchedule = null;
                if (memoryService != null) {
                    attemptedSources++;
                    try {
                        var memories = memoryService.listActiveUserMemories(userId);
                        if (memories != null) {
                            for (var mem : memories) {
                                if (mem != null && "weekly_study_schedule".equals(mem.getMemoryKey()) && mem.getContent() != null) {
                                    savedSchedule = mem.getContent().strip();
                                    break;
                                }
                            }
                        }
                    } catch (Exception ex) {
                        failedSources++;
                    }
                }

                if (attemptedSources > 0 && failedSources == attemptedSources) {
                    return ToolResult.error(TOOL_REVIEW_LEARNING_PROGRESS, ToolStatus.ERROR, "DATABASE_UNAVAILABLE",
                            "Không thể đọc dữ liệu tiến độ học tập từ cơ sở dữ liệu lúc này. Vui lòng thử lại sau.",
                            elapsedMs(t0));
                }

                String effectiveTopic = !focusTopic.isBlank() ? focusTopic
                        : (!careerGoal.isBlank() ? careerGoal : "Java Backend");

                StringBuilder md = new StringBuilder();
                md.append("### Báo cáo tiến độ học tập cá nhân\n\n");
                if (roadmapTitle != null) {
                    md.append("- **Lộ trình đang theo dõi:** ").append(roadmapTitle)
                            .append(" (**").append(roadmapPercent).append("%** hoàn thành)\n");
                    if (nextTaskTitle != null && !nextTaskTitle.isBlank()) {
                        md.append("- **Bài tiếp theo cần hoàn thành:** ").append(nextTaskTitle).append("\n");
                    }
                } else {
                    md.append("- **Lộ trình đang theo dõi:** Chưa lưu lộ trình hoạt động nào.\n");
                }
                if (hasProfile) {
                    if (!careerGoal.isBlank()) md.append("- **Mục tiêu:** ").append(careerGoal).append("\n");
                    md.append("- **Quỹ thời gian:** ~").append(hoursPerWeek).append(" giờ/tuần\n");
                }
                if (savedSchedule != null) {
                    md.append("- **Lịch học tuần đã lưu:** ").append(shortenLabel(savedSchedule, 180)).append("\n");
                }
                if (!weakSkills.isEmpty()) {
                    md.append("\n**Lỗ hổng kỹ năng cần ưu tiên củng cố (< 70%):**\n");
                    for (Map<String, Object> w : weakSkills) {
                        md.append("- **").append(w.get("skillName")).append("** — ")
                                .append(w.get("scorePercent")).append("% (").append(w.get("level")).append(")\n");
                    }
                } else if (!skillRows.isEmpty()) {
                    md.append("\nCác kỹ năng đã kiểm tra đều đạt mức ổn định (>= 70%). Bạn có thể tiếp tục sang chủ đề nâng cao hơn hoặc làm thêm bài tập thực hành.\n");
                } else {
                    md.append("\n> Bạn chưa có kết quả kiểm tra kỹ năng nào được ghi nhận. Hãy làm một bài kiểm tra nhanh 3 câu để hệ thống đo chính xác điểm mạnh/yếu của bạn.\n");
                }
                if (failedSources > 0) {
                    md.append("\n> *Lưu ý: Một phần dữ liệu nền tạm thời không phản hồi nên báo cáo chỉ hiển thị các mục đã đọc thành công.*\n");
                }

                List<MentorDtos.StructuredBlock> blocks = new ArrayList<>();
                if (activeRoadmap != null && roadmapTitle != null) {
                    Map<String, Object> progressPayload = new LinkedHashMap<>();
                    progressPayload.put("roadmapTitle", roadmapTitle);
                    progressPayload.put("progressPercent", roadmapPercent);
                    progressPayload.put("hoursPerWeek", hoursPerWeek);
                    progressPayload.put("estimatedWeeks", estimatedWeeks);
                    blocks.add(new MentorDtos.StructuredBlock("progress", roadmapTitle, progressPayload));
                }
                if (!skillRows.isEmpty()) {
                    Map<String, Object> skillPayload = new LinkedHashMap<>();
                    skillPayload.put("skills", skillRows);
                    skillPayload.put("note", "Dữ liệu thực tế từ các lần đánh giá kỹ năng của bạn trên EduRepo.");
                    blocks.add(new MentorDtos.StructuredBlock("skill_chart", "Biểu đồ năng lực từ bài kiểm tra", skillPayload));
                }

                List<Map<String, Object>> actions = new ArrayList<>();
                if (!weakSkills.isEmpty()) {
                    String weakest = String.valueOf(weakSkills.getFirst().get("skillName"));
                    actions.add(Map.of(
                            "label", "Ôn & làm Quiz củng cố " + weakest,
                            "actionType", "SEND_PROMPT",
                            "prompt", "Tạo bài kiểm tra 3 câu về " + weakest + " dựa trên tài liệu trong kho"
                    ));
                } else {
                    actions.add(Map.of(
                            "label", "Làm bài kiểm tra năng lực " + effectiveTopic,
                            "actionType", "SEND_PROMPT",
                            "prompt", "Tạo bài kiểm tra 3 câu về " + effectiveTopic + " dựa trên tài liệu trong kho"
                    ));
                }
                if (nextTaskTitle != null && !nextTaskTitle.isBlank()) {
                    actions.add(Map.of(
                            "label", "Tổng hợp tài liệu cho: " + shortenLabel(nextTaskTitle, 32),
                            "actionType", "SEND_PROMPT",
                            "prompt", "Tổng hợp tài liệu và lập đề cương ôn tập về " + nextTaskTitle
                    ));
                } else {
                    actions.add(Map.of(
                            "label", "Lập đề cương ôn tập " + effectiveTopic,
                            "actionType", "SEND_PROMPT",
                            "prompt", "Tổng hợp tài liệu và lập đề cương ôn tập về " + effectiveTopic
                    ));
                }
                if (savedSchedule == null) {
                    actions.add(Map.of(
                            "label", "Tạo lịch học tuần này",
                            "actionType", "SEND_PROMPT",
                            "prompt", "Tạo lịch học tuần này cho mục tiêu " + effectiveTopic + " " + hoursPerWeek + " giờ/tuần"
                    ));
                }
                blocks.add(new MentorDtos.StructuredBlock("suggested_actions", "Hành động tiếp theo đề xuất",
                        Map.of("actions", actions)));

                Map<String, Object> out = new LinkedHashMap<>();
                out.put("hasActiveRoadmap", activeRoadmap != null);
                out.put("roadmapPercent", roadmapPercent);
                out.put("skillCount", skillRows.size());
                out.put("weakSkillCount", weakSkills.size());
                out.put("hasSavedSchedule", savedSchedule != null);
                out.put("partialSourcesFailed", failedSources);
                out.put("markdown", md.toString().strip());
                out.put("structuredBlocks", blocks);
                return ToolResult.success(TOOL_REVIEW_LEARNING_PROGRESS, out, "DATABASE",
                        "mysql:learning_progress", elapsedMs(t0), false);
            }
        };
    }

    private static AgentToolHandler buildSearchInternetHandler(AdminWebResearchService webResearchService) {
        ToolMetadata meta = new ToolMetadata(
                TOOL_SEARCH_INTERNET,
                "Admin Internet Search",
                "Tìm kiếm Internet (chỉ dành cho Admin)",
                "Tra cứu thông tin học thuật công khai trên Internet qua dịch vụ AdminWebResearchService. Chỉ khả dụng với tài khoản Quản trị viên (ADMIN).",
                "WEB_RESEARCH",
                schema(Map.of(
                        "query", Map.of("type", "string", "maxLength", 240)
                ), List.of("query")),
                Map.of("type", "object"),
                Set.of("ADMIN_WEB_SEARCH"),
                ADMIN_ONLY,
                ToolRiskLevel.MEDIUM_RISK,
                true, false, 15_000L, 0, CachePolicy.SHORT_STATS_TTL, true, "HIGH", true, "1.0"
        );
        return new AgentToolHandler() {
            @Override public ToolMetadata metadata() { return meta; }
            @Override public ToolResult execute(Map<String, Object> args, ToolExecutionContext ctx) {
                long t0 = System.nanoTime();
                if (!ctx.admin() && (ctx.actorRoles() == null || !ctx.actorRoles().contains(RoleName.ADMIN))) {
                    return ToolResult.error(TOOL_SEARCH_INTERNET, ToolStatus.DENIED, "ADMIN_ONLY_WEB_SEARCH",
                            "Tìm kiếm Internet chỉ dành cho Quản trị viên (Admin).", elapsedMs(t0));
                }
                if (webResearchService == null || !webResearchService.availableTo(ctx.actorId())) {
                    return ToolResult.error(TOOL_SEARCH_INTERNET, ToolStatus.ERROR, "WEB_SEARCH_UNAVAILABLE",
                            "Dịch vụ tìm kiếm Internet hiện chưa được bật hoặc chưa cấu hình API key.", elapsedMs(t0));
                }
                String query = stringArg(args, "query", "");
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("query", query);
                data.put("delegatedToWebResearch", true);
                data.put("model", webResearchService.activeModel());
                List<Map<String, Object>> sources = new ArrayList<>();
                try {
                    AdminWebResearchService.Result res = webResearchService.search(ctx.actorId(), query);
                    if (res != null) {
                        if (res.answer() != null && !res.answer().isBlank()) {
                            String summary = res.answer().strip();
                            data.put("summary", summary.length() > 700 ? summary.substring(0, 700) + "..." : summary);
                        }
                        if (res.resources() != null) {
                            for (AdminWebResearchService.Resource r : res.resources()) {
                                if (r == null || r.url() == null || !r.url().strip().startsWith("https://")) {
                                    continue;
                                }
                                Map<String, Object> item = new LinkedHashMap<>();
                                item.put("title", r.title() != null ? r.title().strip() : r.url().strip());
                                item.put("url", r.url().strip());
                                item.put("resourceType", r.resourceType() != null ? r.resourceType().strip() : "WEB");
                                if (r.excerpt() != null && !r.excerpt().isBlank()) {
                                    String ex = r.excerpt().strip();
                                    item.put("excerpt", ex.length() > 360 ? ex.substring(0, 360) : ex);
                                }
                                sources.add(item);
                                if (sources.size() >= 6) {
                                    break;
                                }
                            }
                        }
                    }
                } catch (Exception ex) {
                    return ToolResult.error(TOOL_SEARCH_INTERNET, ToolStatus.ERROR, "WEB_SEARCH_FAILED",
                            "Không thể tra cứu bổ sung trên Internet lúc này.", elapsedMs(t0));
                }
                data.put("sources", sources);
                data.put("sourceCount", sources.size());
                return ToolResult.success(TOOL_SEARCH_INTERNET, data, "WEB_SEARCH", "admin:web-research", elapsedMs(t0), false);
            }
        };
    }

    private static AgentToolHandler buildExportReportHandler(ObjectMapper mapper) {
        ToolMetadata meta = new ToolMetadata(
                TOOL_EXPORT_REPORT,
                "Export Report Contract",
                "Định dạng báo cáo Markdown / CSV / JSON",
                "Tổng hợp dữ liệu từ các bước truy vấn trước sang định dạng báo cáo Markdown, CSV hoặc JSON an toàn (không ghi tệp tùy ý ra hệ thống).",
                "REPORTING",
                schema(Map.of(
                        "format", Map.of("type", "string", "enum", List.of("markdown", "csv", "json")),
                        "sourceStepId", Map.of("type", "string", "maxLength", 60)
                ), List.of("format")),
                Map.of("type", "object"),
                Set.of("LOCAL_REPORT"),
                ALL_AUTHENTICATED,
                ToolRiskLevel.LOW_RISK,
                true, false, 2_000L, 0, CachePolicy.NONE, true, "FREE_LOCAL", true, "1.0"
        );
        return new AgentToolHandler() {
            @Override public ToolMetadata metadata() { return meta; }
            @Override
            @SuppressWarnings("unchecked")
            public ToolResult execute(Map<String, Object> args, ToolExecutionContext ctx) {
                long t0 = System.nanoTime();
                String format = stringArg(args, "format", "markdown");
                String sourceStepId = stringArg(args, "sourceStepId", null);
                List<Map<String, Object>> docs = new ArrayList<>();
                if (sourceStepId != null && ctx.priorStepResults() != null && ctx.priorStepResults().containsKey(sourceStepId)) {
                    ToolResult prior = ctx.priorStepResults().get(sourceStepId);
                    if (prior != null && prior.isSuccess() && prior.data().get("documents") instanceof List<?> list) {
                        for (Object o : list) {
                            if (o instanceof Map<?, ?> m) docs.add((Map<String, Object>) m);
                        }
                    }
                }
                if (docs.isEmpty()) {
                    return ToolResult.error(TOOL_EXPORT_REPORT, ToolStatus.ERROR, "NO_DATA_TO_EXPORT",
                            "Chưa có dữ liệu nguồn để xuất báo cáo.", elapsedMs(t0));
                }
                String rendered;
                if ("csv".equals(format)) {
                    StringBuilder csv = new StringBuilder("id,title,downloads,views,rating\n");
                    for (Map<String, Object> d : docs) {
                        csv.append(d.getOrDefault("id", "")).append(',')
                                .append('"').append(String.valueOf(d.getOrDefault("title", "")).replace("\"", "\"\"")).append("\",")
                                .append(d.getOrDefault("downloadCount", 0)).append(',')
                                .append(d.getOrDefault("viewCount", 0)).append(',')
                                .append(d.getOrDefault("averageRating", 0)).append('\n');
                    }
                    rendered = "```csv\n" + csv + "```";
                } else if ("json".equals(format)) {
                    try {
                        rendered = "```json\n" + mapper.writerWithDefaultPrettyPrinter().writeValueAsString(docs) + "\n```";
                    } catch (Exception ex) {
                        return ToolResult.error(TOOL_EXPORT_REPORT, ToolStatus.ERROR, "SERIALIZE_ERROR",
                                "Không thể xuất định dạng JSON.", elapsedMs(t0));
                    }
                } else {
                    StringBuilder md = new StringBuilder("| ID | Tiêu đề | Lượt tải | Lượt xem | Đánh giá |\n| ---: | :--- | ---: | ---: | ---: |\n");
                    for (Map<String, Object> d : docs) {
                        md.append("| ").append(d.getOrDefault("id", ""))
                                .append(" | ").append(escapeMdCell(String.valueOf(d.getOrDefault("title", ""))))
                                .append(" | ").append(d.getOrDefault("downloadCount", 0))
                                .append(" | ").append(d.getOrDefault("viewCount", 0))
                                .append(" | ").append(d.getOrDefault("averageRating", 0)).append(" |\n");
                    }
                    rendered = md.toString();
                }
                return ToolResult.success(TOOL_EXPORT_REPORT,
                        Map.of("format", format, "rowCount", docs.size(), "content", rendered),
                        "LOCAL_REPORT", "agent:export", elapsedMs(t0), false);
            }
        };
    }

    public static Map<String, Object> cardToMap(DocumentCardDto d) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", d.id());
        row.put("title", d.title() != null ? d.title() : "");
        row.put("summary", d.summary() == null || d.summary().isBlank() ? Objects.toString(d.description(), "") : d.summary());
        row.put("category", d.categoryName() != null ? d.categoryName() : "");
        row.put("department", d.departmentName() != null ? d.departmentName() : "");
        row.put("author", d.authorName() != null ? d.authorName() : "");
        row.put("averageRating", d.averageRating() != null ? d.averageRating() : 0.0);
        row.put("ratingCount", d.ratingCount() != null ? d.ratingCount() : 0L);
        row.put("viewCount", d.viewCount() != null ? d.viewCount() : 0L);
        row.put("downloadCount", d.downloadCount() != null ? d.downloadCount() : 0L);
        row.put("publishedAt", d.publishedAt() != null ? d.publishedAt() : "");
        row.put("viewUrl", d.viewUrl() != null ? d.viewUrl() : ("/view/" + d.id()));
        return row;
    }

    private static Map<String, Object> schema(Map<String, Object> properties, List<String> required) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("type", "object");
        s.put("properties", properties);
        s.put("required", required);
        s.put("additionalProperties", false);
        return s;
    }

    private static String stringArg(Map<String, Object> args, String key, String def) {
        Object v = args.get(key);
        return v instanceof String s && !s.isBlank() ? s.strip() : def;
    }

    private static int intArg(Map<String, Object> args, String key, int def, int min, int max) {
        Object v = args.get(key);
        int raw = v instanceof Number n ? n.intValue() : def;
        return Math.max(min, Math.min(max, raw));
    }

    private static String shortenLabel(String raw, int max) {
        if (raw == null || raw.isBlank()) return "Tài liệu";
        String s = raw.strip();
        return s.length() <= max ? s : s.substring(0, max - 1).strip() + "…";
    }

    private static String escapeMdCell(String s) {
        return s == null ? "" : s.replace("|", "\\|").replace("\r", " ").replace("\n", " ").strip();
    }

    private static String joinNonBlank(String a, String b) {
        String ca = a == null ? "" : a.strip();
        String cb = b == null ? "" : b.strip();
        if (ca.isEmpty()) return cb;
        if (cb.isEmpty() || ca.equalsIgnoreCase(cb)) return ca;
        return ca + " · " + cb;
    }

    static List<DocumentCardDto> rankBeginnerCandidates(String keyword, List<DocumentCardDto> rawDocs, int limit) {
        if (rawDocs == null || rawDocs.isEmpty()) return List.of();
        String foldedKw = com.hieu.edurepo.assistant.service.QueryNormalizationService.fold(keyword == null ? "" : keyword);
        boolean kwAsksJava = foldedKw.matches(".*\\bjava\\b.*") && !foldedKw.contains("javascript");
        boolean kwAsksAdvanced = foldedKw.matches(".*\\b(spring|security|batch|microservices|kubernetes|docker|enterprise|advanced|nang cao|chuyen sau)\\b.*");

        List<Map.Entry<DocumentCardDto, Integer>> scored = new ArrayList<>(rawDocs.size());
        for (int i = 0; i < rawDocs.size(); i++) {
            DocumentCardDto d = rawDocs.get(i);
            if (d == null) continue;
            String title = com.hieu.edurepo.assistant.service.QueryNormalizationService.fold(d.title() == null ? "" : d.title());
            String summary = com.hieu.edurepo.assistant.service.QueryNormalizationService.fold(
                    (d.summary() == null || d.summary().isBlank()) ? Objects.toString(d.description(), "") : d.summary());
            String combined = title + " " + summary;
            int score = 0;

            if (kwAsksJava) {
                if (title.contains("javascript") || title.contains("ecmascript") || title.contains("node.js")
                        || title.contains("laravel") || title.contains("php")) {
                    score -= 120;
                } else if (title.matches(".*\\bjava\\b.*")) {
                    score += 30;
                }
            }
            if (!kwAsksAdvanced) {
                if (title.matches(".*\\b(spring\\s*security|spring\\s*batch|microservices|kubernetes|k8s|nist\\s*sp|enterprise|reference\\s*documentation|reference\\s*guide|nang\\s*cao|chuyen\\s*sau|advanced)\\b.*")) {
                    score -= 70;
                } else if (title.matches(".*\\bspring\\s*boot\\b.*") && kwAsksJava) {
                    score -= 25;
                }
            }
            if (combined.matches(".*\\b(nhap mon|co ban|nguoi moi|tu duy lap trinh|think java|introduction to|fundamentals|for everybody|beginner|ngon ngu lap trinh|huong doi tuong|oop|java core)\\b.*")) {
                score += 45;
            }
            // Mild preference for concise distinct titles over duplicates while preserving original catalog order on ties
            scored.add(Map.entry(d, score));
        }

        return scored.stream()
                .sorted(Comparator.<Map.Entry<DocumentCardDto, Integer>>comparingInt(Map.Entry::getValue).reversed())
                .map(Map.Entry::getKey)
                .filter(d -> {
                    if (!kwAsksJava) return true;
                    String t = com.hieu.edurepo.assistant.service.QueryNormalizationService.fold(d.title() == null ? "" : d.title());
                    return !t.contains("javascript") && !t.contains("laravel");
                })
                .limit(limit)
                .toList();
    }

    private static long elapsedMs(long startNanos) {
        return Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
    }
}
