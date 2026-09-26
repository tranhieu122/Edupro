package com.hieu.edurepo.controller;

import com.hieu.edurepo.dto.CourseFilter;
import com.hieu.edurepo.dto.CourseProgressDto;
import com.hieu.edurepo.dto.CourseReviewForm;
import com.hieu.edurepo.dto.CourseReviewStatsDto;
import com.hieu.edurepo.entity.Course;
import com.hieu.edurepo.entity.CourseEnrollment;
import com.hieu.edurepo.entity.CourseModule;
import com.hieu.edurepo.entity.CourseReview;
import com.hieu.edurepo.entity.Department;
import com.hieu.edurepo.enums.AuditAction;
import com.hieu.edurepo.enums.AuditResult;
import com.hieu.edurepo.enums.AuditTargetType;
import com.hieu.edurepo.enums.CourseLevel;
import com.hieu.edurepo.repository.DepartmentRepository;
import com.hieu.edurepo.security.CustomUserPrincipal;
import com.hieu.edurepo.service.AuditLogService;
import com.hieu.edurepo.service.CategoryService;
import com.hieu.edurepo.service.CourseCurriculumService;
import com.hieu.edurepo.service.CourseEnrollmentService;
import com.hieu.edurepo.service.CourseProgressService;
import com.hieu.edurepo.service.CourseReviewService;
import com.hieu.edurepo.service.CourseService;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@Controller
public class CourseController {

    private final CourseService courseService;
    private final CourseCurriculumService curriculumService;
    private final CourseEnrollmentService enrollmentService;
    private final CourseProgressService progressService;
    private final CourseReviewService reviewService;
    private final CategoryService categoryService;
    private final DepartmentRepository departmentRepository;
    private final AuditLogService auditLogs;

    public CourseController(CourseService courseService,
                            CourseCurriculumService curriculumService,
                            CourseEnrollmentService enrollmentService,
                            CourseProgressService progressService,
                            CourseReviewService reviewService,
                            CategoryService categoryService,
                            DepartmentRepository departmentRepository,
                            AuditLogService auditLogs) {
        this.courseService = courseService;
        this.curriculumService = curriculumService;
        this.enrollmentService = enrollmentService;
        this.progressService = progressService;
        this.reviewService = reviewService;
        this.categoryService = categoryService;
        this.departmentRepository = departmentRepository;
        this.auditLogs = auditLogs;
    }

    @GetMapping("/courses")
    public String index(@ModelAttribute("filter") CourseFilter filter, Model model) {
        Page<Course> page = courseService.getPublishedCourses(filter);

        model.addAttribute("courses", page.getContent());
        model.addAttribute("page", page);
        model.addAttribute("categories", categoryService.findActive());
        model.addAttribute("departments", departmentRepository.findAll().stream().filter(Department::isActive).toList());
        model.addAttribute("levels", CourseLevel.values());
        model.addAttribute("languages", courseService.getAvailableLanguages());
        model.addAttribute("totalCourses", page.getTotalElements());

        return "courses/index";
    }

    @GetMapping("/courses/{slug}")
    public String detail(@PathVariable String slug,
                         @AuthenticationPrincipal CustomUserPrincipal principal,
                         Model model) {
        Course course = courseService.getBySlug(slug);
        Long userId = principal != null ? principal.getId() : null;

        boolean isEnrolled = userId != null && enrollmentService.isEnrolled(userId, course.getId());
        List<CourseModule> modules = curriculumService.getModulesByCourseId(course.getId());
        CourseReviewStatsDto reviewStats = reviewService.getReviewStats(course.getId());
        Page<CourseReview> reviewsPage = reviewService.getReviews(course.getId(),
                PageRequest.of(0, 10, Sort.by(Sort.Direction.DESC, "createdAt")));

        Optional<CourseReview> userReview = userId != null ? reviewService.getUserReview(userId, course.getId()) : Optional.empty();

        model.addAttribute("course", course);
        model.addAttribute("isEnrolled", isEnrolled);
        model.addAttribute("modules", modules);
        model.addAttribute("reviewStats", reviewStats);
        model.addAttribute("reviews", reviewsPage.getContent());
        model.addAttribute("reviewsPage", reviewsPage);
        model.addAttribute("userReview", userReview.orElse(null));
        model.addAttribute("reviewForm", new CourseReviewForm());

        return "courses/detail";
    }

    @PostMapping("/courses/{id}/enroll")
    public String enroll(@PathVariable Long id,
                         @AuthenticationPrincipal CustomUserPrincipal principal,
                         RedirectAttributes redirectAttributes) {
        if (principal == null) {
            return "redirect:/login";
        }

        Course course = courseService.getById(id);
        enrollmentService.enroll(principal.getId(), course.getId());

        auditLogs.record(AuditAction.COURSE_ENROLLED, AuditTargetType.COURSE, course.getId(), course.getTitle(),
                "Học viên ghi danh khóa học: " + course.getTitle(), AuditResult.SUCCESS);

        redirectAttributes.addFlashAttribute("success", "Chúc mừng! Bạn đã đăng ký khóa học thành công.");
        return "redirect:/courses/" + course.getId() + "/learn";
    }

    @PostMapping("/courses/{id}/reviews")
    public String submitReview(@PathVariable Long id,
                               @Valid @ModelAttribute("reviewForm") CourseReviewForm form,
                               BindingResult bindingResult,
                               @AuthenticationPrincipal CustomUserPrincipal principal,
                               RedirectAttributes redirectAttributes) {
        if (principal == null) return "redirect:/login";

        Course course = courseService.getById(id);
        if (bindingResult.hasErrors()) {
            redirectAttributes.addFlashAttribute("error", "Đánh giá không hợp lệ. Vui lòng chọn số sao từ 1 đến 5.");
            return "redirect:/courses/" + course.getSlug() + "#reviews";
        }

        try {
            reviewService.addOrUpdateReview(principal.getId(), id, form);
            auditLogs.record(AuditAction.COURSE_REVIEWED, AuditTargetType.COURSE, id, course.getTitle(),
                    "Đánh giá khóa học " + form.getRating() + " sao: " + course.getTitle(), AuditResult.SUCCESS);
            redirectAttributes.addFlashAttribute("success", "Cảm ơn bạn đã gửi đánh giá cho khóa học!");
        } catch (IllegalStateException e) {
            redirectAttributes.addFlashAttribute("error", e.getMessage());
        }

        return "redirect:/courses/" + course.getSlug() + "#reviews";
    }

    @PostMapping("/courses/{id}/reviews/delete")
    public String deleteMyReview(@PathVariable Long id,
                                 @AuthenticationPrincipal CustomUserPrincipal principal,
                                 RedirectAttributes redirectAttributes) {
        if (principal == null) return "redirect:/login";
        Course course = courseService.getById(id);
        reviewService.deleteReview(principal.getId(), id);
        redirectAttributes.addFlashAttribute("success", "Đã xóa đánh giá của bạn.");
        return "redirect:/courses/" + course.getSlug() + "#reviews";
    }

    @GetMapping("/my-courses")
    public String myCourses(@AuthenticationPrincipal CustomUserPrincipal principal, Model model) {
        if (principal == null) return "redirect:/login";

        List<CourseEnrollment> enrollments = enrollmentService.getUserEnrollments(principal.getId());
        List<CourseProgressDto> courseProgressList = new ArrayList<>();

        for (CourseEnrollment e : enrollments) {
            CourseProgressDto prog = progressService.getCourseProgress(principal.getId(), e.getCourse().getId(), null);
            courseProgressList.add(prog);
        }

        model.addAttribute("enrollments", enrollments);
        model.addAttribute("courseProgressList", courseProgressList);

        return "courses/my-courses";
    }
}
