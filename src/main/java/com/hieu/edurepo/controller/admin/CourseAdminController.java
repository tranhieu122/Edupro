package com.hieu.edurepo.controller.admin;

import com.hieu.edurepo.dto.CourseForm;
import com.hieu.edurepo.dto.CourseLessonForm;
import com.hieu.edurepo.dto.CourseModuleForm;
import com.hieu.edurepo.entity.Course;
import com.hieu.edurepo.entity.CourseModule;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.Department;
import com.hieu.edurepo.entity.Faculty;
import com.hieu.edurepo.enums.AuditAction;
import com.hieu.edurepo.enums.AuditResult;
import com.hieu.edurepo.enums.AuditTargetType;
import com.hieu.edurepo.enums.CourseLevel;
import com.hieu.edurepo.entity.CourseLesson;
import com.hieu.edurepo.enums.CourseStatus;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.LessonType;
import com.hieu.edurepo.repository.DepartmentRepository;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.FacultyRepository;
import com.hieu.edurepo.security.CustomUserPrincipal;
import com.hieu.edurepo.service.AuditLogService;
import com.hieu.edurepo.service.CategoryService;
import com.hieu.edurepo.service.CourseCurriculumService;
import com.hieu.edurepo.service.CourseService;
import com.hieu.edurepo.service.UserService;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.List;

/**
 * Bộ điều hướng quản trị Khóa học và Khung chương trình đào tạo (Course Admin
 * Controller).
 * <p>
 * Cung cấp đầy đủ các tác vụ quản lý vòng đời khóa học (Tạo mới, Chỉnh sửa,
 * Xuất bản, Lưu trữ, Xóa)
 * cùng với công cụ biên soạn cây khung chương trình học tập (Curriculum
 * Builder) gồm các Chương (Modules)
 * và Bài học (Lessons - Video, Lý thuyết, Bài tập đính kèm tài liệu học liệu từ
 * kho).
 * </p>
 */
@Controller
@RequestMapping("/admin/courses")
@PreAuthorize("hasRole('ADMIN')")
public class CourseAdminController {

    private final CourseService courseService;
    private final CourseCurriculumService curriculumService;
    private final CategoryService categoryService;
    private final DepartmentRepository departmentRepository;
    private final FacultyRepository facultyRepository;
    private final DocumentRepository documentRepository;
    private final UserService userService;
    private final AuditLogService auditLogs;

    /**
     * Khởi tạo bộ điều phối quản trị khóa học với các dịch vụ nghiệp vụ và kho lưu
     * trữ.
     *
     * @param courseService        dịch vụ quản trị thông tin khóa học
     * @param curriculumService    dịch vụ quản lý cây chương mục và bài giảng
     * @param categoryService      dịch vụ quản lý danh mục phân loại
     * @param departmentRepository kho dữ liệu bộ môn
     * @param facultyRepository    kho dữ liệu khoa viện
     * @param documentRepository   kho dữ liệu tài liệu học liệu
     * @param userService          dịch vụ quản trị người dùng
     * @param auditLogs            dịch vụ ghi nhận nhật ký kiểm toán hệ thống
     */
    public CourseAdminController(CourseService courseService,
            CourseCurriculumService curriculumService,
            CategoryService categoryService,
            DepartmentRepository departmentRepository,
            FacultyRepository facultyRepository,
            DocumentRepository documentRepository,
            UserService userService,
            AuditLogService auditLogs) {
        this.courseService = courseService;
        this.curriculumService = curriculumService;
        this.categoryService = categoryService;
        this.departmentRepository = departmentRepository;
        this.facultyRepository = facultyRepository;
        this.documentRepository = documentRepository;
        this.userService = userService;
        this.auditLogs = auditLogs;
    }

    /**
     * Hiển thị danh sách tất cả khóa học trong hệ thống có phân trang dành cho Quản
     * trị viên.
     *
     * @param page  chỉ số trang cần xem (mặc định trang 0)
     * @param size  số lượng khóa học trên mỗi trang (mặc định 15)
     * @param model đối tượng truyền dữ liệu sang giao diện
     * @return tên mẫu giao diện danh sách khóa học ("admin/courses/index")
     */
    @GetMapping
    public String list(@RequestParam(value = "page", defaultValue = "0") int page,
            @RequestParam(value = "size", defaultValue = "15") int size,
            Model model) {
        Page<Course> coursePage = courseService.getAllCoursesForAdmin(
                PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt")));

        model.addAttribute("courses", coursePage.getContent());
        model.addAttribute("page", coursePage);
        model.addAttribute("totalCourses", courseService.countTotalCourses());
        model.addAttribute("publishedCourses", courseService.countPublishedCourses());

        return "admin/courses/index";
    }

    /**
     * Mở biểu mẫu tạo mới một khóa học.
     *
     * @param model đối tượng nạp biểu mẫu và dữ liệu tham chiếu (Khoa, Bộ môn, Danh
     *              mục, Cấp độ)
     * @return tên mẫu giao diện biểu mẫu khóa học ("admin/courses/form")
     */
    @GetMapping("/new")
    public String createForm(Model model) {
        CourseForm form = new CourseForm();
        form.setStatus(CourseStatus.DRAFT);
        form.setLevel(CourseLevel.BEGINNER);
        form.setLanguage("Tiếng Việt");

        model.addAttribute("courseForm", form);
        populateFormReferenceData(model);
        return "admin/courses/form";
    }

    /**
     * Tiếp nhận và tạo mới một khóa học, sau đó chuyển hướng đến trang biên soạn
     * khung chương trình.
     *
     * @param form               dữ liệu khóa học từ biểu mẫu
     * @param bindingResult      kết quả xác thực tính hợp lệ dữ liệu
     * @param principal          thông tin người dùng quản trị hiện tại
     * @param model              đối tượng nạp lại dữ liệu nếu có lỗi
     * @param redirectAttributes truyền thông báo thành công
     * @return chuyển hướng sang trang thiết lập chương học hoặc render lại biểu mẫu
     *         nếu lỗi
     */
    @PostMapping("/new")
    public String createCourse(@Valid @ModelAttribute("courseForm") CourseForm form,
            BindingResult bindingResult,
            @AuthenticationPrincipal CustomUserPrincipal principal,
            Model model,
            RedirectAttributes redirectAttributes) {
        if (bindingResult.hasErrors()) {
            populateFormReferenceData(model);
            return "admin/courses/form";
        }

        Course course = courseService.createCourse(form, userService.findById(principal.getId()));

        auditLogs.record(AuditAction.COURSE_CREATED, AuditTargetType.COURSE, course.getId(), course.getTitle(),
                "Tạo mới khóa học: " + course.getTitle(), AuditResult.SUCCESS);

        redirectAttributes.addFlashAttribute("success",
                "Đã tạo khóa học thành công. Bạn có thể thêm chương và bài học ngay!");
        return "redirect:/admin/courses/" + course.getId() + "/curriculum";
    }

    /**
     * Mở biểu mẫu chỉnh sửa thông tin của khóa học đã tồn tại.
     *
     * @param id    mã định danh khóa học cần sửa
     * @param model đối tượng truyền dữ liệu khóa học và biểu mẫu sang giao diện
     * @return tên mẫu giao diện biểu mẫu khóa học ("admin/courses/form")
     */
    @GetMapping("/{id}/edit")
    public String editForm(@PathVariable Long id, Model model) {
        Course course = courseService.getById(id);
        CourseForm form = new CourseForm();
        form.setId(course.getId());
        form.setTitle(course.getTitle());
        form.setSlug(course.getSlug());
        form.setThumbnailUrl(course.getThumbnailUrl());
        form.setShortDescription(course.getShortDescription());
        form.setDescription(course.getDescription());
        form.setAuthorName(course.getAuthorName());
        form.setLanguage(course.getLanguage());
        form.setLevel(course.getLevel());
        form.setDurationHours(course.getDurationHours());
        form.setStatus(course.getStatus());
        form.setCategoryId(course.getCategory() != null ? course.getCategory().getId() : null);
        form.setDepartmentId(course.getDepartment() != null ? course.getDepartment().getId() : null);
        form.setFacultyId(course.getFaculty() != null ? course.getFaculty().getId() : null);
        form.setPrerequisites(course.getPrerequisites());
        form.setTargetAudience(course.getTargetAudience());
        form.setOverviewHighlights(course.getOverviewHighlights());

        // Fill multiline texts
        StringBuilder objSb = new StringBuilder();
        if (course.getLearningObjectives() != null) {
            course.getLearningObjectives().forEach(o -> objSb.append(o.getContent()).append("\n"));
        }
        form.setLearningObjectivesText(objSb.toString().trim());

        StringBuilder skillSb = new StringBuilder();
        if (course.getSkills() != null) {
            course.getSkills().forEach(s -> skillSb.append(s.getSkillName()).append(", "));
        }
        form.setSkillsText(skillSb.toString().replaceAll(", $", ""));

        StringBuilder toolSb = new StringBuilder();
        if (course.getTools() != null) {
            course.getTools().forEach(t -> toolSb.append(t.getToolName()).append(", "));
        }
        form.setToolsText(toolSb.toString().replaceAll(", $", ""));

        StringBuilder faqSb = new StringBuilder();
        if (course.getFaqs() != null) {
            course.getFaqs().forEach(f -> faqSb.append("Q: ").append(f.getQuestion()).append("\nA: ")
                    .append(f.getAnswer()).append("\n\n"));
        }
        form.setFaqsText(faqSb.toString().trim());

        model.addAttribute("courseForm", form);
        model.addAttribute("course", course);
        populateFormReferenceData(model);
        return "admin/courses/form";
    }

    /**
     * Cập nhật thông tin chi tiết của khóa học (nội dung, mục tiêu, kỹ năng, công
     * cụ, FAQ).
     *
     * @param id                 mã định danh khóa học
     * @param form               dữ liệu khóa học cập nhật từ biểu mẫu
     * @param bindingResult      kết quả xác thực dữ liệu
     * @param principal          thông tin người dùng quản trị hiện tại
     * @param model              đối tượng truyền dữ liệu khi có lỗi
     * @param redirectAttributes truyền thông báo thành công
     * @return chuyển hướng về danh sách khóa học hoặc render lại biểu mẫu nếu có
     *         lỗi
     */
    @PostMapping("/{id}/edit")
    public String updateCourse(@PathVariable Long id,
            @Valid @ModelAttribute("courseForm") CourseForm form,
            BindingResult bindingResult,
            @AuthenticationPrincipal CustomUserPrincipal principal,
            Model model,
            RedirectAttributes redirectAttributes) {
        if (bindingResult.hasErrors()) {
            Course course = courseService.getById(id);
            model.addAttribute("course", course);
            populateFormReferenceData(model);
            return "admin/courses/form";
        }

        Course course = courseService.updateCourse(id, form);

        auditLogs.record(AuditAction.COURSE_UPDATED, AuditTargetType.COURSE, course.getId(), course.getTitle(),
                "Cập nhật khóa học: " + course.getTitle(), AuditResult.SUCCESS);

        redirectAttributes.addFlashAttribute("success", "Đã cập nhật thông tin khóa học.");
        return "redirect:/admin/courses";
    }

    /**
     * Xuất bản khóa học công khai cho học viên và khách truy cập trên toàn hệ
     * thống.
     *
     * @param id                 mã định danh khóa học cần xuất bản
     * @param principal          thông tin quản trị viên thực hiện
     * @param redirectAttributes truyền thông báo kết quả
     * @return chuyển hướng về trang danh sách khóa học
     */
    @PostMapping("/{id}/publish")
    public String publishCourse(@PathVariable Long id,
            @AuthenticationPrincipal CustomUserPrincipal principal,
            RedirectAttributes redirectAttributes) {
        Course course = courseService.getById(id);
        courseService.publishCourse(id);

        auditLogs.record(AuditAction.COURSE_STATUS_CHANGED, AuditTargetType.COURSE, id, course.getTitle(),
                "Xuất bản khóa học: " + course.getTitle(), AuditResult.SUCCESS);

        redirectAttributes.addFlashAttribute("success", "Đã xuất bản khóa học công khai.");
        return "redirect:/admin/courses";
    }

    /**
     * Đưa khóa học vào kho lưu trữ (tạm ẩn khỏi giao diện công khai nhưng giữ
     * nguyên tiến độ học viên).
     *
     * @param id                 mã định danh khóa học
     * @param principal          thông tin quản trị viên thực hiện
     * @param redirectAttributes truyền thông báo kết quả
     * @return chuyển hướng về trang danh sách khóa học
     */
    @PostMapping("/{id}/archive")
    public String archiveCourse(@PathVariable Long id,
            @AuthenticationPrincipal CustomUserPrincipal principal,
            RedirectAttributes redirectAttributes) {
        Course course = courseService.getById(id);
        courseService.archiveCourse(id);

        auditLogs.record(AuditAction.COURSE_STATUS_CHANGED, AuditTargetType.COURSE, id, course.getTitle(),
                "Lưu trữ khóa học: " + course.getTitle(), AuditResult.SUCCESS);

        redirectAttributes.addFlashAttribute("success", "Đã chuyển khóa học vào kho lưu trữ.");
        return "redirect:/admin/courses";
    }

    /**
     * Xóa vĩnh viễn khóa học và toàn bộ chương, bài học, tiến độ liên quan.
     *
     * @param id                 mã định danh khóa học cần xóa
     * @param principal          thông tin quản trị viên thực hiện
     * @param redirectAttributes truyền thông báo kết quả
     * @return chuyển hướng về trang danh sách khóa học
     */
    @PostMapping("/{id}/delete")
    public String deleteCourse(@PathVariable Long id,
            @AuthenticationPrincipal CustomUserPrincipal principal,
            RedirectAttributes redirectAttributes) {
        Course course = courseService.getById(id);
        courseService.deleteCourse(id);

        auditLogs.record(AuditAction.COURSE_DELETED, AuditTargetType.COURSE, id, course.getTitle(),
                "Xóa khóa học: " + course.getTitle(), AuditResult.SUCCESS);

        redirectAttributes.addFlashAttribute("success", "Đã xóa khóa học thành công.");
        return "redirect:/admin/courses";
    }

    // =========================================================================
    // Curriculum Management (Modules & Lessons)
    // =========================================================================

    /**
     * Hiển thị giao diện biên soạn khung chương trình giảng dạy của khóa học
     * (Curriculum Builder).
     *
     * @param id    mã định danh khóa học
     * @param model đối tượng nạp danh sách module, bài học và danh sách tài liệu
     *              thư viện có thể liên kết
     * @return tên mẫu giao diện khung chương trình ("admin/courses/curriculum")
     */
    @GetMapping("/{id}/curriculum")
    public String curriculum(@PathVariable Long id, Model model) {
        Course course = courseService.getById(id);
        List<CourseModule> modules = curriculumService.getModulesByCourseId(id);

        // Fetch approved / published documents from repository to allow linking
        List<Document> documents = documentRepository.findByStatus(DocumentStatus.PUBLISHED);

        model.addAttribute("course", course);
        model.addAttribute("modules", modules);
        model.addAttribute("documents", documents);
        model.addAttribute("lessonTypes", LessonType.values());
        model.addAttribute("newModule", new CourseModuleForm());
        model.addAttribute("newLesson", new CourseLessonForm());

        return "admin/courses/curriculum";
    }

    /**
     * Thêm một chương học mới vào khung chương trình của khóa học.
     *
     * @param id                 mã định danh khóa học
     * @param form               biểu mẫu thông tin chương học
     * @param bindingResult      kết quả kiểm tra dữ liệu
     * @param redirectAttributes truyền thông báo kết quả
     * @return chuyển hướng về trang khung chương trình
     */
    /**
     * Thêm một chương học mới vào khung chương trình của khóa học.
     */
    @PostMapping("/{id}/modules/new")
    public String addModule(@PathVariable Long id,
            @Valid @ModelAttribute("newModule") CourseModuleForm form,
            BindingResult bindingResult,
            RedirectAttributes redirectAttributes) {
        if (bindingResult.hasErrors()) {
            redirectAttributes.addFlashAttribute("error", "Tên chương không được để trống.");
            return "redirect:/admin/courses/" + id + "/curriculum";
        }

        curriculumService.addModule(id, form);
        redirectAttributes.addFlashAttribute("success", "Đã thêm chương học mới.");
        return "redirect:/admin/courses/" + id + "/curriculum";
    }

    /**
     * Cập nhật thông tin chương học (tiêu đề, mô tả, thời lượng).
     */
    @PostMapping("/{id}/modules/{moduleId}/edit")
    public String updateModule(@PathVariable Long id,
            @PathVariable Long moduleId,
            @Valid @ModelAttribute("editModule") CourseModuleForm form,
            BindingResult bindingResult,
            RedirectAttributes redirectAttributes) {
        CourseModule module = curriculumService.getModuleById(moduleId);
        if (module.getCourse() == null || !module.getCourse().getId().equals(id)) {
            redirectAttributes.addFlashAttribute("error", "Chương học không thuộc khóa học này.");
            return "redirect:/admin/courses/" + id + "/curriculum";
        }
        if (bindingResult.hasErrors()) {
            redirectAttributes.addFlashAttribute("error", "Tên chương không được để trống.");
            return "redirect:/admin/courses/" + id + "/curriculum";
        }

        curriculumService.updateModule(moduleId, form);
        redirectAttributes.addFlashAttribute("success", "Đã cập nhật chương học thành công.");
        return "redirect:/admin/courses/" + id + "/curriculum";
    }

    /**
     * Xóa một chương học cùng toàn bộ bài học thuộc chương đó.
     */
    @PostMapping("/{id}/modules/{moduleId}/delete")
    public String deleteModule(@PathVariable Long id,
            @PathVariable Long moduleId,
            RedirectAttributes redirectAttributes) {
        CourseModule module = curriculumService.getModuleById(moduleId);
        if (module.getCourse() == null || !module.getCourse().getId().equals(id)) {
            redirectAttributes.addFlashAttribute("error", "Chương học không thuộc khóa học này.");
            return "redirect:/admin/courses/" + id + "/curriculum";
        }
        curriculumService.deleteModule(moduleId);
        redirectAttributes.addFlashAttribute("success", "Đã xóa chương học và tất cả bài học bên trong.");
        return "redirect:/admin/courses/" + id + "/curriculum";
    }

    /**
     * Đổi thứ tự hiển thị: chuyển chương học lên vị trí phía trước.
     */
    @PostMapping("/{id}/modules/{moduleId}/move-up")
    public String moveModuleUp(@PathVariable Long id, @PathVariable Long moduleId, RedirectAttributes redirectAttributes) {
        CourseModule module = curriculumService.getModuleById(moduleId);
        if (module.getCourse() == null || !module.getCourse().getId().equals(id)) {
            redirectAttributes.addFlashAttribute("error", "Chương học không thuộc khóa học này.");
            return "redirect:/admin/courses/" + id + "/curriculum";
        }
        curriculumService.moveModule(moduleId, true);
        return "redirect:/admin/courses/" + id + "/curriculum";
    }

    /**
     * Đổi thứ tự hiển thị: chuyển chương học xuống vị trí phía sau.
     */
    @PostMapping("/{id}/modules/{moduleId}/move-down")
    public String moveModuleDown(@PathVariable Long id, @PathVariable Long moduleId, RedirectAttributes redirectAttributes) {
        CourseModule module = curriculumService.getModuleById(moduleId);
        if (module.getCourse() == null || !module.getCourse().getId().equals(id)) {
            redirectAttributes.addFlashAttribute("error", "Chương học không thuộc khóa học này.");
            return "redirect:/admin/courses/" + id + "/curriculum";
        }
        curriculumService.moveModule(moduleId, false);
        return "redirect:/admin/courses/" + id + "/curriculum";
    }

    /**
     * Thêm bài học mới vào một chương học cụ thể (hỗ trợ Video, Học liệu đính kèm, Bài đọc, Quiz).
     */
    @PostMapping("/{id}/modules/{moduleId}/lessons/new")
    public String addLesson(@PathVariable Long id,
            @PathVariable Long moduleId,
            @Valid @ModelAttribute("newLesson") CourseLessonForm form,
            BindingResult bindingResult,
            RedirectAttributes redirectAttributes) {
        CourseModule module = curriculumService.getModuleById(moduleId);
        if (module.getCourse() == null || !module.getCourse().getId().equals(id)) {
            redirectAttributes.addFlashAttribute("error", "Chương học không thuộc khóa học này.");
            return "redirect:/admin/courses/" + id + "/curriculum";
        }
        if (bindingResult.hasErrors()) {
            redirectAttributes.addFlashAttribute("error", "Tên bài học không được để trống.");
            return "redirect:/admin/courses/" + id + "/curriculum";
        }

        String validationError = validateLessonForm(form);
        if (validationError != null) {
            redirectAttributes.addFlashAttribute("error", validationError);
            return "redirect:/admin/courses/" + id + "/curriculum";
        }

        curriculumService.addLesson(moduleId, form);
        redirectAttributes.addFlashAttribute("success", "Đã thêm bài học mới thành công.");
        return "redirect:/admin/courses/" + id + "/curriculum";
    }

    /**
     * Cập nhật thông tin và nội dung bài học.
     */
    @PostMapping("/{id}/lessons/{lessonId}/edit")
    public String updateLesson(@PathVariable Long id,
            @PathVariable Long lessonId,
            @Valid @ModelAttribute("editLesson") CourseLessonForm form,
            BindingResult bindingResult,
            RedirectAttributes redirectAttributes) {
        CourseLesson lesson = curriculumService.getLessonById(lessonId);
        if (lesson.getModule() == null || lesson.getModule().getCourse() == null
                || !lesson.getModule().getCourse().getId().equals(id)) {
            redirectAttributes.addFlashAttribute("error", "Bài học không thuộc khóa học này.");
            return "redirect:/admin/courses/" + id + "/curriculum";
        }
        if (bindingResult.hasErrors()) {
            redirectAttributes.addFlashAttribute("error", "Tên bài học không được để trống.");
            return "redirect:/admin/courses/" + id + "/curriculum";
        }

        String validationError = validateLessonForm(form);
        if (validationError != null) {
            redirectAttributes.addFlashAttribute("error", validationError);
            return "redirect:/admin/courses/" + id + "/curriculum";
        }

        curriculumService.updateLesson(lessonId, form);
        redirectAttributes.addFlashAttribute("success", "Đã cập nhật bài học thành công.");
        return "redirect:/admin/courses/" + id + "/curriculum";
    }

    /**
     * Xóa một bài học cụ thể khỏi chương học.
     */
    @PostMapping("/{id}/lessons/{lessonId}/delete")
    public String deleteLesson(@PathVariable Long id,
            @PathVariable Long lessonId,
            RedirectAttributes redirectAttributes) {
        CourseLesson lesson = curriculumService.getLessonById(lessonId);
        if (lesson.getModule() == null || lesson.getModule().getCourse() == null
                || !lesson.getModule().getCourse().getId().equals(id)) {
            redirectAttributes.addFlashAttribute("error", "Bài học không thuộc khóa học này.");
            return "redirect:/admin/courses/" + id + "/curriculum";
        }
        curriculumService.deleteLesson(lessonId);
        redirectAttributes.addFlashAttribute("success", "Đã xóa bài học.");
        return "redirect:/admin/courses/" + id + "/curriculum";
    }

    /**
     * Đổi thứ tự hiển thị bài học: đẩy bài học lên trên.
     */
    @PostMapping("/{id}/lessons/{lessonId}/move-up")
    public String moveLessonUp(@PathVariable Long id, @PathVariable Long lessonId, RedirectAttributes redirectAttributes) {
        CourseLesson lesson = curriculumService.getLessonById(lessonId);
        if (lesson.getModule() == null || lesson.getModule().getCourse() == null
                || !lesson.getModule().getCourse().getId().equals(id)) {
            redirectAttributes.addFlashAttribute("error", "Bài học không thuộc khóa học này.");
            return "redirect:/admin/courses/" + id + "/curriculum";
        }
        curriculumService.moveLesson(lessonId, true);
        return "redirect:/admin/courses/" + id + "/curriculum";
    }

    /**
     * Đổi thứ tự hiển thị bài học: đẩy bài học xuống dưới.
     */
    @PostMapping("/{id}/lessons/{lessonId}/move-down")
    public String moveLessonDown(@PathVariable Long id, @PathVariable Long lessonId, RedirectAttributes redirectAttributes) {
        CourseLesson lesson = curriculumService.getLessonById(lessonId);
        if (lesson.getModule() == null || lesson.getModule().getCourse() == null
                || !lesson.getModule().getCourse().getId().equals(id)) {
            redirectAttributes.addFlashAttribute("error", "Bài học không thuộc khóa học này.");
            return "redirect:/admin/courses/" + id + "/curriculum";
        }
        curriculumService.moveLesson(lessonId, false);
        return "redirect:/admin/courses/" + id + "/curriculum";
    }

    /**
     * Kiểm tra tính hợp lệ về mặt dữ liệu theo từng định dạng bài học chuyên biệt.
     */
    private String validateLessonForm(CourseLessonForm form) {
        if (form.getLessonType() == LessonType.DOCUMENT && form.getDocumentId() == null) {
            return "Bài học tài liệu yêu cầu chọn một tài liệu nội sinh từ thư viện EduRepo.";
        }
        if (form.getLessonType() == LessonType.VIDEO && (form.getVideoUrl() == null || form.getVideoUrl().isBlank())) {
            return "Bài học video yêu cầu nhập đường dẫn video (YouTube URL hoặc link MP4).";
        }
        if (form.getLessonType() == LessonType.READING && (form.getContent() == null || form.getContent().isBlank())) {
            return "Bài học đọc yêu cầu nhập nội dung bài giảng / hướng dẫn.";
        }
        return null;
    }

    /**
     * Nạp các danh mục tham chiếu phục vụ hiển thị biểu mẫu khóa học (Khoa viện, Bộ
     * môn, Cấp độ, Trạng thái).
     *
     * @param model đối tượng nạp thuộc tính tham chiếu
     */
    private void populateFormReferenceData(Model model) {
        model.addAttribute("categories", categoryService.findActive());
        model.addAttribute("departments",
                departmentRepository.findAll().stream().filter(Department::isActive).toList());
        model.addAttribute("faculties", facultyRepository.findAll().stream().filter(Faculty::isActive).toList());
        model.addAttribute("levels", CourseLevel.values());
        model.addAttribute("statuses", CourseStatus.values());
    }
}
