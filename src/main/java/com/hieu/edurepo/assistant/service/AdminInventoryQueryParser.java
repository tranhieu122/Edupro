package com.hieu.edurepo.assistant.service;

import com.hieu.edurepo.assistant.dto.AdminInventoryDtos.*;
import com.hieu.edurepo.enums.DocumentStatus;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Bộ phân tích câu hỏi tiếng Việt cho nghiệp vụ tra cứu & thống kê kho tài liệu bằng hội thoại.
 * Mở rộng logic chuẩn hóa tiếng Việt của AssistantQueryRouter, không sinh SQL từ input người dùng.
 */
@Component
public class AdminInventoryQueryParser {

    static final int DEFAULT_PAGE_SIZE = 10;
    static final int MAX_PAGE_SIZE = 20;

    private static final Pattern DOC_ID_PATTERN = Pattern.compile(
            "(?:tai lieu|hoc lieu|van ban|ho so)?\\s*(?:co\\s+)?(?:id|ma|so|#)\\s*[:#]?\\s*([1-9]\\d{0,10})\\b",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern LIST_LIMIT_PATTERN = Pattern.compile(
            "(?:liet ke|xem|hien thi|lay|top|cho toi xem|cho xem)\\s+([1-9]\\d?)\\s+(?:tai lieu|hoc lieu)",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern LAST_DAYS_PATTERN = Pattern.compile(
            "(?:trong\\s+)?([1-9]\\d{0,2})\\s+ngay\\s+(?:qua|gan day|gan nhat|truoc)",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern LAST_MONTHS_PATTERN = Pattern.compile(
            "(?:trong\\s+)?([1-9]\\d?)\\s+thang\\s+(?:qua|gan day|gan nhat)",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern DATE_RANGE_PATTERN = Pattern.compile(
            "tu(?:\\s+ngay)?\\s+(\\d{1,2}[/-]\\d{1,2}[/-]\\d{4}|\\d{4}-\\d{2}-\\d{2})\\s+(?:den|toi)(?:\\s+ngay)?\\s+(\\d{1,2}[/-]\\d{1,2}[/-]\\d{4}|\\d{4}-\\d{2}-\\d{2})",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern SINGLE_DATE_PATTERN = Pattern.compile(
            "(?:ngay|vao ngay)\\s+(\\d{1,2}[/-]\\d{1,2}[/-]\\d{4}|\\d{4}-\\d{2}-\\d{2})",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern MONTH_YEAR_PATTERN = Pattern.compile(
            "thang\\s+(1[0-2]|0?[1-9])\\s*(?:/|nam\\s+)(\\d{4})",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern FACULTY_PATTERN = Pattern.compile(
            "(?iu)\\bkhoa\\s+([^?,.;:()]+)"
    );
    private static final Pattern DEPARTMENT_PATTERN = Pattern.compile(
            "(?iu)\\bbộ\\s*môn\\s+([^?,.;:()]+)|\\bbo\\s*mon\\s+([^?,.;:()]+)"
    );
    private static final Pattern CATEGORY_PATTERN = Pattern.compile(
            "(?iu)\\b(?:danh\\s*mục|danh\\s*muc|chuyên\\s*mục|chuyen\\s*muc|thể\\s*loại|the\\s*loai)\\s+([^?,.;:()]+)"
    );
    private static final Pattern UPLOADER_DO_PATTERN = Pattern.compile(
            "(?iu)(?:do|bởi|boi)\\s+([^?,.;:()]+?)\\s+(?:đăng\\s*tải|dang\\s*tai|đăng|dang|tải\\s*lên|tai\\s*len|nộp|nop|gửi|gui)"
    );
    private static final Pattern UPLOADER_LABEL_PATTERN = Pattern.compile(
            "(?iu)(?:người\\s*đăng|nguoi\\s*dang|người\\s*nộp|nguoi\\s*nop|người\\s*tải\\s*lên|nguoi\\s*tai\\s*len|tài\\s*khoản|tai\\s*khoan)\\s*(?:là|la|:)?\\s+([^?,.;:()]+)"
    );

    private static final List<String> CLAUSE_STOP_WORDS = List.of(
            " đang có", " dang co", " hiện có", " hien co", " có bao nhiêu", " co bao nhieu",
            " bao nhiêu", " bao nhieu", " đã công bố", " da cong bo", " công khai", " cong khai",
            " đã xuất bản", " da xuat ban", " bị từ chối", " bi tu choi", " đã từ chối", " da tu choi",
            " đang chờ duyệt", " dang cho duyet", " chờ duyệt", " cho duyet", " đang kiểm duyệt", " dang kiem duyet",
            " đang được kiểm duyệt", " dang duoc kiem duyet", " cần chỉnh sửa", " can chinh sua",
            " đã duyệt", " da duyet", " bản nháp", " ban nhap", " đã lưu trữ", " da luu tru",
            " trong ", " từ ngày", " tu ngay", " ngày ", " ngay ", " tháng ", " thang ",
            " bộ môn", " bo mon", " danh mục", " danh muc", " chuyên mục", " chuyen muc",
            " khoa ", " do ", " của ", " cua ", " thuộc ", " thuoc ", " ở trạng thái", " o trang thai",
            " trạng thái", " trang thai", " không", " khong", " chưa", " chua", " mới", " moi"
    );

    private static final Map<String, String> FACULTY_ALIASES = Map.ofEntries(
            Map.entry("cntt", "Công nghệ Thông tin"),
            Map.entry("it", "Công nghệ Thông tin"),
            Map.entry("cong nghe thong tin", "Công nghệ Thông tin"),
            Map.entry("ddt", "Điện - Điện tử"),
            Map.entry("dien dien tu", "Điện - Điện tử"),
            Map.entry("dien - dien tu", "Điện - Điện tử"),
            Map.entry("khcb", "Khoa học Cơ bản"),
            Map.entry("co khi", "Cơ khí"),
            Map.entry("kinh te", "Kinh tế"),
            Map.entry("ngoai ngu", "Ngoại ngữ"),
            Map.entry("xay dung", "Xây dựng"),
            Map.entry("du lich", "Du lịch")
    );

    private final Clock clock;

    public AdminInventoryQueryParser() {
        this(Clock.systemDefaultZone());
    }

    @org.springframework.beans.factory.annotation.Autowired
    public AdminInventoryQueryParser(Clock clock) {
        this.clock = clock != null ? clock : Clock.systemDefaultZone();
    }

    /**
     * Trả về Optional.empty() nếu câu hỏi KHÔNG thuộc nhóm tra cứu/thống kê kho tài liệu
     * (ví dụ: câu hỏi FAQ, câu hỏi RAG nội dung tài liệu, hoặc tìm kiếm/gợi ý catalog công khai thuần túy).
     */
    public Optional<InventoryQuerySpec> parse(String rawQuestion, boolean isAdmin) {
        if (rawQuestion == null || rawQuestion.isBlank()) {
            return Optional.empty();
        }
        String raw = rawQuestion.trim();
        String norm = normalize(raw);

        // Không chặn FAQ hướng dẫn cách dùng hoặc câu hỏi đơn xin quyền Submitter / chỉ mục RAG
        if (isSystemFaqOrSubmitterRequest(norm)) {
            return Optional.empty();
        }

        // 1. Tra cứu theo ID tài liệu: "Ai đăng tài liệu có ID 123 và trạng thái hiện tại là gì?"
        Matcher idMatcher = DOC_ID_PATTERN.matcher(norm);
        if (idMatcher.find() && mentionsDocumentOrLookup(norm)) {
            Long docId = parsePositiveLong(idMatcher.group(1));
            if (docId != null) {
                return Optional.of(new InventoryQuerySpec(
                        InventoryIntent.DOCUMENT_LOOKUP_BY_ID,
                        InventoryScope.ALL_DOCUMENTS,
                        List.of(),
                        false,
                        null, null, null, null,
                        docId,
                        null, null, null, DateField.CREATED_AT,
                        null,
                        List.of(),
                        null,
                        0,
                        1
                ));
            }
        }

        boolean personal = isPersonalScope(norm);
        boolean mentionsDoc = mentionsDocument(norm);
        boolean asksStatsOverview = asksStatusOverview(norm);
        boolean asksCount = asksCount(norm);
        boolean asksList = asksList(norm);
        boolean asksLatest = asksLatestPersonal(norm);

        // Kiểm tra bộ lọc chưa hỗ trợ trong schema hiện tại trước khi bỏ qua hoặc đoán số liệu
        List<String> unsupported = detectUnsupportedFilters(norm);
        if (!unsupported.isEmpty() && (mentionsDoc || asksStatsOverview || asksCount || asksList || personal)) {
            return Optional.of(new InventoryQuerySpec(
                    InventoryIntent.UNSUPPORTED_FILTER,
                    personal ? InventoryScope.MY_DOCUMENTS : InventoryScope.ALL_DOCUMENTS,
                    List.of(), false,
                    null, null, null, null, null,
                    null, null, null, DateField.CREATED_AT,
                    null,
                    unsupported,
                    null,
                    0, DEFAULT_PAGE_SIZE
            ));
        }

        // Trích xuất trạng thái
        StatusParseResult statusParse = extractStatuses(norm);

        // Trích xuất khoảng ngày
        DateParseResult dateParse = extractDates(norm);

        // Trích xuất Khoa / Bộ môn / Danh mục / Người đăng
        String faculty = extractFaculty(raw);
        String department = extractDepartment(raw);
        String category = extractCategory(raw);
        String uploader = personal ? null : extractUploader(raw);

        // Xác định câu hỏi có phải thuộc nhánh tra cứu/thống kê quản trị hoặc tài liệu cá nhân hay không
        boolean hasWorkflowStatusFilter = !statusParse.statuses.isEmpty();
        boolean hasNonPublicStatusFilter = statusParse.statuses.stream().anyMatch(s -> s != DocumentStatus.PUBLISHED);
        boolean hasAdminFilter = hasWorkflowStatusFilter || dateParse.hasDateFilter() || uploader != null;

        // 2. Nhánh A: Tài liệu của chính người dùng ("Của tôi")
        if (personal && (mentionsDoc || asksCount || asksList || asksLatest || hasWorkflowStatusFilter || dateParse.hasDateFilter())) {
            int size = extractSize(norm, asksLatest ? 1 : DEFAULT_PAGE_SIZE);
            DateField dateField = resolveDateField(norm, statusParse.statuses, statusParse.pendingQueueGroup);
            InventoryIntent intent;
            if (asksLatest && !asksCount && statusParse.statuses.isEmpty()) {
                intent = InventoryIntent.MY_LATEST_DOCUMENT;
                size = 1;
            } else if (asksCount && !asksList) {
                intent = InventoryIntent.MY_DOCUMENTS_COUNT;
            } else {
                intent = InventoryIntent.MY_DOCUMENTS_LIST;
            }
            return Optional.of(new InventoryQuerySpec(
                    intent,
                    InventoryScope.MY_DOCUMENTS,
                    statusParse.statuses,
                    statusParse.pendingQueueGroup,
                    null,
                    faculty,
                    department,
                    category,
                    null,
                    dateParse.fromDate,
                    dateParse.toDate,
                    dateParse.lastDays,
                    dateField,
                    null,
                    List.of(),
                    null,
                    0,
                    size
            ));
        }

        // 3. Nhánh B & C: Thống kê / tra cứu toàn bộ kho
        // Tránh cướp các câu hỏi tìm kiếm/gợi ý học liệu công khai đơn thuần ("tìm tài liệu Java", "tài liệu hay nhất", "tài liệu xem nhiều nhất")
        if (isPublicDiscoveryRankingOrTopicSearch(norm) && !hasNonPublicStatusFilter && !asksStatsOverview && !asksCount && !dateParse.hasDateFilter() && uploader == null) {
            return Optional.empty();
        }

        // Câu hỏi thống kê tổng quát toàn kho ("Thống kê tài liệu theo trạng thái", "Hiện có tất cả bao nhiêu tài liệu?")
        if (asksStatsOverview || (asksTotalAllDocuments(norm) && !hasWorkflowStatusFilter && faculty == null && department == null && category == null && uploader == null && !dateParse.hasDateFilter())) {
            // Với non-ADMIN, câu hỏi đếm chung không nêu trạng thái nội bộ ("Hệ thống có bao nhiêu tài liệu?")
            // vẫn đi qua nhánh public catalog công khai để giữ nguyên hành vi hiện tại;
            // riêng "thống kê theo trạng thái" phải qua nhánh admin để bị từ chối quyền.
            if (!isAdmin && !asksStatsOverview) {
                return Optional.empty();
            }
            return Optional.of(new InventoryQuerySpec(
                    InventoryIntent.ALL_DOCUMENTS_STATS,
                    InventoryScope.ALL_DOCUMENTS,
                    List.of(),
                    false,
                    null, null, null, null, null,
                    null, null, null, DateField.CREATED_AT,
                    null,
                    List.of(),
                    null,
                    0,
                    DEFAULT_PAGE_SIZE
            ));
        }

        // Câu hỏi đếm/liệt kê có trạng thái, khoảng ngày, người đăng, hoặc đếm theo khoa/bộ môn/danh mục
        boolean isAllDocsInventoryQuestion =
                (mentionsDoc && (hasAdminFilter || (asksCount && (faculty != null || department != null || category != null))))
                || (hasWorkflowStatusFilter && (asksCount || asksList || norm.contains("tai lieu") || norm.contains("hoc lieu")))
                || (isAdmin && asksList && mentionsDoc && (faculty != null || department != null || category != null));

        if (!isAllDocsInventoryQuestion) {
            // Nếu Admin hỏi câu thống kê quá mơ hồ như "Thống kê tài liệu theo ..." mà không khớp bộ lọc nào
            if (isAdmin && (norm.startsWith("thong ke") || norm.startsWith("bao cao")) && mentionsDoc) {
                return Optional.of(new InventoryQuerySpec(
                        InventoryIntent.CLARIFICATION_REQUIRED,
                        InventoryScope.ALL_DOCUMENTS,
                        List.of(), false,
                        null, null, null, null, null,
                        null, null, null, DateField.CREATED_AT,
                        null,
                        List.of(),
                        "Bạn vui lòng nêu rõ phạm vi (**tài liệu của tôi** hoặc **toàn bộ kho**) và tiêu chí lọc muốn tra cứu "
                                + "(ví dụ: **trạng thái**, **người đăng**, **khoảng ngày**, **khoa/bộ môn**, **danh mục** hoặc **ID tài liệu**).",
                        0, DEFAULT_PAGE_SIZE
                ));
            }
            return Optional.empty();
        }

        // Với non-ADMIN hỏi đếm tài liệu công khai theo khoa ("Khoa CNTT có bao nhiêu tài liệu công khai?"),
        // chỉ cho phép nhánh admin xử lý khi là ADMIN hoặc khi câu hỏi yêu cầu dữ liệu nội bộ (để backend từ chối rõ ràng).
        if (!isAdmin && !hasNonPublicStatusFilter && uploader == null && !dateParse.hasDateFilter() && !asksStatsOverview) {
            return Optional.empty();
        }

        int size = extractSize(norm, DEFAULT_PAGE_SIZE);
        DateField dateField = resolveDateField(norm, statusParse.statuses, statusParse.pendingQueueGroup);
        InventoryIntent intent = (asksCount && !asksList)
                ? InventoryIntent.ALL_DOCUMENTS_COUNT
                : InventoryIntent.ALL_DOCUMENTS_LIST;

        return Optional.of(new InventoryQuerySpec(
                intent,
                InventoryScope.ALL_DOCUMENTS,
                statusParse.statuses,
                statusParse.pendingQueueGroup,
                uploader,
                faculty,
                department,
                category,
                null,
                dateParse.fromDate,
                dateParse.toDate,
                dateParse.lastDays,
                dateField,
                null,
                List.of(),
                null,
                0,
                size
        ));
    }

    private boolean isSystemFaqOrSubmitterRequest(String norm) {
        if (norm.contains("lam sao") || norm.contains("lam the nao") || norm.contains("huong dan") || norm.contains("cach ")) {
            return true;
        }
        if (norm.contains("submitter") || norm.contains("quyen dang") || norm.contains("quyen nop") || norm.contains("don dang ky")) {
            return true;
        }
        if (norm.contains("chi muc") || norm.contains("index rag")) {
            return true;
        }
        if ((norm.contains("duoc duyet chua") || norm.contains("da duyet chua")
                || norm.contains("nhan xet duyet") || norm.contains("nhan xet kiem duyet")
                || norm.contains("ket qua duyet") || norm.contains("trang thai duyet"))
                && (isPersonalScope(norm) || norm.contains("toi gui") || norm.contains("toi da gui"))) {
            return true;
        }
        return false;
    }

    private boolean isPersonalScope(String norm) {
        return norm.contains("cua toi")
                || norm.contains("cua minh")
                || norm.contains("toi da dang")
                || norm.contains("toi dang")
                || norm.contains("toi da nop")
                || norm.contains("toi nop")
                || norm.contains("toi da tai len")
                || norm.contains("toi tai len")
                || norm.contains("minh da dang")
                || norm.contains("minh dang")
                || norm.contains("minh da nop")
                || norm.contains("do toi dang")
                || norm.contains("do toi nop")
                || norm.contains("do toi tai len");
    }

    private boolean mentionsDocument(String norm) {
        return norm.contains("tai lieu") || norm.contains("hoc lieu") || norm.contains("bai nop") || norm.contains("ho so");
    }

    private boolean mentionsDocumentOrLookup(String norm) {
        return mentionsDocument(norm) || norm.contains("ai dang") || norm.contains("trang thai");
    }

    private boolean asksStatusOverview(String norm) {
        return (norm.contains("thong ke") || norm.contains("tong hop") || norm.contains("phan bo") || norm.contains("bao cao"))
                && (norm.contains("trang thai") || norm.contains("kho tai lieu") || norm.contains("toan bo kho"));
    }

    private boolean asksTotalAllDocuments(String norm) {
        return norm.matches(".*(?:hien co|dang co|co|tong cong|he thong|kho|toan bo kho).*(?:tat ca\\s+)?bao nhieu\\s+(?:tai lieu|hoc lieu).*")
                || norm.contains("tong so tai lieu")
                || norm.contains("tong so luong tai lieu")
                || norm.matches(".*bao nhieu\\s+(?:tai lieu|hoc lieu)\\s*(?:trong kho|trong he thong|hien co|tat ca)?[?!.]*$");
    }

    private boolean asksCount(String norm) {
        return norm.contains("bao nhieu") || norm.contains("so luong") || norm.contains("tong so")
                || norm.contains("co may ") || norm.contains("dem ");
    }

    private boolean asksList(String norm) {
        return norm.contains("liet ke")
                || norm.contains("danh sach")
                || norm.contains("nhung tai lieu nao")
                || norm.contains("tai lieu nao")
                || norm.contains("cai nao")
                || norm.contains("cho toi xem")
                || norm.contains("cho xem")
                || norm.contains("hien thi")
                || norm.startsWith("tai lieu ")
                || norm.startsWith("cac tai lieu ");
    }

    private boolean asksLatestPersonal(String norm) {
        return norm.contains("gan day nhat") || norm.contains("moi nhat") || norm.contains("vua dang") || norm.contains("moi dang nhat");
    }

    private boolean isPublicDiscoveryRankingOrTopicSearch(String norm) {
        return norm.contains("hay nhat") || norm.contains("tot nhat") || norm.contains("hot nhat")
                || norm.contains("noi bat") || norm.contains("goi y") || norm.contains("de xuat")
                || norm.contains("xem nhieu nhat") || norm.contains("tai nhieu nhat")
                || norm.contains("danh gia cao") || norm.contains("sao")
                || norm.contains("it xem nhat") || norm.contains("it tai nhat")
                || norm.contains("tim tai lieu ve") || norm.contains("tim kiem tai lieu");
    }

    private List<String> detectUnsupportedFilters(String norm) {
        List<String> unsupported = new ArrayList<>();
        if (norm.contains("xoa mem") || norm.contains("thung rac") || norm.contains("soft delete") || norm.contains("da xoa")) {
            unsupported.add("tài liệu đã xóa mềm (schema bảng documents hiện không có cột deleted_at; chỉ hỗ trợ trạng thái ARCHIVED - Đã lưu trữ)");
        }
        if (norm.contains("hoc ky") || norm.contains("ki hoc") || norm.contains("nam hoc") || norm.contains("nien khoa")) {
            unsupported.add("học kỳ / năm học");
        }
        if (norm.contains("ma mon hoc") || norm.contains("ma hoc phan") || norm.contains("so tin chi") || norm.contains("tin chi")) {
            unsupported.add("mã môn học / số tín chỉ");
        }
        if (norm.contains("isbn") || norm.matches(".*\\bdoi\\b.*")) {
            unsupported.add("mã ISBN / DOI");
        }
        if (norm.contains("so trang") || norm.matches(".*(?:tren|duoi|hon)\\s+\\d+\\s+trang.*")) {
            unsupported.add("số trang tài liệu");
        }
        if (norm.contains("gia tien") || norm.contains("da thanh toan") || norm.contains("co phi") || norm.contains("mien phi")) {
            unsupported.add("giá bán / trạng thái thanh toán");
        }
        if (norm.contains("phan cong cho") || norm.contains("duoc giao cho") || norm.contains("reviewer phu trach")) {
            unsupported.add("người kiểm duyệt được phân công riêng (bảng documents hiện chưa có cột phân công reviewer)");
        }
        if (norm.contains("khu vuc") || norm.contains("tinh thanh") || norm.contains("co so dao tao")) {
            unsupported.add("khu vực / cơ sở đào tạo");
        }
        return unsupported;
    }

    private record StatusParseResult(List<DocumentStatus> statuses, boolean pendingQueueGroup) {}

    private StatusParseResult extractStatuses(String norm) {
        LinkedHashSet<DocumentStatus> statuses = new LinkedHashSet<>();
        boolean pendingGroup = false;

        // "Chưa duyệt" bao gồm hồ sơ đã nộp và hồ sơ đang được kiểm duyệt.
        // Bản nháp/chờ tác giả sửa chưa nằm trong quy trình phê duyệt hiện tại.
        if (norm.contains("chua duyet") || norm.contains("chua phe duyet")) {
            statuses.add(DocumentStatus.SUBMITTED);
            statuses.add(DocumentStatus.RESUBMITTED);
            statuses.add(DocumentStatus.UNDER_REVIEW);
        }

        // 1. Đang chờ duyệt = SUBMITTED + RESUBMITTED (KHÔNG gộp UNDER_REVIEW)
        if (norm.contains("dang cho duyet")
                || norm.contains("cho duyet")
                || norm.contains("cho kiem duyet")
                || norm.contains("cho phe duyet")
                || norm.contains("moi gui duyet")
                || norm.contains("gui duyet")) {
            statuses.add(DocumentStatus.SUBMITTED);
            statuses.add(DocumentStatus.RESUBMITTED);
            pendingGroup = true;
        } else {
            if (norm.contains("da gui lai") || norm.contains("gui lai") || norm.contains("resubmitted")) {
                statuses.add(DocumentStatus.RESUBMITTED);
            }
            if (norm.contains("da gui duyet") || norm.contains("submitted")) {
                statuses.add(DocumentStatus.SUBMITTED);
            }
        }

        // 2. Đang kiểm duyệt = UNDER_REVIEW (tách riêng khỏi "đang chờ duyệt")
        if (norm.contains("dang duoc kiem duyet")
                || norm.contains("dang kiem duyet")
                || norm.contains("dang tham dinh")
                || norm.contains("dang duoc tham dinh")
                || norm.contains("dang duyet")
                || norm.contains("under_review")
                || norm.contains("under review")) {
            statuses.add(DocumentStatus.UNDER_REVIEW);
        }

        // 3. Cần chỉnh sửa = REVISION_REQUIRED
        if (norm.contains("can chinh sua")
                || norm.contains("yeu cau chinh sua")
                || norm.contains("can sua")
                || norm.contains("revision_required")
                || norm.contains("revision required")) {
            statuses.add(DocumentStatus.REVISION_REQUIRED);
        }

        // 4. Đã duyệt nhưng chưa công bố = APPROVED (kiểm tra TRƯỚC PUBLISHED vì có chứa "cong bo")
        boolean mentionsUnpublishedApproved = norm.contains("chua cong bo")
                || norm.contains("chua xuat ban")
                || norm.contains("cho cong bo")
                || norm.contains("da duyet nhung chua")
                || norm.contains("da phe duyet nhung chua")
                || norm.contains("approved");
        if (mentionsUnpublishedApproved
                || ((norm.contains("da phe duyet") || norm.contains("da duyet"))
                && !norm.contains("da cong bo") && !norm.contains("da xuat ban")
                && !norm.contains("cho duyet") && !norm.contains("chua duyet")
                && !norm.contains("chua phe duyet"))) {
            statuses.add(DocumentStatus.APPROVED);
        }

        // 5. Đã công bố / công khai = PUBLISHED
        boolean mentionsPublished = norm.contains("da cong bo")
                || norm.contains("cong khai")
                || norm.contains("da xuat ban")
                || norm.contains("published")
                || (norm.contains("cong bo") && !norm.contains("chua cong bo") && !norm.contains("cho cong bo"));
        if (mentionsPublished) {
            statuses.add(DocumentStatus.PUBLISHED);
        }

        // 6. Bị từ chối = REJECTED
        if (norm.contains("bi tu choi")
                || norm.contains("da tu choi")
                || norm.contains("tu choi")
                || norm.contains("rejected")) {
            statuses.add(DocumentStatus.REJECTED);
        }

        // 7. Bản nháp = DRAFT
        if (norm.contains("ban nhap") || norm.contains("nhap") && norm.contains("tai lieu") || norm.contains("draft")) {
            statuses.add(DocumentStatus.DRAFT);
        }

        // 8. Đã lưu trữ = ARCHIVED
        if (norm.contains("da luu tru") || norm.contains("luu tru") || norm.contains("archived")) {
            statuses.add(DocumentStatus.ARCHIVED);
        }

        return new StatusParseResult(List.copyOf(statuses), pendingGroup);
    }

    private record DateParseResult(LocalDate fromDate, LocalDate toDate, Integer lastDays) {
        boolean hasDateFilter() {
            return fromDate != null || toDate != null || lastDays != null;
        }
    }

    private DateParseResult extractDates(String norm) {
        LocalDate today = LocalDate.now(clock);

        Matcher rangeMatcher = DATE_RANGE_PATTERN.matcher(norm);
        if (rangeMatcher.find()) {
            LocalDate from = parseDate(rangeMatcher.group(1));
            LocalDate to = parseDate(rangeMatcher.group(2));
            if (from != null && to != null) {
                if (from.isAfter(to)) {
                    LocalDate tmp = from;
                    from = to;
                    to = tmp;
                }
                return new DateParseResult(from, to, null);
            }
        }

        Matcher lastDaysMatcher = LAST_DAYS_PATTERN.matcher(norm);
        if (lastDaysMatcher.find()) {
            int days = Integer.parseInt(lastDaysMatcher.group(1));
            if (days > 0 && days <= 3650) {
                return new DateParseResult(today.minusDays(days), today, days);
            }
        }

        Matcher lastMonthsMatcher = LAST_MONTHS_PATTERN.matcher(norm);
        if (lastMonthsMatcher.find()) {
            int months = Integer.parseInt(lastMonthsMatcher.group(1));
            if (months > 0 && months <= 120) {
                return new DateParseResult(today.minusMonths(months), today, null);
            }
        }

        Matcher monthYearMatcher = MONTH_YEAR_PATTERN.matcher(norm);
        if (monthYearMatcher.find()) {
            int month = Integer.parseInt(monthYearMatcher.group(1));
            int year = Integer.parseInt(monthYearMatcher.group(2));
            LocalDate first = LocalDate.of(year, month, 1);
            return new DateParseResult(first, first.withDayOfMonth(first.lengthOfMonth()), null);
        }

        Matcher singleDateMatcher = SINGLE_DATE_PATTERN.matcher(norm);
        if (singleDateMatcher.find()) {
            LocalDate date = parseDate(singleDateMatcher.group(1));
            if (date != null) {
                return new DateParseResult(date, date, null);
            }
        }

        if (norm.contains("hom nay")) {
            return new DateParseResult(today, today, 1);
        }
        if (norm.contains("hom qua")) {
            LocalDate yesterday = today.minusDays(1);
            return new DateParseResult(yesterday, yesterday, null);
        }
        if (norm.contains("tuan nay") || norm.contains("tuan qua")) {
            return new DateParseResult(today.minusDays(7), today, 7);
        }
        if (norm.contains("thang nay")) {
            return new DateParseResult(today.withDayOfMonth(1), today, null);
        }
        if (norm.contains("nam nay")) {
            return new DateParseResult(LocalDate.of(today.getYear(), 1, 1), today, null);
        }

        return new DateParseResult(null, null, null);
    }

    private DateField resolveDateField(String norm, List<DocumentStatus> statuses, boolean pendingGroup) {
        if (norm.contains("ngay cong bo") || norm.contains("ngay xuat ban")
                || (statuses.size() == 1 && statuses.contains(DocumentStatus.PUBLISHED))) {
            return DateField.PUBLISHED_AT;
        }
        if (norm.contains("gui duyet") || norm.contains("ngay nop") || norm.contains("ngay gui")
                || pendingGroup
                || (!statuses.isEmpty() && statuses.stream().allMatch(s -> s == DocumentStatus.SUBMITTED || s == DocumentStatus.RESUBMITTED))) {
            return DateField.SUBMITTED_AT;
        }
        if (norm.contains("ngay cap nhat") || norm.contains("cap nhat")
                || (!statuses.isEmpty() && statuses.stream().allMatch(s ->
                s == DocumentStatus.REJECTED || s == DocumentStatus.REVISION_REQUIRED
                        || s == DocumentStatus.APPROVED || s == DocumentStatus.UNDER_REVIEW
                        || s == DocumentStatus.ARCHIVED))) {
            return DateField.UPDATED_AT;
        }
        return DateField.CREATED_AT;
    }

    private String extractFaculty(String raw) {
        Matcher matcher = FACULTY_PATTERN.matcher(raw);
        if (!matcher.find()) return null;
        String candidate = trimClause(matcher.group(1));
        if (candidate == null || candidate.isBlank()) return null;
        String normCandidate = normalize(candidate);
        if (normCandidate.equals("nao") || normCandidate.equals("hoc") || normCandidate.startsWith("hoc du lieu") || normCandidate.startsWith("hoc may tinh")) {
            return null;
        }
        return FACULTY_ALIASES.getOrDefault(normCandidate, candidate);
    }

    private String extractDepartment(String raw) {
        Matcher matcher = DEPARTMENT_PATTERN.matcher(raw);
        if (!matcher.find()) return null;
        String captured = matcher.group(1) != null ? matcher.group(1) : matcher.group(2);
        String candidate = trimClause(captured);
        if (candidate == null || candidate.isBlank()) return null;
        if (normalize(candidate).equals("nao")) return null;
        return candidate;
    }

    private String extractCategory(String raw) {
        Matcher matcher = CATEGORY_PATTERN.matcher(raw);
        if (!matcher.find()) return null;
        String candidate = trimClause(matcher.group(1));
        if (candidate == null || candidate.isBlank()) return null;
        if (normalize(candidate).equals("nao")) return null;
        return candidate;
    }

    private String extractUploader(String raw) {
        Matcher doMatcher = UPLOADER_DO_PATTERN.matcher(raw);
        if (doMatcher.find()) {
            String candidate = cleanUploaderCandidate(doMatcher.group(1));
            if (candidate != null) return candidate;
        }
        Matcher labelMatcher = UPLOADER_LABEL_PATTERN.matcher(raw);
        if (labelMatcher.find()) {
            String candidate = cleanUploaderCandidate(labelMatcher.group(1));
            if (candidate != null) return candidate;
        }
        return null;
    }

    private String cleanUploaderCandidate(String rawCandidate) {
        String trimmed = trimClause(rawCandidate);
        if (trimmed == null || trimmed.isBlank()) return null;
        String norm = normalize(trimmed);
        if (norm.equals("toi") || norm.equals("minh") || norm.equals("ai") || norm.equals("nao")
                || norm.equals("la ai") || norm.startsWith("khoa ") || norm.startsWith("bo mon ")) {
            return null;
        }
        return trimmed.length() > 80 ? trimmed.substring(0, 80).trim() : trimmed;
    }

    private String trimClause(String text) {
        if (text == null) return null;
        String value = text.trim().replaceAll("\\s+", " ");
        String lowerNorm = normalize(value);
        int cut = Math.min(value.length(), lowerNorm.length());
        for (String stop : CLAUSE_STOP_WORDS) {
            String stopNorm = normalize(stop);
            int idx = lowerNorm.indexOf(stopNorm);
            if (idx >= 0 && idx < cut) {
                cut = idx;
            }
        }
        Matcher datePrefix = Pattern.compile("\\btu\\s+\\d{1,4}[/-]").matcher(lowerNorm);
        if (datePrefix.find() && datePrefix.start() < cut) {
            cut = datePrefix.start();
        }
        String result = value.substring(0, cut).replaceAll("[?!.,;:\"'()]+$", "").trim();
        return result.isBlank() ? null : result;
    }

    private int extractSize(String norm, int defaultSize) {
        Matcher m = LIST_LIMIT_PATTERN.matcher(norm);
        if (m.find()) {
            try {
                int parsed = Integer.parseInt(m.group(1));
                if (parsed > 0) return Math.min(parsed, MAX_PAGE_SIZE);
            } catch (NumberFormatException ignored) {
            }
        }
        return defaultSize;
    }

    private LocalDate parseDate(String text) {
        String cleaned = text.trim().replace('-', '/');
        for (String pattern : List.of("d/M/yyyy", "yyyy/M/d")) {
            try {
                return LocalDate.parse(cleaned, DateTimeFormatter.ofPattern(pattern));
            } catch (DateTimeParseException ignored) {
            }
        }
        return null;
    }

    private Long parsePositiveLong(String value) {
        try {
            long parsed = Long.parseLong(value);
            return parsed > 0 ? parsed : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    static String normalize(String text) {
        return AssistantQueryRouter.removeDiacritics(text.toLowerCase(Locale.ROOT))
                .replaceAll("\\s+", " ")
                .trim();
    }
}
