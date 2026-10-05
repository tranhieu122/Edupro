package com.hieu.edurepo.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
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

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * Bản ghi hoạt động học tập theo ngày của học viên (Daily Study Activity & Streak Tracker).
 * <p>
 * Lưu vết số phút học tập thực tế trong ngày (minutesStudied) trên từng khóa học cụ thể,
 * phục vụ tính toán số ngày học trong tuần, biểu đồ nhiệt độ học tập (heatmap) và chuỗi ngày học liên tục (streak).
 * Ràng buộc duy nhất đảm bảo mỗi học viên chỉ có 1 bản ghi cho mỗi khóa học trong một ngày (cặp {@code user_id, course_id, study_date}).
 * </p>
 * <p>Bảng CSDL: {@code study_activities}</p>
 */
@Entity
@Table(name = "study_activities", uniqueConstraints = {
        @UniqueConstraint(name = "uk_study_activities_user_course_date", columnNames = {"user_id", "course_id", "study_date"})
})
public class StudyActivity {

    /** Khóa chính tự động tăng của bản ghi hoạt động học tập. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Học viên thực hiện hoạt động học. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    /** Khóa học được học trong ngày. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "course_id", nullable = false)
    private Course course;

    /** Ngày ghi nhận hoạt động học tập (theo định dạng YYYY-MM-DD). */
    @Column(name = "study_date", nullable = false)
    private LocalDate studyDate;

    /** Tổng số phút học tích lũy được trong ngày cho khóa học này. */
    @Column(name = "minutes_studied")
    private int minutesStudied = 0;

    /** Thời điểm bản ghi được tạo. */
    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    /** Thời điểm bản ghi được cập nhật thêm thời gian gần nhất. */
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    /** Constructor mặc định cho JPA. */
    public StudyActivity() {}

    /**
     * Khởi tạo bản ghi hoạt động học tập theo ngày.
     *
     * @param user           học viên
     * @param course         khóa học
     * @param studyDate      ngày học
     * @param minutesStudied số phút học ban đầu
     */
    public StudyActivity(User user, Course course, LocalDate studyDate, int minutesStudied) {
        this.user = user;
        this.course = course;
        this.studyDate = studyDate;
        this.minutesStudied = minutesStudied;
    }

    /** Callback JPA gán thời điểm tạo. */
    @PrePersist
    public void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        if (createdAt == null) createdAt = now;
        updatedAt = now;
    }

    /** Callback JPA cập nhật thời điểm sửa đổi. */
    @PreUpdate
    public void onUpdate() {
        updatedAt = LocalDateTime.now();
    }

    /**
     * Tích lũy thêm số phút học tập vào bản ghi của ngày hôm nay.
     *
     * @param minutes số phút học thêm
     */
    public void addMinutes(int minutes) {
        this.minutesStudied += minutes;
    }

    /** @return ID bản ghi hoạt động học tập. */
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    /** @return Học viên. */
    public User getUser() { return user; }
    public void setUser(User user) { this.user = user; }

    /** @return Khóa học. */
    public Course getCourse() { return course; }
    public void setCourse(Course course) { this.course = course; }

    /** @return Ngày học. */
    public LocalDate getStudyDate() { return studyDate; }
    public void setStudyDate(LocalDate studyDate) { this.studyDate = studyDate; }

    /** @return Số phút học trong ngày. */
    public int getMinutesStudied() { return minutesStudied; }
    public void setMinutesStudied(int minutesStudied) { this.minutesStudied = minutesStudied; }

    /** @return Thời điểm tạo. */
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    /** @return Thời điểm cập nhật. */
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
