package com.hieu.edurepo.controller;

import com.hieu.edurepo.dto.CourseProgressDto;
import com.hieu.edurepo.entity.Course;
import com.hieu.edurepo.entity.CourseLesson;
import com.hieu.edurepo.entity.CourseModule;
import com.hieu.edurepo.enums.AuditAction;
import com.hieu.edurepo.enums.LessonType;
import com.hieu.edurepo.security.CustomUserPrincipal;
import com.hieu.edurepo.service.AuditLogService;
import com.hieu.edurepo.service.CourseCurriculumService;
import com.hieu.edurepo.service.CourseEnrollmentService;
import com.hieu.edurepo.service.CourseProgressService;
import com.hieu.edurepo.service.CourseService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
public class CourseLearningController {

    private final CourseService courseService;
    private final CourseCurriculumService curriculumService;
    private final CourseEnrollmentService enrollmentService;
    private final CourseProgressService progressService;
    private final AuditLogService auditLogs;

    public CourseLearningController(CourseService courseService,
                                    CourseCurriculumService curriculumService,
                                    CourseEnrollmentService enrollmentService,
                                    CourseProgressService progressService,
                                    AuditLogService auditLogs) {
        this.courseService = courseService;
        this.curriculumService = curriculumService;
        this.enrollmentService = enrollmentService;
        this.progressService = progressService;
        this.auditLogs = auditLogs;
    }

    @GetMapping("/courses/{id}/learn")
    public String enterLearningRoom(@PathVariable Long id,
                                   @AuthenticationPrincipal CustomUserPrincipal principal,
                                   RedirectAttributes redirectAttributes) {
        if (principal == null) return "redirect:/login";

        Course course = courseService.getById(id);
        boolean isAdmin = principal.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));
        boolean isEnrolled = enrollmentService.isEnrolled(principal.getId(), id);

        if (!isEnrolled && !isAdmin) {
            redirectAttributes.addFlashAttribute("error", "Bạn cần đăng ký khóa học trước khi vào học.");
            return "redirect:/courses/" + course.getSlug();
        }

        CourseLesson nextLesson = progressService.getNextUnfinishedLesson(principal.getId(), id);
        if (nextLesson == null) {
            nextLesson = curriculumService.getFirstLesson(id);
        }

        if (nextLesson == null) {
            redirectAttributes.addFlashAttribute("info", "Khóa học hiện đang cập nhật bài giảng.");
            return "redirect:/courses/" + course.getSlug();
        }

        return "redirect:/courses/" + id + "/learn/" + nextLesson.getId();
    }

    @GetMapping("/courses/{id}/learn/{lessonId}")
    public String learnLesson(@PathVariable Long id,
                             @PathVariable Long lessonId,
                             @AuthenticationPrincipal CustomUserPrincipal principal,
                             Model model,
                             RedirectAttributes redirectAttributes) {
        if (principal == null) return "redirect:/login";

        Course course = courseService.getById(id);
        CourseLesson lesson = curriculumService.getLessonById(lessonId);

        // Chống IDOR: Xác thực bài học thuộc về đúng khóa học
        if (lesson.getModule() == null || lesson.getModule().getCourse() == null
                || !lesson.getModule().getCourse().getId().equals(id)) {
            redirectAttributes.addFlashAttribute("error", "Bài học không thuộc khóa học này.");
            return "redirect:/courses/" + course.getSlug();
        }

        boolean isAdmin = principal.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));
        boolean isEnrolled = enrollmentService.isEnrolled(principal.getId(), id);

        // Preview is allowed for un-enrolled users if previewAllowed is true
        if (!isEnrolled && !isAdmin && !lesson.isPreviewAllowed()) {
            redirectAttributes.addFlashAttribute("error", "Vui lòng đăng ký khóa học để tiếp tục bài học này.");
            return "redirect:/courses/" + course.getSlug();
        }

        // Record lesson access
        if (isEnrolled) {
            progressService.recordLessonAccess(principal.getId(), id, lessonId);
        }

        CourseProgressDto progress = progressService.getCourseProgress(principal.getId(), id, lessonId);
        CourseLesson prevLesson = curriculumService.getPreviousLesson(id, lessonId);
        CourseLesson nextLesson = curriculumService.getNextLesson(id, lessonId);

        // Check if current lesson is completed
        boolean isCompleted = progress.getModuleProgressList().stream()
                .flatMap(m -> m.getLessons().stream())
                .anyMatch(l -> l.getId().equals(lessonId) && l.isCompleted());

        model.addAttribute("course", course);
        model.addAttribute("currentModule", lesson.getModule());
        model.addAttribute("currentLesson", lesson);
        model.addAttribute("progress", progress);
        model.addAttribute("prevLesson", prevLesson);
        model.addAttribute("nextLesson", nextLesson);
        model.addAttribute("isCompleted", isCompleted);
        model.addAttribute("weeklyGoal", progress.getWeeklyGoal());
        model.addAttribute("isEnrolled", isEnrolled);

        return "courses/learn";
    }

    @PostMapping("/courses/{id}/learn/{lessonId}/complete")
    public String toggleCompleteLesson(@PathVariable Long id,
                                       @PathVariable Long lessonId,
                                       @RequestParam(value = "next", defaultValue = "false") boolean goToNext,
                                       @AuthenticationPrincipal CustomUserPrincipal principal,
                                       RedirectAttributes redirectAttributes) {
        if (principal == null) return "redirect:/login";

        Course course = courseService.getById(id);
        CourseLesson lesson = curriculumService.getLessonById(lessonId);

        // Chống IDOR: Xác thực bài học thuộc về đúng khóa học
        if (lesson.getModule() == null || lesson.getModule().getCourse() == null
                || !lesson.getModule().getCourse().getId().equals(id)) {
            redirectAttributes.addFlashAttribute("error", "Bài học không thuộc khóa học này.");
            return "redirect:/courses/" + course.getSlug();
        }

        progressService.markLessonComplete(principal.getId(), id, lessonId);

        auditLogs.record(AuditAction.LESSON_COMPLETED, com.hieu.edurepo.enums.AuditTargetType.COURSE_LESSON, lessonId, lesson.getTitle(),
                "Hoàn thành bài học: " + lesson.getTitle() + " (Khóa: " + course.getTitle() + ")", com.hieu.edurepo.enums.AuditResult.SUCCESS);

        if (goToNext) {
            CourseLesson next = curriculumService.getNextLesson(id, lessonId);
            if (next != null) {
                return "redirect:/courses/" + id + "/learn/" + next.getId();
            }
        }

        return "redirect:/courses/" + id + "/learn/" + lessonId;
    }

    @PostMapping("/courses/{id}/learn/{lessonId}/uncomplete")
    public String uncompleteLesson(@PathVariable Long id,
                                   @PathVariable Long lessonId,
                                   @AuthenticationPrincipal CustomUserPrincipal principal,
                                   RedirectAttributes redirectAttributes) {
        if (principal == null) return "redirect:/login";

        Course course = courseService.getById(id);
        CourseLesson lesson = curriculumService.getLessonById(lessonId);

        // Chống IDOR: Xác thực bài học thuộc về đúng khóa học
        if (lesson.getModule() == null || lesson.getModule().getCourse() == null
                || !lesson.getModule().getCourse().getId().equals(id)) {
            redirectAttributes.addFlashAttribute("error", "Bài học không thuộc khóa học này.");
            return "redirect:/courses/" + course.getSlug();
        }

        progressService.unmarkLessonComplete(principal.getId(), id, lessonId);
        return "redirect:/courses/" + id + "/learn/" + lessonId;
    }
}
