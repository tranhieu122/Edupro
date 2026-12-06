package com.hieu.edurepo.assistant.service;

import com.hieu.edurepo.assistant.mcp.AssistantDataAuthorization;
import com.hieu.edurepo.assistant.retrieval.AssistantStore;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.assistant.dto.AdminInventoryDtos.*;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.UserRepository;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Service chuyên biệt xử lý "Tra cứu và thống kê kho tài liệu bằng hội thoại" trên MySQL.
 *
 * Nguyên tắc:
 * - 100% truy vấn tham số hóa trên MySQL (không gọi OpenAI, không tạo embedding, không chạy RAG).
 * - Kiểm tra quyền nghiêm ngặt ở tầng backend theo tài khoản đã xác thực.
 * - Không lộ email, đường dẫn file lưu trữ, nhận xét nội bộ hay sự tồn tại của tài liệu ngoài phạm vi quyền.
 * - Đếm tổng và phân rã trạng thái từ cùng một mệnh đề WHERE + GROUP BY, tránh đếm trùng.
 */
@Service
@Transactional(readOnly = true)
public class AdminAssistantQueryService {

    private static final DateTimeFormatter DATE_TIME_FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");
    private static final DateTimeFormatter QUERY_TIME_FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss");
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final String PENDING_QUEUE_NOTE =
            "Đang chờ duyệt gồm Đã gửi duyệt và Đã gửi lại; Đang kiểm duyệt được tính riêng.";
    private static final String SOFT_DELETE_POLICY_NOTE =
            "Hệ thống không dùng xóa mềm trên bảng tài liệu; Bản nháp (DRAFT) và Đã lưu trữ (ARCHIVED) được tách riêng trong thống kê.";

    private final AssistantStore store;
    private final UserRepository userRepository;
    private final DocumentRepository documentRepository;
    private final AdminInventoryQueryParser parser;
    private final Clock clock;

    @org.springframework.beans.factory.annotation.Autowired
    public AdminAssistantQueryService(AssistantStore store,
                                      UserRepository userRepository,
                                      DocumentRepository documentRepository,
                                      AdminInventoryQueryParser parser,
                                      Clock clock) {
        this.store = store;
        this.userRepository = userRepository;
        this.documentRepository = documentRepository;
        this.parser = parser;
        this.clock = clock != null ? clock : Clock.systemDefaultZone();
    }

    /**
     * Thử nhận diện và xử lý câu hỏi hội thoại về tra cứu/thống kê kho hoặc tài liệu cá nhân.
     * Trả về Optional.empty() nếu câu hỏi không thuộc nhóm này (để rơi tiếp xuống nhánh catalog/RAG hiện có).
     */
    public Optional<InventoryQueryResponse> tryHandleChat(long actorUserId, String question) {
        if (question == null || question.isBlank() || actorUserId <= 0) {
            return Optional.empty();
        }
        String norm = AdminInventoryQueryParser.normalize(question);
        if (norm.contains("hang cho")) {
            return Optional.empty();
        }
        User actor = requireActiveUser(actorUserId);
        if (isMyCompletedReviewQuestion(norm)) {
            return Optional.of(queryMyCompletedReviews(actor));
        }
        boolean isAdmin = AssistantDataAuthorization.hasRole(actor, RoleName.ADMIN);
        Optional<InventoryQuerySpec> parsed = parser.parse(question, isAdmin);
        if (parsed.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(executeConversational(actor, parsed.get()));
    }

    private static boolean isMyCompletedReviewQuestion(String norm) {
        return (norm.contains("toi da duyet") || norm.contains("minh da duyet")
                || norm.contains("toi da phe duyet") || norm.contains("minh da phe duyet")
                || norm.contains("toi phe duyet") || norm.contains("minh phe duyet"))
                && (norm.contains("tai lieu") || norm.contains("hoc lieu"));
    }

    private InventoryQueryResponse queryMyCompletedReviews(User actor) {
        if (!AssistantDataAuthorization.hasRole(actor, RoleName.REVIEWER)
                && !AssistantDataAuthorization.hasRole(actor, RoleName.ADMIN)) {
            return deniedResponse(InventoryScope.MY_DOCUMENTS);
        }
        MapSqlParameterSource params = new MapSqlParameterSource("reviewerId", actor.getId());
        String match = " from documents d where exists (select 1 from approval_history h "
                + "where h.document_id = d.id and h.reviewer_id = :reviewerId and h.action = 'APPROVED')";
        Long count = store.named().queryForObject("select count(*)" + match, params, Long.class);
        long total = count == null ? 0 : count;
        InventoryQuerySpec displaySpec = new InventoryQuerySpec(
                InventoryIntent.ALL_DOCUMENTS_LIST, InventoryScope.ALL_DOCUMENTS, List.of(), false,
                null, null, null, null, null, null, null, null,
                DateField.UPDATED_AT, null, List.of(), null, 0, AdminInventoryQueryParser.DEFAULT_PAGE_SIZE);
        MapSqlParameterSource listParams = new MapSqlParameterSource("reviewerId", actor.getId());
        listParams.addValue("limit", AdminInventoryQueryParser.DEFAULT_PAGE_SIZE);
        List<InventoryDocumentItem> items = store.named().query(
                "select d.id, d.title, d.status, d.created_by, "
                        + "u.full_name as uploader_name, u.username as uploader_username, "
                        + "c.name as category_name, dep.name as department_name, f.name as faculty_name, "
                        + "d.created_at, d.submitted_at, d.updated_at, d.published_at "
                        + "from documents d left join users u on d.created_by = u.id "
                        + "left join categories c on d.category_id = c.id "
                        + "left join departments dep on d.department_id = dep.id "
                        + "left join faculties f on dep.faculty_id = f.id "
                        + "where exists (select 1 from approval_history h where h.document_id = d.id "
                        + "and h.reviewer_id = :reviewerId and h.action = 'APPROVED') "
                        + "order by d.updated_at desc, d.id desc limit :limit",
                listParams, (rs, rowNum) -> mapDocumentItem(actor, displaySpec, rs));
        StringBuilder answer = new StringBuilder("### Tài liệu bạn đã phê duyệt\n\n")
                .append("Theo lịch sử phê duyệt của tài khoản hiện tại: **").append(total).append("** tài liệu. ")
                .append("Trạng thái hiển thị là trạng thái hiện tại, kể cả khi tài liệu đã được công bố sau khi duyệt.\n\n");
        if (items.isEmpty()) {
            answer.append("Chưa có tài liệu nào do bạn phê duyệt.\n");
        } else {
            for (InventoryDocumentItem item : items) {
                answer.append("- **").append(item.title()).append("** (`#").append(item.id())
                        .append("`) · ").append(item.statusLabel()).append("\n");
            }
            if (total > items.size()) answer.append("\n_Đang hiển thị 10 tài liệu gần nhất._\n");
        }
        answer.append("\n_Thời điểm truy vấn: ").append(nowDisplayText()).append("_");
        return new InventoryQueryResponse("MY_COMPLETED_REVIEWS", "MY_REVIEWS",
                Map.of("reviewer", "CURRENT_USER", "action", "APPROVED"), total, items, 0,
                AdminInventoryQueryParser.DEFAULT_PAGE_SIZE, total > items.size(), null,
                nowIso(), answer.toString(), null, null);
    }

    /**
     * Endpoint/service API chỉ dành cho ADMIN (có @PreAuthorize + kiểm tra quyền trong service).
     * Hỗ trợ cả câu hỏi tự nhiên lẫn phân trang theo bộ lọc đã chuẩn hóa.
     */
    @PreAuthorize("hasRole('ADMIN')")
    public InventoryQueryResponse queryForAdmin(long actorUserId, InventoryApiRequest request) {
        User actor = requireActiveUser(actorUserId);
        if (!AssistantDataAuthorization.hasRole(actor, RoleName.ADMIN)) {
            throw new AccessDeniedException("Chức năng thống kê toàn kho chỉ dành cho quản trị viên (ADMIN).");
        }
        if (request == null) {
            return executeForAuthorizedActor(actor, defaultStatsSpec());
        }
        int page = request.page() == null ? 0 : Math.max(0, Math.min(1000, request.page()));
        int size = request.size() == null ? AdminInventoryQueryParser.DEFAULT_PAGE_SIZE
                : Math.max(1, Math.min(AdminInventoryQueryParser.MAX_PAGE_SIZE, request.size()));

        if (request.intent() != null) {
            InventoryScope scope = request.scope() != null ? request.scope() : InventoryScope.ALL_DOCUMENTS;
            List<DocumentStatus> statuses = request.statuses() == null ? List.of() : List.copyOf(request.statuses());
            boolean pendingGroup = Boolean.TRUE.equals(request.pendingQueueGroup())
                    || (statuses.size() == 2 && statuses.contains(DocumentStatus.SUBMITTED)
                    && statuses.contains(DocumentStatus.RESUBMITTED));
            LocalDate fromDate = request.fromDate();
            LocalDate toDate = request.toDate();
            if (fromDate == null && request.lastDays() != null && request.lastDays() > 0) {
                LocalDate today = LocalDate.now(clock);
                fromDate = today.minusDays(Math.min(3650, request.lastDays()));
                toDate = today;
            }
            DateField dateField = request.dateField() != null ? request.dateField() : DateField.CREATED_AT;
            InventoryQuerySpec spec = new InventoryQuerySpec(
                    request.intent(),
                    scope,
                    statuses,
                    pendingGroup,
                    sanitizeText(request.uploaderQuery()),
                    sanitizeText(request.facultyQuery()),
                    sanitizeText(request.departmentQuery()),
                    sanitizeText(request.categoryQuery()),
                    request.documentId(),
                    fromDate,
                    toDate,
                    request.lastDays(),
                    dateField,
                    sanitizeText(request.keyword()),
                    List.of(),
                    null,
                    page,
                    size
            );
            return executeForAuthorizedActor(actor, spec);
        }

        if (request.question() != null && !request.question().isBlank()) {
            Optional<InventoryQuerySpec> parsed = parser.parse(request.question(), true);
            if (parsed.isPresent()) {
                return executeForAuthorizedActor(actor, parsed.get().withPage(page, size));
            }
            return buildClarificationResponse(
                    InventoryScope.ALL_DOCUMENTS,
                    "Mình chưa nhận diện rõ tiêu chí tra cứu từ câu hỏi này. Bạn hãy nêu rõ phạm vi (**tài liệu của tôi** hoặc **toàn bộ kho**) "
                            + "và bộ lọc muốn xem (ví dụ: **trạng thái**, **người đăng**, **khoảng ngày**, **khoa/bộ môn**, **danh mục**, hoặc **ID tài liệu**)."
            );
        }

        return executeForAuthorizedActor(actor, defaultStatsSpec().withPage(page, size));
    }

    /**
     * Phân trang danh sách tài liệu của chính người dùng (chỉ dành cho ADMIN).
     */
    public InventoryQueryResponse queryMyDocuments(long actorUserId, InventoryApiRequest request) {
        User actor = requireActiveUser(actorUserId);
        if (!AssistantDataAuthorization.hasRole(actor, RoleName.ADMIN)) {
            throw new AccessDeniedException("Chức năng truy vấn danh sách tài liệu trong chatbot chỉ dành cho quản trị viên (ADMIN).");
        }
        int page = request == null || request.page() == null ? 0 : Math.max(0, Math.min(1000, request.page()));
        int size = request == null || request.size() == null ? AdminInventoryQueryParser.DEFAULT_PAGE_SIZE
                : Math.max(1, Math.min(AdminInventoryQueryParser.MAX_PAGE_SIZE, request.size()));
        List<DocumentStatus> statuses = request == null || request.statuses() == null ? List.of() : List.copyOf(request.statuses());
        boolean pendingGroup = request != null && Boolean.TRUE.equals(request.pendingQueueGroup());
        DateField dateField = request != null && request.dateField() != null ? request.dateField() : DateField.CREATED_AT;
        InventoryQuerySpec spec = new InventoryQuerySpec(
                InventoryIntent.MY_DOCUMENTS_LIST,
                InventoryScope.MY_DOCUMENTS,
                statuses,
                pendingGroup,
                null,
                request == null ? null : sanitizeText(request.facultyQuery()),
                request == null ? null : sanitizeText(request.departmentQuery()),
                request == null ? null : sanitizeText(request.categoryQuery()),
                null,
                request == null ? null : request.fromDate(),
                request == null ? null : request.toDate(),
                request == null ? null : request.lastDays(),
                dateField,
                request == null ? null : sanitizeText(request.keyword()),
                List.of(),
                null,
                page,
                size
        );
        return executeForAuthorizedActor(actor, spec);
    }

    private InventoryQueryResponse executeConversational(User actor, InventoryQuerySpec spec) {
        boolean isAdmin = AssistantDataAuthorization.hasRole(actor, RoleName.ADMIN);

        // Kiểm tra bộ lọc chưa hỗ trợ (vẫn tôn trọng phân quyền trước)
        if (spec.intent() == InventoryIntent.UNSUPPORTED_FILTER) {
            if (!isAdmin) {
                return deniedResponse(spec.scope());
            }
            return buildUnsupportedFilterResponse(spec);
        }

        if (spec.intent() == InventoryIntent.CLARIFICATION_REQUIRED) {
            if (!isAdmin) {
                return deniedResponse(spec.scope());
            }
            return buildClarificationResponse(spec.scope(), spec.clarificationPrompt());
        }

        // Kiểm tra quyền theo phạm vi
        if (spec.intent() == InventoryIntent.DOCUMENT_LOOKUP_BY_ID) {
            return lookupById(actor, spec.documentId());
        }

        if (!isAdmin) {
            return deniedResponse(spec.scope());
        }

        return executeForAuthorizedActor(actor, spec);
    }

    private InventoryQueryResponse executeForAuthorizedActor(User actor, InventoryQuerySpec spec) {
        if (spec.intent() == InventoryIntent.UNSUPPORTED_FILTER) {
            return buildUnsupportedFilterResponse(spec);
        }
        if (spec.intent() == InventoryIntent.CLARIFICATION_REQUIRED) {
            return buildClarificationResponse(spec.scope(), spec.clarificationPrompt());
        }
        if (spec.intent() == InventoryIntent.DOCUMENT_LOOKUP_BY_ID) {
            return lookupById(actor, spec.documentId());
        }

        QueryParts parts = buildWhereClause(actor, spec);
        StatusBreakdown breakdown = queryStatusBreakdown(parts);
        long total = breakdown.total();

        boolean includeList = spec.intent() == InventoryIntent.MY_DOCUMENTS_LIST
                || spec.intent() == InventoryIntent.MY_LATEST_DOCUMENT
                || spec.intent() == InventoryIntent.ALL_DOCUMENTS_LIST;

        List<InventoryDocumentItem> items = List.of();
        boolean hasNext = false;
        if (includeList && total > 0) {
            List<InventoryDocumentItem> fetched = queryDocumentItems(actor, spec, parts);
            hasNext = fetched.size() > spec.size();
            items = hasNext ? fetched.subList(0, spec.size()) : fetched;
        }

        Map<String, Object> filters = describeFilters(spec);
        String queriedAtText = nowDisplayText();
        String answer = formatAnswer(spec, breakdown, items, hasNext, queriedAtText);

        PaginationQuery nextPageQuery = hasNext ? new PaginationQuery(
                spec.intent(),
                spec.scope(),
                spec.statuses(),
                spec.pendingQueueGroup(),
                spec.uploaderQuery(),
                spec.facultyQuery(),
                spec.departmentQuery(),
                spec.categoryQuery(),
                spec.documentId(),
                spec.fromDate(),
                spec.toDate(),
                spec.lastDays(),
                spec.dateField(),
                spec.keyword(),
                spec.page() + 1,
                spec.size()
        ) : null;

        return new InventoryQueryResponse(
                spec.intent().name(),
                spec.scope().name(),
                filters,
                total,
                items,
                spec.page(),
                spec.size(),
                hasNext,
                breakdown,
                nowIso(),
                answer,
                null,
                nextPageQuery
        );
    }

    private InventoryQueryResponse lookupById(User actor, Long documentId) {
        Map<String, Object> filters = new LinkedHashMap<>();
        filters.put("documentId", documentId);
        String queriedAtText = nowDisplayText();

        if (documentId == null || documentId <= 0) {
            return new InventoryQueryResponse(
                    InventoryIntent.DOCUMENT_LOOKUP_BY_ID.name(),
                    InventoryScope.ALL_DOCUMENTS.name(),
                    filters,
                    0,
                    List.of(),
                    0,
                    1,
                    false,
                    null,
                    nowIso(),
                    "ID tài liệu không hợp lệ.",
                    null,
                    null
            );
        }

        Document doc = documentRepository.findById(documentId).orElse(null);
        boolean isAdmin = AssistantDataAuthorization.hasRole(actor, RoleName.ADMIN);
        boolean allowed = doc != null && (isAdmin || AssistantDataAuthorization.canReadMetadata(actor, doc));

        if (!allowed) {
            // Không tiết lộ sự tồn tại của tài liệu nếu không thuộc phạm vi truy cập
            return new InventoryQueryResponse(
                    InventoryIntent.DOCUMENT_LOOKUP_BY_ID.name(),
                    isAdmin ? InventoryScope.ALL_DOCUMENTS.name() : InventoryScope.MY_DOCUMENTS.name(),
                    filters,
                    0,
                    List.of(),
                    0,
                    1,
                    false,
                    null,
                    nowIso(),
                    "Không tìm thấy tài liệu phù hợp trong phạm vi truy cập của bạn.",
                    null,
                    null
            );
        }

        String uploaderName = resolveUploaderDisplayName(
                doc.getCreatedBy() == null ? null : doc.getCreatedBy().getFullName(),
                doc.getCreatedBy() == null ? null : doc.getCreatedBy().getUsername()
        );
        String categoryName = doc.getCategory() != null ? doc.getCategory().getName() : "Chưa phân loại";
        String departmentName = doc.getDepartment() != null ? doc.getDepartment().getName() : "Chưa gán bộ môn";
        String facultyName = (doc.getDepartment() != null && doc.getDepartment().getFaculty() != null)
                ? doc.getDepartment().getFaculty().getName() : "Chưa gán khoa";
        DateField displayDateField = resolveDisplayDateField(doc.getStatus(), DateField.CREATED_AT);
        LocalDateTime relevantDateTime = pickDateValue(doc.getCreatedAt(), doc.getSubmittedAt(), doc.getUpdatedAt(), doc.getPublishedAt(), displayDateField);
        String formattedDate = relevantDateTime != null ? relevantDateTime.format(DATE_TIME_FMT) : "—";
        String viewUrl = resolveViewUrl(actor, doc.getId(), doc.getStatus());

        InventoryDocumentItem item = new InventoryDocumentItem(
                doc.getId(),
                doc.getTitle(),
                uploaderName,
                doc.getStatus().name(),
                doc.getStatus().getLabel(),
                categoryName,
                departmentName,
                facultyName,
                displayDateField.getLabel(),
                formattedDate,
                viewUrl
        );

        StringBuilder sb = new StringBuilder();
        sb.append("### Thông tin tài liệu #").append(doc.getId()).append("\n\n");
        sb.append("- **Tên tài liệu:** [").append(doc.getTitle()).append("](").append(viewUrl).append(")\n");
        sb.append("- **Người đăng:** ").append(uploaderName).append("\n");
        sb.append("- **Trạng thái hiện tại:** **").append(doc.getStatus().getLabel()).append("** (`").append(doc.getStatus().name()).append("`)\n");
        sb.append("- **Danh mục:** ").append(categoryName).append(" · **Khoa / Bộ môn:** ").append(facultyName).append(" / ").append(departmentName).append("\n");
        sb.append("- **").append(displayDateField.getLabel()).append(":** ").append(formattedDate).append("\n");
        sb.append("- **Đường dẫn xem:** [Mở tài liệu](").append(viewUrl).append(")\n\n");
        sb.append("_Thời điểm truy vấn: ").append(queriedAtText).append("_");

        return new InventoryQueryResponse(
                InventoryIntent.DOCUMENT_LOOKUP_BY_ID.name(),
                isAdmin ? InventoryScope.ALL_DOCUMENTS.name() : InventoryScope.MY_DOCUMENTS.name(),
                filters,
                1,
                List.of(item),
                0,
                1,
                false,
                null,
                nowIso(),
                sb.toString(),
                null,
                null
        );
    }

    private record QueryParts(String fromAndJoins, String whereClause, MapSqlParameterSource params, DateField effectiveDateField) {}

    private QueryParts buildWhereClause(User actor, InventoryQuerySpec spec) {
        MapSqlParameterSource params = new MapSqlParameterSource();
        List<String> conditions = new ArrayList<>();

        boolean needUserJoin = spec.uploaderQuery() != null && !spec.uploaderQuery().isBlank();
        boolean needCategoryJoin = spec.categoryQuery() != null && !spec.categoryQuery().isBlank();
        boolean needDepartmentJoin = (spec.departmentQuery() != null && !spec.departmentQuery().isBlank())
                || (spec.facultyQuery() != null && !spec.facultyQuery().isBlank());
        boolean needFacultyJoin = spec.facultyQuery() != null && !spec.facultyQuery().isBlank();

        if (spec.scope() == InventoryScope.MY_DOCUMENTS) {
            conditions.add("d.created_by = :ownerId");
            params.addValue("ownerId", actor.getId());
        } else if (needUserJoin) {
            String pattern = likePattern(spec.uploaderQuery());
            conditions.add("(lower(coalesce(u.full_name, '')) like :uploaderPattern escape '!' "
                    + "or lower(coalesce(u.username, '')) like :uploaderPattern escape '!')");
            params.addValue("uploaderPattern", pattern);
        }

        if (spec.statuses() != null && !spec.statuses().isEmpty()) {
            List<String> statusNames = spec.statuses().stream().map(Enum::name).toList();
            conditions.add("d.status in (:statuses)");
            params.addValue("statuses", statusNames);
        }

        if (needCategoryJoin) {
            conditions.add("lower(coalesce(c.name, '')) like :categoryPattern escape '!'");
            params.addValue("categoryPattern", likePattern(spec.categoryQuery()));
        }

        if (spec.departmentQuery() != null && !spec.departmentQuery().isBlank()) {
            conditions.add("lower(coalesce(dep.name, '')) like :departmentPattern escape '!'");
            params.addValue("departmentPattern", likePattern(spec.departmentQuery()));
        }

        if (needFacultyJoin) {
            conditions.add("(lower(coalesce(f.name, '')) like :facultyPattern escape '!' "
                    + "or lower(coalesce(dep.name, '')) like :facultyPattern escape '!')");
            params.addValue("facultyPattern", likePattern(spec.facultyQuery()));
        }

        if (spec.keyword() != null && !spec.keyword().isBlank()) {
            conditions.add("lower(coalesce(d.title, '')) like :keywordPattern escape '!'");
            params.addValue("keywordPattern", likePattern(spec.keyword()));
        }

        DateField dateField = spec.dateField() != null ? spec.dateField() : DateField.CREATED_AT;
        String dateColumn = sqlDateColumn(dateField);
        if (spec.fromDate() != null) {
            conditions.add(dateColumn + " >= :fromDateTime");
            params.addValue("fromDateTime", Timestamp.valueOf(spec.fromDate().atStartOfDay()));
        }
        if (spec.toDate() != null) {
            conditions.add(dateColumn + " < :toDateTimeExclusive");
            params.addValue("toDateTimeExclusive", Timestamp.valueOf(spec.toDate().plusDays(1).atStartOfDay()));
        }

        StringBuilder joins = new StringBuilder("from documents d ");
        if (needUserJoin) joins.append("left join users u on d.created_by = u.id ");
        if (needCategoryJoin) joins.append("left join categories c on d.category_id = c.id ");
        if (needDepartmentJoin) joins.append("left join departments dep on d.department_id = dep.id ");
        if (needFacultyJoin) joins.append("left join faculties f on dep.faculty_id = f.id ");

        String where = conditions.isEmpty() ? "" : "where " + String.join(" and ", conditions) + " ";
        return new QueryParts(joins.toString(), where, params, dateField);
    }

    private StatusBreakdown queryStatusBreakdown(QueryParts parts) {
        String sql = "select d.status as status_name, count(*) as total_count "
                + parts.fromAndJoins()
                + parts.whereClause()
                + "group by d.status";
        Map<DocumentStatus, Long> counts = new EnumMap<>(DocumentStatus.class);
        store.named().query(sql, parts.params(), (ResultSet rs) -> {
            String rawStatus = rs.getString("status_name");
            long count = rs.getLong("total_count");
            if (rawStatus != null) {
                try {
                    counts.put(DocumentStatus.valueOf(rawStatus), count);
                } catch (IllegalArgumentException ignored) {
                }
            }
        });
        return StatusBreakdown.fromCounts(counts);
    }

    private List<InventoryDocumentItem> queryDocumentItems(User actor, InventoryQuerySpec spec, QueryParts parts) {
        String sortColumn = sqlSortColumn(spec, parts.effectiveDateField());
        int limitPlusOne = spec.size() + 1;
        int offset = spec.page() * spec.size();

        MapSqlParameterSource params = new MapSqlParameterSource(parts.params().getValues());
        params.addValue("limitPlusOne", limitPlusOne);
        params.addValue("offset", offset);

        String sql = "select d.id, d.title, d.status, d.created_by, "
                + "u.full_name as uploader_name, u.username as uploader_username, "
                + "c.name as category_name, dep.name as department_name, f.name as faculty_name, "
                + "d.created_at, d.submitted_at, d.updated_at, d.published_at "
                + "from documents d "
                + "left join users u on d.created_by = u.id "
                + "left join categories c on d.category_id = c.id "
                + "left join departments dep on d.department_id = dep.id "
                + "left join faculties f on dep.faculty_id = f.id "
                + parts.whereClause()
                + "order by " + sortColumn + " desc, d.id desc "
                + "limit :limitPlusOne offset :offset";

        return store.named().query(sql, params, (rs, rowNum) -> mapDocumentItem(actor, spec, rs));
    }

    private InventoryDocumentItem mapDocumentItem(User actor, InventoryQuerySpec spec, ResultSet rs) throws SQLException {
        Long id = rs.getLong("id");
        String title = rs.getString("title");
        DocumentStatus status = DocumentStatus.valueOf(rs.getString("status"));
        String uploaderName = resolveUploaderDisplayName(rs.getString("uploader_name"), rs.getString("uploader_username"));
        String categoryName = valueOrDefault(rs.getString("category_name"), "Chưa phân loại");
        String departmentName = valueOrDefault(rs.getString("department_name"), "Chưa gán bộ môn");
        String facultyName = valueOrDefault(rs.getString("faculty_name"), "Chưa gán khoa");

        LocalDateTime createdAt = readTime(rs, "created_at");
        LocalDateTime submittedAt = readTime(rs, "submitted_at");
        LocalDateTime updatedAt = readTime(rs, "updated_at");
        LocalDateTime publishedAt = readTime(rs, "published_at");

        DateField displayDateField = resolveDisplayDateField(status, spec.dateField());
        LocalDateTime relevantDate = pickDateValue(createdAt, submittedAt, updatedAt, publishedAt, displayDateField);
        String formattedDate = relevantDate != null ? relevantDate.format(DATE_TIME_FMT) : "—";
        String viewUrl = resolveViewUrl(actor, id, status);

        return new InventoryDocumentItem(
                id,
                title,
                uploaderName,
                status.name(),
                status.getLabel(),
                categoryName,
                departmentName,
                facultyName,
                displayDateField.getLabel(),
                formattedDate,
                viewUrl
        );
    }

    private String formatAnswer(InventoryQuerySpec spec,
                                StatusBreakdown breakdown,
                                List<InventoryDocumentItem> items,
                                boolean hasNext,
                                String queriedAtText) {
        StringBuilder sb = new StringBuilder();
        String scopeLabel = spec.scope() == InventoryScope.MY_DOCUMENTS ? "tài liệu của bạn" : "toàn bộ kho tài liệu";

        if (spec.intent() == InventoryIntent.ALL_DOCUMENTS_STATS) {
            sb.append("### Thống kê kho tài liệu theo trạng thái\n\n");
            sb.append("Hiện có tổng cộng **").append(breakdown.total()).append("** tài liệu trong toàn bộ kho.\n\n");
            appendBreakdownTable(sb, breakdown);
            sb.append("\n- ").append(PENDING_QUEUE_NOTE).append("\n");
            sb.append("- ").append(SOFT_DELETE_POLICY_NOTE).append("\n");
            sb.append("\n_Thời điểm truy vấn: ").append(queriedAtText).append("_");
            return sb.toString();
        }

        if (spec.intent() == InventoryIntent.MY_LATEST_DOCUMENT) {
            if (items.isEmpty()) {
                sb.append("Bạn hiện chưa đăng tải tài liệu nào trong hệ thống EduRepo.\n\n");
                sb.append("_Thời điểm truy vấn: ").append(queriedAtText).append("_");
                return sb.toString();
            }
            InventoryDocumentItem latest = items.getFirst();
            sb.append("### Tài liệu bạn đăng gần đây nhất\n\n");
            sb.append("- **").append(latest.title()).append("** (`#").append(latest.id()).append("`)\n");
            sb.append("- **Trạng thái:** **").append(latest.statusLabel()).append("** (`").append(latest.status()).append("`)\n");
            sb.append("- **").append(latest.relevantDateLabel()).append(":** ").append(latest.relevantDate()).append("\n");
            sb.append("- **Danh mục:** ").append(latest.categoryName()).append("\n");
            sb.append("- **Liên kết:** [Xem tài liệu](").append(latest.viewUrl()).append(")\n\n");
            sb.append("Tổng số tài liệu bạn đã đăng: **").append(breakdown.total()).append("**.\n\n");
            sb.append("_Thời điểm truy vấn: ").append(queriedAtText).append("_");
            return sb.toString();
        }

        if (spec.intent() == InventoryIntent.MY_DOCUMENTS_COUNT || spec.intent() == InventoryIntent.ALL_DOCUMENTS_COUNT) {
            sb.append("### Kết quả thống kê ").append(scopeLabel).append("\n\n");
            sb.append("Tổng số tài liệu khớp điều kiện: **").append(breakdown.total()).append("**.\n");
            appendFilterSummary(sb, spec);
            if (spec.pendingQueueGroup()) {
                sb.append("\n- Chi tiết nhóm đang chờ duyệt: **Đã gửi duyệt (`SUBMITTED`):** ")
                        .append(breakdown.submitted())
                        .append(" · **Đã gửi lại (`RESUBMITTED`):** ")
                        .append(breakdown.resubmitted()).append("\n");
                sb.append("- _").append(PENDING_QUEUE_NOTE).append("_\n");
            } else if (spec.statuses() == null || spec.statuses().isEmpty()) {
                sb.append("\n");
                appendBreakdownTable(sb, breakdown);
                sb.append("\n- ").append(PENDING_QUEUE_NOTE).append("\n");
            }
            sb.append("\n_Thời điểm truy vấn: ").append(queriedAtText).append("_");
            return sb.toString();
        }

        // Danh sách có phân trang (MY_DOCUMENTS_LIST / ALL_DOCUMENTS_LIST)
        sb.append("### Danh sách ").append(scopeLabel);
        if (!spec.statuses().isEmpty()) {
            sb.append(" (").append(statusSummaryLabel(spec)).append(")");
        }
        sb.append("\n\n");
        sb.append("Tìm thấy tổng cộng **").append(breakdown.total()).append("** tài liệu");
        if (!items.isEmpty()) {
            int from = spec.page() * spec.size() + 1;
            int to = from + items.size() - 1;
            sb.append(" (đang hiển thị **").append(from).append("–").append(to).append("**)");
        }
        sb.append(".\n");
        appendFilterSummary(sb, spec);
        if (spec.pendingQueueGroup()) {
            sb.append("- _").append(PENDING_QUEUE_NOTE).append("_\n");
        }
        sb.append("\n");

        if (items.isEmpty()) {
            sb.append("Không có tài liệu nào khớp bộ lọc hiện tại.\n");
        } else {
            int index = spec.page() * spec.size() + 1;
            for (InventoryDocumentItem item : items) {
                sb.append(index++).append(". **[")
                        .append(item.title()).append("](").append(item.viewUrl()).append(")** (`#").append(item.id()).append("`)\n");
                sb.append("   - Người đăng: **").append(item.uploaderName())
                        .append("** · Trạng thái: **").append(item.statusLabel()).append("** (`").append(item.status()).append("`)\n");
                sb.append("   - ").append(item.relevantDateLabel()).append(": ").append(item.relevantDate())
                        .append(" · Danh mục: ").append(item.categoryName())
                        .append(" · [Xem chi tiết](").append(item.viewUrl()).append(")\n");
            }
            if (hasNext) {
                sb.append("\n_Còn tài liệu ở trang tiếp theo — nhấn **Xem thêm** để tải tiếp._\n");
            }
        }
        sb.append("\n_Thời điểm truy vấn: ").append(queriedAtText).append("_");
        return sb.toString();
    }

    private void appendBreakdownTable(StringBuilder sb, StatusBreakdown b) {
        sb.append("| Nhóm / Trạng thái | Mã trạng thái | Số lượng |\n");
        sb.append("| --- | --- | ---: |\n");
        sb.append("| Đang chờ duyệt *(Đã gửi duyệt + Đã gửi lại)* | `SUBMITTED + RESUBMITTED` | **").append(b.pendingReview()).append("** |\n");
        sb.append("| — Đã gửi duyệt | `SUBMITTED` | ").append(b.submitted()).append(" |\n");
        sb.append("| — Đã gửi lại | `RESUBMITTED` | ").append(b.resubmitted()).append(" |\n");
        sb.append("| Đang kiểm duyệt | `UNDER_REVIEW` | ").append(b.underReview()).append(" |\n");
        sb.append("| Cần chỉnh sửa | `REVISION_REQUIRED` | ").append(b.revisionRequired()).append(" |\n");
        sb.append("| Đã phê duyệt (chưa công bố) | `APPROVED` | ").append(b.approved()).append(" |\n");
        sb.append("| Đã công bố | `PUBLISHED` | ").append(b.published()).append(" |\n");
        sb.append("| Đã từ chối | `REJECTED` | ").append(b.rejected()).append(" |\n");
        sb.append("| Bản nháp | `DRAFT` | ").append(b.draft()).append(" |\n");
        sb.append("| Đã lưu trữ | `ARCHIVED` | ").append(b.archived()).append(" |\n");
        sb.append("| **Tổng cộng** | **Tất cả trạng thái** | **").append(b.total()).append("** |\n");
    }

    private void appendFilterSummary(StringBuilder sb, InventoryQuerySpec spec) {
        List<String> labels = new ArrayList<>();
        labels.add("Phạm vi: " + (spec.scope() == InventoryScope.MY_DOCUMENTS ? "Tài liệu của tôi" : "Toàn bộ kho"));
        if (!spec.statuses().isEmpty()) {
            labels.add("Trạng thái: " + statusSummaryLabel(spec));
        }
        if (spec.uploaderQuery() != null && !spec.uploaderQuery().isBlank()) {
            labels.add("Người đăng: " + spec.uploaderQuery());
        }
        if (spec.facultyQuery() != null && !spec.facultyQuery().isBlank()) {
            labels.add("Khoa: " + spec.facultyQuery());
        }
        if (spec.departmentQuery() != null && !spec.departmentQuery().isBlank()) {
            labels.add("Bộ môn: " + spec.departmentQuery());
        }
        if (spec.categoryQuery() != null && !spec.categoryQuery().isBlank()) {
            labels.add("Danh mục: " + spec.categoryQuery());
        }
        if (spec.keyword() != null && !spec.keyword().isBlank()) {
            labels.add("Từ khóa: " + spec.keyword());
        }
        if (spec.fromDate() != null || spec.toDate() != null) {
            String fieldLabel = spec.dateField() != null ? spec.dateField().getLabel() : DateField.CREATED_AT.getLabel();
            String fromStr = spec.fromDate() != null ? spec.fromDate().format(DATE_FMT) : "…";
            String toStr = spec.toDate() != null ? spec.toDate().format(DATE_FMT) : "nay";
            labels.add(fieldLabel + ": " + fromStr + " → " + toStr);
        }
        if (!labels.isEmpty()) {
            sb.append("- **Bộ lọc áp dụng:** ").append(String.join(" · ", labels)).append("\n");
        }
    }

    private String statusSummaryLabel(InventoryQuerySpec spec) {
        if (spec.pendingQueueGroup()) {
            return "Đang chờ duyệt (SUBMITTED + RESUBMITTED)";
        }
        return spec.statuses().stream()
                .map(s -> s.getLabel() + " (" + s.name() + ")")
                .reduce((a, b) -> a + ", " + b)
                .orElse("Tất cả");
    }

    private Map<String, Object> describeFilters(InventoryQuerySpec spec) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("scope", spec.scope().name());
        if (spec.statuses() != null && !spec.statuses().isEmpty()) {
            map.put("statuses", spec.statuses().stream().map(Enum::name).toList());
        }
        if (spec.pendingQueueGroup()) {
            map.put("pendingQueueGroup", true);
        }
        if (spec.uploaderQuery() != null) map.put("uploader", spec.uploaderQuery());
        if (spec.facultyQuery() != null) map.put("faculty", spec.facultyQuery());
        if (spec.departmentQuery() != null) map.put("department", spec.departmentQuery());
        if (spec.categoryQuery() != null) map.put("category", spec.categoryQuery());
        if (spec.keyword() != null && !spec.keyword().isBlank()) map.put("keyword", spec.keyword());
        if (spec.documentId() != null) map.put("documentId", spec.documentId());
        if (spec.fromDate() != null) map.put("fromDate", spec.fromDate().toString());
        if (spec.toDate() != null) map.put("toDate", spec.toDate().toString());
        if (spec.lastDays() != null) map.put("lastDays", spec.lastDays());
        if (spec.dateField() != null && (spec.fromDate() != null || spec.toDate() != null)) {
            map.put("dateField", spec.dateField().name());
        }
        return map;
    }

    private InventoryQueryResponse buildUnsupportedFilterResponse(InventoryQuerySpec spec) {
        String joined = String.join("; ", spec.unsupportedFilters());
        String answer = "Bộ lọc bạn yêu cầu hiện **chưa được hỗ trợ trong dữ liệu EduRepo**: " + joined + ".\n\n"
                + "Bạn có thể lọc theo các tiêu chí đang được hỗ trợ: **trạng thái tài liệu**, **người đăng**, **khoảng ngày** "
                + "(ngày tạo, ngày gửi duyệt, ngày cập nhật, ngày công bố), **khoa**, **bộ môn**, **danh mục** hoặc **ID tài liệu**.";
        Map<String, Object> filters = new LinkedHashMap<>();
        filters.put("unsupportedFilters", spec.unsupportedFilters());
        return new InventoryQueryResponse(
                InventoryIntent.UNSUPPORTED_FILTER.name(),
                spec.scope().name(),
                filters,
                0,
                List.of(),
                0,
                spec.size(),
                false,
                null,
                nowIso(),
                answer,
                null,
                null
        );
    }

    private InventoryQueryResponse buildClarificationResponse(InventoryScope scope, String prompt) {
        return new InventoryQueryResponse(
                InventoryIntent.CLARIFICATION_REQUIRED.name(),
                scope.name(),
                Map.of(),
                0,
                List.of(),
                0,
                AdminInventoryQueryParser.DEFAULT_PAGE_SIZE,
                false,
                null,
                nowIso(),
                prompt,
                null,
                null
        );
    }

    private InventoryQueryResponse deniedResponse(InventoryScope scope) {
        return new InventoryQueryResponse(
                "ACCESS_DENIED",
                scope.name(),
                Map.of(),
                0,
                List.of(),
                0,
                AdminInventoryQueryParser.DEFAULT_PAGE_SIZE,
                false,
                null,
                nowIso(),
                "Chức năng thống kê và tra cứu toàn bộ kho tài liệu chỉ dành cho Quản trị viên (ADMIN). "
                        + "Bạn chỉ có thể tra cứu tài liệu công khai hoặc dữ liệu trong phạm vi quyền của mình.",
                null,
                null
        );
    }

    private InventoryQuerySpec defaultStatsSpec() {
        return new InventoryQuerySpec(
                InventoryIntent.ALL_DOCUMENTS_STATS,
                InventoryScope.ALL_DOCUMENTS,
                List.of(),
                false,
                null, null, null, null, null,
                null, null, null, DateField.CREATED_AT,
                null, List.of(), null, 0, AdminInventoryQueryParser.DEFAULT_PAGE_SIZE
        );
    }

    private User requireActiveUser(long userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new AssistantFailure(401, "SESSION_EXPIRED", "Phiên đăng nhập không còn hiệu lực."));
        if (!user.isEnabled() || user.getDeletedAt() != null) {
            throw new AssistantFailure(401, "SESSION_EXPIRED", "Phiên đăng nhập không còn hiệu lực.");
        }
        return user;
    }

    private static String sqlDateColumn(DateField field) {
        return switch (field) {
            case SUBMITTED_AT -> "d.submitted_at";
            case UPDATED_AT -> "d.updated_at";
            case PUBLISHED_AT -> "d.published_at";
            case CREATED_AT -> "d.created_at";
        };
    }

    private static String sqlSortColumn(InventoryQuerySpec spec, DateField effectiveDateField) {
        if (spec.intent() == InventoryIntent.MY_LATEST_DOCUMENT) {
            return "d.created_at";
        }
        if (spec.pendingQueueGroup() || effectiveDateField == DateField.SUBMITTED_AT) {
            return "coalesce(d.submitted_at, d.created_at)";
        }
        if (effectiveDateField == DateField.PUBLISHED_AT) {
            return "coalesce(d.published_at, d.updated_at)";
        }
        if (effectiveDateField == DateField.UPDATED_AT) {
            return "d.updated_at";
        }
        return "d.created_at";
    }

    private static DateField resolveDisplayDateField(DocumentStatus status, DateField requested) {
        if (requested == DateField.SUBMITTED_AT && (status == DocumentStatus.SUBMITTED || status == DocumentStatus.RESUBMITTED)) {
            return DateField.SUBMITTED_AT;
        }
        if (requested == DateField.PUBLISHED_AT && status == DocumentStatus.PUBLISHED) {
            return DateField.PUBLISHED_AT;
        }
        if (requested == DateField.UPDATED_AT) {
            return DateField.UPDATED_AT;
        }
        return switch (status) {
            case SUBMITTED, RESUBMITTED -> DateField.SUBMITTED_AT;
            case PUBLISHED -> DateField.PUBLISHED_AT;
            case REJECTED, REVISION_REQUIRED, APPROVED, UNDER_REVIEW, ARCHIVED -> DateField.UPDATED_AT;
            case DRAFT -> DateField.CREATED_AT;
        };
    }

    private static LocalDateTime pickDateValue(LocalDateTime createdAt, LocalDateTime submittedAt,
                                               LocalDateTime updatedAt, LocalDateTime publishedAt,
                                               DateField field) {
        return switch (field) {
            case SUBMITTED_AT -> submittedAt != null ? submittedAt : createdAt;
            case PUBLISHED_AT -> publishedAt != null ? publishedAt : updatedAt;
            case UPDATED_AT -> updatedAt != null ? updatedAt : createdAt;
            case CREATED_AT -> createdAt;
        };
    }

    private static String resolveViewUrl(User actor, Long docId, DocumentStatus status) {
        if (status == DocumentStatus.PUBLISHED) {
            return "/repository/" + docId;
        }
        boolean isAdmin = AssistantDataAuthorization.hasRole(actor, RoleName.ADMIN);
        if (isAdmin && (status == DocumentStatus.SUBMITTED
                || status == DocumentStatus.RESUBMITTED
                || status == DocumentStatus.UNDER_REVIEW
                || status == DocumentStatus.APPROVED)) {
            return "/reviews/" + docId;
        }
        if (isAdmin) {
            return "/documents/" + docId;
        }
        return "/repository/" + docId;
    }

    private static String resolveUploaderDisplayName(String fullName, String username) {
        if (fullName != null && !fullName.isBlank()) return fullName.trim();
        if (username != null && !username.isBlank()) return username.trim();
        return "Chưa xác định";
    }

    private static String valueOrDefault(String value, String fallback) {
        return value != null && !value.isBlank() ? value.trim() : fallback;
    }

    private static LocalDateTime readTime(ResultSet rs, String column) throws SQLException {
        Timestamp ts = rs.getTimestamp(column);
        return ts == null ? null : ts.toLocalDateTime();
    }

    private static String likePattern(String raw) {
        String escaped = raw.trim().toLowerCase(Locale.ROOT)
                .replace("!", "!!")
                .replace("%", "!%")
                .replace("_", "!_");
        return "%" + escaped + "%";
    }

    private static String sanitizeText(String value) {
        if (value == null || value.isBlank()) return null;
        String trimmed = value.trim();
        return trimmed.length() > 120 ? trimmed.substring(0, 120) : trimmed;
    }

    private String nowDisplayText() {
        return clock.instant().atZone(ZoneId.systemDefault()).format(QUERY_TIME_FMT);
    }

    private String nowIso() {
        return clock.instant().atZone(ZoneId.systemDefault()).toOffsetDateTime().toString();
    }
}
