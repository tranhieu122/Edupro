package com.hieu.edurepo.assistant.mcp;

import com.hieu.edurepo.assistant.retrieval.AssistantStore;
import com.hieu.edurepo.assistant.retrieval.AssistantMonitoringService;
import com.hieu.edurepo.assistant.retrieval.CatalogSearchService;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.assistant.model.RoutingResult;
import com.hieu.edurepo.assistant.model.RoutingResult.CatalogSortType;
import com.hieu.edurepo.assistant.dto.DocumentCardDto;
import com.hieu.edurepo.assistant.dto.DocumentSearchRequest;
import com.hieu.edurepo.assistant.dto.DocumentSearchResponse;
import com.hieu.edurepo.entity.ApprovalHistory;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.DocumentVersion;
import com.hieu.edurepo.entity.SubmitterRequest;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.repository.ApprovalHistoryRepository;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.DocumentReviewRepository;
import com.hieu.edurepo.repository.DocumentVersionRepository;
import com.hieu.edurepo.repository.SubmitterRequestRepository;
import com.hieu.edurepo.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;

/**
 * Danh mục và bộ thực thi công cụ chỉ đọc (Read-only Tool Calling) cho chatbot EduRepo.
 *
 * Nguyên tắc bảo mật:
 * - Chỉ cho phép gọi các công cụ nằm trong allowlist (ALLOWED_TOOLS).
 * - Danh tính người dùng (ownerId) luôn lấy từ phiên đăng nhập đã xác thực ở backend,
 *   tuyệt đối không nhận userId từ tham số do model sinh ra.
 * - Giới hạn độ dài tham số đầu vào, thời gian thực thi (toolTimeoutSeconds) và kích thước JSON đầu ra (maxToolOutputChars).
 * - Chỉ trả DTO/Map rút gọn; không trả entity JPA, không lộ filePath nội bộ hay email nhạy cảm của người dùng khác.
 */
@Service
public class AssistantToolRegistry {

    private static final Logger log = LoggerFactory.getLogger(AssistantToolRegistry.class);
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");
    private static final int MAX_PARAM_CHARS = 120;
    private static final ThreadLocal<Long> CURRENT_OWNER = new ThreadLocal<>();

    public static <T> T withOwner(long ownerId, java.util.function.Supplier<T> action) {
        Long previous = CURRENT_OWNER.get();
        if (ownerId > 0) {
            CURRENT_OWNER.set(ownerId);
        } else {
            CURRENT_OWNER.remove();
        }
        try {
            return action.get();
        } finally {
            if (previous != null) {
                CURRENT_OWNER.set(previous);
            } else {
                CURRENT_OWNER.remove();
            }
        }
    }

    public static Long currentOwnerId() {
        return CURRENT_OWNER.get();
    }

    public static final String TOOL_GET_DOCUMENT_METADATA = "get_document_metadata";
    public static final String TOOL_GET_MY_DOCUMENT_REVIEW_STATUS = "get_my_document_review_status";
    public static final String TOOL_GET_MY_SUBMITTER_REQUEST_STATUS = "get_my_submitter_request_status";
    public static final String TOOL_SEARCH_PUBLISHED_DOCUMENTS = "search_published_documents";
    public static final String TOOL_LIST_MY_DOCUMENTS = "list_my_documents";
    public static final String TOOL_LIST_REVIEW_DOCUMENTS = "list_assigned_review_documents";
    public static final String TOOL_GET_REVIEW_DOCUMENT = "get_assigned_review_document";
    public static final String TOOL_GET_ADMIN_INDEX_SUMMARY = "get_admin_index_summary";
    public static final String TOOL_LIST_PENDING_SUBMITTER_REQUESTS = "list_pending_submitter_requests";

    public static final Set<String> ALLOWED_TOOLS = Set.of(
            TOOL_GET_DOCUMENT_METADATA,
            TOOL_GET_MY_DOCUMENT_REVIEW_STATUS,
            TOOL_GET_MY_SUBMITTER_REQUEST_STATUS,
            TOOL_SEARCH_PUBLISHED_DOCUMENTS,
            TOOL_LIST_MY_DOCUMENTS,
            TOOL_LIST_REVIEW_DOCUMENTS,
            TOOL_GET_REVIEW_DOCUMENT,
            TOOL_GET_ADMIN_INDEX_SUMMARY,
            TOOL_LIST_PENDING_SUBMITTER_REQUESTS
    );

    public record ToolExecutionResult(String toolName, String jsonOutput, boolean success, long durationMs) {}

    private final DocumentRepository documentRepository;
    private final DocumentReviewRepository reviewRepository;
    private final DocumentVersionRepository versionRepository;
    private final ApprovalHistoryRepository approvalHistoryRepository;
    private final SubmitterRequestRepository submitterRequestRepository;
    private final UserRepository userRepository;
    private final CatalogSearchService catalogSearchService;
    private final AssistantStore assistantStore;
    private final AssistantProperties properties;
    private final ObjectMapper json;
    private final TransactionTemplate readOnlyTx;
    private final ExecutorService toolExecutor = new ThreadPoolExecutor(
            2, 4, 30L, TimeUnit.SECONDS, new ArrayBlockingQueue<>(32),
            Thread.ofPlatform().daemon().name("edurepo-legacy-tool-", 0).factory(),
            new ThreadPoolExecutor.AbortPolicy());

    @jakarta.annotation.PreDestroy
    void shutdownExecutor() {
        toolExecutor.shutdownNow();
    }

    public AssistantToolRegistry(DocumentRepository documentRepository,
                                 DocumentReviewRepository reviewRepository,
                                 DocumentVersionRepository versionRepository,
                                 ApprovalHistoryRepository approvalHistoryRepository,
                                 SubmitterRequestRepository submitterRequestRepository,
                                 UserRepository userRepository,
                                 CatalogSearchService catalogSearchService,
                                 AssistantStore assistantStore,
                                 AssistantProperties properties,
                                 ObjectMapper json) {
        this(documentRepository, reviewRepository, versionRepository, approvalHistoryRepository,
                submitterRequestRepository, userRepository, catalogSearchService, assistantStore,
                properties, json, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public AssistantToolRegistry(DocumentRepository documentRepository,
                                 DocumentReviewRepository reviewRepository,
                                 DocumentVersionRepository versionRepository,
                                 ApprovalHistoryRepository approvalHistoryRepository,
                                 SubmitterRequestRepository submitterRequestRepository,
                                 UserRepository userRepository,
                                 CatalogSearchService catalogSearchService,
                                 AssistantStore assistantStore,
                                 AssistantProperties properties,
                                 ObjectMapper json,
                                 @org.springframework.beans.factory.annotation.Autowired(required = false) PlatformTransactionManager transactionManager) {
        this.documentRepository = documentRepository;
        this.reviewRepository = reviewRepository;
        this.versionRepository = versionRepository;
        this.approvalHistoryRepository = approvalHistoryRepository;
        this.submitterRequestRepository = submitterRequestRepository;
        this.userRepository = userRepository;
        this.catalogSearchService = catalogSearchService;
        this.assistantStore = assistantStore;
        this.properties = properties;
        this.json = json;
        if (transactionManager != null) {
            this.readOnlyTx = new TransactionTemplate(transactionManager);
            this.readOnlyTx.setReadOnly(true);
        } else {
            this.readOnlyTx = null;
        }
    }

    /**
     * Định nghĩa JSON schema của các công cụ cho phép theo chuẩn OpenAI Chat Completions tools.
     */
    public List<Map<String, Object>> openAiToolDefinitions() {
        Long ownerId = currentOwnerId();
        return openAiToolDefinitions(ownerId == null ? 0 : ownerId);
    }

    public List<Map<String, Object>> openAiToolDefinitions(long ownerId) {
        List<Map<String, Object>> definitions = List.of(
                toolDef(TOOL_GET_DOCUMENT_METADATA,
                        "Tra cứu metadata và trạng thái lập chỉ mục RAG của một tài liệu theo documentId hoặc từ khóa tiêu đề.",
                        Map.of(
                                "documentId", Map.of("type", "integer", "description", "ID của tài liệu cần tra cứu"),
                                "titleKeyword", Map.of("type", "string", "description", "Từ khóa tiêu đề tài liệu (tối đa 120 ký tự)")
                        ),
                        List.of()),
                toolDef(TOOL_GET_MY_DOCUMENT_REVIEW_STATUS,
                        "Tra cứu trạng thái xét duyệt mới nhất và nhận xét kiểm duyệt các tài liệu do người dùng hiện tại tải lên.",
                        Map.of(
                                "documentId", Map.of("type", "integer", "description", "ID tài liệu cụ thể nếu người dùng nêu rõ"),
                                "titleKeyword", Map.of("type", "string", "description", "Từ khóa tên tài liệu của người dùng"),
                                "limit", Map.of("type", "integer", "description", "Số lượng tài liệu tối đa (1..5)")
                        ),
                        List.of()),
                toolDef(TOOL_GET_MY_SUBMITTER_REQUEST_STATUS,
                        "Tra cứu trạng thái đơn đăng ký quyền đăng tải học liệu (Submitter Request) và vai trò hiện tại của người dùng đang đăng nhập.",
                        Map.of(),
                        List.of()),
                toolDef(TOOL_LIST_MY_DOCUMENTS,
                        "Liệt kê tối đa 5 tài liệu do chính tài khoản đang đăng nhập tải lên.",
                        Map.of("limit", Map.of("type", "integer", "description", "Số kết quả 1..5")), List.of()),
                toolDef(TOOL_LIST_REVIEW_DOCUMENTS,
                        "Liệt kê tối đa 5 tài liệu trong hàng chờ được phép duyệt theo quy trình hiện hành.",
                        Map.of("limit", Map.of("type", "integer", "description", "Số kết quả 1..5")), List.of()),
                toolDef(TOOL_GET_REVIEW_DOCUMENT,
                        "Xem thông tin một tài liệu trong hàng chờ duyệt. Không tạo quyết định hoặc điểm đánh giá.",
                        Map.of("documentId", Map.of("type", "integer", "description", "ID tài liệu trong hàng chờ")), List.of("documentId")),
                toolDef(TOOL_GET_ADMIN_INDEX_SUMMARY,
                        "Xem số lượng tài liệu công khai và trạng thái chỉ mục RAG phục vụ vận hành.", Map.of(), List.of()),
                toolDef(TOOL_LIST_PENDING_SUBMITTER_REQUESTS,
                        "Liệt kê tối đa 5 yêu cầu cấp quyền Submitter đang chờ xử lý, chỉ gồm ID và thời điểm gửi.",
                        Map.of("limit", Map.of("type", "integer", "description", "Số kết quả 1..5")), List.of()),
                toolDef(TOOL_SEARCH_PUBLISHED_DOCUMENTS,
                        "Tìm kiếm danh sách tài liệu đã xuất bản (PUBLISHED) trong kho học liệu EduRepo theo từ khóa hoặc bộ môn.",
                        Map.of(
                                "keyword", Map.of("type", "string", "description", "Từ khóa chủ đề cần tìm (tối đa 120 ký tự)"),
                                "department", Map.of("type", "string", "description", "Tên khoa hoặc bộ môn nếu cần lọc")
                        ),
                        List.of("keyword"))
        );
        User user = ownerId <= 0 ? null : userRepository.findById(ownerId).orElse(null);
        return definitions.stream().filter(def -> {
            @SuppressWarnings("unchecked") Map<String, Object> function = (Map<String, Object>) def.get("function");
            return user != null && AssistantDataAuthorization.canUseTool(user, (String) function.get("name"));
        }).toList();
    }

    private static Map<String, Object> toolDef(String name, String description,
                                               Map<String, Object> properties, List<String> required) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("type", "object");
        params.put("properties", properties);
        params.put("required", required);
        params.put("additionalProperties", false);
        return Map.of(
                "type", "function",
                "function", Map.of(
                        "name", name,
                        "description", description,
                        "parameters", params
                )
        );
    }

    /**
     * Thực thi một lời gọi công cụ từ model với đầy đủ kiểm tra allowlist, tham số, quyền, timeout và giới hạn kích thước.
     */
    public ToolExecutionResult executeTool(long ownerId, String toolName, String rawArgumentsJson) {
        return executeTool(ownerId, toolName, rawArgumentsJson, Long.MAX_VALUE);
    }

    public ToolExecutionResult executeTool(long ownerId, String toolName, String rawArgumentsJson, long remainingNanos) {
        long started = System.nanoTime();
        String safeName = toolName == null ? "" : toolName.strip();
        if (!ALLOWED_TOOLS.contains(safeName)) {
            long ms = elapsedMs(started);
            log.warn("Assistant tool rejected (not in allowlist): requestId={} ownerId={} durationMs={}",
                    MDC.get("requestId"), ownerId, ms);
            return new ToolExecutionResult(safeName,
                    "{\"error\":\"TOOL_NOT_ALLOWED\",\"message\":\"Công cụ không nằm trong danh sách cho phép.\"}",
                    false, ms);
        }
        if (ownerId <= 0) {
            return new ToolExecutionResult(safeName,
                    "{\"error\":\"AUTH_REQUIRED\",\"message\":\"Yêu cầu đăng nhập hợp lệ.\"}",
                    false, elapsedMs(started));
        }
        JsonNode args;
        try {
            String normalizedJson = (rawArgumentsJson == null || rawArgumentsJson.isBlank()) ? "{}" : rawArgumentsJson;
            if (normalizedJson.length() > 1000) {
                return new ToolExecutionResult(safeName,
                        "{\"error\":\"ARGS_TOO_LARGE\",\"message\":\"Tham số công cụ vượt quá độ dài cho phép.\"}",
                        false, elapsedMs(started));
            }
            args = json.readTree(normalizedJson);
            if (containsForbiddenIdentityKey(args)) {
                log.warn("Assistant tool rejected forbidden identity parameter: requestId={} ownerId={} tool={}",
                        MDC.get("requestId"), ownerId, safeName);
                return new ToolExecutionResult(safeName,
                        "{\"error\":\"FORBIDDEN_PARAMETER\",\"message\":\"Không được phép truyền định danh người dùng qua tham số công cụ.\"}",
                        false, elapsedMs(started));
            }
        } catch (Exception e) {
            return new ToolExecutionResult(safeName,
                    "{\"error\":\"INVALID_ARGS_JSON\",\"message\":\"Tham số JSON không hợp lệ.\"}",
                    false, elapsedMs(started));
        }
        User actor = userRepository.findById(ownerId).orElse(null);
        if (!AssistantDataAuthorization.canUseTool(actor, safeName)) {
            log.warn("Assistant tool access denied: requestId={} ownerId={} tool={}", MDC.get("requestId"), ownerId, safeName);
            return new ToolExecutionResult(safeName,
                    "{\"error\":\"ACCESS_DENIED\",\"message\":\"Bạn không có quyền dùng công cụ này.\"}",
                    false, elapsedMs(started));
        }

        int timeoutSec = Math.max(1, properties.getToolTimeoutSeconds());
        Future<Map<String, Object>> future = null;
        try {
            future = toolExecutor.submit(() -> {
                if (readOnlyTx != null) {
                    Map<String, Object> result = readOnlyTx.execute(status -> dispatch(ownerId, safeName, args));
                    return result != null ? result : Map.of("error", "TOOL_EMPTY");
                }
                return dispatch(ownerId, safeName, args);
            });
            Map<String, Object> payload = future.get(
                    Math.min(remainingNanos, TimeUnit.SECONDS.toNanos(timeoutSec)), TimeUnit.NANOSECONDS);
            User latestActor = userRepository.findById(ownerId).orElse(null);
            if (!AssistantDataAuthorization.canUseTool(latestActor, safeName)) {
                payload = Map.of("error", "ACCESS_DENIED", "message", "Quyền truy cập đã thay đổi. Vui lòng đăng nhập lại.");
            } else if (args.hasNonNull("documentId") && args.get("documentId").canConvertToLong()) {
                Document latestDocument = documentRepository.findById(args.get("documentId").asLong()).orElse(null);
                boolean allowed = switch (safeName) {
                    case TOOL_GET_DOCUMENT_METADATA -> AssistantDataAuthorization.canReadMetadata(latestActor, latestDocument);
                    case TOOL_GET_MY_DOCUMENT_REVIEW_STATUS -> AssistantDataAuthorization.canReadOwnSubmission(latestActor, latestDocument);
                    case TOOL_GET_REVIEW_DOCUMENT -> AssistantDataAuthorization.canReview(latestActor, latestDocument);
                    default -> true;
                };
                if (!allowed) payload = Map.of("found", false, "message", "Không tìm thấy tài liệu phù hợp.");
            }
            String serialized = clampJson(json.writeValueAsString(payload), properties.getMaxToolOutputChars());
            long ms = elapsedMs(started);
            log.info("Assistant tool executed: requestId={} actorRef={} tool={} success={} outputChars={} durationMs={}",
                    AssistantMonitoringService.safeId(MDC.get("requestId")), AssistantMonitoringService.safeId(Long.toString(ownerId)),
                    safeName, !payload.containsKey("error"), serialized.length(), ms);
            return new ToolExecutionResult(safeName, serialized, !payload.containsKey("error"), ms);
        } catch (RejectedExecutionException e) {
            long ms = elapsedMs(started);
            log.warn("Assistant tool queue saturated: requestId={} ownerId={} tool={} durationMs={}",
                    MDC.get("requestId"), ownerId, safeName, ms);
            return new ToolExecutionResult(safeName,
                    "{\"error\":\"TOOL_BUSY\",\"message\":\"Hệ thống tra cứu đang bận, vui lòng thử lại sau giây lát.\"}",
                    false, ms);
        } catch (TimeoutException e) {
            if (future != null) future.cancel(true);
            long ms = elapsedMs(started);
            log.warn("Assistant tool timeout: requestId={} ownerId={} tool={} timeoutSeconds={} durationMs={}",
                    MDC.get("requestId"), ownerId, safeName, timeoutSec, ms);
            return new ToolExecutionResult(safeName,
                    "{\"error\":\"TOOL_TIMEOUT\",\"message\":\"Tra cứu dữ liệu quá thời gian chờ.\"}",
                    false, ms);
        } catch (ExecutionException e) {
            long ms = elapsedMs(started);
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            log.warn("Assistant tool execution failed: requestId={} ownerId={} tool={} causeType={} durationMs={}",
                    MDC.get("requestId"), ownerId, safeName, cause.getClass().getSimpleName(), ms);
            return new ToolExecutionResult(safeName,
                    "{\"error\":\"TOOL_EXECUTION_FAILED\",\"message\":\"Không thể lấy dữ liệu công cụ lúc này.\"}",
                    false, ms);
        } catch (InterruptedException e) {
            if (future != null) future.cancel(true);
            Thread.currentThread().interrupt();
            long ms = elapsedMs(started);
            return new ToolExecutionResult(safeName,
                    "{\"error\":\"TOOL_INTERRUPTED\",\"message\":\"Tác vụ tra cứu bị gián đoạn.\"}",
                    false, ms);
        } catch (Exception e) {
            long ms = elapsedMs(started);
            return new ToolExecutionResult(safeName,
                    "{\"error\":\"TOOL_ERROR\",\"message\":\"Không thể xử lý kết quả công cụ.\"}",
                    false, ms);
        }
    }

    private Map<String, Object> dispatch(long ownerId, String toolName, JsonNode args) {
        User currentUser = userRepository.findById(ownerId).orElse(null);
        if (currentUser == null || !currentUser.isEnabled() || currentUser.getDeletedAt() != null) {
            return Map.of("error", "SESSION_EXPIRED", "message", "Tài khoản không còn hiệu lực.");
        }
        if (!AssistantDataAuthorization.canUseTool(currentUser, toolName)) {
            return Map.of("error", "ACCESS_DENIED", "message", "Bạn không có quyền dùng công cụ này.");
        }
        return switch (toolName) {
            case TOOL_GET_DOCUMENT_METADATA -> getDocumentMetadata(currentUser, args);
            case TOOL_GET_MY_DOCUMENT_REVIEW_STATUS -> getMyDocumentReviewStatus(currentUser, args);
            case TOOL_GET_MY_SUBMITTER_REQUEST_STATUS -> getMySubmitterRequestStatus(currentUser);
            case TOOL_SEARCH_PUBLISHED_DOCUMENTS -> searchPublishedDocuments(args);
            case TOOL_LIST_MY_DOCUMENTS -> listMyDocuments(currentUser, args);
            case TOOL_LIST_REVIEW_DOCUMENTS -> listReviewDocuments(args);
            case TOOL_GET_REVIEW_DOCUMENT -> getReviewDocument(currentUser, args);
            case TOOL_GET_ADMIN_INDEX_SUMMARY -> getAdminIndexSummary();
            case TOOL_LIST_PENDING_SUBMITTER_REQUESTS -> listPendingSubmitterRequests(args);
            default -> Map.of("error", "TOOL_NOT_ALLOWED");
        };
    }

    private Map<String, Object> getDocumentMetadata(User currentUser, JsonNode args) {
        Long docId = args.hasNonNull("documentId") && args.get("documentId").canConvertToLong()
                ? args.get("documentId").asLong() : null;
        String titleKeyword = sanitizeParam(args.path("titleKeyword").asString(""));

        Document doc = null;
        if (docId != null && docId > 0) {
            doc = documentRepository.findById(docId).orElse(null);
        } else if (!titleKeyword.isBlank()) {
            String pattern = "%" + titleKeyword.toLowerCase(Locale.ROOT) + "%";
            List<Document> found = documentRepository.searchPublishedByPattern(pattern, PageRequest.of(0, 1));
            if (!found.isEmpty()) doc = found.getFirst();
        }

        if (doc == null) {
            return Map.of("found", false, "message", "Không tìm thấy tài liệu phù hợp.");
        }

        if (!AssistantDataAuthorization.canReadMetadata(currentUser, doc)) {
            // Không tiết lộ sự tồn tại hay metadata của tài liệu chưa xuất bản thuộc người dùng khác
            return Map.of("found", false, "message", "Không tìm thấy tài liệu hoặc bạn không có quyền xem.");
        }

        double avgRating = reviewRepository.averageVisibleRating(doc.getId());
        long ratingCount = reviewRepository.countByDocumentIdAndHiddenFalse(doc.getId());
        List<DocumentVersion> versions = versionRepository.findByDocumentIdOrderByVersionNumberDesc(doc.getId());
        int currentVersion = versions.isEmpty() ? 1 : versions.getFirst().getVersionNumber();

        var indexRows = assistantStore.query(
                "select status, chunk_count from assistant_indexes where document_id=? and scope_type='PUBLIC' order by created_at desc limit 1",
                (r, n) -> Map.<String, Object>of("status", r.getString("status"), "chunkCount", r.getInt("chunk_count")),
                doc.getId());
        String indexStatus = indexRows.isEmpty() ? "NOT_INDEXED" : String.valueOf(indexRows.getFirst().get("status"));
        int chunkCount = indexRows.isEmpty() ? 0 : ((Number) indexRows.getFirst().get("chunkCount")).intValue();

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
        out.put("chunkCount", chunkCount);
        out.put("publishedAt", doc.getPublishedAt() != null ? doc.getPublishedAt().format(DATE_FMT) : "");
        out.put("viewUrl", doc.getStatus() == DocumentStatus.PUBLISHED ? "/view/" + doc.getId()
                : AssistantDataAuthorization.canReadOwnSubmission(currentUser, doc) ? "/documents/" + doc.getId()
                : "/reviews/" + doc.getId());
        return out;
    }

    private Map<String, Object> getMyDocumentReviewStatus(User currentUser, JsonNode args) {
        Long docId = args.hasNonNull("documentId") && args.get("documentId").canConvertToLong()
                ? args.get("documentId").asLong() : null;
        String titleKeyword = sanitizeParam(args.path("titleKeyword").asString(""));
        int limit = args.hasNonNull("limit") ? Math.max(1, Math.min(5, args.get("limit").asInt(5))) : 5;

        List<Document> targetDocs = new ArrayList<>();
        if (docId != null && docId > 0) {
            Document doc = documentRepository.findById(docId).orElse(null);
            if (doc != null) {
                if (!AssistantDataAuthorization.canReadOwnSubmission(currentUser, doc)) {
                    return Map.of("found", false, "message", "Không tìm thấy tài liệu phù hợp.");
                }
                targetDocs.add(doc);
            }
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

            List<ApprovalHistory> histories = approvalHistoryRepository.findByDocumentIdOrderByCreatedAtAsc(d.getId());
            if (!histories.isEmpty()) {
                ApprovalHistory latest = histories.getLast();
                Map<String, Object> rev = new LinkedHashMap<>();
                rev.put("action", latest.getAction() != null ? latest.getAction().name() : "");
                rev.put("newStatus", latest.getNewStatus() != null ? latest.getNewStatus().getLabel() : "");
                if (visibleToSubmitter(latest)) rev.put("comment", truncate(latest.getComment(), 240));
                rev.put("reviewedAt", latest.getCreatedAt() != null ? latest.getCreatedAt().format(DATE_FMT) : "");
                item.put("latestReview", rev);
            }
            items.add(item);
        }

        return Map.of(
                "ownerFullName", currentUser.getFullName() != null ? currentUser.getFullName() : currentUser.getUsername(),
                "totalMatched", items.size(),
                "documents", items
        );
    }

    private Map<String, Object> getMySubmitterRequestStatus(User currentUser) {
        List<String> roleNames = currentUser.getRoles() == null ? List.of()
                : currentUser.getRoles().stream().map(r -> r.getName().name()).sorted().toList();
        boolean hasSubmitterRole = hasAnyRole(currentUser, RoleName.SUBMITTER, RoleName.REVIEWER, RoleName.ADMIN);

        List<SubmitterRequest> requests = submitterRequestRepository.findByRequesterIdOrderByCreatedAtDesc(
                currentUser.getId(), PageRequest.of(0, 3));
        List<Map<String, Object>> reqList = new ArrayList<>();
        for (SubmitterRequest r : requests.stream().limit(3).toList()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("requestId", r.getId());
            item.put("status", r.getStatus().name());
            item.put("statusLabel", r.getStatus().getLabel());
            item.put("reason", truncate(r.getReason(), 200));
            item.put("rejectionReason", truncate(r.getRejectionReason(), 200));
            item.put("createdAt", r.getCreatedAt() != null ? r.getCreatedAt().format(DATE_FMT) : "");
            item.put("reviewedAt", r.getReviewedAt() != null ? r.getReviewedAt().format(DATE_FMT) : "");
            reqList.add(item);
        }

        return Map.of(
                "userFullName", currentUser.getFullName() != null ? currentUser.getFullName() : currentUser.getUsername(),
                "roles", roleNames,
                "canUploadDocuments", hasSubmitterRole,
                "submitterRequests", reqList
        );
    }

    private Map<String, Object> searchPublishedDocuments(JsonNode args) {
        String keyword = sanitizeParam(args.path("keyword").asString(""));
        String department = sanitizeParam(args.path("department").asString(""));
        int maxResults = Math.max(1, properties.getMaxAdditionalSearchResults());
        int limit = args.hasNonNull("limit") ? Math.max(1, Math.min(maxResults, args.get("limit").asInt(maxResults))) : maxResults;

        DocumentSearchResponse res = catalogSearchService.search(
                new DocumentSearchRequest(keyword, CatalogSortType.SEARCH, limit, null, department.isBlank() ? null : department),
                "TOOL_CATALOG_SEARCH", null);

        List<Map<String, Object>> docs = new ArrayList<>();
        for (DocumentCardDto d : res.documents().stream().limit(maxResults).toList()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", d.id());
            item.put("title", d.title());
            item.put("category", d.categoryName() != null ? d.categoryName() : "");
            item.put("department", d.departmentName() != null ? d.departmentName() : "");
            item.put("author", d.authorName() != null ? d.authorName() : "");
            item.put("averageRating", d.averageRating());
            item.put("viewCount", d.viewCount());
            item.put("downloadCount", d.downloadCount());
            item.put("viewUrl", d.viewUrl());
            docs.add(item);
        }

        return Map.of(
                "keyword", keyword,
                "total", docs.size(),
                "documents", docs
        );
    }

    private Map<String, Object> listMyDocuments(User user, JsonNode args) {
        int limit = toolLimit(args);
        var rows = documentRepository.findByCreatedByIdOrderByCreatedAtDesc(user.getId(), PageRequest.of(0, limit)).stream()
                .limit(limit).map(doc -> Map.<String, Object>of(
                        "documentId", doc.getId(), "title", doc.getTitle(),
                        "status", doc.getStatus().name(), "url", "/documents/" + doc.getId())).toList();
        return Map.of("documents", rows);
    }

    private Map<String, Object> listReviewDocuments(JsonNode args) {
        var queue = documentRepository.searchReviewQueue(List.of(DocumentStatus.SUBMITTED,
                DocumentStatus.RESUBMITTED, DocumentStatus.UNDER_REVIEW, DocumentStatus.APPROVED),
                "", null, PageRequest.of(0, toolLimit(args)));
        var rows = queue.getContent().stream().map(doc -> Map.<String, Object>of(
                "documentId", doc.getId(), "title", doc.getTitle(),
                "status", doc.getStatus().name(), "url", "/reviews/" + doc.getId())).toList();
        return Map.of("documents", rows, "total", queue.getTotalElements());
    }

    private Map<String, Object> getReviewDocument(User user, JsonNode args) {
        Long id = positiveId(args, "documentId");
        if (id == null) return Map.of("error", "INVALID_ARGUMENT", "message", "ID tài liệu không hợp lệ.");
        Document doc = documentRepository.findById(id).orElse(null);
        if (!AssistantDataAuthorization.canReview(user, doc))
            return Map.of("found", false, "message", "Không tìm thấy tài liệu phù hợp.");
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("found", true);
        result.put("documentId", doc.getId());
        result.put("title", doc.getTitle());
        result.put("status", doc.getStatus().name());
        result.put("summary", truncate(doc.getSummary(), 1200));
        result.put("description", truncate(doc.getDescription(), 600));
        result.put("url", "/reviews/" + doc.getId());
        return result;
    }

    private Map<String, Object> getAdminIndexSummary() {
        var rows = assistantStore.query("""
                select latest.status, count(*) as total from (
                    select i.status, row_number() over(partition by i.document_id
                        order by i.created_at desc, i.id desc) as row_num
                    from assistant_indexes i join documents d on d.id=i.document_id
                    where d.status='PUBLISHED' and i.scope_type='PUBLIC'
                ) latest where latest.row_num=1 group by latest.status
                """, (r, n) -> Map.<String, Object>of("status", r.getString("status"), "count", r.getLong("total")));
        return Map.of("publishedDocuments", documentRepository.countByStatus(DocumentStatus.PUBLISHED), "indexes", rows);
    }

    private Map<String, Object> listPendingSubmitterRequests(JsonNode args) {
        var requests = submitterRequestRepository.findByStatusOrderByCreatedAtAsc(
                com.hieu.edurepo.enums.SubmitterRequestStatus.PENDING, PageRequest.of(0, toolLimit(args)));
        var rows = requests.stream().map(request -> Map.<String, Object>of(
                "requestId", request.getId(),
                "submittedAt", request.getCreatedAt() == null ? "" : request.getCreatedAt().format(DATE_FMT),
                "url", "/admin/submitter-requests")).toList();
        return Map.of("requests", rows, "totalPending", submitterRequestRepository.countByStatus(
                com.hieu.edurepo.enums.SubmitterRequestStatus.PENDING));
    }

    private static int toolLimit(JsonNode args) {
        return args.hasNonNull("limit") ? Math.max(1, Math.min(5, args.get("limit").asInt(5))) : 5;
    }

    private static Long positiveId(JsonNode args, String field) {
        return args.hasNonNull(field) && args.get(field).canConvertToLong() && args.get(field).asLong() > 0
                ? args.get(field).asLong() : null;
    }

    private static boolean visibleToSubmitter(ApprovalHistory history) {
        return history.getAction() == com.hieu.edurepo.enums.ReviewAction.REVISION_REQUESTED
                || history.getAction() == com.hieu.edurepo.enums.ReviewAction.REJECTED
                || history.getAction() == com.hieu.edurepo.enums.ReviewAction.APPROVED
                || history.getAction() == com.hieu.edurepo.enums.ReviewAction.PUBLISHED;
    }

    /**
     * Phục vụ trực tiếp câu hỏi về trạng thái duyệt tài liệu hoặc trạng thái đơn xin quyền đăng bài
     * của chính người dùng hiện tại từ MySQL mà không cần tốn 1 lượt gọi OpenAI.
     */
    public String formatDirectWorkflowAnswer(long ownerId, RoutingResult.QueryParameters params) {
        User currentUser = userRepository.findById(ownerId).orElse(null);
        if (currentUser == null || !currentUser.isEnabled() || currentUser.getDeletedAt() != null) {
            throw new AssistantFailure(401, "SESSION_EXPIRED", "Phiên đăng nhập không còn hiệu lực.");
        }

        RoutingResult.WorkflowTopic topic = params != null && params.workflowTopic() != null
                ? params.workflowTopic() : RoutingResult.WorkflowTopic.MY_DOCUMENT_REVIEWS;

        if (topic == RoutingResult.WorkflowTopic.MY_SUBMITTER_REQUEST) {
            return formatSubmitterStatusMarkdown(currentUser);
        }
        if (!AssistantDataAuthorization.canUseTool(currentUser, TOOL_GET_MY_DOCUMENT_REVIEW_STATUS))
            return "Bạn không có quyền xem trạng thái tài liệu chưa công bố.";
        return formatDocumentReviewStatusMarkdown(currentUser, params != null ? params.documentId() : null,
                params != null ? params.keyword() : null);
    }

    /** Direct database answers for operational questions that have no public RAG evidence. */
    public String formatDirectOperationalAnswer(long ownerId, String question) {
        if (question == null) return null;
        String normalized = question.strip().toLowerCase(Locale.ROOT);
        boolean indexQuestion = normalized.contains("chỉ mục") || normalized.contains("index rag");
        boolean reviewQuestion = normalized.contains("hàng chờ") && normalized.contains("duyệt");
        boolean requestsQuestion = normalized.contains("yêu cầu") && normalized.contains("submitter")
                && (normalized.contains("chờ") || normalized.contains("đang đợi"))
                && !normalized.contains("của tôi") && !normalized.contains("của mình");
        if (!indexQuestion && !reviewQuestion && !requestsQuestion) return null;
        User user = userRepository.findById(ownerId).orElse(null);
        String tool = indexQuestion ? TOOL_GET_ADMIN_INDEX_SUMMARY
                : reviewQuestion ? TOOL_LIST_REVIEW_DOCUMENTS : TOOL_LIST_PENDING_SUBMITTER_REQUESTS;
        if (!AssistantDataAuthorization.canUseTool(user, tool))
            return "Bạn không có quyền xem thông tin này.";
        if (indexQuestion) {
            var summary = getAdminIndexSummary();
            StringBuilder result = new StringBuilder("### Trạng thái chỉ mục RAG\n\n- Tài liệu đã công bố: ")
                    .append(summary.get("publishedDocuments"));
            @SuppressWarnings("unchecked") List<Map<String, Object>> rows =
                    (List<Map<String, Object>>) summary.get("indexes");
            for (var row : rows) result.append("\n- ").append(row.get("status")).append(": ").append(row.get("count"));
            result.append("\n\nĐể lập lại chỉ mục, dùng nút quản trị bên dưới và xác nhận phạm vi trước khi chạy.");
            return result.toString();
        }
        if (reviewQuestion) {
            var queue = documentRepository.searchReviewQueue(List.of(DocumentStatus.SUBMITTED,
                    DocumentStatus.RESUBMITTED, DocumentStatus.UNDER_REVIEW, DocumentStatus.APPROVED),
                    "", null, PageRequest.of(0, 5));
            StringBuilder result = new StringBuilder("### Hàng chờ duyệt\n\nTổng cộng: ")
                    .append(queue.getTotalElements()).append(" tài liệu.");
            for (Document doc : queue.getContent()) result.append("\n- [")
                    .append(doc.getTitle()).append("](/reviews/").append(doc.getId()).append(") — ")
                    .append(doc.getStatus().getLabel());
            return result.toString();
        }
        long count = submitterRequestRepository.countByStatus(com.hieu.edurepo.enums.SubmitterRequestStatus.PENDING);
        return "Có " + count + " yêu cầu Submitter đang chờ xử lý. [Mở danh sách](/admin/submitter-requests).";
    }

    private String formatSubmitterStatusMarkdown(User currentUser) {
        boolean canSubmit = hasAnyRole(currentUser, RoleName.SUBMITTER, RoleName.REVIEWER, RoleName.ADMIN);
        List<SubmitterRequest> requests = submitterRequestRepository.findByRequesterIdOrderByCreatedAtDesc(currentUser.getId());
        StringBuilder sb = new StringBuilder();
        sb.append("### Trạng thái quyền đăng tải học liệu của bạn\n\n");
        sb.append("- 👤 **Tài khoản:** ").append(currentUser.getFullName() != null ? currentUser.getFullName() : currentUser.getUsername()).append("\n");
        sb.append("- 🔑 **Quyền đóng góp học liệu:** ").append(canSubmit ? "**Đã được cấp quyền** (Bạn có thể tải tài liệu lên)" : "**Chưa có quyền đăng tải**").append("\n");

        if (requests.isEmpty()) {
            sb.append("- 📋 **Đơn đăng ký Submitter:** Bạn chưa gửi yêu cầu cấp quyền đăng tải nào.\n");
        } else {
            SubmitterRequest latest = requests.getFirst();
            sb.append("- 📋 **Đơn đăng ký gần nhất (#").append(latest.getId()).append("):** **")
                    .append(latest.getStatus().getLabel()).append("** (`").append(latest.getStatus().name()).append("`)\n");
            if (latest.getCreatedAt() != null) {
                sb.append("- 📅 **Ngày gửi:** ").append(latest.getCreatedAt().format(DATE_FMT)).append("\n");
            }
            if (latest.getReviewedAt() != null) {
                sb.append("- 🕒 **Ngày xét duyệt:** ").append(latest.getReviewedAt().format(DATE_FMT)).append("\n");
            }
            if (latest.getRejectionReason() != null && !latest.getRejectionReason().isBlank()) {
                sb.append("- 💬 **Phản hồi từ Quản trị viên:** ").append(truncate(latest.getRejectionReason(), 240)).append("\n");
            }
        }
        return sb.toString().trim();
    }

    private String formatDocumentReviewStatusMarkdown(User currentUser, Long scopedDocId, String keyword) {
        if (scopedDocId != null && scopedDocId > 0) {
            Document doc = documentRepository.findById(scopedDocId).orElse(null);
            if (doc == null) {
                return "Không tìm thấy tài liệu này trong hệ thống.";
            }
            boolean isOwner = AssistantDataAuthorization.canReadOwnSubmission(currentUser, doc);
            if (!isOwner) {
                return "Không tìm thấy tài liệu phù hợp.";
            }
            StringBuilder sb = new StringBuilder();
            sb.append("### Trạng thái kiểm duyệt tài liệu: \"").append(doc.getTitle()).append("\"\n\n");
            appendSingleDocReviewLine(sb, doc, true);
            return sb.toString().trim();
        }

        List<Document> owned = documentRepository.findByCreatedByIdOrderByCreatedAtDesc(currentUser.getId());
        if (owned.isEmpty()) {
            return "Bạn hiện chưa tải lên tài liệu nào trong hệ thống EduRepo.";
        }

        String normKeyword = keyword == null ? "" : keyword.strip().toLowerCase(Locale.ROOT);
        List<Document> filtered = owned.stream()
                .filter(d -> normKeyword.isBlank() || (d.getTitle() != null && d.getTitle().toLowerCase(Locale.ROOT).contains(normKeyword)))
                .limit(5)
                .toList();
        List<Document> display = filtered.isEmpty() ? owned.stream().limit(5).toList() : filtered;

        StringBuilder sb = new StringBuilder();
        sb.append("### Trạng thái duyệt tài liệu của bạn (").append(display.size()).append("/").append(owned.size()).append(" tài liệu gần nhất)\n\n");
        for (Document d : display) {
            appendSingleDocReviewLine(sb, d, true);
            sb.append("\n");
        }
        return sb.toString().trim();
    }

    private void appendSingleDocReviewLine(StringBuilder sb, Document d, boolean includeReviewComment) {
        sb.append("- 📄 **").append(d.getTitle()).append("** (#").append(d.getId()).append("): **")
                .append(d.getStatus().getLabel()).append("** (`").append(d.getStatus().name()).append("`)");
        if (d.getUpdatedAt() != null) {
            sb.append(" — Cập nhật: ").append(d.getUpdatedAt().format(DATE_FMT));
        }
        sb.append("\n");
        if (includeReviewComment) {
            List<ApprovalHistory> histories = approvalHistoryRepository.findByDocumentIdOrderByCreatedAtAsc(d.getId());
            if (!histories.isEmpty()) {
                ApprovalHistory latest = histories.getLast();
                if (visibleToSubmitter(latest) && latest.getComment() != null && !latest.getComment().isBlank()) {
                    sb.append("  - 💬 *Nhận xét duyệt gần nhất:* ").append(truncate(latest.getComment(), 220)).append("\n");
                }
            }
        }
    }

    private static boolean containsForbiddenIdentityKey(JsonNode node) {
        if (node == null || node.isNull()) return false;
        if (node.isObject()) {
            for (String field : com.hieu.edurepo.assistant.mcp.McpBusinessToolExecutor.FORBIDDEN_IDENTITY_PARAMS) {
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

    private static boolean hasAnyRole(User user, RoleName... roles) {
        if (user == null || user.getRoles() == null) return false;
        Set<RoleName> target = EnumSet.copyOf(Arrays.asList(roles));
        return user.getRoles().stream().anyMatch(r -> r.getName() != null && target.contains(r.getName()));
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
        } catch (Exception ignored) {
            // Fall through to minimal valid JSON wrapper
        }
        return "{\"truncated\":true,\"message\":\"TOOL_OUTPUT_TRUNCATED\"}";
    }

    private static long elapsedMs(long startedNanos) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos);
    }
}
