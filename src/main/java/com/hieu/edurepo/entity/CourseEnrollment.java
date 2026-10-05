package com.hieu.edurepo.entity;

import com.hieu.edurepo.enums.EnrollmentStatus;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Hồ sơ ghi danh / đăng ký khóa học của học viên (Course Enrollment Profile).
 * <p>
 * Đại diện cho quan hệ đăng ký tham gia học tập giữa một học viên (User) và một khóa học (Course).
 * Quản lý trạng thái ghi danh (ACTIVE, COMPLETED, DROPPED), thời điểm đăng ký (enrolledAt),
 * thời điểm tốt nghiệp hoàn thành (completedAt) và tập hợp tiến độ chi tiết từng bài học (lessonProgressList).
 * Ràng buộc duy nhất đảm bảo mỗi học viên chỉ có 1 bản ghi ghi danh cho mỗi khóa học.
 * </p>
 * <p>Bảng CSDL: {@code course_enrollments}</p>
 */
@Entity
@Table(name = "course_enrollments", uniqueConstraints = {
        @UniqueConstraint(name = "uk_course_enrollments_user_course", columnNames = {"user_id", "course_id"})
})
public class CourseEnrollment {

    /** Khóa chính tự động tăng của bản ghi ghi danh. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Học viên đăng ký khóa học. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    /** Khóa học mà học viên tham gia. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "course_id", nullable = false)
    private Course course;

    /** Thời điểm học viên ghi danh vào khóa học. */
    @Column(name = "enrolled_at", nullable = false)
    private LocalDateTime enrolledAt;

    /** Trạng thái quá trình học tập: ACTIVE (đang học), COMPLETED (đã hoàn thành), hoặc DROPPED. */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private EnrollmentStatus status = EnrollmentStatus.ACTIVE;

    /** Thời điểm học viên hoàn thành toàn bộ bài học của khóa học (null nếu chưa hoàn thành). */
    @Column(name = "completed_at")
    private LocalDateTime completedAt;

    /** Danh sách tiến độ học chi tiết của học viên trên từng bài học cụ thể. */
    @OneToMany(mappedBy = "enrollment", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<LessonProgress> lessonProgressList = new ArrayList<>();

    /** Constructor mặc định cho JPA. */
    public CourseEnrollment() {}

    /**
     * Khởi tạo bản ghi đăng ký khóa học cho học viên.
     *
     * @param user   học viên
     * @param course khóa học
     */
    public CourseEnrollment(User user, Course course) {
        this.user = user;
        this.course = course;
        this.enrolledAt = LocalDateTime.now();
        this.status = EnrollmentStatus.ACTIVE;
    }

    /** Callback JPA gán thời điểm ghi danh. */
    @PrePersist
    public void onCreate() {
        if (enrolledAt == null) {
            enrolledAt = LocalDateTime.now();
        }
    }

    /** @return ID bản ghi ghi danh. */
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    /** @return Học viên tham gia. */
    public User getUser() { return user; }
    public void setUser(User user) { this.user = user; }

    /** @return Khóa học tham gia. */
    public Course getCourse() { return course; }
    public void setCourse(Course course) { this.course = course; }

    /** @return Thời điểm ghi danh. */
    public LocalDateTime getEnrolledAt() { return enrolledAt; }
    public void setEnrolledAt(LocalDateTime enrolledAt) { this.enrolledAt = enrolledAt; }

    /** @return Trạng thái học tập. */
    public EnrollmentStatus getStatus() { return status; }
    public void setStatus(EnrollmentStatus status) { this.status = status; }

    /** @return Thời điểm hoàn thành. */
    public LocalDateTime getCompletedAt() { return completedAt; }
    public void setCompletedAt(LocalDateTime completedAt) { this.completedAt = completedAt; }

    /** @return Danh sách tiến độ các bài học. */
    public List<LessonProgress> getLessonProgressList() { return lessonProgressList; }
    public void setLessonProgressList(List<LessonProgress> lessonProgressList) { this.lessonProgressList = lessonProgressList; }
}
