package com.hieu.edurepo.assistant.agent;

import com.hieu.edurepo.assistant.agent.AgentModels.*;
import com.hieu.edurepo.assistant.dto.DocumentCardDto;
import com.hieu.edurepo.assistant.dto.DocumentSearchRequest;
import com.hieu.edurepo.assistant.dto.DocumentSearchResponse;
import com.hieu.edurepo.assistant.mcp.AssistantDataAuthorization;
import com.hieu.edurepo.assistant.mentor.LearningProfileService;
import com.hieu.edurepo.assistant.mentor.entity.UserLearningProfileEntity;
import com.hieu.edurepo.assistant.model.RoutingResult.CatalogSortType;
import com.hieu.edurepo.assistant.retrieval.AssistantStore;
import com.hieu.edurepo.assistant.retrieval.CatalogSearchService;
import com.hieu.edurepo.assistant.retrieval.DocumentRetrievalService;
import com.hieu.edurepo.assistant.service.AdminWebResearchService;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.DocumentReviewRepository;
import com.hieu.edurepo.repository.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.ObjectMapper;

import java.sql.Timestamp;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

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
    public static final String TOOL_SEARCH_INTERNET = AgentPermissionGuard.TOOL_SEARCH_INTERNET;
    public static final String TOOL_EXPORT_REPORT = "export_report_contract";

    private static final ZoneId VIETNAM_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");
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
            @Autowired(required = false) AdminWebResearchService webResearchService,
            LocalCalculationEngine calculationEngine,
            AgentConfirmationGate confirmationGate,
            AgentPermissionGuard permissionGuard,
            ObjectMapper objectMapper
    ) {
        return createDefaultHandlers(
                catalogSearchService, documentRepository, reviewRepository, userRepository,
                assistantStore, retrievalService, learningProfileService, webResearchService,
                calculationEngine, confirmationGate, permissionGuard, objectMapper, Clock.system(VIETNAM_ZONE)
        );
    }

    /** Factory usable directly in Spring and in lightweight unit tests without Boot context. */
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
        Clock effectiveClock = clock == null ? Clock.system(VIETNAM_ZONE) : clock;
        ObjectMapper mapper = objectMapper == null ? tools.jackson.databind.json.JsonMapper.builder().build() : objectMapper;
        List<AgentToolHandler> list = new ArrayList<>();

        list.add(buildSearchDocumentsHandler(catalogSearchService));
        list.add(buildGetDocumentDetailsHandler(documentRepository, reviewRepository, userRepository));
        list.add(buildRetrieveChunksHandler(retrievalService, permissionGuard, assistantStore));
        list.add(buildDocumentStatisticsHandler(assistantStore, documentRepository, effectiveClock));
        list.add(buildCompareDocumentsHandler(documentRepository, reviewRepository));
        list.add(buildCalculateExpressionHandler(calculationEngine));
        list.add(buildChartDataHandler(mapper));
        list.add(buildDiagramTemplateHandler());
        list.add(buildLearningProfileHandler(learningProfileService));
        list.add(buildRecommendDocumentsHandler(catalogSearchService, learningProfileService));
        list.add(buildSubmitDocumentPreviewHandler(confirmationGate));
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
                int limit = intArg(args, "limit", 5, 1, 20);
                CatalogSortType sortType = switch (sortBy) {
                    case "downloads" -> CatalogSortType.MOST_DOWNLOADED;
                    case "views" -> CatalogSortType.MOST_VIEWED;
                    case "rating" -> CatalogSortType.TOP_RATED;
                    case "newest" -> CatalogSortType.LATEST;
                    default -> CatalogSortType.SEARCH;
                };
                try {
                    DocumentSearchResponse resp = catalogSearchService.search(
                            new DocumentSearchRequest(keyword, sortType, limit, null, dept),
                            "AGENT_SEARCH_DOCUMENTS", ctx.requestId());
                    List<DocumentCardDto> docs = resp.documents() == null ? List.of() : resp.documents().stream().limit(limit).toList();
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

                StringBuilder md = new StringBuilder();
                md.append("| Tài liệu");
                for (String col : selectedCols) {
                    md.append(" | ").append(switch (col) {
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
                    String pub = escapeMdCell(String.valueOf(d.getOrDefault("publishedAt", "—")));
                    md.append("| [").append(title).append("](").append(url).append(")");
                    for (String col : selectedCols) {
                        String val = switch (col) {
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

    private static AgentToolHandler buildLearningProfileHandler(LearningProfileService learningProfileService) {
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
                    data.put("hasConfiguredProfile",
                            (p.getMajor() != null && !p.getMajor().isBlank())
                                    || !careerGoal.isBlank()
                                    || !focusTopic.isBlank());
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
                                sources.add(item);
                                if (sources.size() >= 5) {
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

    private static long elapsedMs(long startNanos) {
        return Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
    }
}
