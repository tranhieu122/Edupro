package com.hieu.edurepo.assistant.skydive;

import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.assistant.skydive.SkydiveDtos.ActionTarget;
import com.hieu.edurepo.assistant.skydive.SkydiveDtos.PageSnapshot;
import com.hieu.edurepo.assistant.skydive.SkydiveDtos.PlanRequest;
import com.hieu.edurepo.assistant.skydive.SkydiveDtos.PlanResponse;
import com.hieu.edurepo.assistant.skydive.SkydiveDtos.SkydiveStep;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.UserRepository;
import com.hieu.edurepo.util.SearchTextNormalizer;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Safe, deterministic-first planner for EduRepo Skydive Co-Pilot.
 * Converts natural Vietnamese/English UI commands into auditable, allowlisted
 * browser steps inside EduRepo with explicit permission gating and role checks.
 */
@Service
public class SkydiveCopilotService {

    private static final Pattern SAFE_RELATIVE_URL = Pattern.compile("^/[a-zA-Z0-9/_?&=%+.-]*$");
    private static final Pattern PDF_PAGE_PATTERN = Pattern.compile("(?:trang|page)\\s+(\\d{1,4})", Pattern.CASE_INSENSITIVE);
    private static final Pattern SEARCH_QUERY_PATTERN = Pattern.compile(
            "(?:t[iìíỉĩị]m(?:\\s+ki[eếềểễệ]m)?|tra\\s+c[uứừửữự]u|l[oọộồốổỗ]c(?:\\s+t[aàáảãạ]i\\s+li[eệềếểễ]u)?|search)\\s+(?:(?:cho|gi[uúùủũụ]p)\\s+(?:t[oôồốổỗộ]i|m[iìíỉĩị]nh)\\s+)?(?:(?:m[oộồốổỗ]t|c[aáàảãạ]c|nh[uữửữự]ng)\\s+)?(?:(?:t[aàáảãạ]i\\s+li[eệềếểễ]u|h[oọộồốổỗ]c\\s+li[eệềếểễ]u|gi[aáàảãạ]o\\s+tr[iìíỉĩị]nh|b[aàáảãạ]i\\s+gi[aảàáãạ]ng|s[aáàảãạ]ch)\\s+)?(?:c[uủùúũụ]a\\s+)?(?:(?:ng[uưừứửữự][oơờớởỡợ]i\\s+d[uùúủũụ]ng|t[aáàảãạ]c\\s+gi[aảàáãạ]|t[aàáảãạ]i\\s+kho[aảàáãạ]n|th[aàáảãạ]nh\\s+vi[eêềếểễệ]n|v[eềếểễệ]|t[uừứửữự]\\s+kh[oóòỏõọ]a)\\s+)?[\"'“”]?([^,.!?;\\n\"'“”]{1,80})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern USER_SEARCH_PATTERN = Pattern.compile(
            "(?:t[iìíỉĩị]m(?:\\s+ki[eếềểễệ]m)?|tra\\s+c[uứừửữự]u|l[oọộồốổỗ]c|xem)\\s+(?:(?:cho|gi[uúùủũụ]p)\\s+(?:t[oôồốổỗộ]i|m[iìíỉĩị]nh)\\s+)?(?:ng[uưừứửữự][oơờớởỡợ]i\\s+d[uùúủũụ]ng|t[aàáảãạ]i\\s+kho[aảàáãạ]n|th[aàáảãạ]nh\\s+vi[eêềếểễệ]n|user)(?:\\s+(?:t[eêềếểễệ]n|l[aàáảãạ]|email))?\\s+[\"'“”]?([^,.!?;\\n\"'“”]{1,80})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern OPEN_DOC_PATTERN = Pattern.compile(
            "(?:m[oởờớỡợ]|xem|[dđ][oọộồốổỗ]c)\\s+(?:t[aàáảãạ]i\\s+li[eệềếểễ]u|gi[aáàảãạ]o\\s+tr[iìíỉĩị]nh|b[aàáảãạ]i\\s+gi[aảàáãạ]ng|s[aáàảãạ]ch)\\s+(?:v[eềếểễệ]\\s+|c[oóòỏõọ]\\s+t[eêềếểễệ]n\\s+)?[\"'“”]?([^,.!?;\\n\"'“”]{2,80})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private final UserRepository userRepository;
    private final DocumentRepository documentRepository;

    public SkydiveCopilotService(UserRepository userRepository, DocumentRepository documentRepository) {
        this.userRepository = userRepository;
        this.documentRepository = documentRepository;
    }

    public PlanResponse plan(long userId, PlanRequest request) {
        if (request == null || request.instruction() == null || request.instruction().isBlank()) {
            throw new AssistantFailure(400, "SKYDIVE_EMPTY_INSTRUCTION", "Vui lòng nhập yêu cầu để Skydive lên kế hoạch thao tác.");
        }
        User actor = userRepository.findById(userId)
                .filter(u -> u.isEnabled() && u.getDeletedAt() == null)
                .orElseThrow(() -> new AssistantFailure(403, "AUTH_FORBIDDEN", "Tài khoản không hợp lệ hoặc đã bị vô hiệu hóa."));

        boolean isAdmin = hasRole(actor, RoleName.ADMIN);
        boolean isReviewer = isAdmin || hasRole(actor, RoleName.REVIEWER);
        boolean isSubmitter = isAdmin || hasRole(actor, RoleName.SUBMITTER);

        String rawInstruction = request.instruction().trim();
        String folded = SearchTextNormalizer.fold(rawInstruction);
        PageSnapshot page = request.page();
        String currentPath = safePath(page != null ? page.path() : "/");
        boolean readOnlyRequested = Boolean.TRUE.equals(request.readOnly())
                || folded.contains("chi kiem tra")
                || folded.contains("khong sua")
                || folded.contains("khong tu y sua");

        // An explicit click describes a visible control, not a route or a search.
        String clickLabel = explicitClickLabel(folded);
        if (clickLabel != null) {
            ActionTarget target = exactClickTarget(clickLabel, page == null ? null : page.targets());
            if (target == null) {
                throw new AssistantFailure(400, "SKYDIVE_TARGET_UNCLEAR",
                        "Chưa xác định được một nút duy nhất. Hãy nói tên đầy đủ của nút đang hiển thị.");
            }
            String label = firstNonBlank(target.text(), target.ariaLabel(), target.name(), target.tag());
            SkydiveStep step = new SkydiveStep("s1", readOnlyRequested ? "HIGHLIGHT" : "CLICK",
                    (readOnlyRequested ? "Định vị: " : "Nhấn vào ") + truncate(label, 60),
                    "Đã khớp tên phần tử trên giao diện hiện tại.", null, target.ref(), null, null,
                    !readOnlyRequested && isPotentiallyDestructive(target));
            String mode = readOnlyRequested ? "INSPECT" : "ACT";
            return new PlanResponse(true, truncate(rawInstruction, 140),
                    buildSummary(rawInstruction, List.of(step), mode), mode,
                    !isAdmin || step.requiresConfirm(), List.of(step), List.of());
        }

        List<SkydiveStep> steps = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        int stepCounter = 1;

        boolean wantsAudit = containsAny(folded,
                "kiem tra giao dien", "quet giao dien", "kiem tra nut", "bo cuc", "thanh cuon", "loi hien thi",
                "audit ui", "check ui", "kiem tra trang", "ra soat giao dien", "kiem tra chuc nang",
                "nhin man hinh", "xem man hinh");
        boolean wantsDarkMode = containsAny(folded, "che do toi", "dark mode", "nen toi", "bat dark");
        boolean wantsLightMode = containsAny(folded, "che do sang", "light mode", "nen sang", "bat light");
        boolean wantsScrollTop = containsAny(folded, "len dau trang", "cuon len", "keo len", "luot len", "scroll top");
        boolean wantsScrollBottom = containsAny(folded, "xuong cuoi trang", "cuon xuong", "keo xuong", "luot xuong", "scroll bottom");
        boolean wantsMemoryModal = containsAny(folded, "bo nho ca nhan", "personal memory", "mo bo nho");
        boolean wantsNewChat = containsAny(folded, "cuoc tro chuyen moi", "new chat", "chat moi");
        // Ordinary page inspection uses the current DOM snapshot. Request browser
        // capture only when the user explicitly asks to share or capture a screen.
        boolean wantsScreenVision = containsAny(folded, "chia se man hinh", "screen share", "chup man hinh");

        // 1. Optional Screen Vision guidance
        if (wantsScreenVision) {
            if (!isAdmin) {
                throw new AssistantFailure(403, "AUTH_FORBIDDEN", "Chia sẻ màn hình Skydive chỉ dành cho quản trị viên.");
            }
            steps.add(new SkydiveStep(
                    "s" + (stepCounter++),
                    "SCREEN_SHARE",
                    "Mở chế độ Chia sẻ màn hình (Screen Vision)",
                    "Xin quyền chia sẻ màn hình từ trình duyệt để AI quan sát trực tiếp và chụp khung hình phân tích.",
                    null, null, null, null, false));
            notes.add("Trình duyệt sẽ hiện hộp thoại cấp quyền chọn cửa sổ hoặc toàn màn hình; bạn có thể dừng bất cứ lúc nào bằng Esc × 2.");
        }

        // 2. Determine target route navigation if explicitly requested
        String targetRoute = detectTargetRoute(folded, isAdmin, isReviewer, isSubmitter, notes);
        String adminUserQuery = extractAdminUserQuery(rawInstruction, folded, isAdmin, notes);
        String adminRoleFilter = detectAdminUserRoleFilter(folded);
        String adminStatusFilter = detectAdminUserStatusFilter(folded);
        boolean isUserLookup = adminUserQuery != null
                || (isAdmin && containsAny(folded, "nguoi dung", "tai khoan", "thanh vien")
                    && !containsAny(folded, "tai lieu", "hoc lieu", "giao trinh")
                    && (adminRoleFilter != null || adminStatusFilter != null));
        if (isUserLookup && isAdmin && targetRoute == null) {
            targetRoute = "/admin/users";
        }
        String searchQuery = isUserLookup ? null : extractSearchQuery(rawInstruction, folded);
        String sortParam = isUserLookup ? null : detectSortParam(folded);

        // If user asks to search/sort documents in repository, route to /repository
        if (targetRoute == null && (searchQuery != null || sortParam != null)
                && !currentPath.startsWith("/repository") && !currentPath.startsWith("/documents")) {
            targetRoute = "/repository";
        }

        // Open a specific published document if requested
        if (targetRoute == null && containsAny(folded, "mo tai lieu", "xem tai lieu", "doc tai lieu", "mo giao trinh", "xem giao trinh")) {
            String docKeyword = extractOpenDocKeyword(rawInstruction, folded);
            if (docKeyword != null && !docKeyword.isBlank()) {
                Document matched = findTopPublishedDocument(docKeyword);
                if (matched != null) {
                    targetRoute = "/repository/" + matched.getId();
                    notes.add("Đã tìm thấy tài liệu phù hợp trong EduRepo: \"" + matched.getTitle() + "\" (#" + matched.getId() + ").");
                } else {
                    targetRoute = "/repository";
                    searchQuery = docKeyword;
                    notes.add("Chưa khớp trực tiếp 1 tài liệu duy nhất, sẽ mở Kho học liệu và tìm với từ khóa \"" + docKeyword + "\".");
                }
            }
        }

        if (targetRoute != null && !samePath(currentPath, targetRoute)) {
            if (searchQuery != null && "/repository".equals(targetRoute)) {
                steps.add(new SkydiveStep(
                        "s" + (stepCounter++),
                        "NAVIGATE",
                        "Mở Kho học liệu EduRepo",
                        "Chuyển đến trang /repository để thao tác tìm kiếm trực tiếp trên giao diện.",
                        null, null, "/repository", null, false));
            } else {
                steps.add(new SkydiveStep(
                        "s" + (stepCounter++),
                        "NAVIGATE",
                        "Điều hướng tới " + routeDisplayName(targetRoute),
                        "Chuyển trang an toàn trong nội bộ EduRepo tới " + targetRoute + ".",
                        null, null, targetRoute, null, false));
            }
        }

        String effectivePath = targetRoute != null ? targetRoute : currentPath;

        // 2b. Admin Users live search & role/status pill filters on /admin/users
        if ("/admin/users".equals(effectivePath) && isAdmin) {
            if (adminStatusFilter != null) {
                steps.add(new SkydiveStep(
                        "s" + (stepCounter++),
                        "CLICK",
                        "Lọc trạng thái người dùng: " + adminStatusDisplayName(adminStatusFilter),
                        "Nhấn thẻ lọc trạng thái tài khoản trên trang Quản lý người dùng.",
                        "button[data-au-status-filter='" + adminStatusFilter + "']",
                        null, null, null, false));
            }
            if (adminRoleFilter != null) {
                steps.add(new SkydiveStep(
                        "s" + (stepCounter++),
                        "CLICK",
                        "Lọc vai trò người dùng: " + adminRoleFilter,
                        "Nhấn bộ lọc vai trò " + adminRoleFilter + " trên trang Quản lý người dùng.",
                        "button[data-au-role-filter='" + adminRoleFilter + "']",
                        null, null, null, false));
            }
            if (adminUserQuery != null && !adminUserQuery.isBlank()) {
                steps.add(new SkydiveStep(
                        "s" + (stepCounter++),
                        "TYPE",
                        "Tìm người dùng \"" + adminUserQuery + "\"",
                        "Điền tên hoặc email vào ô tìm kiếm người dùng để lọc trực tiếp danh sách.",
                        "input[data-au-search]",
                        null, null, adminUserQuery, false));
            }
        }

        // 3. Repository / My Documents search + sort actions
        boolean isRepoListPath = "/repository".equals(effectivePath);
        if (searchQuery != null && (isRepoListPath || effectivePath.startsWith("/documents"))) {
            String inputSelector = effectivePath.startsWith("/documents")
                    ? "form[action*='/documents'] input[name='keyword'], input[name='keyword']"
                    : "#repository-keyword, form.hero-search input[name='keyword'], input[name='keyword']";
            steps.add(new SkydiveStep(
                    "s" + (stepCounter++),
                    "TYPE",
                    "Nhập từ khóa \"" + searchQuery + "\"",
                    "Điền từ khóa tìm kiếm trực tiếp vào ô tìm kiếm học liệu.",
                    inputSelector, null, null, searchQuery, false));
            if (sortParam != null && isRepoListPath) {
                // Set Form 1's hidden sort field instead of changing Form 3's auto-submitting #repository-sort
                steps.add(new SkydiveStep(
                        "s" + (stepCounter++),
                        "SET_HIDDEN",
                        "Áp dụng sắp xếp: " + sortDisplayName(sortParam),
                        "Gắn tiêu chí sắp xếp " + sortDisplayName(sortParam) + " cùng từ khóa tìm kiếm.",
                        "form.hero-search input[name='sort']", null, null, sortParam, false));
            }
            steps.add(new SkydiveStep(
                    "s" + (stepCounter++),
                    "SUBMIT_OR_CLICK",
                    "Thực hiện tìm kiếm học liệu",
                    "Nhấn nút tìm kiếm để tải danh sách tài liệu khớp bộ lọc.",
                    effectivePath.startsWith("/documents")
                            ? "form[action*='/documents'] button[type='submit'], button[type='submit']"
                            : "form.hero-search button[type='submit'], form[action*='/repository'] button[type='submit']",
                    null, null, null, false));
        } else if (sortParam != null && isRepoListPath) {
            steps.add(new SkydiveStep(
                    "s" + (stepCounter++),
                    "SELECT",
                    "Chọn sắp xếp: " + sortDisplayName(sortParam),
                    "Đổi thứ tự sắp xếp học liệu trên trang hiện tại.",
                    "#repository-sort, select[name='sort']", null, null, sortParam, false));
        }

        // 4. Open first document card on repository page if requested
        if (containsAny(folded, "tai lieu dau tien", "ket qua dau tien", "mo bai dau tien")) {
            steps.add(new SkydiveStep(
                    "s" + (stepCounter++),
                    "CLICK",
                    "Mở tài liệu đầu tiên trong danh sách",
                    "Di chuyển con trỏ tới thẻ tài liệu đầu tiên và mở trang xem chi tiết.",
                    "a.repository-card-cover, a.repository-shelf-cover, a.assistant-document-action[href^='/repository/']",
                    null, null, null, false));
        }

        // 5. Jump to PDF page if on document detail page (/repository/{id}) or opening one
        Matcher pageMatcher = PDF_PAGE_PATTERN.matcher(rawInstruction);
        boolean isDocDetailPath = effectivePath.matches("^/repository/\\d+$") || currentPath.matches("^/repository/\\d+$");
        if (pageMatcher.find() && isDocDetailPath) {
            String pageNum = pageMatcher.group(1);
            steps.add(new SkydiveStep(
                    "s" + (stepCounter++),
                    "JUMP_PDF_PAGE",
                    "Nhảy tới trang " + pageNum + " của tài liệu",
                    "Điều khiển trình đọc PDF chuyển thẳng tới trang " + pageNum + ".",
                    "iframe.document-reader-frame, #page-num-input",
                    null, null, pageNum, false));
        }

        // 6. Theme & workspace controls
        if (wantsDarkMode || wantsLightMode) {
            String themeValue = wantsDarkMode ? "dark" : "light";
            steps.add(new SkydiveStep(
                    "s" + (stepCounter++),
                    "SET_THEME",
                    wantsDarkMode ? "Bật giao diện tối (Dark Mode)" : "Chuyển giao diện sáng (Light Mode)",
                    "Cập nhật giao diện ngay lập tức cho toàn bộ trang EduRepo.",
                    null, null, null, themeValue, false));
        }
        if (wantsMemoryModal) {
            steps.add(new SkydiveStep(
                    "s" + (stepCounter++),
                    "CLICK",
                    "Mở hộp thoại Bộ nhớ cá nhân",
                    "Mở bảng quản lý thông tin ghi nhớ của EduRepo AI.",
                    "#open-personal-memory, [data-open-personal-memory]",
                    null, null, null, false));
        }
        if (wantsNewChat) {
            steps.add(new SkydiveStep(
                    "s" + (stepCounter++),
                    "CLICK",
                    "Bắt đầu cuộc trò chuyện mới",
                    "Nhấn nút tạo hội thoại mới trên thanh công cụ chatbot.",
                    "#new-session, [data-assistant-new-chat]",
                    null, null, null, false));
        }
        if (wantsScrollTop) {
            steps.add(new SkydiveStep(
                    "s" + (stepCounter++),
                    "SCROLL",
                    "Cuộn mượt lên đầu trang",
                    "Đưa khung nhìn về vị trí đầu trang hiện tại.",
                    null, null, null, "top", false));
        } else if (wantsScrollBottom) {
            steps.add(new SkydiveStep(
                    "s" + (stepCounter++),
                    "SCROLL",
                    "Cuộn mượt xuống cuối trang",
                    "Đưa khung nhìn xuống cuối nội dung hiện tại.",
                    null, null, null, "bottom", false));
        }

        // 7. Match a visible interactive element on the current page if no specific action was added yet
        if (steps.isEmpty() && !wantsAudit && page != null && page.targets() != null && !page.targets().isEmpty()) {
            ActionTarget matchedTarget = findBestVisibleTarget(folded, page.targets());
            if (matchedTarget != null) {
                boolean isDestructive = isPotentiallyDestructive(matchedTarget);
                String targetLabel = firstNonBlank(matchedTarget.text(), matchedTarget.ariaLabel(), matchedTarget.placeholder(), matchedTarget.tag());
                steps.add(new SkydiveStep(
                        "s" + (stepCounter++),
                        readOnlyRequested ? "HIGHLIGHT" : "CLICK",
                        (readOnlyRequested ? "Định vị & kiểm tra: " : "Nhấn vào ") + truncate(targetLabel, 60),
                        readOnlyRequested
                                ? "Chiếu sáng phần tử trên màn hình mà không kích hoạt thay đổi."
                                : "Di chuyển con trỏ Skydive tới phần tử khớp trên trang và thao tác.",
                        null,
                        matchedTarget.ref(),
                        null,
                        null,
                        isDestructive));
            }
        }

        // 8. UI / Layout / Accessibility / Button / Scrollbar Audit step
        if (wantsAudit || steps.isEmpty()) {
            steps.add(new SkydiveStep(
                    "s" + (stepCounter++),
                    "AUDIT_UI",
                    "Quét & kiểm tra trực quan giao diện trang " + routeDisplayName(effectivePath),
                    "Kiểm tra tràn ngang, nút bị ẩn/vô hiệu, thanh cuộn, ảnh lỗi, tương phản và bố cục đáp ứng — tuyệt đối không sửa mã nguồn.",
                    null, null, null, null, false));
            if (wantsAudit) {
                notes.add("Chế độ kiểm tra chỉ đọc: Skydive sẽ quét và báo cáo lỗi hiển thị thực tế ngay trên DOM, không chỉnh sửa dữ liệu hay mã nguồn.");
            }
        }

        // Enforce read-only guard: strip write actions if user explicitly requested read-only inspection
        if (readOnlyRequested) {
            List<SkydiveStep> safeSteps = new ArrayList<>();
            for (SkydiveStep step : steps) {
                if ("AUDIT_UI".equals(step.type()) || "NAVIGATE".equals(step.type())
                        || "HIGHLIGHT".equals(step.type()) || "SCROLL".equals(step.type())
                        || "SCREEN_SHARE".equals(step.type())) {
                    safeSteps.add(step);
                }
            }
            if (safeSteps.isEmpty()) {
                safeSteps.add(new SkydiveStep("s1", "AUDIT_UI",
                        "Kiểm tra giao diện trang hiện tại (chỉ đọc)",
                        "Quét bố cục, nút chức năng, thanh cuộn và lỗi hiển thị.",
                        null, null, null, null, false));
            }
            steps = safeSteps;
        }

        // Final URL safety validation on all steps
        List<SkydiveStep> validatedSteps = new ArrayList<>(steps.size());
        for (SkydiveStep step : steps) {
            if (step.url() != null && !isSafeRelativeUrl(step.url())) {
                throw new AssistantFailure(400, "SKYDIVE_UNSAFE_URL", "Đường dẫn điều hướng không nằm trong phạm vi an toàn của EduRepo.");
            }
            validatedSteps.add(step);
        }

        boolean hasInteractiveMutation = validatedSteps.stream().anyMatch(s ->
                "CLICK".equals(s.type()) || "TYPE".equals(s.type()) || "SELECT".equals(s.type())
                        || "SET_HIDDEN".equals(s.type()) || "SUBMIT_OR_CLICK".equals(s.type())
                        || "SET_THEME".equals(s.type()) || "JUMP_PDF_PAGE".equals(s.type()));
        boolean hasDestructiveStep = validatedSteps.stream().anyMatch(SkydiveStep::requiresConfirm);
        boolean requiresPermission = !isAdmin || hasDestructiveStep;
        String mode = readOnlyRequested || !hasInteractiveMutation ? "INSPECT" : "ACT";
        String summary = buildSummary(rawInstruction, validatedSteps, mode);

        return new PlanResponse(
                true,
                truncate(rawInstruction, 140),
                summary,
                mode,
                requiresPermission,
                List.copyOf(validatedSteps),
                List.copyOf(notes)
        );
    }

    private String detectTargetRoute(String folded, boolean isAdmin, boolean isReviewer, boolean isSubmitter, List<String> notes) {
        if (containsAny(folded, "hang cho duyet", "duyet tai lieu", "reviews/pending", "cho duyet")) {
            if (isReviewer) return "/reviews/pending";
            notes.add("Tài khoản hiện tại không có quyền duyệt tài liệu (/reviews/pending).");
            return null;
        }
        if (containsAny(folded, "bao cao tai lieu", "bao cao vi pham", "khieu nai tai lieu", "khieu nai", "moderation/reports")) {
            if (isReviewer) return "/moderation/reports";
            notes.add("Tài khoản hiện tại không có quyền xem báo cáo tài liệu (/moderation/reports).");
            return null;
        }
        if (containsAny(folded, "nhat ky kiem toan", "audit log", "audit-logs", "nhat ky he thong")) {
            if (isAdmin) return "/admin/audit-logs";
            notes.add("Trang Nhật ký hệ thống (/admin/audit-logs) chỉ dành cho quản trị viên.");
            return null;
        }
        if (containsAny(folded, "kiem duyet noi dung", "kiem duyet va spam", "kiem duyet spam", "chong spam", "tu khoa cam", "/admin/moderation")) {
            if (isAdmin) return "/admin/moderation";
            notes.add("Trang Kiểm duyệt nội dung (/admin/moderation) chỉ dành cho quản trị viên.");
            return null;
        }
        if (containsAny(folded, "quan ly nguoi dung", "danh sach nguoi dung", "tai khoan nguoi dung", "/admin/users")) {
            if (isAdmin) return "/admin/users";
            notes.add("Trang Quản lý người dùng (/admin/users) chỉ dành cho quản trị viên.");
            return null;
        }
        if (containsAny(folded, "yeu cau quyen nop", "duyet quyen nop", "quyen nop tai lieu", "submitter-requests", "/admin/submitter-requests")) {
            if (isAdmin) return "/admin/submitter-requests";
            notes.add("Trang Yêu cầu quyền nộp (/admin/submitter-requests) chỉ dành cho quản trị viên.");
            return null;
        }
        if (containsAny(folded, "quan ly danh muc", "danh muc tai lieu", "/admin/categories")) {
            if (isAdmin) return "/admin/categories";
            notes.add("Trang Quản lý danh mục (/admin/categories) chỉ dành cho quản trị viên.");
            return null;
        }
        if (containsAny(folded, "khoa va bo mon", "quan ly khoa", "khoa bo mon", "/admin/organization")) {
            if (isAdmin) return "/admin/organization";
            notes.add("Trang Quản lý Khoa & Bộ môn (/admin/organization) chỉ dành cho quản trị viên.");
            return null;
        }
        if (containsAny(folded, "anh bia tai lieu", "quan ly anh bia", "document-covers", "/admin/document-covers")) {
            if (isAdmin) return "/admin/document-covers";
            notes.add("Trang Quản lý ảnh bìa (/admin/document-covers) chỉ dành cho quản trị viên.");
            return null;
        }
        if (containsAny(folded, "thong bao he thong", "quan ly thong bao", "/admin/notifications")) {
            if (isAdmin) return "/admin/notifications";
            notes.add("Trang Thông báo hệ thống (/admin/notifications) chỉ dành cho quản trị viên.");
            return null;
        }
        if (containsAny(folded, "chi muc rag", "rag va ocr", "chi muc ai", "ai indexing", "ai-indexing", "quan tri embedding", "/admin/ai-indexing")) {
            if (isAdmin) return "/admin/ai-indexing";
            notes.add("Trang Chỉ mục RAG & Embedding (/admin/ai-indexing) chỉ dành cho quản trị viên.");
            return null;
        }
        if (containsAny(folded, "ai cache", "ai-cache", "bo nho dem ai", "/admin/ai-cache")) {
            if (isAdmin) return "/admin/ai-cache";
            notes.add("Trang Quản trị AI Cache (/admin/ai-cache) chỉ dành cho quản trị viên.");
            return null;
        }
        if (containsAny(folded, "da tac nhan", "agent collaboration", "agent-collaboration", "/admin/agent-collaboration")) {
            if (isAdmin) return "/admin/agent-collaboration";
            notes.add("Trang Phối hợp Đa tác nhân (/admin/agent-collaboration) chỉ dành cho quản trị viên.");
            return null;
        }
        if (containsAny(folded, "thong ke he thong", "trang quan tri", "bang dieu khien admin", "admin dashboard", "/admin/dashboard")) {
            if (isAdmin) return "/admin/dashboard";
            notes.add("Trang Thống kê quản trị (/admin/dashboard) chỉ dành cho quản trị viên.");
            return null;
        }
        if (containsAny(folded, "giao dien chatbot", "trang chatbot", "tro ly ai", "mo chatbot", "/assistant")) {
            return "/assistant";
        }
        if (containsAny(folded, "kho hoc lieu", "kho tai lieu", "kho cong khai", "/repository")) {
            return "/repository";
        }
        if (containsAny(folded, "tai len tai lieu", "dang tai lieu", "upload tai lieu", "/documents/upload")) {
            if (isSubmitter) return "/documents/upload";
            notes.add("Tài khoản hiện tại không có quyền tải lên tài liệu (/documents/upload).");
            return null;
        }
        if (containsAny(folded, "tai lieu cua toi", "/documents")) {
            if (isSubmitter) return "/documents";
            notes.add("Trang Tài liệu của tôi (/documents) chỉ dành cho người đóng góp hoặc quản trị viên.");
            return null;
        }
        if (containsAny(folded, "ho so ca nhan", "trang ho so", "trang ca nhan", "/profile")) {
            return "/profile";
        }
        if (containsAny(folded, "bang dieu khien", "dashboard", "/dashboard")) {
            return "/dashboard";
        }
        if (containsAny(folded, "thong bao", "/notifications")) {
            return "/notifications";
        }
        if (containsAny(folded, "thu vien cua toi", "da luu", "/library")) {
            return "/library";
        }
        if (containsAny(folded, "trang chu", "ve trang chu")) {
            return "/";
        }
        return null;
    }

    private String extractSearchQuery(String rawInstruction, String folded) {
        Matcher m = SEARCH_QUERY_PATTERN.matcher(rawInstruction);
        if (!m.find()) return null;
        String candidate = stripTrailingVietnameseClause(m.group(1).trim(),
                "va", "roi", "sau do", "sap xep", "loc", "kiem tra", "mo tai lieu",
                "co nhieu luot xem", "nhieu luot xem", "duoc xem nhieu", "nhieu nguoi xem", "luot xem",
                "co nhieu luot tai", "nhieu luot tai", "duoc tai nhieu", "luot tai",
                "co danh gia cao", "co danh gia trung binh", "co danh gia thap", "nhieu sao nhat",
                "danh gia cao", "danh gia trung binh", "danh gia thap", "moi nhat", "xem nhieu", "tai nhieu");
        candidate = candidate.replaceAll("[\"'“”]+$", "").trim();
        String cFolded = SearchTextNormalizer.fold(candidate);
        if (candidate.isEmpty()
                || List.of("co", "cua", "ve", "la", "cho", "nhat", "duoc", "cac", "nhung").contains(cFolded)
                || containsAny(cFolded,
                "giao dien", "nut chuc nang", "loi hien thi",
                "danh gia cao", "danh gia trung binh", "danh gia thap", "nhieu sao",
                "luot xem", "luot tai", "xem nhieu", "tai nhieu", "nhieu nguoi xem",
                "moi nhat", "pho bien", "top rated", "low rated", "medium rated")) {
            return null;
        }
        // Allow 1-char author/user identifiers like "A", "B" only when user explicitly searched by user/author
        if (candidate.length() < 2 && !containsAny(folded, "nguoi dung", "tac gia", "cua ")) {
            return null;
        }
        return candidate;
    }

    private String extractAdminUserQuery(String rawInstruction, String folded, boolean isAdmin, List<String> notes) {
        if (containsAny(folded, "tai lieu", "hoc lieu", "giao trinh", "bai giang")) return null;
        Matcher m = USER_SEARCH_PATTERN.matcher(rawInstruction);
        if (!m.find()) return null;
        if (!isAdmin) {
            notes.add("Tìm kiếm trong Quản lý người dùng (/admin/users) chỉ dành cho quản trị viên.");
            return null;
        }
        String candidate = stripTrailingVietnameseClause(m.group(1).trim(),
                "va", "roi", "sau do", "vai tro", "trang thai", "bi khoa", "dang hoat dong");
        candidate = candidate.replaceAll("[\"'“”]+$", "").trim();
        String cFolded = SearchTextNormalizer.fold(candidate);
        if (candidate.isEmpty() || containsAny(cFolded,
                "admin", "reviewer", "submitter", "user", "bi khoa", "da khoa", "dang hoat dong", "hoat dong", "tat ca")) {
            return null;
        }
        return candidate;
    }

    private String detectAdminUserRoleFilter(String folded) {
        if (!containsAny(folded, "nguoi dung", "tai khoan", "thanh vien", "vai tro")) return null;
        if (containsAny(folded, "reviewer", "nguoi duyet")) return "REVIEWER";
        if (containsAny(folded, "submitter", "nguoi nop")) return "SUBMITTER";
        if (containsAny(folded, "quan tri vien", "vai tro admin", "la admin")) return "ADMIN";
        return null;
    }

    private String detectAdminUserStatusFilter(String folded) {
        if (!containsAny(folded, "nguoi dung", "tai khoan", "thanh vien")) return null;
        if (containsAny(folded, "bi khoa", "da khoa", "locked")) return "locked";
        if (containsAny(folded, "dang hoat dong", "hoat dong")) return "active";
        return null;
    }

    private static String adminStatusDisplayName(String status) {
        return switch (status) {
            case "locked" -> "Đã khóa";
            case "active" -> "Đang hoạt động";
            case "staff" -> "Admin & Reviewer";
            default -> "Tất cả";
        };
    }

    private String extractOpenDocKeyword(String rawInstruction, String folded) {
        if (containsAny(folded, "dau tien")) return null;
        Matcher m = OPEN_DOC_PATTERN.matcher(rawInstruction);
        if (!m.find()) return null;
        String candidate = stripTrailingVietnameseClause(m.group(1).trim(),
                "va", "roi", "sau do", "trang", "page");
        return candidate.length() >= 2 ? candidate : null;
    }

    private static String stripTrailingVietnameseClause(String text, String... foldedStopMarkers) {
        if (text == null || text.isBlank()) return "";
        String[] words = text.split("\\s+");
        String[] foldedWords = new String[words.length];
        for (int i = 0; i < words.length; i++) {
            foldedWords[i] = SearchTextNormalizer.fold(words[i]);
        }
        for (int i = 0; i < words.length; i++) {
            for (String marker : foldedStopMarkers) {
                String[] parts = marker.split("\\s+");
                if (i + parts.length <= foldedWords.length) {
                    boolean match = true;
                    for (int j = 0; j < parts.length; j++) {
                        if (!foldedWords[i + j].equals(parts[j])) {
                            match = false;
                            break;
                        }
                    }
                    if (match) {
                        return String.join(" ", java.util.Arrays.copyOf(words, i)).trim();
                    }
                }
            }
        }
        return text.trim();
    }

    private Document findTopPublishedDocument(String keyword) {
        try {
            List<String> tokens = SearchTextNormalizer.tokenizeVietnameseLike(keyword, 4);
            if (tokens.isEmpty()) return null;
            if (tokens.size() >= 2) {
                var page = documentRepository.searchPublishedByTokens(
                        tokens.get(0),
                        tokens.get(1),
                        tokens.size() > 2 ? tokens.get(2) : null,
                        tokens.size() > 3 ? tokens.get(3) : null,
                        null, null, null, null, null, null, null,
                        PageRequest.of(0, 1));
                if (page != null && !page.isEmpty()) return page.getContent().getFirst();
            }
            String escaped = SearchTextNormalizer.escapeLikeVietnamese(keyword);
            var page = documentRepository.searchPublishedAdvanced(
                    escaped, null, null, null, null, null, PageRequest.of(0, 1));
            return (page != null && !page.isEmpty()) ? page.getContent().getFirst() : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    private String detectSortParam(String folded) {
        if (containsAny(folded, "danh gia thap", "sao thap", "it sao", "low rated", "thap nhat")) return "low-rated";
        if (containsAny(folded, "danh gia trung binh", "trung binh", "medium rated")) return "medium-rated";
        if (containsAny(folded, "danh gia cao", "top rated", "sao cao")) return "top-rated";
        if (containsAny(folded, "tai nhieu", "luot tai")) return "most-downloaded";
        if (containsAny(folded, "xem nhieu", "pho bien", "luot xem")) return "most-viewed";
        if (containsAny(folded, "moi nhat", "moi cong bo", "gan day", "latest", "newest")) return "newest";
        return null;
    }

    static String explicitClickLabel(String folded) {
        String command = folded.replaceFirst("^(?:(?:skydive(?: oi)?|ban hay|hay|vui long|giup (?:toi|minh)|please) )+", "");
        Matcher matcher = Pattern.compile("^(?:bam|nhan|an|nhap|kich|cham|click|clik|clich|kich chuot|nhap chuot)(?: |$)(.*)$").matcher(command);
        if (!matcher.matches()) return null;
        return matcher.group(1).replaceFirst("^(?:(?:chuot|vao|on|nut|button|muc|lien ket|tab) )+", "")
                .replaceFirst(" (?:giup (?:toi|minh)|cho (?:toi|minh)|nhe|nha|di|chi kiem tra|khong sua)$", "").strip();
    }

    static ActionTarget exactClickTarget(String label, List<ActionTarget> targets) {
        if (label.isBlank() || targets == null) return null;
        ActionTarget match = null;
        for (ActionTarget target : targets) {
            if (target == null || target.ref() == null || target.ref().isBlank() || target.tag() == null) continue;
            if (!List.of("button", "a", "input", "summary", "role-button", "role-tab", "role-link", "role-menuitem")
                    .contains(target.tag())) continue;
            if (!label.equals(SearchTextNormalizer.fold(target.text()))
                    && !label.equals(SearchTextNormalizer.fold(target.ariaLabel()))) continue;
            if (match != null) return null;
            match = target;
        }
        return match;
    }

    private ActionTarget findBestVisibleTarget(String foldedInstruction, List<ActionTarget> targets) {
        String label = foldedInstruction.replaceFirst("^(?:mo|chon|xem|open|select) ", "");
        return exactClickTarget(label, targets);
    }

    static boolean isPotentiallyDestructive(ActionTarget target) {
        String combined = SearchTextNormalizer.fold(
                firstNonBlank(target.text(), "") + " " + firstNonBlank(target.ariaLabel(), ""));
        return containsAny(combined, "xoa", "delete", "remove", "huy", "tu choi", "reject", "an tai lieu", "dang xuat", "logout");
    }

    private String buildSummary(String instruction, List<SkydiveStep> steps, String mode) {
        String modeLabel = "INSPECT".equals(mode) ? "chế độ kiểm tra an toàn (chỉ đọc)" : "chế độ thao tác trực tiếp trên EduRepo";
        return "Đã lập kế hoạch " + steps.size() + " bước ở " + modeLabel + " cho yêu cầu: \"" + truncate(instruction, 90) + "\".";
    }

    private static boolean hasRole(User user, RoleName role) {
        return user.getRoles() != null && user.getRoles().stream().anyMatch(r -> r.getName() == role);
    }

    static boolean isSafeRelativeUrl(String url) {
        if (url == null || url.isBlank()) return false;
        if (url.startsWith("//") || url.contains("..") || url.contains("://")) return false;
        return SAFE_RELATIVE_URL.matcher(url).matches();
    }

    private static String safePath(String path) {
        if (path == null || path.isBlank()) return "/";
        int q = path.indexOf('?');
        String clean = q >= 0 ? path.substring(0, q) : path;
        return isSafeRelativeUrl(clean) ? clean : "/";
    }

    private static boolean samePath(String a, String b) {
        String na = safePath(a).replaceAll("/+$", "");
        String nb = safePath(b).replaceAll("/+$", "");
        return na.equals(nb);
    }

    private static String routeDisplayName(String path) {
        if (path == null || "/".equals(path)) return "Trang chủ";
        if (path.startsWith("/assistant")) return "Chatbot EduRepo AI";
        if (path.matches("^/repository/\\d+$") || path.startsWith("/view/")) return "Trình xem tài liệu";
        if (path.startsWith("/repository")) return "Kho học liệu";
        if (path.startsWith("/documents/upload")) return "Trang tải lên tài liệu";
        if (path.startsWith("/documents")) return "Tài liệu của tôi";
        if (path.startsWith("/reviews/pending")) return "Hàng chờ duyệt";
        if (path.startsWith("/moderation/reports")) return "Báo cáo tài liệu";
        if (path.startsWith("/admin/dashboard")) return "Thống kê quản trị";
        if (path.startsWith("/admin/moderation")) return "Kiểm duyệt nội dung";
        if (path.startsWith("/admin/users")) return "Quản lý người dùng";
        if (path.startsWith("/admin/submitter-requests")) return "Yêu cầu quyền nộp";
        if (path.startsWith("/admin/categories")) return "Quản lý danh mục";
        if (path.startsWith("/admin/organization")) return "Khoa & Bộ môn";
        if (path.startsWith("/admin/document-covers")) return "Ảnh bìa tài liệu";
        if (path.startsWith("/admin/notifications")) return "Thông báo hệ thống";
        if (path.startsWith("/admin/ai-indexing")) return "Chỉ mục RAG & Embedding";
        if (path.startsWith("/admin/ai-cache")) return "Quản trị AI Cache";
        if (path.startsWith("/admin/agent-collaboration")) return "Phối hợp Đa tác nhân";
        if (path.startsWith("/admin/audit-logs")) return "Nhật ký hệ thống";
        if (path.startsWith("/profile")) return "Hồ sơ cá nhân";
        if (path.startsWith("/dashboard")) return "Bảng điều khiển";
        if (path.startsWith("/library")) return "Thư viện cá nhân";
        if (path.startsWith("/notifications")) return "Thông báo";
        return path;
    }

    private static String sortDisplayName(String sort) {
        return switch (sort) {
            case "top-rated" -> "Đánh giá cao nhất";
            case "medium-rated" -> "Đánh giá trung bình";
            case "low-rated" -> "Đánh giá thấp nhất";
            case "most-downloaded" -> "Tải nhiều nhất";
            case "most-viewed" -> "Xem nhiều nhất";
            default -> "Mới nhất";
        };
    }

    private static boolean containsAny(String haystack, String... needles) {
        if (haystack == null || haystack.isBlank()) return false;
        for (String needle : needles) {
            if (haystack.contains(needle)) return true;
        }
        return false;
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) return v.trim();
        }
        return "";
    }

    private static String truncate(String s, int max) {
        if (s == null) return "";
        String t = s.trim();
        return t.length() <= max ? t : t.substring(0, Math.max(0, max - 1)).trim() + "…";
    }

    public static String encodeQuery(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
    }
}
