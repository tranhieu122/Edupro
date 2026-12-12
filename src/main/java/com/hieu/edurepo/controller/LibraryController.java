package com.hieu.edurepo.controller;

import com.hieu.edurepo.dto.CollectionForm;
import com.hieu.edurepo.dto.LibraryCategorySlice;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.security.CustomUserPrincipal;
import com.hieu.edurepo.service.LibraryService;
import com.hieu.edurepo.service.UserService;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * Bộ điều hướng Thư viện học tập cá nhân của sinh viên (Library Controller).
 * Quản lý danh sách tài liệu yêu thích (Bookmark) và các bộ sưu tập tài liệu theo chuyên đề.
 */
@Controller
@RequestMapping("/library")
public class LibraryController {
    private final LibraryService libraryService;
    private final UserService userService;
    private final com.hieu.edurepo.service.DocumentService documentService;
    private final com.hieu.edurepo.service.AuditLogService auditLogs;
    private final com.hieu.edurepo.service.UserActivityService userActivityService;
    private com.hieu.edurepo.assistant.service.SavedAnswerService savedAnswerService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setSavedAnswerService(com.hieu.edurepo.assistant.service.SavedAnswerService savedAnswerService) {
        this.savedAnswerService = savedAnswerService;
    }

    /**
     * Khởi tạo LibraryController với các dịch vụ thư viện, tài khoản, tài liệu, kiểm toán và lịch sử hoạt động.
     *
     * @param libraryService Dịch vụ thư viện và bộ sưu tập cá nhân
     * @param userService Dịch vụ tài khoản người dùng
     * @param documentService Dịch vụ tài liệu
     * @param auditLogs Dịch vụ ghi log kiểm toán
     * @param userActivityService Dịch vụ theo dõi lịch sử hoạt động
     */
    public LibraryController(LibraryService libraryService, UserService userService,
                             com.hieu.edurepo.service.DocumentService documentService,
                             com.hieu.edurepo.service.AuditLogService auditLogs,
                             com.hieu.edurepo.service.UserActivityService userActivityService) {
        this.libraryService = libraryService;
        this.userService = userService;
        this.documentService = documentService;
        this.auditLogs = auditLogs;
        this.userActivityService = userActivityService;
    }

    /**
     * Hiển thị danh sách các tài liệu người dùng đã xem gần đây.
     *
     * @param principal Thông tin tài khoản người dùng đăng nhập hiện tại
     * @param model Đối tượng chứa danh sách tài liệu truyền sang view
     * @return Tên view hiển thị hoạt động người dùng (library/activity)
     */
    @GetMapping("/recently-viewed")
    public String recentlyViewed(@AuthenticationPrincipal CustomUserPrincipal principal, Model model) {
        var items = userActivityService.recentlyViewed(requirePrincipal(principal).getId());
        model.addAttribute("items", items);
        addCategoryChart(model, items, item -> item.getDocument());
        model.addAttribute("activityType", "views");
        return "library/activity";
    }

    /**
     * Hiển thị lịch sử các tài liệu mà người dùng đã tải về máy.
     *
     * @param principal Thông tin tài khoản người dùng đăng nhập
     * @param model Đối tượng chứa dữ liệu truyền sang giao diện
     * @return Tên view hiển thị lịch sử tải xuống (library/activity)
     */
    @GetMapping("/download-history")
    public String downloadHistory(@AuthenticationPrincipal CustomUserPrincipal principal, Model model) {
        var items = userActivityService.downloadHistory(requirePrincipal(principal).getId());
        model.addAttribute("items", items);
        addCategoryChart(model, items, item -> item.getDocument());
        model.addAttribute("activityType", "downloads");
        return "library/activity";
    }

    /**
     * Hiển thị danh sách toàn bộ các đánh giá và nhận xét mà người dùng đã đóng góp.
     *
     * @param principal Thông tin tài khoản người dùng đăng nhập
     * @param model Đối tượng chứa danh sách đánh giá
     * @return Tên view hiển thị nhận xét cá nhân (library/my-reviews)
     */
    @GetMapping("/my-reviews")
    public String myReviews(@AuthenticationPrincipal CustomUserPrincipal principal, Model model) {
        model.addAttribute("reviews", userActivityService.reviews(requirePrincipal(principal).getId()));
        return "library/my-reviews";
    }

    /**
     * Hiển thị không gian Thư viện học tập cá nhân (tài liệu đã lưu và các bộ sưu tập).
     *
     * @param principal Thông tin tài khoản người dùng
     * @param model Đối tượng chứa danh sách bookmark và bộ sưu tập
     * @return Tên view thư viện cá nhân (library/index)
     */
    @GetMapping
    public String library(@AuthenticationPrincipal CustomUserPrincipal principal, Model model) {
        Long userId = requirePrincipal(principal).getId();
        addLibraryModel(model, userId);
        model.addAttribute("savedAnswers", savedAnswerService != null ? savedAnswerService.list(userId, "") : List.of());
        if (!model.containsAttribute("collectionForm")) model.addAttribute("collectionForm", new CollectionForm());
        return "library/index";
    }

    /**
     * Chuyển đổi trạng thái lưu/bỏ lưu tài liệu vào danh sách Bookmark cá nhân.
     *
     * @param documentId ID của tài liệu cần đánh dấu
     * @param principal Thông tin tài khoản người dùng
     * @param redirectAttributes Flash attribute thông báo
     * @return Chuyển hướng về trang chi tiết tài liệu (/repository/{documentId})
     */
    @PostMapping("/bookmarks/{documentId}")
    public String toggleBookmark(@PathVariable Long documentId,
                                 @AuthenticationPrincipal CustomUserPrincipal principal,
                                 RedirectAttributes redirectAttributes) {
        var user = userService.findById(requirePrincipal(principal).getId());
        boolean saved = libraryService.toggleBookmark(user, documentId);
        var document = documentService.findById(documentId);
        auditLogs.record(saved ? com.hieu.edurepo.enums.AuditAction.BOOKMARK_SAVED
                        : com.hieu.edurepo.enums.AuditAction.BOOKMARK_REMOVED,
                com.hieu.edurepo.enums.AuditTargetType.BOOKMARK, documentId, document.getTitle(),
                (saved ? "Lưu bookmark tài liệu: " : "Bỏ bookmark tài liệu: ") + document.getTitle(),
                com.hieu.edurepo.enums.AuditResult.SUCCESS);
        redirectAttributes.addFlashAttribute("success", saved
                ? "Đã lưu tài liệu vào thư viện" : "Đã bỏ tài liệu khỏi thư viện");
        return "redirect:/repository/" + documentId;
    }

    /**
     * Tạo mới một bộ sưu tập tài liệu theo chủ đề học tập cá nhân.
     *
     * @param form Biểu mẫu thông tin bộ sưu tập (tên, mô tả)
     * @param bindingResult Kết quả kiểm tra dữ liệu
     * @param principal Thông tin tài khoản người dùng
     * @param model Đối tượng truyền dữ liệu sang view nếu có lỗi
     * @param redirectAttributes Flash attribute thông báo thành công
     * @return Chuyển hướng về thư viện (/library) hoặc nạp lại khi lỗi
     */
    @PostMapping("/collections")
    public String createCollection(@Valid @ModelAttribute("collectionForm") CollectionForm form,
                                   BindingResult bindingResult,
                                   @AuthenticationPrincipal CustomUserPrincipal principal,
                                   Model model, RedirectAttributes redirectAttributes) {
        Long userId = requirePrincipal(principal).getId();
        if (bindingResult.hasErrors()) {
            addLibraryModel(model, userId);
            return "library/index";
        }
        try { libraryService.createCollection(userService.findById(userId), form.getName(), form.getDescription()); }
        catch (com.hieu.edurepo.exception.InvalidStatusException exception) {
            bindingResult.rejectValue("name", "invalid", exception.getMessage());
            addLibraryModel(model, userId);
            return "library/index";
        }
        redirectAttributes.addFlashAttribute("success", "Đã tạo bộ sưu tập");
        return "redirect:/library";
    }

    /**
     * Hiển thị chi tiết các tài liệu bên trong một bộ sưu tập cá nhân (bảo vệ chống IDOR).
     *
     * @param collectionId ID của bộ sưu tập
     * @param principal Thông tin tài khoản chủ sở hữu
     * @param model Đối tượng chứa thông tin bộ sưu tập và danh sách tài liệu con
     * @return Tên view chi tiết bộ sưu tập (library/detail)
     */
    @GetMapping("/collections/{collectionId}")
    public String collection(@PathVariable Long collectionId,
                             @AuthenticationPrincipal CustomUserPrincipal principal,
                             Model model) {
        Long userId = requirePrincipal(principal).getId();
        var collection = libraryService.findOwnedCollection(collectionId, userId);
        model.addAttribute("collection", collection);
        if (!model.containsAttribute("collectionForm")) {
            CollectionForm form = new CollectionForm();
            form.setName(collection.getName());
            form.setDescription(collection.getDescription());
            model.addAttribute("collectionForm", form);
        }
        model.addAttribute("items", libraryService.collectionItems(collectionId, userId));
        return "library/detail";
    }

    /**
     * Cập nhật thông tin tên và mô tả của bộ sưu tập tài liệu.
     *
     * @param collectionId ID bộ sưu tập
     * @param form Biểu mẫu chứa tên và mô tả mới
     * @param result Kết quả kiểm tra dữ liệu
     * @param principal Thông tin tài khoản chủ sở hữu
     * @param model Đối tượng view nếu có lỗi
     * @param redirectAttributes Flash attribute thông báo
     * @return Chuyển hướng về trang chi tiết bộ sưu tập
     */
    @PostMapping("/collections/{collectionId}")
    public String updateCollection(@PathVariable Long collectionId,
                                   @Valid @ModelAttribute("collectionForm") CollectionForm form,
                                   BindingResult result, @AuthenticationPrincipal CustomUserPrincipal principal,
                                   Model model, RedirectAttributes redirectAttributes) {
        Long ownerId = requirePrincipal(principal).getId();
        libraryService.findOwnedCollection(collectionId, ownerId);
        if (result.hasErrors()) return collection(collectionId, principal, model);
        try { libraryService.updateCollection(collectionId, ownerId, form.getName(), form.getDescription()); }
        catch (com.hieu.edurepo.exception.InvalidStatusException exception) {
            result.rejectValue("name", "invalid", exception.getMessage());
            return collection(collectionId, principal, model);
        }
        redirectAttributes.addFlashAttribute("success", "Đã cập nhật bộ sưu tập");
        return "redirect:/library/collections/" + collectionId;
    }

    /**
     * Thêm một tài liệu vào bộ sưu tập cá nhân đã chỉ định.
     *
     * @param collectionId ID bộ sưu tập
     * @param documentId ID tài liệu cần thêm
     * @param principal Thông tin tài khoản người dùng
     * @param redirectAttributes Flash attribute thông báo
     * @return Chuyển hướng về trang chi tiết tài liệu
     */
    @PostMapping("/collections/{collectionId}/items/{documentId}")
    public String addToCollection(@PathVariable Long collectionId, @PathVariable Long documentId,
                                  @AuthenticationPrincipal CustomUserPrincipal principal,
                                  RedirectAttributes redirectAttributes) {
        libraryService.addToCollection(collectionId, documentId, requirePrincipal(principal).getId());
        redirectAttributes.addFlashAttribute("success", "Đã thêm tài liệu vào bộ sưu tập");
        return "redirect:/repository/" + documentId;
    }

    /**
     * Xóa một tài liệu ra khỏi bộ sưu tập cá nhân.
     *
     * @param collectionId ID bộ sưu tập
     * @param documentId ID tài liệu cần gỡ bỏ
     * @param principal Thông tin tài khoản người dùng
     * @param redirectAttributes Flash attribute thông báo
     * @return Chuyển hướng về trang chi tiết bộ sưu tập
     */
    @PostMapping("/collections/{collectionId}/items/{documentId}/remove")
    public String removeFromCollection(@PathVariable Long collectionId, @PathVariable Long documentId,
                                       @AuthenticationPrincipal CustomUserPrincipal principal,
                                       RedirectAttributes redirectAttributes) {
        libraryService.removeFromCollection(collectionId, documentId, requirePrincipal(principal).getId());
        redirectAttributes.addFlashAttribute("success", "Đã xóa tài liệu khỏi bộ sưu tập");
        return "redirect:/library/collections/" + collectionId;
    }

    /**
     * Xóa hoàn toàn một bộ sưu tập tài liệu cá nhân.
     *
     * @param collectionId ID bộ sưu tập cần xóa
     * @param principal Thông tin tài khoản người dùng
     * @param redirectAttributes Flash attribute thông báo
     * @return Chuyển hướng về trang thư viện chính (/library)
     */
    @PostMapping("/collections/{collectionId}/delete")
    public String deleteCollection(@PathVariable Long collectionId,
                                   @AuthenticationPrincipal CustomUserPrincipal principal,
                                   RedirectAttributes redirectAttributes) {
        libraryService.deleteCollection(collectionId, requirePrincipal(principal).getId());
        redirectAttributes.addFlashAttribute("success", "Đã xóa bộ sưu tập");
        return "redirect:/library";
    }

    private void addLibraryModel(Model model, Long userId) {
        var collections = libraryService.collections(userId);
        Map<Long, Long> collectionSizes = new LinkedHashMap<>();
        var sizesByCollection = collections.isEmpty() ? Map.<Long, Long>of() : libraryService.collectionSizes(userId);
        collections.forEach(collection -> collectionSizes.put(collection.getId(),
                sizesByCollection.getOrDefault(collection.getId(), 0L)));
        var bookmarks = libraryService.bookmarks(userId);
        model.addAttribute("bookmarks", bookmarks);
        addCategoryChart(model, bookmarks, item -> item.getDocument());
        model.addAttribute("collections", collections);
        model.addAttribute("collectionSizes", collectionSizes);
    }

    private <T> void addCategoryChart(Model model, List<T> items, Function<T, Document> documentOf) {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (T item : items) {
            Document document = documentOf.apply(item);
            String category = document.getCategory() == null ? "Chưa phân loại" : document.getCategory().getName();
            counts.merge(category, 1L, Long::sum);
        }
        var sorted = counts.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
                .toList();
        String[] colors = {"#3158c9", "#0d9488", "#f59e0b", "#8b5cf6", "#e46b70", "#64748b"};
        List<LibraryCategorySlice> slices = new java.util.ArrayList<>();
        double offset = 0;
        for (int index = 0; index < Math.min(5, sorted.size()); index++) {
            var entry = sorted.get(index);
            double share = entry.getValue() * 100.0 / items.size();
            slices.add(new LibraryCategorySlice(entry.getKey(), entry.getValue(), share, offset, colors[index]));
            offset += share;
        }
        if (sorted.size() > 5) {
            long otherCount = sorted.subList(5, sorted.size()).stream().mapToLong(Map.Entry::getValue).sum();
            slices.add(new LibraryCategorySlice("Danh mục khác", otherCount,
                    otherCount * 100.0 / items.size(), offset, colors[5]));
        }
        model.addAttribute("categorySlices", slices);
        model.addAttribute("categoryChartTotal", items.size());
    }

    private CustomUserPrincipal requirePrincipal(CustomUserPrincipal principal) {
        return Objects.requireNonNull(principal, "Bạn cần đăng nhập để sử dụng thư viện cá nhân");
    }
}
