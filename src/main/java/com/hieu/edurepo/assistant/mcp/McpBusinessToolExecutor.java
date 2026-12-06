package com.hieu.edurepo.assistant.mcp;

import com.hieu.edurepo.assistant.dto.AssistantData.IndexCorpusSummary;
import com.hieu.edurepo.assistant.dto.AssistantData.IndexStatus;
import com.hieu.edurepo.assistant.retrieval.AssistantIndexService;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.retrieval.AssistantStore;
import com.hieu.edurepo.assistant.retrieval.CatalogSearchService;
import com.hieu.edurepo.assistant.model.RoutingResult.CatalogSortType;
import com.hieu.edurepo.assistant.dto.DocumentCardDto;
import com.hieu.edurepo.assistant.dto.DocumentSearchRequest;
import com.hieu.edurepo.assistant.dto.DocumentSearchResponse;
import com.hieu.edurepo.assistant.mcp.McpModels.McpToolDefinition;
import com.hieu.edurepo.assistant.service.AdminUserQueryService;
import com.hieu.edurepo.assistant.retrieval.AssistantMonitoringService;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.entity.ApprovalHistory;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.DocumentVersion;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.ReviewAction;
import com.hieu.edurepo.repository.ApprovalHistoryRepository;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.DocumentReviewRepository;
import com.hieu.edurepo.repository.DocumentVersionRepository;
import com.hieu.edurepo.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;

/**
 * Bộ thực thi nghiệp vụ phía MCP Server cho các công cụ chỉ đọc của EduRepo.
 *
 * Bảo đảm an toàn:
 * - Allowlist chỉ gồm công cụ tra cứu, thống kê và đọc metadata.
 * - Danh tính người dùng luôn lấy từ actorId đã ký & xác thực bởi server; từ chối mọi tham số giả mạo
 *   ownerId, userId, role, reviewerId, actorId.
 * - Kiểm tra vai trò và quyền truy cập tài liệu trực tiếp trên DB trước và sau khi thực thi.
 * - Giới hạn page/limit, độ dài tham số, timeout thực thi và dung lượng JSON đầu ra; trả DTO gọn,
 *   không lộ entity JPA, filePath nội bộ hay dữ liệu cá nhân ngoài phạm vi.
 */
@Service
public class McpBusinessToolExecutor {

    private static final Logger log = LoggerFactory.getLogger(McpBusinessToolExecutor.class);
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");
    private static final int MAX_PARAM_CHARS = 120;
    private static final int MAX_LIMIT = 10;
    private static final int MAX_PAGE = 20;
    private static final int MAX_RAW_ARGS_CHARS = 1200;

    public static final String TOOL_SEARCH_PUBLISHED_DOCUMENTS = AssistantToolRegistry.TOOL_SEARCH_PUBLISHED_DOCUMENTS;
    public static final String TOOL_GET_DOCUMENT_METADATA = AssistantToolRegistry.TOOL_GET_DOCUMENT_METADATA;
    public static final String TOOL_LIST_MY_DOCUMENTS = AssistantToolRegistry.TOOL_LIST_MY_DOCUMENTS;
    public static final String TOOL_GET_MY_DOCUMENT_REVIEW_STATUS = AssistantToolRegistry.TOOL_GET_MY_DOCUMENT_REVIEW_STATUS;
    public static final String TOOL_LIST_ASSIGNED_REVIEW_DOCUMENTS = AssistantToolRegistry.TOOL_LIST_REVIEW_DOCUMENTS;
    public static final String TOOL_GET_ADMIN_INDEX_SUMMARY = AssistantToolRegistry.TOOL_GET_ADMIN_INDEX_SUMMARY;

    public static final Set<String> ALLOWED_TOOLS = Set.of(
            TOOL_SEARCH_PUBLISHED_DOCUMENTS,
            TOOL_GET_DOCUMENT_METADATA,
            TOOL_LIST_MY_DOCUMENTS,
            TOOL_GET_MY_DOCUMENT_REVIEW_STATUS,
            TOOL_LIST_ASSIGNED_REVIEW_DOCUMENTS,
            TOOL_GET_ADMIN_INDEX_SUMMARY,
            AdminUserQueryService.SUMMARY, AdminUserQueryService.ROLES,
            AdminUserQueryService.SEARCH, AdminUserQueryService.ACCESS
    );

    public static final Set<String> FORBIDDEN_IDENTITY_PARAMS = Set.of(
            "userId", "ownerId", "user_id", "owner_id",
            "role", "roles", "reviewerId", "reviewer_id",
            "actorId", "actor_id", "callerRole", "callerId", "authorities", "principal"
    );

    private static final List<DocumentStatus> REVIEW_QUEUE_STATUSES = List.of(
            DocumentStatus.SUBMITTED,
            DocumentStatus.RESUBMITTED,
            DocumentStatus.UNDER_REVIEW,
            DocumentStatus.APPROVED
    );

    private static final Map<String, Object> READ_ONLY_ANNOTATIONS = Map.of(
            "readOnlyHint", true,
            "destructiveHint", false,
            "idempotentHint", true,
            "openWorldHint", false
    );

    public record ExecutionOutcome(
            boolean isError,
            String errorCode,
            String message,
            Map<String, Object> structuredContent,
            String serializedJson
    ) {}

    private final DocumentRepository documentRepository;
    private final DocumentReviewRepository reviewRepository;
    private final DocumentVersionRepository versionRepository;
    private final ApprovalHistoryRepository approvalHistoryRepository;
    private final UserRepository userRepository;
    private final CatalogSearchService catalogSearchService;
    private final AssistantIndexService assistantIndexService;
    private final AssistantStore assistantStore;
    private final AssistantProperties properties;
    private final ObjectMapper json;
    private final TransactionTemplate readOnlyTx;
    private final AdminUserQueryService adminUsers;

    public McpBusinessToolExecutor(DocumentRepository documentRepository,
                                   DocumentReviewRepository reviewRepository,
                                   DocumentVersionRepository versionRepository,
                                   ApprovalHistoryRepository approvalHistoryRepository,
                                   UserRepository userRepository,
                                   CatalogSearchService catalogSearchService,
                                   AssistantIndexService assistantIndexService,
                                   AssistantStore assistantStore,
                                   AssistantProperties properties,
                                   ObjectMapper json,
                                   PlatformTransactionManager transactionManager,
                                   AdminUserQueryService adminUsers) {
        this.documentRepository = documentRepository;
        this.reviewRepository = reviewRepository;
        this.versionRepository = versionRepository;
        this.approvalHistoryRepository = approvalHistoryRepository;
        this.userRepository = userRepository;
        this.catalogSearchService = catalogSearchService;
        this.assistantIndexService = assistantIndexService;
        this.assistantStore = assistantStore;
        this.properties = properties;
        this.json = json;
        this.adminUsers = adminUsers;
        this.readOnlyTx = new TransactionTemplate(transactionManager);
        this.readOnlyTx.setReadOnly(true);
    }

    /**
     * Trả danh sách mô tả công cụ MCP chỉ đọc mà tài khoản {@code actorId} được phép sử dụng.
     */
    public List<McpToolDefinition> listAuthorizedTools(long actorId) {
        User actor = actorId <= 0 ? null : userRepository.findById(actorId).orElse(null);
        if (actor == null || !actor.isEnabled() || actor.getDeletedAt() != null) {
            return List.of();
        }
        return allDefinitions().stream()
                .filter(def -> AssistantDataAuthorization.canUseTool(actor, def.name()))
                .toList();
    }

    public List<McpToolDefinition> allDefinitions() {
        return List.of(
                new McpToolDefinition(
                        TOOL_SEARCH_PUBLISHED_DOCUMENTS,
                        "Tìm tài liệu đã xuất bản (PUBLISHED) mà người dùng được xem theo từ khóa, khoa/bộ môn và phân trang.",
                        schema(Map.of(
                                "keyword", Map.of("type", "string", "description", "Từ khóa chủ đề cần tìm (tối đa 120 ký tự)"),
                                "department", Map.of("type", "string", "description", "Tên khoa hoặc bộ môn cần lọc (tùy chọn)"),
                                "page", Map.of("type", "integer", "description", "Trang kết quả, bắt đầu từ 1 (mặc định 1)"),
                                "limit", Map.of("type", "integer", "description", "Số lượng tài liệu mỗi trang, từ 1 đến 10 (mặc định 5)")
                        ), List.of()),
                        READ_ONLY_ANNOTATIONS
                ),
                new McpToolDefinition(
                        TOOL_GET_DOCUMENT_METADATA,
                        "Xem tiêu đề, phiên bản và trạng thái chỉ mục RAG của một tài liệu sau khi kiểm tra quyền xem.",
                        schema(Map.of(
                                "documentId", Map.of("type", "integer", "description", "ID số dương của tài liệu cần xem"),
                                "titleKeyword", Map.of("type", "string", "description", "Từ khóa tiêu đề nếu chưa có ID (tùy chọn)")
                        ), List.of()),
                        READ_ONLY_ANNOTATIONS
                ),
                new McpToolDefinition(
                        TOOL_LIST_MY_DOCUMENTS,
                        "Chỉ Admin. Liệt kê các tài liệu do chính tài khoản đang đăng nhập tải lên, hỗ trợ lọc trạng thái và phân trang.",
                        schema(Map.of(
                                "status", Map.of("type", "string", "description", "Lọc theo trạng thái tài liệu: DRAFT, SUBMITTED, RESUBMITTED, UNDER_REVIEW, REVISION_REQUIRED, APPROVED, PUBLISHED, REJECTED, ARCHIVED"),
                                "page", Map.of("type", "integer", "description", "Trang kết quả, bắt đầu từ 1 (mặc định 1)"),
                                "limit", Map.of("type", "integer", "description", "Số lượng tài liệu mỗi trang, từ 1 đến 10 (mặc định 5)")
                        ), List.of()),
                        READ_ONLY_ANNOTATIONS
                ),
                new McpToolDefinition(
                        TOOL_GET_MY_DOCUMENT_REVIEW_STATUS,
                        "Chỉ Admin. Xem trạng thái xét duyệt và nhận xét kiểm duyệt được phép công khai cho tài liệu của chính người dùng đang đăng nhập.",
                        schema(Map.of(
                                "documentId", Map.of("type", "integer", "description", "ID tài liệu cụ thể của bạn (tùy chọn)"),
                                "titleKeyword", Map.of("type", "string", "description", "Từ khóa tiêu đề tài liệu của bạn (tùy chọn)"),
                                "limit", Map.of("type", "integer", "description", "Số lượng tài liệu tối đa cần xem, từ 1 đến 5 (mặc định 5)")
                        ), List.of()),
                        READ_ONLY_ANNOTATIONS
                ),
                new McpToolDefinition(
                        TOOL_LIST_ASSIGNED_REVIEW_DOCUMENTS,
                        "Chỉ Admin. Liệt kê các tài liệu trong hàng chờ kiểm duyệt theo quy trình hiện có.",
                        schema(Map.of(
                                "page", Map.of("type", "integer", "description", "Trang kết quả, bắt đầu từ 1 (mặc định 1)"),
                                "limit", Map.of("type", "integer", "description", "Số lượng tài liệu mỗi trang, từ 1 đến 10 (mặc định 5)")
                        ), List.of()),
                        READ_ONLY_ANNOTATIONS
                ),
                new McpToolDefinition(
                        TOOL_GET_ADMIN_INDEX_SUMMARY,
                        "Chỉ Admin. Trả thống kê trạng thái chỉ mục RAG: sẵn sàng, chờ, đang xử lý, lỗi, cũ hoặc chưa lập chỉ mục.",
                        schema(Map.of(), List.of()),
                        READ_ONLY_ANNOTATIONS
                ),
                adminDefinition(AdminUserQueryService.SUMMARY, "Thống kê tài khoản và số thành viên theo vai trò.",
                        Map.of()),
                adminDefinition(AdminUserQueryService.ROLES, "Tra cứu vai trò và quyền theo chức năng.", Map.of()),
                adminDefinition(AdminUserQueryService.SEARCH, "Tìm tài khoản theo username, họ tên hoặc bộ lọc.",
                        Map.of("keyword", Map.of("type", "string", "maxLength", 100),
                                "roleFilter", Map.of("type", "string", "enum",
                                        Arrays.stream(RoleName.values()).map(RoleName::name).toList()),
                                "enabled", Map.of("type", "boolean"), "locked", Map.of("type", "boolean"),
                                "page", Map.of("type", "integer", "minimum", 0, "maximum", 10000),
                                "limit", Map.of("type", "integer", "minimum", 1, "maximum", 20),
                                "sort", Map.of("type", "string", "enum", List.of("username,asc", "username,desc", "id,desc")))),
                new McpToolDefinition(AdminUserQueryService.ACCESS,
                        "Chỉ Admin. Tra cứu đúng một tài khoản bằng username hoặc targetUserId. targetUserId là đối tượng tra cứu.",
                        Map.of("type", "object", "additionalProperties", false,
                                "properties", Map.of("username", Map.of("type", "string", "minLength", 1, "maxLength", 255),
                                        "targetUserId", Map.of("type", "integer", "minimum", 1)),
                                "oneOf", List.of(Map.of("required", List.of("username")),
                                        Map.of("required", List.of("targetUserId")))),
                        READ_ONLY_ANNOTATIONS
                )
        );
    }

    /**
     * Thực thi một công cụ MCP chỉ đọc với kiểm tra quyền, kiểm tra tham số, timeout và giới hạn đầu ra.
     */
    public ExecutionOutcome execute(long actorId, String toolName, JsonNode argsNode) {
        long started = System.nanoTime();
        String safeName = toolName == null ? "" : toolName.strip();
        if (!ALLOWED_TOOLS.contains(safeName)) {
            log.warn("MCP server rejected disallowed tool: actorId={}", actorId);
            return errorOutcome("TOOL_NOT_ALLOWED", "Công cụ không nằm trong danh sách chỉ đọc được phép.");
        }
        if (actorId <= 0) {
            return errorOutcome("AUTH_REQUIRED", "Yêu cầu phiên đăng nhập hợp lệ.");
        }

        JsonNode args = (argsNode == null || argsNode.isNull()) ? json.createObjectNode() : argsNode;
        if (!args.isObject()) {
            return errorOutcome("INVALID_ARGUMENT", "Tham số công cụ phải là JSON object.");
        }
        String rawArgs = json.writeValueAsString(args);
        if (rawArgs.length() > MAX_RAW_ARGS_CHARS) {
            return errorOutcome("ARGS_TOO_LARGE", "Tham số công cụ vượt quá giới hạn kích thước cho phép.");
        }
        if (containsForbiddenIdentityKey(args)) {
            log.warn("MCP server rejected forbidden identity argument: requestId={} actorId={} tool={}",
                    MDC.get("requestId"), actorId, safeName);
            return errorOutcome("FORBIDDEN_PARAMETER",
                    "Không được phép truyền ownerId, userId hoặc role qua tham số công cụ.");
        }

        User actor = userRepository.findById(actorId).orElse(null);
        if (actor == null || !actor.isEnabled() || actor.getDeletedAt() != null) {
            return errorOutcome("SESSION_EXPIRED", "Phiên đăng nhập không còn hiệu lực.");
        }
        if (!AssistantDataAuthorization.canUseTool(actor, safeName)) {
            log.warn("MCP server denied tool access: requestId={} actorId={} tool={}",
                    MDC.get("requestId"), actorId, safeName);
            return errorOutcome("ACCESS_DENIED", accessDeniedMessage(safeName));
        }

        int timeoutSec = Math.max(1, Math.min(properties.getToolTimeoutSeconds(), properties.getMcp().getTimeoutSeconds()));
        ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
        try {
            Future<Map<String, Object>> future = executor.submit(() -> {
                Map<String, Object> result = readOnlyTx.execute(status -> dispatch(actorId, safeName, args));
                return result != null ? result : Map.of("error", "TOOL_EMPTY", "message", "Không nhận được dữ liệu từ công cụ.");
            });
            Map<String, Object> payload = future.get(timeoutSec, TimeUnit.SECONDS);

            // Kiểm tra lại vai trò và quyền tài liệu sau thực thi để phòng trường hợp quyền đổi đồng thời
            Boolean stillAuthorized = readOnlyTx.execute(status -> {
                User latestActor = userRepository.findById(actorId).orElse(null);
                if (!AssistantDataAuthorization.canUseTool(latestActor, safeName)) {
                    return null;
                }
                Long checkedDocId = positiveId(args, "documentId");
                if (checkedDocId != null) {
                    Document latestDoc = documentRepository.findById(checkedDocId).orElse(null);
                    return switch (safeName) {
                        case TOOL_GET_DOCUMENT_METADATA -> AssistantDataAuthorization.canReadMetadata(latestActor, latestDoc);
                        case TOOL_GET_MY_DOCUMENT_REVIEW_STATUS -> AssistantDataAuthorization.canReadOwnSubmission(latestActor, latestDoc);
                        default -> true;
                    };
                }
                return true;
            });
            if (stillAuthorized == null) {
                return errorOutcome("ACCESS_DENIED", "Quyền truy cập đã thay đổi. Vui lòng thử lại.");
            }
            if (!stillAuthorized) {
                payload = Map.of("found", false, "code", "NOT_FOUND_OR_FORBIDDEN",
                        "message", "Không tìm thấy tài liệu phù hợp hoặc bạn không có quyền xem.");
            }

            boolean payloadError = payload.containsKey("error");
            String errorCode = payloadError ? String.valueOf(payload.get("error")) : null;
            String message = payload.containsKey("message") ? String.valueOf(payload.get("message")) : "";
            boolean adminQuery = AdminUserQueryService.TOOLS.contains(safeName);
            // This larger bound is for direct admin presentation only. The tools are excluded from model discovery.
            int maxChars = adminQuery ? 32_000 : properties.getMaxToolOutputChars();
            Map<String, Object> boundedPayload = boundPayloadToMaxChars(payload, maxChars);
            String serialized = clampJson(json.writeValueAsString(boundedPayload), maxChars);
            int resultCount = payload.get("items") instanceof List<?> items ? items.size() : payloadError ? 0 : 1;
            log.info("MCP tool executed: requestId={} actorRef={} tool={} isError={} results={} outputChars={} durationMs={}",
                    MDC.get("requestId"), AssistantMonitoringService.safeId(Long.toString(actorId)),
                    safeName, payloadError, resultCount, serialized.length(), elapsedMs(started));
            return new ExecutionOutcome(payloadError, errorCode, message, boundedPayload, serialized);
        } catch (TimeoutException e) {
            log.warn("MCP tool timeout: requestId={} actorId={} tool={} timeoutSeconds={}",
                    MDC.get("requestId"), actorId, safeName, timeoutSec);
            return errorOutcome("TOOL_TIMEOUT", "Tra cứu dữ liệu qua MCP quá thời gian chờ.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return errorOutcome("TOOL_INTERRUPTED", "Tác vụ tra cứu MCP bị gián đoạn.");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            log.warn("MCP tool execution failed: requestId={} actorId={} tool={} causeType={}",
                    MDC.get("requestId"), actorId, safeName, cause.getClass().getSimpleName());
            return errorOutcome("TOOL_EXECUTION_FAILED", "Không thể lấy dữ liệu từ dịch vụ nghiệp vụ lúc này.");
        } catch (Exception e) {
            log.warn("MCP tool unexpected failure: requestId={} actorId={} tool={} causeType={}",
                    MDC.get("requestId"), actorId, safeName, e.getClass().getSimpleName());
            return errorOutcome("TOOL_ERROR", "Không thể xử lý kết quả công cụ MCP.");
        } finally {
            executor.shutdownNow();
        }
    }

    private Map<String, Object> dispatch(long actorId, String toolName, JsonNode args) {
        if (AdminUserQueryService.TOOLS.contains(toolName)) return adminUsers.execute(actorId, toolName, args);
        User currentUser = userRepository.findById(actorId).orElse(null);
        if (currentUser == null || !currentUser.isEnabled() || currentUser.getDeletedAt() != null) {
            return Map.of("error", "SESSION_EXPIRED", "message", "Tài khoản không còn hiệu lực.");
        }
        if (!AssistantDataAuthorization.canUseTool(currentUser, toolName)) {
            return Map.of("error", "ACCESS_DENIED", "message", accessDeniedMessage(toolName));
        }
        return switch (toolName) {
            case TOOL_SEARCH_PUBLISHED_DOCUMENTS -> searchPublishedDocuments(args);
            case TOOL_GET_DOCUMENT_METADATA -> getDocumentMetadata(currentUser, args);
            case TOOL_LIST_MY_DOCUMENTS -> listMyDocuments(currentUser, args);
            case TOOL_GET_MY_DOCUMENT_REVIEW_STATUS -> getMyDocumentReviewStatus(currentUser, args);
            case TOOL_LIST_ASSIGNED_REVIEW_DOCUMENTS -> listAssignedReviewDocuments(args);
            case TOOL_GET_ADMIN_INDEX_SUMMARY -> getAdminIndexSummary();
            default -> Map.of("error", "TOOL_NOT_ALLOWED", "message", "Công cụ không được hỗ trợ.");
        };
    }

    private Map<String, Object> searchPublishedDocuments(JsonNode args) {
        String keyword = sanitizeParam(args.path("keyword").asString(""));
        String department = sanitizeParam(args.path("department").asString(""));
        int page = boundedPage(args);
        int limit = boundedLimit(args, 5, MAX_LIMIT);

        int fetchUpTo = Math.min(50, page * limit + 1);
        DocumentSearchResponse res = catalogSearchService.search(
                new DocumentSearchRequest(keyword, CatalogSortType.SEARCH, fetchUpTo, null,
                        department.isBlank() ? null : department),
                "MCP_SEARCH_PUBLISHED_DOCUMENTS", null);

        List<DocumentCardDto> all = res.documents() == null ? List.of() : res.documents();
        int fromIdx = (page - 1) * limit;
        List<DocumentCardDto> slice = fromIdx >= all.size()
                ? List.of()
                : all.subList(fromIdx, Math.min(all.size(), fromIdx + limit));
        boolean hasNext = all.size() > fromIdx + slice.size();

        List<Map<String, Object>> docs = new ArrayList<>();
        for (DocumentCardDto d : slice) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", d.id());
            item.put("title", d.title());
            item.put("author", d.authorName() != null && !d.authorName().isBlank() ? d.authorName() : "Chưa rõ");
            item.put("category", d.categoryName() != null ? d.categoryName() : "Chưa phân loại");
            item.put("department", d.departmentName() != null ? d.departmentName() : "");
            item.put("averageRating", d.averageRating() != null ? d.averageRating() : 0.0);
            item.put("ratingCount", d.ratingCount() != null ? d.ratingCount() : 0L);
            item.put("viewCount", d.viewCount() != null ? d.viewCount() : 0L);
            item.put("downloadCount", d.downloadCount() != null ? d.downloadCount() : 0L);
            item.put("publishedAt", d.publishedAt() != null ? d.publishedAt() : "");
            item.put("viewUrl", d.viewUrl() != null ? d.viewUrl() : "/view/" + d.id());
            item.put("detailUrl", "/repository/" + d.id());
            item.put("downloadUrl", d.downloadUrl() != null ? d.downloadUrl() : "/download/" + d.id());
            docs.add(item);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("keyword", keyword);
        out.put("department", department);
        out.put("page", page);
        out.put("limit", limit);
        out.put("total", docs.size());
        out.put("hasNext", hasNext);
        out.put("documents", docs);
        return out;
    }

    private Map<String, Object> getDocumentMetadata(User currentUser, JsonNode args) {
        Long docId = positiveId(args, "documentId");
        String titleKeyword = sanitizeParam(args.path("titleKeyword").asString(""));

        if (docId == null && titleKeyword.isBlank()) {
            return Map.of("error", "MISSING_INFO",
                    "message", "Vui lòng cung cấp documentId hoặc từ khóa tiêu đề tài liệu cần tra cứu.");
        }

        Document doc = null;
        if (docId != null) {
            doc = documentRepository.findById(docId).orElse(null);
        } else {
            String pattern = "%" + titleKeyword.toLowerCase(Locale.ROOT) + "%";
            List<Document> found = documentRepository.searchPublishedByPattern(pattern, PageRequest.of(0, 1));
            if (!found.isEmpty()) doc = found.getFirst();
        }

        if (doc == null || !AssistantDataAuthorization.canReadMetadata(currentUser, doc)) {
            return Map.of("found", false, "code", "NOT_FOUND_OR_FORBIDDEN",
                    "message", "Không tìm thấy tài liệu phù hợp hoặc bạn không có quyền xem.");
        }

        double avgRating = reviewRepository.averageVisibleRating(doc.getId());
        long ratingCount = reviewRepository.countByDocumentIdAndHiddenFalse(doc.getId());
        List<DocumentVersion> versions = versionRepository.findByDocumentIdOrderByVersionNumberDesc(doc.getId());
        int currentVersion = versions.isEmpty() ? 1 : versions.getFirst().getVersionNumber();

        String indexStatus = "NOT_INDEXED";
        String indexCode = null;
        String indexRetrievalMode = "KEYWORD_FALLBACK";
        int chunkCount = 0;
        if (doc.getStatus() == DocumentStatus.PUBLISHED && assistantIndexService != null) {
            try {
                IndexStatus st = assistantIndexService.status(doc.getId());
                indexStatus = st.status();
                indexCode = st.code();
                indexRetrievalMode = st.retrieval();
                chunkCount = st.chunks();
            } catch (RuntimeException ignored) {
                indexStatus = "NOT_INDEXED";
            }
        } else if (doc.getStatus() == DocumentStatus.PUBLISHED) {
            var rows = assistantStore.query(
                    "select status, chunk_count from assistant_indexes where document_id=? and scope_type='PUBLIC' order by created_at desc limit 1",
                    (r, n) -> Map.<String, Object>of("status", r.getString("status"), "chunkCount", r.getInt("chunk_count")),
                    doc.getId());
            if (!rows.isEmpty()) {
                indexStatus = String.valueOf(rows.getFirst().get("status"));
                chunkCount = ((Number) rows.getFirst().get("chunkCount")).intValue();
            }
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("found", true);
        out.put("id", doc.getId());
        out.put("title", doc.getTitle());
        out.put("status", doc.getStatus().name());
        out.put("statusLabel", doc.getStatus().getLabel());
        out.put("author", doc.getAuthorName() != null && !doc.getAuthorName().isBlank() ? doc.getAuthorName() : "Chưa rõ");
        out.put("uploader", doc.getCreatedBy() != null ? doc.getCreatedBy().getFullName() : "Chưa rõ");
        out.put("category", doc.getCategory() != null ? doc.getCategory().getName() : "Chưa phân loại");
        out.put("department", doc.getDepartment() != null ? doc.getDepartment().getName() : "Chưa gán bộ môn");
        out.put("faculty", (doc.getDepartment() != null && doc.getDepartment().getFaculty() != null)
                ? doc.getDepartment().getFaculty().getName() : "Chưa gán khoa");
        out.put("versionNumber", currentVersion);
        out.put("totalVersions", Math.max(1, versions.size()));
        out.put("viewCount", doc.getViewCount());
        out.put("downloadCount", doc.getDownloadCount());
        out.put("averageRating", Math.round(avgRating * 10.0) / 10.0);
        out.put("ratingCount", ratingCount);
        out.put("fileName", doc.getFileName() != null ? doc.getFileName() : "");
        out.put("fileType", doc.getFileType() != null ? doc.getFileType() : "");
        out.put("indexStatus", indexStatus);
        if (indexCode != null) out.put("indexCode", indexCode);
        out.put("indexRetrievalMode", indexRetrievalMode);
        out.put("chunkCount", chunkCount);
        out.put("publishedAt", doc.getPublishedAt() != null ? doc.getPublishedAt().format(DATE_FMT) : "");
        out.put("viewUrl", doc.getStatus() == DocumentStatus.PUBLISHED ? "/view/" + doc.getId()
                : AssistantDataAuthorization.canReadOwnSubmission(currentUser, doc) ? "/documents/" + doc.getId()
                : "/reviews/" + doc.getId());
        return out;
    }

    private Map<String, Object> listMyDocuments(User currentUser, JsonNode args) {
        int page = boundedPage(args);
        int limit = boundedLimit(args, 5, MAX_LIMIT);
        String rawStatus = sanitizeParam(args.path("status").asString(""));
        DocumentStatus statusFilter = null;
        if (!rawStatus.isBlank()) {
            try {
                statusFilter = DocumentStatus.valueOf(rawStatus.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException invalid) {
                return Map.of("error", "INVALID_ARGUMENT",
                        "message", "Trạng thái tài liệu không hợp lệ. Giá trị hợp lệ: DRAFT, SUBMITTED, RESUBMITTED, UNDER_REVIEW, REVISION_REQUIRED, APPROVED, PUBLISHED, REJECTED, ARCHIVED.");
            }
        }

        Page<Document> pageResult = documentRepository.searchByOwner(
                currentUser.getId(),
                "",
                statusFilter,
                null,
                null,
                null,
                PageRequest.of(page - 1, limit, Sort.by(Sort.Direction.DESC, "createdAt", "id"))
        );

        List<Map<String, Object>> docs = new ArrayList<>();
        for (Document doc : pageResult.getContent()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("documentId", doc.getId());
            item.put("title", doc.getTitle());
            item.put("status", doc.getStatus().name());
            item.put("statusLabel", doc.getStatus().getLabel());
            item.put("updatedAt", doc.getUpdatedAt() != null ? doc.getUpdatedAt().format(DATE_FMT) : "");
            item.put("url", doc.getStatus() == DocumentStatus.PUBLISHED
                    ? "/view/" + doc.getId()
                    : "/documents/" + doc.getId());
            docs.add(item);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ownerFullName", currentUser.getFullName() != null ? currentUser.getFullName() : currentUser.getUsername());
        out.put("statusFilter", statusFilter == null ? "" : statusFilter.name());
        out.put("page", page);
        out.put("limit", limit);
        out.put("total", pageResult.getTotalElements());
        out.put("hasNext", pageResult.hasNext());
        out.put("documents", docs);
        return out;
    }

    private Map<String, Object> getMyDocumentReviewStatus(User currentUser, JsonNode args) {
        Long docId = positiveId(args, "documentId");
        String titleKeyword = sanitizeParam(args.path("titleKeyword").asString(""));
        int limit = boundedLimit(args, 5, 5);

        List<Document> targetDocs = new ArrayList<>();
        if (docId != null) {
            Document doc = documentRepository.findById(docId).orElse(null);
            if (doc == null || !AssistantDataAuthorization.canReadOwnSubmission(currentUser, doc)) {
                return Map.of("found", false, "code", "NOT_FOUND_OR_FORBIDDEN",
                        "message", "Không tìm thấy tài liệu phù hợp thuộc tài khoản của bạn.");
            }
            targetDocs.add(doc);
        } else {
            targetDocs.addAll(documentRepository.findByCreatedByIdAndTitleContainingIgnoreCaseOrderByCreatedAtDesc(
                    currentUser.getId(), titleKeyword, PageRequest.of(0, limit)));
        }

        List<Map<String, Object>> items = new ArrayList<>();
        for (Document d : targetDocs) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("documentId", d.getId());
            item.put("title", d.getTitle());
            item.put("status", d.getStatus().name());
            item.put("statusLabel", d.getStatus().getLabel());
            item.put("submittedAt", d.getSubmittedAt() != null ? d.getSubmittedAt().format(DATE_FMT) : "");
            item.put("updatedAt", d.getUpdatedAt() != null ? d.getUpdatedAt().format(DATE_FMT) : "");
            item.put("publishedAt", d.getPublishedAt() != null ? d.getPublishedAt().format(DATE_FMT) : "");
            item.put("url", d.getStatus() == DocumentStatus.PUBLISHED
                    ? "/view/" + d.getId()
                    : "/documents/" + d.getId());

            List<ApprovalHistory> histories = approvalHistoryRepository.findByDocumentIdOrderByCreatedAtAsc(d.getId());
            if (!histories.isEmpty()) {
                ApprovalHistory latest = histories.getLast();
                Map<String, Object> rev = new LinkedHashMap<>();
                rev.put("action", latest.getAction() != null ? latest.getAction().name() : "");
                rev.put("newStatus", latest.getNewStatus() != null ? latest.getNewStatus().getLabel() : "");
                if (visibleToSubmitter(latest) && latest.getComment() != null && !latest.getComment().isBlank()) {
                    rev.put("comment", truncate(latest.getComment(), 240));
                }
                rev.put("reviewedAt", latest.getCreatedAt() != null ? latest.getCreatedAt().format(DATE_FMT) : "");
                item.put("latestReview", rev);
            }
            items.add(item);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("found", !items.isEmpty());
        out.put("ownerFullName", currentUser.getFullName() != null ? currentUser.getFullName() : currentUser.getUsername());
        out.put("totalMatched", items.size());
        out.put("documents", items);
        return out;
    }

    private Map<String, Object> listAssignedReviewDocuments(JsonNode args) {
        int page = boundedPage(args);
        int limit = boundedLimit(args, 5, MAX_LIMIT);
        Page<Document> queue = documentRepository.searchReviewQueue(
                REVIEW_QUEUE_STATUSES, "", null, PageRequest.of(page - 1, limit));

        List<Map<String, Object>> docs = new ArrayList<>();
        for (Document doc : queue.getContent()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("documentId", doc.getId());
            item.put("title", doc.getTitle());
            item.put("status", doc.getStatus().name());
            item.put("statusLabel", doc.getStatus().getLabel());
            item.put("uploader", doc.getCreatedBy() != null ? doc.getCreatedBy().getFullName() : "Chưa rõ");
            item.put("submittedAt", doc.getSubmittedAt() != null ? doc.getSubmittedAt().format(DATE_FMT) : "");
            item.put("url", "/reviews/" + doc.getId());
            docs.add(item);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("page", page);
        out.put("limit", limit);
        out.put("total", queue.getTotalElements());
        out.put("hasNext", queue.hasNext());
        out.put("documents", docs);
        return out;
    }

    private Map<String, Object> getAdminIndexSummary() {
        IndexCorpusSummary summary = assistantIndexService.corpusSummary();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("overallStatus", summary.status());
        out.put("algorithm", summary.algorithm());
        out.put("publishedDocuments", summary.publishedDocuments());
        out.put("ready", summary.ready());
        out.put("queued", summary.queued());
        out.put("processing", summary.processing());
        out.put("failed", summary.failed());
        out.put("staleOrUnindexed", summary.staleOrUnindexed());
        out.put("hybridReady", summary.hybridReady());
        out.put("keywordFallback", summary.keywordFallback());
        return out;
    }

    private static boolean containsForbiddenIdentityKey(JsonNode node) {
        if (node == null || node.isNull()) return false;
        if (node.isObject()) {
            for (String field : FORBIDDEN_IDENTITY_PARAMS) {
                if (node.has(field)) return true;
            }
            for (var entry : node.properties()) {
                if (containsForbiddenIdentityKey(entry.getValue())) return true;
            }
        } else if (node.isArray()) {
            for (JsonNode child : node) {
                if (containsForbiddenIdentityKey(child)) return true;
            }
        }
        return false;
    }

    private static String accessDeniedMessage(String toolName) {
        return switch (toolName) {
            case TOOL_GET_ADMIN_INDEX_SUMMARY ->
                    "Chức năng thống kê chỉ mục toàn kho chỉ dành cho quản trị viên (ADMIN).";
            case TOOL_LIST_ASSIGNED_REVIEW_DOCUMENTS ->
                    "Danh sách tài liệu kiểm duyệt trong chatbot chỉ dành cho quản trị viên (ADMIN).";
            case TOOL_LIST_MY_DOCUMENTS, TOOL_GET_MY_DOCUMENT_REVIEW_STATUS ->
                    "Chức năng tra cứu tài liệu gửi duyệt trong chatbot chỉ dành cho quản trị viên (ADMIN).";
            default -> "Bạn không có quyền sử dụng công cụ này.";
        };
    }

    private static boolean visibleToSubmitter(ApprovalHistory history) {
        return history.getAction() == ReviewAction.REVISION_REQUESTED
                || history.getAction() == ReviewAction.REJECTED
                || history.getAction() == ReviewAction.APPROVED
                || history.getAction() == ReviewAction.PUBLISHED;
    }

    private static McpToolDefinition adminDefinition(String name, String description, Map<String, Object> properties) {
        return new McpToolDefinition(name, "Chỉ Admin. " + description, schema(properties, List.of()),
                READ_ONLY_ANNOTATIONS);
    }

    private static Map<String, Object> schema(Map<String, Object> properties, List<String> required) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("type", "object");
        params.put("properties", properties);
        params.put("required", required);
        params.put("additionalProperties", false);
        return params;
    }

    private ExecutionOutcome errorOutcome(String code, String message) {
        Map<String, Object> payload = Map.of("error", code, "message", message);
        String serialized = json.writeValueAsString(payload);
        return new ExecutionOutcome(true, code, message, payload, serialized);
    }

    private static int boundedPage(JsonNode args) {
        if (!args.hasNonNull("page") || !args.get("page").canConvertToInt()) return 1;
        return Math.max(1, Math.min(MAX_PAGE, args.get("page").asInt(1)));
    }

    private static int boundedLimit(JsonNode args, int defaultVal, int maxVal) {
        if (!args.hasNonNull("limit") || !args.get("limit").canConvertToInt()) return defaultVal;
        return Math.max(1, Math.min(maxVal, args.get("limit").asInt(defaultVal)));
    }

    private static Long positiveId(JsonNode args, String field) {
        return args.hasNonNull(field) && args.get(field).canConvertToLong() && args.get(field).asLong() > 0
                ? args.get(field).asLong() : null;
    }

    private static String sanitizeParam(String value) {
        if (value == null) return "";
        String cleaned = value.replaceAll("[\\p{Cntrl}&&[^\n\t]]", "").strip();
        return cleaned.length() > MAX_PARAM_CHARS ? cleaned.substring(0, MAX_PARAM_CHARS) : cleaned;
    }

    private static String truncate(String value, int maxLen) {
        if (value == null) return "";
        String s = value.strip();
        return s.length() <= maxLen ? s : s.substring(0, maxLen) + "...";
    }

    private Map<String, Object> boundPayloadToMaxChars(Map<String, Object> payload, int maxChars) {
        int limit = Math.max(200, maxChars);
        String raw = json.writeValueAsString(payload);
        if (raw.length() <= limit) return payload;
        if (payload.get("documents") instanceof List<?> docs && !docs.isEmpty()) {
            Map<String, Object> copy = new LinkedHashMap<>(payload);
            List<Object> trimmed = new ArrayList<>(docs);
            while (!trimmed.isEmpty()) {
                trimmed.removeLast();
                copy.put("documents", List.copyOf(trimmed));
                copy.put("truncated", true);
                if (json.writeValueAsString(copy).length() <= limit) {
                    return copy;
                }
            }
        }
        return Map.of("truncated", true, "maxChars", limit,
                "message", "Kết quả vượt giới hạn kích thước đầu ra công cụ.");
    }

    private String clampJson(String jsonStr, int maxChars) {
        if (jsonStr == null) return "{}";
        int limit = Math.max(200, maxChars);
        if (jsonStr.length() <= limit) return jsonStr;
        try {
            int previewLimit = Math.max(40, limit - 90);
            String preview = jsonStr.substring(0, Math.min(jsonStr.length(), previewLimit));
            String wrapped = json.writeValueAsString(Map.of(
                    "truncated", true,
                    "maxChars", limit,
                    "preview", preview
            ));
            if (wrapped.length() <= limit) return wrapped;
        } catch (Exception ignored) {}
        return "{\"truncated\":true,\"message\":\"TOOL_OUTPUT_TRUNCATED\"}";
    }

    private static long elapsedMs(long startedNanos) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos);
    }
}
