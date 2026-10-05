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
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.Map;

/**
 * Bộ điều khiển REST API phục vụ nền tảng học trực tuyến EduPro (Course API
 * Controller).
 * <p>
 * Cung cấp các endpoint phi đồng bộ (JSON) cho ứng dụng Web / SPA:
 * <ul>
 * <li>Tra cứu và lọc danh sách khóa học đã phát hành theo chuyên mục, cấp độ,
 * từ khóa.</li>
 * <li>Đăng ký (enroll) và theo dõi tiến độ hoàn thành giáo trình học tập.</li>
 * <li>Cập nhật trạng thái hoàn thành từng bài học (video, lý thuyết, trắc
 * nghiệm).</li>
 * <li>Gửi, quản lý và tổng hợp đánh giá xếp hạng (reviews & rating) khóa
 * học.</li>
 * <li>Ghi nhận thời lượng học tập (study activity tracking) phục vụ thống kê
 * chuyên cần.</li>
 * </ul>
 * </p>
 */
@RestController
@RequestMapping("/api")
public class CourseApiController {

    private final CourseService courseService;
    private final CourseCurriculumService curriculumService;
    private final CourseEnrollmentService enrollmentService;
    private final CourseProgressService progressService;
    private final CourseReviewService reviewService;
    private final StudyActivityService studyActivityService;

    /**
     * Khởi tạo CourseApiController với các service nghiệp vụ khóa học.
     *
     * @param courseService        Dịch vụ quản lý thông tin khóa học
     * @param curriculumService    Dịch vụ quản lý chương mục và bài học
     * @param enrollmentService    Dịch vụ đăng ký và ghi danh học viên
     * @param progressService      Dịch vụ theo dõi tiến độ hoàn thành khóa học
     * @param reviewService        Dịch vụ đánh giá nhận xét và thống kê số sao
     * @param studyActivityService Dịch vụ ghi nhận lịch sử học tập
     */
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

    /**
     * Tra cứu danh sách các khóa học đã công khai theo bộ lọc tìm kiếm.
     *
     * @param filter Bộ lọc tìm kiếm chứa từ khóa, danh mục, cấp độ, trang
     * @return {@link ResponseEntity} chứa danh sách khóa học và thông tin phân
     *         trang
     */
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

    /**
     * Lấy thông tin chi tiết của một khóa học theo mã định danh (ID).
     *
     * @param id ID của khóa học
     * @return {@link ResponseEntity} chứa thực thể khóa học
     */
    @GetMapping("/courses/{id}")
    public ResponseEntity<Map<String, Object>> getCourse(@PathVariable Long id) {
        Course course = courseService.getById(id);
        Map<String, Object> resp = new HashMap<>();
        resp.put("success", true);
        resp.put("data", course);
        return ResponseEntity.ok(resp);
    }

    /**
     * Đăng ký ghi danh học viên vào khóa học.
     *
     * @param id        ID của khóa học cần ghi danh
     * @param principal Thông tin tài khoản người dùng hiện tại
     * @return {@link ResponseEntity} thông báo trạng thái đăng ký kèm ID bản ghi
     *         ghi danh
     */
    @PostMapping("/courses/{id}/enroll")
    public ResponseEntity<Map<String, Object>> enrollCourse(@PathVariable Long id,
            @AuthenticationPrincipal CustomUserPrincipal principal) {
        if (principal == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("success", false, "message", "Vui lòng đăng nhập để tiếp tục."));
        }
        CourseEnrollment enrollment = enrollmentService.enroll(principal.getId(), id);
        return ResponseEntity
                .ok(Map.of("success", true, "message", "Đăng ký thành công", "enrollmentId", enrollment.getId()));
    }

    /**
     * Lấy tiến độ học tập chi tiết của học viên trong một khóa học cụ thể.
     *
     * @param id        ID của khóa học
     * @param lessonId  ID của bài học đang mở (tùy chọn)
     * @param principal Thông tin tài khoản người dùng hiện tại
     * @return {@link ResponseEntity} chứa đối tượng {@link CourseProgressDto}
     */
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

    /**
     * Đánh dấu hoàn thành một bài học và tính toán lại % hoàn thành khóa học.
     *
     * @param lessonId  ID của bài học vừa hoàn thành
     * @param principal Thông tin tài khoản người dùng hiện tại
     * @return {@link ResponseEntity} cập nhật % tiến độ khóa học mới
     */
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
                "isCourseCompleted", courseProg.isCompleted()));
    }

    /**
     * Lấy danh sách đánh giá nhận xét của học viên cho khóa học kèm thống kê tổng
     * quan.
     *
     * @param id   ID của khóa học
     * @param page Số trang hiển thị (mặc định: 0)
     * @param size Số bản ghi mỗi trang (mặc định: 10)
     * @return {@link ResponseEntity} chứa danh sách đánh giá và thống kê điểm trung
     *         bình
     */
    @GetMapping("/courses/{id}/reviews")
    public ResponseEntity<Map<String, Object>> getReviews(@PathVariable Long id,
            @RequestParam(value = "page", defaultValue = "0") int page,
            @RequestParam(value = "size", defaultValue = "10") int size) {
        Page<CourseReview> reviewPage = reviewService.getReviews(id,
                PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt")));
        return ResponseEntity.ok(Map.of(
                "success", true,
                "stats", reviewService.getReviewStats(id),
                "total", reviewPage.getTotalElements(),
                "data", reviewPage.getContent()));
    }

    /**
     * Gửi mới hoặc cập nhật đánh giá (số sao & nhận xét) của học viên cho khóa học.
     *
     * @param id        ID của khóa học
     * @param form      Biểu mẫu đánh giá hợp lệ
     * @param principal Thông tin tài khoản người dùng hiện tại
     * @return {@link ResponseEntity} thông báo thành công kèm ID đánh giá
     */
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
            return ResponseEntity
                    .ok(Map.of("success", true, "message", "Gửi nhận xét thành công", "reviewId", review.getId()));
        } catch (IllegalStateException e) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "message", e.getMessage()));
        }
    }

    /**
     * Xóa đánh giá nhận xét theo ID (cho phép chính chủ hoặc Admin xóa).
     *
     * @param reviewId  ID của đánh giá cần xóa
     * @param principal Thông tin tài khoản người dùng hiện tại
     * @return {@link ResponseEntity} thông báo kết quả xóa
     */
    @DeleteMapping("/reviews/{reviewId}")
    public ResponseEntity<Map<String, Object>> deleteReview(@PathVariable Long reviewId,
            @AuthenticationPrincipal CustomUserPrincipal principal) {
        if (principal == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("success", false, "message", "Vui lòng đăng nhập"));
        }
        boolean isAdmin = principal.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));
        reviewService.deleteReviewById(reviewId, principal.getId(), isAdmin);
        return ResponseEntity.ok(Map.of("success", true, "message", "Đã xóa đánh giá"));
    }

    /**
     * Ghi nhận thời lượng học tập tích lũy của học viên theo từng khoảng thời gian.
     *
     * @param id        ID của khóa học
     * @param minutes   Số phút học tập vừa diễn ra (mặc định: 5 phút)
     * @param principal Thông tin tài khoản người dùng hiện tại
     * @return {@link ResponseEntity} trạng thái ghi nhận
     */
    @PostMapping("/courses/{id}/activity")
    public ResponseEntity<Map<String, Object>> recordActivity(@PathVariable Long id,
            @RequestParam(value = "minutes", defaultValue = "5") int minutes,
            @AuthenticationPrincipal CustomUserPrincipal principal) {
        if (principal == null)
            return ResponseEntity.ok(Map.of("success", false));
        studyActivityService.recordStudyActivity(principal.getId(), id, minutes);
        return ResponseEntity.ok(Map.of("success", true));
    }
}
