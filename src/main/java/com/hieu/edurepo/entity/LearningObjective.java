package com.hieu.edurepo.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/**
 * Mục tiêu học tập (Learning Outcome / Objective) của khóa học trực tuyến.
 * <p>
 * Định nghĩa các chuẩn đầu ra kiến thức và kỹ năng mà học viên sẽ làm chủ sau khi hoàn thành khóa học.
 * Hỗ trợ thứ tự hiển thị tùy chỉnh (displayOrder).
 * </p>
 * <p>Bảng CSDL: {@code course_learning_objectives}</p>
 */
@Entity
@Table(name = "course_learning_objectives")
public class LearningObjective {

    /** Khóa chính tự động tăng của mục tiêu học tập. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Khóa học sở hữu mục tiêu này. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "course_id", nullable = false)
    private Course course;

    /** Nội dung mô tả mục tiêu học tập (tối đa 500 ký tự). */
    @Column(nullable = false, length = 500)
    private String content;

    /** Thứ tự hiển thị trong danh sách mục tiêu (bắt đầu từ 0). */
    @Column(name = "display_order", nullable = false)
    private int displayOrder = 0;

    /** Constructor mặc định cho JPA. */
    public LearningObjective() {}

    /**
     * Khởi tạo mục tiêu học tập với thông tin chi tiết.
     *
     * @param course       khóa học liên kết
     * @param content      nội dung mục tiêu
     * @param displayOrder thứ tự hiển thị
     */
    public LearningObjective(Course course, String content, int displayOrder) {
        this.course = course;
        this.content = content;
        this.displayOrder = displayOrder;
    }

    /** @return ID mục tiêu học tập. */
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    /** @return Khóa học liên kết. */
    public Course getCourse() { return course; }
    public void setCourse(Course course) { this.course = course; }

    /** @return Nội dung mục tiêu. */
    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }

    /** @return Thứ tự hiển thị. */
    public int getDisplayOrder() { return displayOrder; }
    public void setDisplayOrder(int displayOrder) { this.displayOrder = displayOrder; }
}
