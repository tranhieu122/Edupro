package com.hieu.edurepo.service;

import com.hieu.edurepo.dto.CourseProgressDto;
import com.hieu.edurepo.dto.CourseReviewForm;
import com.hieu.edurepo.dto.CourseReviewStatsDto;
import com.hieu.edurepo.dto.WeeklyGoalDto;
import com.hieu.edurepo.entity.Course;
import com.hieu.edurepo.entity.CourseEnrollment;
import com.hieu.edurepo.entity.CourseLesson;
import com.hieu.edurepo.entity.CourseModule;
import com.hieu.edurepo.entity.CourseReview;
import com.hieu.edurepo.entity.LessonProgress;
import com.hieu.edurepo.entity.StudyActivity;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.CourseLevel;
import com.hieu.edurepo.enums.CourseStatus;
import com.hieu.edurepo.enums.EnrollmentStatus;
import com.hieu.edurepo.enums.LessonType;
import com.hieu.edurepo.enums.ProgressStatus;
import com.hieu.edurepo.repository.CategoryRepository;
import com.hieu.edurepo.repository.CourseEnrollmentRepository;
import com.hieu.edurepo.repository.CourseLessonRepository;
import com.hieu.edurepo.repository.CourseModuleRepository;
import com.hieu.edurepo.repository.CourseRepository;
import com.hieu.edurepo.repository.CourseReviewRepository;
import com.hieu.edurepo.repository.DepartmentRepository;
import com.hieu.edurepo.repository.FacultyRepository;
import com.hieu.edurepo.repository.LessonProgressRepository;
import com.hieu.edurepo.repository.StudyActivityRepository;
import com.hieu.edurepo.repository.UserRepository;
import com.hieu.edurepo.service.impl.CourseEnrollmentServiceImpl;
import com.hieu.edurepo.service.impl.CourseProgressServiceImpl;
import com.hieu.edurepo.service.impl.CourseReviewServiceImpl;
import com.hieu.edurepo.service.impl.CourseServiceImpl;
import com.hieu.edurepo.service.impl.StudyActivityServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Suite kiểm thử tích hợp & nghiệp vụ cho hệ thống Khóa học (EduRepo Courses).
 * Đảm bảo các quy tắc nghiệp vụ quan trọng:
 * - Đăng ký khóa học idempotent, không duplicate
 * - Tính toán Course Progress & Module Progress chính xác theo công thức
 * - Người dùng chưa đăng ký không được gửi đánh giá
 * - Không cho phép đánh giá trùng lặp (chỉ cập nhật đánh giá cũ)
 * - Đánh dấu hoàn thành bài học và tự động kích hoạt hoàn thành khóa học khi đạt 100%
 * - Theo dõi tiến độ học tập hàng tuần (Weekly Goal)
 */
class CourseSystemTest {

    private CourseRepository courseRepository;
    private CourseModuleRepository moduleRepository;
    private CourseLessonRepository lessonRepository;
    private CourseEnrollmentRepository enrollmentRepository;
    private LessonProgressRepository progressRepository;
    private CourseReviewRepository reviewRepository;
    private StudyActivityRepository studyActivityRepository;
    private UserRepository userRepository;

    private CourseService courseService;
    private CourseEnrollmentService enrollmentService;
    private CourseProgressService progressService;
    private StudyActivityService studyActivityService;
    private CourseReviewService reviewService;

    private User student;
    private Course course;

    @BeforeEach
    void setUp() {
        courseRepository = mock(CourseRepository.class);
        moduleRepository = mock(CourseModuleRepository.class);
        lessonRepository = mock(CourseLessonRepository.class);
        enrollmentRepository = mock(CourseEnrollmentRepository.class);
        progressRepository = mock(LessonProgressRepository.class);
        reviewRepository = mock(CourseReviewRepository.class);
        studyActivityRepository = mock(StudyActivityRepository.class);
        userRepository = mock(UserRepository.class);

        CategoryRepository categoryRepository = mock(CategoryRepository.class);
        DepartmentRepository departmentRepository = mock(DepartmentRepository.class);
        FacultyRepository facultyRepository = mock(FacultyRepository.class);

        courseService = new CourseServiceImpl(courseRepository, categoryRepository, departmentRepository, facultyRepository, moduleRepository, lessonRepository, reviewRepository);

        enrollmentService = new CourseEnrollmentServiceImpl(enrollmentRepository, courseRepository, userRepository);
        studyActivityService = new StudyActivityServiceImpl(studyActivityRepository, userRepository, courseRepository);
        progressService = new CourseProgressServiceImpl(courseRepository, moduleRepository, lessonRepository, enrollmentRepository, progressRepository, studyActivityService);
        reviewService = new CourseReviewServiceImpl(reviewRepository, courseRepository, enrollmentRepository, userRepository);

        student = new User();
        student.setId(10L);
        student.setUsername("student1");
        student.setFullName("Nguyen Van Sinh Vien");

        course = new Course();
        course.setId(100L);
        course.setTitle("Lập trình Web hiện đại với Spring Boot");
        course.setSlug("lap-trinh-web-hien-dai-voi-spring-boot");
        course.setStatus(CourseStatus.PUBLISHED);
        course.setLevel(CourseLevel.BEGINNER);
    }

    // =========================================================================
    // 1. Enrollment Tests
    // =========================================================================

    @Test
    @DisplayName("Đăng ký mới thành công: Tạo enrollment ACTIVE với tiến độ 0%")
    void testEnroll_NewEnrollment_Success() {
        when(enrollmentRepository.findByUserIdAndCourseId(10L, 100L)).thenReturn(Optional.empty());
        when(userRepository.findById(10L)).thenReturn(Optional.of(student));
        when(courseRepository.findById(100L)).thenReturn(Optional.of(course));

        CourseEnrollment saved = new CourseEnrollment(student, course);
        saved.setId(1L);
        saved.setStatus(EnrollmentStatus.ACTIVE);
        when(enrollmentRepository.save(any(CourseEnrollment.class))).thenReturn(saved);

        CourseEnrollment result = enrollmentService.enroll(10L, 100L);

        assertNotNull(result);
        assertEquals(EnrollmentStatus.ACTIVE, result.getStatus());
        verify(enrollmentRepository, times(1)).save(any(CourseEnrollment.class));
    }

    /**
     * Kiểm thử: Đăng ký khóa học đã đăng ký: Idempotent, không sinh duplicate
     * - Mục tiêu: Kiểm tra nghiệp vụ ghi danh khóa học và phòng chống ghi danh trùng lặp.
     * - Kết quả mong đợi: Các ràng buộc nghiệp vụ và assertions thực thi thành công.
     */
    @Test
    @DisplayName("Đăng ký khóa học đã đăng ký: Idempotent, không sinh duplicate")
    void testEnroll_AlreadyEnrolled_ReturnsExisting() {
        CourseEnrollment existing = new CourseEnrollment(student, course);
        existing.setId(99L);
        existing.setStatus(EnrollmentStatus.ACTIVE);

        when(enrollmentRepository.findByUserIdAndCourseId(10L, 100L)).thenReturn(Optional.of(existing));

        CourseEnrollment result = enrollmentService.enroll(10L, 100L);

        assertEquals(99L, result.getId());
        verify(enrollmentRepository, times(0)).save(any(CourseEnrollment.class));
    }

    // =========================================================================
    // 2. Progress Calculation Tests (20 lessons, 15 complete = 75%)
    // =========================================================================

    @Test
    @DisplayName("Tính toán tiến độ khóa học chính xác: 20 bài học, 15 hoàn thành = 75%")
    void testCalculateCourseProgress_15of20Lessons_Yields75Percent() {
        when(courseRepository.findById(100L)).thenReturn(Optional.of(course));

        CourseModule mod1 = new CourseModule();
        mod1.setId(1L);
        mod1.setCourse(course);
        mod1.setTitle("Module 1");
        mod1.setDisplayOrder(1);

        CourseModule mod2 = new CourseModule();
        mod2.setId(2L);
        mod2.setCourse(course);
        mod2.setTitle("Module 2");
        mod2.setDisplayOrder(2);

        when(moduleRepository.findByCourseIdOrderByDisplayOrderAsc(100L)).thenReturn(List.of(mod1, mod2));

        // Create 20 lessons (10 in mod1, 10 in mod2)
        List<CourseLesson> lessonsMod1 = new ArrayList<>();
        List<CourseLesson> lessonsMod2 = new ArrayList<>();

        for (int i = 1; i <= 10; i++) {
            CourseLesson l = new CourseLesson();
            l.setId((long) i);
            l.setModule(mod1);
            l.setTitle("Lesson " + i);
            l.setLessonType(LessonType.DOCUMENT);
            l.setDisplayOrder(i);
            lessonsMod1.add(l);
        }
        for (int i = 11; i <= 20; i++) {
            CourseLesson l = new CourseLesson();
            l.setId((long) i);
            l.setModule(mod2);
            l.setTitle("Lesson " + i);
            l.setLessonType(LessonType.VIDEO);
            l.setDisplayOrder(i);
            lessonsMod2.add(l);
        }

        when(lessonRepository.findByModuleIdOrderByDisplayOrderAsc(1L)).thenReturn(lessonsMod1);
        when(lessonRepository.findByModuleIdOrderByDisplayOrderAsc(2L)).thenReturn(lessonsMod2);

        // Student completed 15 lessons (all 10 in mod1, and 5 in mod2)
        CourseEnrollment enrollment = new CourseEnrollment(student, course);
        enrollment.setId(50L);
        when(enrollmentRepository.findByUserIdAndCourseId(10L, 100L)).thenReturn(Optional.of(enrollment));

        List<LessonProgress> completedProgress = new ArrayList<>();
        for (long i = 1; i <= 15; i++) {
            CourseLesson l = new CourseLesson();
            l.setId(i);
            LessonProgress p = new LessonProgress(enrollment, l);
            p.markCompleted();
            completedProgress.add(p);
        }
        when(progressRepository.findByEnrollmentId(50L)).thenReturn(completedProgress);

        CourseProgressDto progressDto = progressService.getCourseProgress(10L, 100L, null);

        assertEquals(20, progressDto.getTotalLessons());
        assertEquals(15, progressDto.getCompletedLessons());
        assertEquals(75, progressDto.getCoursePercent(), "15 / 20 * 100 phải bằng đúng 75%");
        assertFalse(progressDto.isCompleted());

        // Check module percentages
        // Mod 1: 10 / 10 = 100%
        assertEquals(100, progressDto.getModuleProgressList().get(0).getModulePercent());
        assertTrue(progressDto.getModuleProgressList().get(0).isCompleted());
        // Mod 2: 5 / 10 = 50%
        assertEquals(50, progressDto.getModuleProgressList().get(1).getModulePercent());
        assertFalse(progressDto.getModuleProgressList().get(1).isCompleted());
    }

    /**
     * Kiểm thử: Hoàn thành bài học cuối cùng: Course progress đạt 100% và kích hoạt COMPLETED
     * - Mục tiêu: Kiểm tra nghiệp vụ ghi danh khóa học và phòng chống ghi danh trùng lặp.
     * - Kết quả mong đợi: Các ràng buộc nghiệp vụ và assertions thực thi thành công.
     */
    @Test
    @DisplayName("Hoàn thành bài học cuối cùng: Course progress đạt 100% và kích hoạt COMPLETED")
    void testCompleteLesson_AllCompleted_SetsEnrollmentCompleted() {
        CourseEnrollment enrollment = new CourseEnrollment(student, course);
        enrollment.setId(50L);
        enrollment.setStatus(EnrollmentStatus.ACTIVE);

        CourseLesson lesson = new CourseLesson();
        lesson.setId(20L);
        lesson.setDurationMinutes(20);

        when(enrollmentRepository.findByUserIdAndCourseId(10L, 100L)).thenReturn(Optional.of(enrollment));
        when(lessonRepository.findById(20L)).thenReturn(Optional.of(lesson));
        when(progressRepository.findByEnrollmentIdAndLessonId(50L, 20L)).thenReturn(Optional.empty());

        when(progressRepository.save(any(LessonProgress.class))).thenAnswer(inv -> inv.getArgument(0));

        // When total is 20 and completed is now 20
        when(lessonRepository.countByCourseId(100L)).thenReturn(20L);
        when(progressRepository.countByEnrollmentIdAndCompletedTrue(50L)).thenReturn(20L);

        LessonProgress progress = progressService.markLessonComplete(10L, 100L, 20L);

        assertTrue(progress.isCompleted());
        assertEquals(ProgressStatus.COMPLETED, progress.getStatus());

        ArgumentCaptor<CourseEnrollment> enrollCaptor = ArgumentCaptor.forClass(CourseEnrollment.class);
        verify(enrollmentRepository).save(enrollCaptor.capture());
        assertEquals(EnrollmentStatus.COMPLETED, enrollCaptor.getValue().getStatus());
        assertNotNull(enrollCaptor.getValue().getCompletedAt());
    }

    /**
     * Kiểm thử: Idempotency: Gọi markLessonComplete lần 2 trên bài đã hoàn thành không tăng gấp đôi thời gian học
     * - Mục tiêu: Kiểm tra thực thi phương thức Mark Lesson Complete_ Idempotency.
     * - Kết quả mong đợi: Các ràng buộc nghiệp vụ và assertions thực thi thành công.
     */
    @Test
    @DisplayName("Idempotency: Gọi markLessonComplete lần 2 trên bài đã hoàn thành không tăng gấp đôi thời gian học")
    void testMarkLessonComplete_Idempotency() {
        CourseEnrollment enrollment = new CourseEnrollment(student, course);
        enrollment.setId(50L);
        enrollment.setStatus(EnrollmentStatus.ACTIVE);

        CourseLesson lesson = new CourseLesson();
        lesson.setId(25L);
        lesson.setDurationMinutes(30);

        LessonProgress existingProgress = new LessonProgress(enrollment, lesson);
        existingProgress.markCompleted(); // Already completed

        when(enrollmentRepository.findByUserIdAndCourseId(10L, 100L)).thenReturn(Optional.of(enrollment));
        when(lessonRepository.findById(25L)).thenReturn(Optional.of(lesson));
        when(progressRepository.findByEnrollmentIdAndLessonId(50L, 25L)).thenReturn(Optional.of(existingProgress));

        LessonProgress result = progressService.markLessonComplete(10L, 100L, 25L);

        assertTrue(result.isCompleted());
        // Verify study activity was NOT saved because operation is idempotent
        verify(studyActivityRepository, times(0)).save(any(StudyActivity.class));
    }

    // =========================================================================
    // 3. Review Security & Uniqueness Tests
    // =========================================================================

    @Test
    @DisplayName("Người dùng chưa đăng ký không được gửi đánh giá: Throws IllegalStateException")
    void testReview_NotEnrolled_ThrowsException() {
        when(enrollmentRepository.existsByUserIdAndCourseId(10L, 100L)).thenReturn(false);

        CourseReviewForm form = new CourseReviewForm();
        form.setRating(5);
        form.setComment("Khóa học rất hay!");

        IllegalStateException ex = assertThrows(IllegalStateException.class, () ->
                reviewService.addOrUpdateReview(10L, 100L, form)
        );

        assertTrue(ex.getMessage().contains("Chỉ học viên đã đăng ký"));
    }

    /**
     * Kiểm thử: Người dùng đã đánh giá gửi lại: Cập nhật đánh giá cũ thay vì tạo mới
     * - Mục tiêu: Kiểm tra hiển thị và render view template Thymeleaf thành công.
     * - Kết quả mong đợi: Các ràng buộc nghiệp vụ và assertions thực thi thành công.
     */
    @Test
    @DisplayName("Người dùng đã đánh giá gửi lại: Cập nhật đánh giá cũ thay vì tạo mới")
    void testReview_AlreadyReviewed_UpdatesExisting() {
        when(enrollmentRepository.existsByUserIdAndCourseId(10L, 100L)).thenReturn(true);
        when(courseRepository.findById(100L)).thenReturn(Optional.of(course));
        when(userRepository.findById(10L)).thenReturn(Optional.of(student));

        CourseReview existing = new CourseReview(course, student, 4, "Khá tốt");
        existing.setId(77L);
        when(reviewRepository.findByCourseIdAndUserId(100L, 10L)).thenReturn(Optional.of(existing));

        CourseReviewForm form = new CourseReviewForm();
        form.setRating(5);
        form.setComment("Cập nhật lại: Khóa học xuất sắc!");

        when(reviewRepository.save(any(CourseReview.class))).thenAnswer(inv -> inv.getArgument(0));

        CourseReview updated = reviewService.addOrUpdateReview(10L, 100L, form);

        assertEquals(77L, updated.getId());
        assertEquals(5, updated.getRating());
        assertEquals("Cập nhật lại: Khóa học xuất sắc!", updated.getComment());
    }

    /**
     * Kiểm thử: Bảo mật đánh giá: User không được xóa đánh giá của người khác
     * - Mục tiêu: Xác minh người dùng không đủ quyền hạn bị từ chối truy cập (403 Forbidden).
     * - Kết quả mong đợi: Các ràng buộc nghiệp vụ và assertions thực thi thành công.
     */
    @Test
    @DisplayName("Bảo mật đánh giá: User không được xóa đánh giá của người khác")
    void testDeleteReview_OtherUser_ThrowsAccessDeniedException() {
        User otherUser = new User();
        otherUser.setId(999L);
        otherUser.setUsername("other");

        CourseReview review = new CourseReview(course, otherUser, 5, "Bình luận");
        review.setId(55L);

        when(reviewRepository.findById(55L)).thenReturn(Optional.of(review));

        assertThrows(org.springframework.security.access.AccessDeniedException.class, () ->
                reviewService.deleteReviewById(55L, 10L, false)
        );
    }

    /**
     * Kiểm thử: Tối ưu hóa thống kê đánh giá: Gom nhóm 1 truy vấn tính toán chính xác
     * - Mục tiêu: Kiểm tra hiển thị và render view template Thymeleaf thành công.
     * - Kết quả mong đợi: Các ràng buộc nghiệp vụ và assertions thực thi thành công.
     */
    @Test
    @DisplayName("Tối ưu hóa thống kê đánh giá: Gom nhóm 1 truy vấn tính toán chính xác")
    void testGetReviewStats_WithGroupByQuery_CalculatesAccurately() {
        when(reviewRepository.countByCourseId(100L)).thenReturn(10L);
        when(reviewRepository.getAverageRating(100L)).thenReturn(4.6);
        List<Object[]> groupedCounts = new ArrayList<>();
        groupedCounts.add(new Object[]{5, 7L});
        groupedCounts.add(new Object[]{4, 2L});
        groupedCounts.add(new Object[]{3, 1L});
        when(reviewRepository.countReviewsGroupByRating(100L)).thenReturn(groupedCounts);

        CourseReviewStatsDto stats = reviewService.getReviewStats(100L);

        assertEquals(10L, stats.getTotalReviews());
        assertEquals(4.6, stats.getAverageRating());
        assertEquals(7L, stats.getCountByStar().get(5));
        assertEquals(2L, stats.getCountByStar().get(4));
        assertEquals(1L, stats.getCountByStar().get(3));
        assertEquals(0L, stats.getCountByStar().get(2));
        assertEquals(0L, stats.getCountByStar().get(1));
    }

    // =========================================================================
    // 4. Weekly Goal & Study Activity Tests
    // =========================================================================

    @Test
    @DisplayName("Theo dõi mục tiêu học tập hàng tuần (T2 - CN, mục tiêu 5 ngày)")
    void testWeeklyGoal_CalculatesDaysStudiedAccurately() {
        LocalDate today = LocalDate.now();
        LocalDate monday = today.with(java.time.DayOfWeek.MONDAY);

        // Simulate 3 days studied this week: Monday, Tuesday, Wednesday
        StudyActivity act1 = new StudyActivity(student, course, monday, 30);
        StudyActivity act2 = new StudyActivity(student, course, monday.plusDays(1), 45);
        StudyActivity act3 = new StudyActivity(student, course, monday.plusDays(2), 20);

        when(studyActivityRepository.findByUserIdAndCourseIdAndStudyDateBetween(
                eq(10L), eq(100L), any(LocalDate.class), any(LocalDate.class)
        )).thenReturn(List.of(act1, act2, act3));

        WeeklyGoalDto goal = studyActivityService.getWeeklyGoal(10L, 100L);

        assertEquals(5, goal.getTargetDays());
        assertEquals(3, goal.getActiveDaysCount());
        assertTrue(goal.getDaysStatus().get("T2"), "Thứ 2 đã học");
        assertTrue(goal.getDaysStatus().get("T3"), "Thứ 3 đã học");
        assertTrue(goal.getDaysStatus().get("T4"), "Thứ 4 đã học");
        assertFalse(goal.getDaysStatus().get("T5"), "Thứ 5 chưa học");
    }

    // =========================================================================
    // 5. Course Status Lifecycle
    // =========================================================================

    @Test
    @DisplayName("Quy trình xuất bản và lưu trữ khóa học")
    void testCourseLifecycle_PublishAndArchive() {
        Course draftCourse = new Course();
        draftCourse.setId(200L);
        draftCourse.setStatus(CourseStatus.DRAFT);
        when(courseRepository.findById(200L)).thenReturn(Optional.of(draftCourse));
        when(courseRepository.save(any(Course.class))).thenAnswer(inv -> inv.getArgument(0));

        // Publish
        courseService.publishCourse(200L);
        assertEquals(CourseStatus.PUBLISHED, draftCourse.getStatus());
        assertNotNull(draftCourse.getPublishedAt());

        // Archive
        courseService.archiveCourse(200L);
        assertEquals(CourseStatus.ARCHIVED, draftCourse.getStatus());
    }
}
