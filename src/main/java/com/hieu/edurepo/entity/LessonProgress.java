package com.hieu.edurepo.entity;

import com.hieu.edurepo.enums.ProgressStatus;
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
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.LocalDateTime;

/**
 * Bản ghi tiến độ học của học viên đối với một bài học cụ thể (Lesson Progress Tracker).
 * <p>
 * Lưu lại trạng thái học tập (NOT_STARTED, IN_PROGRESS, COMPLETED), cờ hoàn thành boolean,
 * mốc thời gian hoàn thành (completedAt) và mốc thời gian mở học gần nhất (lastAccessedAt).
 * Ràng buộc duy nhất đảm bảo mỗi học viên trong một đợt ghi danh chỉ có 1 bản ghi tiến độ cho mỗi bài học (cặp {@code enrollment_id, lesson_id}).
 * </p>
 * <p>Bảng CSDL: {@code lesson_progress}</p>
 */
@Entity
@Table(name = "lesson_progress", uniqueConstraints = {
        @UniqueConstraint(name = "uk_lesson_progress_enrollment_lesson", columnNames = {"enrollment_id", "lesson_id"})
})
public class LessonProgress {

    /** Khóa chính tự động tăng của tiến độ bài học. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Hồ sơ ghi danh khóa học của học viên. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "enrollment_id", nullable = false)
    private CourseEnrollment enrollment;

    /** Bài học cụ thể đang theo dõi tiến độ. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "lesson_id", nullable = false)
    private CourseLesson lesson;

    /** Trạng thái hoàn thành: NOT_STARTED, IN_PROGRESS, hoặc COMPLETED. */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private ProgressStatus status = ProgressStatus.NOT_STARTED;

    /** Cờ boolean đánh dấu bài học đã hoàn thành hay chưa. */
    @Column(nullable = false)
    private boolean completed = false;

    /** Thời điểm học viên hoàn thành bài học (null nếu chưa hoàn thành). */
    @Column(name = "completed_at")
    private LocalDateTime completedAt;

    /** Thời điểm học viên truy cập bài học lần cuối cùng. */
    @Column(name = "last_accessed_at", nullable = false)
    private LocalDateTime lastAccessedAt;

    /** Constructor mặc định cho JPA. */
    public LessonProgress() {}

    /**
     * Khởi tạo bản ghi theo dõi tiến độ học tập mới.
     *
     * @param enrollment hồ sơ ghi danh khóa học
     * @param lesson     bài học
     */
    public LessonProgress(CourseEnrollment enrollment, CourseLesson lesson) {
        this.enrollment = enrollment;
        this.lesson = lesson;
        this.status = ProgressStatus.NOT_STARTED;
        this.completed = false;
        this.lastAccessedAt = LocalDateTime.now();
    }

    /** Callback JPA gán thời điểm truy cập. */
    @PrePersist
    public void onCreate() {
        if (lastAccessedAt == null) {
            lastAccessedAt = LocalDateTime.now();
        }
    }

    /** Callback JPA cập nhật thời điểm truy cập. */
    @PreUpdate
    public void onUpdate() {
        lastAccessedAt = LocalDateTime.now();
    }

    /**
     * Đánh dấu bài học đã hoàn thành: cập nhật trạng thái COMPLETED và lưu mốc thời gian hoàn thành.
     */
    public void markCompleted() {
        this.completed = true;
        this.status = ProgressStatus.COMPLETED;
        this.completedAt = LocalDateTime.now();
        this.lastAccessedAt = LocalDateTime.now();
    }

    /**
     * Hủy đánh dấu hoàn thành: chuyển bài học về trạng thái đang học (IN_PROGRESS) và xóa mốc thời gian hoàn thành.
     */
    public void unmarkCompleted() {
        this.completed = false;
        this.status = ProgressStatus.IN_PROGRESS;
        this.completedAt = null;
        this.lastAccessedAt = LocalDateTime.now();
    }

    /** @return ID tiến độ bài học. */
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    /** @return Hồ sơ ghi danh. */
    public CourseEnrollment getEnrollment() { return enrollment; }
    public void setEnrollment(CourseEnrollment enrollment) { this.enrollment = enrollment; }

    /** @return Bài học được theo dõi. */
    public CourseLesson getLesson() { return lesson; }
    public void setLesson(CourseLesson lesson) { this.lesson = lesson; }

    /** @return Trạng thái tiến độ. */
    public ProgressStatus getStatus() { return status; }
    public void setStatus(ProgressStatus status) { this.status = status; }

    /** @return Cờ đã hoàn thành hay chưa. */
    public boolean isCompleted() { return completed; }
    public void setCompleted(boolean completed) { this.completed = completed; }

    /** @return Thời điểm hoàn thành. */
    public LocalDateTime getCompletedAt() { return completedAt; }
    public void setCompletedAt(LocalDateTime completedAt) { this.completedAt = completedAt; }

    /** @return Thời điểm truy cập gần nhất. */
    public LocalDateTime getLastAccessedAt() { return lastAccessedAt; }
    public void setLastAccessedAt(LocalDateTime lastAccessedAt) { this.lastAccessedAt = lastAccessedAt; }
}
