package com.hieu.edurepo.controller.admin;

import com.hieu.edurepo.dto.CourseForm;
import com.hieu.edurepo.dto.CourseLessonForm;
import com.hieu.edurepo.dto.CourseModuleForm;
import com.hieu.edurepo.entity.Course;
import com.hieu.edurepo.entity.CourseLesson;
import com.hieu.edurepo.entity.CourseModule;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.Department;
import com.hieu.edurepo.entity.Faculty;
import com.hieu.edurepo.enums.AuditAction;
import com.hieu.edurepo.enums.AuditResult;
import com.hieu.edurepo.enums.AuditTargetType;
import com.hieu.edurepo.enums.CourseLevel;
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

        redirectAttributes.addFlashAttribute("success", "Đã tạo khóa học thành công. Bạn có thể thêm chương và bài học ngay!");
        return "redirect:/admin/courses/" + course.getId() + "/curriculum";
    }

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
            course.getFaqs().forEach(f -> faqSb.append("Q: ").append(f.getQuestion()).append("\nA: ").append(f.getAnswer()).append("\n\n"));
        }
        form.setFaqsText(faqSb.toString().trim());

        model.addAttribute("courseForm", form);
        model.addAttribute("course", course);
        populateFormReferenceData(model);
        return "admin/courses/form";
    }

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

    @PostMapping("/{id}/modules/{moduleId}/delete")
    public String deleteModule(@PathVariable Long id,
                               @PathVariable Long moduleId,
                               RedirectAttributes redirectAttributes) {
        curriculumService.deleteModule(moduleId);
        redirectAttributes.addFlashAttribute("success", "Đã xóa chương học và tất cả bài học bên trong.");
        return "redirect:/admin/courses/" + id + "/curriculum";
    }

    @PostMapping("/{id}/modules/{moduleId}/move-up")
    public String moveModuleUp(@PathVariable Long id, @PathVariable Long moduleId) {
        curriculumService.moveModule(moduleId, true);
        return "redirect:/admin/courses/" + id + "/curriculum";
    }

    @PostMapping("/{id}/modules/{moduleId}/move-down")
    public String moveModuleDown(@PathVariable Long id, @PathVariable Long moduleId) {
        curriculumService.moveModule(moduleId, false);
        return "redirect:/admin/courses/" + id + "/curriculum";
    }

    @PostMapping("/{id}/modules/{moduleId}/lessons/new")
    public String addLesson(@PathVariable Long id,
                            @PathVariable Long moduleId,
                            @Valid @ModelAttribute("newLesson") CourseLessonForm form,
                            BindingResult bindingResult,
                            RedirectAttributes redirectAttributes) {
        if (bindingResult.hasErrors()) {
            redirectAttributes.addFlashAttribute("error", "Tên bài học và loại bài học không được để trống.");
            return "redirect:/admin/courses/" + id + "/curriculum";
        }

        curriculumService.addLesson(moduleId, form);
        redirectAttributes.addFlashAttribute("success", "Đã thêm bài học mới.");
        return "redirect:/admin/courses/" + id + "/curriculum";
    }

    @PostMapping("/{id}/lessons/{lessonId}/delete")
    public String deleteLesson(@PathVariable Long id,
                               @PathVariable Long lessonId,
                               RedirectAttributes redirectAttributes) {
        curriculumService.deleteLesson(lessonId);
        redirectAttributes.addFlashAttribute("success", "Đã xóa bài học.");
        return "redirect:/admin/courses/" + id + "/curriculum";
    }

    @PostMapping("/{id}/lessons/{lessonId}/move-up")
    public String moveLessonUp(@PathVariable Long id, @PathVariable Long lessonId) {
        curriculumService.moveLesson(lessonId, true);
        return "redirect:/admin/courses/" + id + "/curriculum";
    }

    @PostMapping("/{id}/lessons/{lessonId}/move-down")
    public String moveLessonDown(@PathVariable Long id, @PathVariable Long lessonId) {
        curriculumService.moveLesson(lessonId, false);
        return "redirect:/admin/courses/" + id + "/curriculum";
    }

    private void populateFormReferenceData(Model model) {
        model.addAttribute("categories", categoryService.findActive());
        model.addAttribute("departments", departmentRepository.findAll().stream().filter(Department::isActive).toList());
        model.addAttribute("faculties", facultyRepository.findAll().stream().filter(Faculty::isActive).toList());
        model.addAttribute("levels", CourseLevel.values());
        model.addAttribute("statuses", CourseStatus.values());
    }
}
