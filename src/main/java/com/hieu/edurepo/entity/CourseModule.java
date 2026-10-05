package com.hieu.edurepo.entity;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Chương / Học phần trong một khóa học trực tuyến (Course Module / Curriculum Chapter).
 * <p>
 * Đóng vai trò phân nhóm logic các bài học theo từng chủ đề hoặc tuần học.
 * Quản lý thứ tự hiển thị của chương (displayOrder), thời lượng ước tính tổng thể (estimatedDurationMinutes)
 * và danh sách các bài học con (CourseLesson) được sắp xếp tăng dần theo thứ tự.
 * </p>
 * <p>Bảng CSDL: {@code course_modules}</p>
 */
@Entity
@Table(name = "course_modules")
public class CourseModule {

    /** Khóa chính tự động tăng của chương học. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Khóa học chứa chương học này. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "course_id", nullable = false)
    private Course course;

    /** Tiêu đề của chương học (vd: "Chương 1: Tổng quan và Thiết lập Môi trường"). */
    @Column(nullable = false)
    private String title;

    /** Mô tả chi tiết nội dung hoặc mục tiêu của chương học. */
    @Column(columnDefinition = "TEXT")
    private String description;

    /** Thứ tự sắp xếp hiển thị chương học trong khóa học. */
    @Column(name = "display_order", nullable = false)
    private int displayOrder = 0;

    /** Thời lượng ước tính để học hết chương này (tính bằng phút). */
    @Column(name = "estimated_duration_minutes")
    private int estimatedDurationMinutes = 0;

    /** Thời điểm tạo chương học. */
    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    /** Thời điểm cập nhật chương học gần nhất. */
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    /** Danh sách các bài học thuộc chương này, sắp xếp tăng dần theo thứ tự displayOrder. */
    @OneToMany(mappedBy = "module", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("displayOrder ASC")
    private List<CourseLesson> lessons = new ArrayList<>();

    /** Constructor mặc định cho JPA. */
    public CourseModule() {}

    /** Callback gán thời điểm tạo khi persist. */
    @PrePersist
    public void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        if (createdAt == null) createdAt = now;
        updatedAt = now;
    }

    /** Callback cập nhật thời điểm sửa đổi. */
    @PreUpdate
    public void onUpdate() {
        updatedAt = LocalDateTime.now();
    }

    /**
     * Lấy tổng số lượng bài học có trong chương.
     *
     * @return số bài học
     */
    public int getLessonCount() {
        return lessons != null ? lessons.size() : 0;
    }

    /** @return ID chương học. */
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    /** @return Khóa học sở hữu. */
    public Course getCourse() { return course; }
    public void setCourse(Course course) { this.course = course; }

    /** @return Tiêu đề chương học. */
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    /** @return Mô tả chương học. */
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    /** @return Thứ tự sắp xếp. */
    public int getDisplayOrder() { return displayOrder; }
    public void setDisplayOrder(int displayOrder) { this.displayOrder = displayOrder; }

    /** @return Thời lượng ước tính (phút). */
    public int getEstimatedDurationMinutes() { return estimatedDurationMinutes; }
    public void setEstimatedDurationMinutes(int estimatedDurationMinutes) { this.estimatedDurationMinutes = estimatedDurationMinutes; }

    /** @return Thời điểm tạo. */
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    /** @return Thời điểm cập nhật. */
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }

    /** @return Danh sách bài học trong chương. */
    public List<CourseLesson> getLessons() { return lessons; }
    public void setLessons(List<CourseLesson> lessons) { this.lessons = lessons; }
}
