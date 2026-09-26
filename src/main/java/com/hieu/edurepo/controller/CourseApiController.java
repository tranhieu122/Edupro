package com.hieu.edurepo.controller;

import com.hieu.edurepo.dto.CourseFilter;
import com.hieu.edurepo.dto.CourseProgressDto;
import com.hieu.edurepo.dto.CourseReviewForm;
import com.hieu.edurepo.entity.Course;
import com.hieu.edurepo.entity.CourseEnrollment;
import com.hieu.edurepo.entity.CourseLesson;
import com.hieu.edurepo.entity.CourseReview;
import com.hieu.edurepo.entity.LessonProgress;
import com.hieu.edurepo.security.CustomUserPrincipal;
import com.hieu.edurepo.service.CourseCurriculumService;
import com.hieu.edurepo.service.CourseEnrollmentService;
import com.hieu.edurepo.service.CourseProgressService;
import com.hieu.edurepo.service.CourseReviewService;
import com.hieu.edurepo.service.CourseService;
import com.hieu.edurepo.service.StudyActivityService;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class CourseApiController {

    private final CourseService courseService;
    private final CourseCurriculumService curriculumService;
    private final CourseEnrollmentService enrollmentService;
    private final CourseProgressService progressService;
    private final CourseReviewService reviewService;
    private final StudyActivityService studyActivityService;

    public CourseApiController(CourseService courseService,
                               CourseCurriculumService curriculumService,
                               CourseEnrollmentService enrollmentService,
                               CourseProgressService progressService,
                               CourseReviewService reviewService,
                               StudyActivityService studyActivityService) {
        this.courseService = courseService;
        this.curriculumService = curriculumService;
        this.enrollmentService = enrollmentService;
        this.progressService = progressService;
        this.reviewService = reviewService;
        this.studyActivityService = studyActivityService;
    }

    @GetMapping("/courses")
    public ResponseEntity<Map<String, Object>> getCourses(@ModelAttribute CourseFilter filter) {
        Page<Course> page = courseService.getPublishedCourses(filter);
        Map<String, Object> resp = new HashMap<>();
        resp.put("success", true);
        resp.put("total", page.getTotalElements());
        resp.put("pages", page.getTotalPages());
        resp.put("data", page.getContent());
        return ResponseEntity.ok(resp);
    }

    @GetMapping("/courses/{id}")
    public ResponseEntity<Map<String, Object>> getCourse(@PathVariable Long id) {
        Course course = courseService.getById(id);
        Map<String, Object> resp = new HashMap<>();
        resp.put("success", true);
        resp.put("data", course);
        return ResponseEntity.ok(resp);
    }

    @PostMapping("/courses/{id}/enroll")
    public ResponseEntity<Map<String, Object>> enrollCourse(@PathVariable Long id,
                                                            @AuthenticationPrincipal CustomUserPrincipal principal) {
        if (principal == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("success", false, "message", "Vui lòng đăng nhập để tiếp tục."));
        }
        CourseEnrollment enrollment = enrollmentService.enroll(principal.getId(), id);
        return ResponseEntity.ok(Map.of("success", true, "message", "Đăng ký thành công", "enrollmentId", enrollment.getId()));
    }

    @GetMapping("/courses/{id}/progress")
    public ResponseEntity<Map<String, Object>> getProgress(@PathVariable Long id,
                                                           @RequestParam(value = "lessonId", required = false) Long lessonId,
                                                           @AuthenticationPrincipal CustomUserPrincipal principal) {
        if (principal == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("success", false, "message", "Vui lòng đăng nhập"));
        }
        CourseProgressDto prog = progressService.getCourseProgress(principal.getId(), id, lessonId);
        return ResponseEntity.ok(Map.of("success", true, "data", prog));
    }

    @PostMapping("/lessons/{lessonId}/complete")
    public ResponseEntity<Map<String, Object>> completeLesson(@PathVariable Long lessonId,
                                                             @AuthenticationPrincipal CustomUserPrincipal principal) {
        if (principal == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("success", false, "message", "Vui lòng đăng nhập"));
        }
        CourseLesson lesson = curriculumService.getLessonById(lessonId);
        Long courseId = lesson.getModule().getCourse().getId();
        LessonProgress prog = progressService.markLessonComplete(principal.getId(), courseId, lessonId);
        CourseProgressDto courseProg = progressService.getCourseProgress(principal.getId(), courseId, lessonId);

        return ResponseEntity.ok(Map.of(
                "success", true,
                "completed", prog.isCompleted(),
                "coursePercent", courseProg.getCoursePercent(),
                "isCourseCompleted", courseProg.isCompleted()
        ));
    }

    @GetMapping("/courses/{id}/reviews")
    public ResponseEntity<Map<String, Object>> getReviews(@PathVariable Long id,
                                                         @RequestParam(value = "page", defaultValue = "0") int page,
                                                         @RequestParam(value = "size", defaultValue = "10") int size) {
        Page<CourseReview> reviewPage = reviewService.getReviews(id, PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt")));
        return ResponseEntity.ok(Map.of(
                "success", true,
                "stats", reviewService.getReviewStats(id),
                "total", reviewPage.getTotalElements(),
                "data", reviewPage.getContent()
        ));
    }

    @PostMapping("/courses/{id}/reviews")
    public ResponseEntity<Map<String, Object>> addReview(@PathVariable Long id,
                                                        @Valid @RequestBody CourseReviewForm form,
                                                        @AuthenticationPrincipal CustomUserPrincipal principal) {
        if (principal == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("success", false, "message", "Vui lòng đăng nhập"));
        }
        try {
            CourseReview review = reviewService.addOrUpdateReview(principal.getId(), id, form);
            return ResponseEntity.ok(Map.of("success", true, "message", "Gửi nhận xét thành công", "reviewId", review.getId()));
        } catch (IllegalStateException e) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "message", e.getMessage()));
        }
    }

    @DeleteMapping("/reviews/{reviewId}")
    public ResponseEntity<Map<String, Object>> deleteReview(@PathVariable Long reviewId,
                                                           @AuthenticationPrincipal CustomUserPrincipal principal) {
        if (principal == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("success", false, "message", "Vui lòng đăng nhập"));
        }
        boolean isAdmin = principal.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));
        reviewService.deleteReviewById(reviewId, principal.getId(), isAdmin);
        return ResponseEntity.ok(Map.of("success", true, "message", "Đã xóa đánh giá"));
    }

    @PostMapping("/courses/{id}/activity")
    public ResponseEntity<Map<String, Object>> recordActivity(@PathVariable Long id,
                                                             @RequestParam(value = "minutes", defaultValue = "5") int minutes,
                                                             @AuthenticationPrincipal CustomUserPrincipal principal) {
        if (principal == null) return ResponseEntity.ok(Map.of("success", false));
        studyActivityService.recordStudyActivity(principal.getId(), id, minutes);
        return ResponseEntity.ok(Map.of("success", true));
    }
}
