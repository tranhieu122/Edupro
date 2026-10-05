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
 * Câu hỏi thường gặp (Course FAQ) giải đáp thắc mắc của học viên liên quan đến khóa học.
 * <p>
 * Lưu trữ cặp câu hỏi - câu trả lời (question - answer) để hiển thị trong mục FAQ của trang khóa học,
 * giúp giải đáp trước các băn khoăn về yêu cầu đầu vào, quyền lợi học tập hoặc tài liệu học liệu đính kèm.
 * </p>
 * <p>Bảng CSDL: {@code course_faqs}</p>
 */
@Entity
@Table(name = "course_faqs")
public class CourseFAQ {

    /** Khóa chính tự động tăng của câu hỏi FAQ. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Khóa học sở hữu câu hỏi FAQ này. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "course_id", nullable = false)
    private Course course;

    /** Nội dung câu hỏi (tối đa 500 ký tự). */
    @Column(nullable = false, length = 500)
    private String question;

    /** Nội dung câu trả lời chi tiết (lưu dưới dạng TEXT). */
    @Column(nullable = false, columnDefinition = "TEXT")
    private String answer;

    /** Thứ tự sắp xếp hiển thị câu hỏi trong danh sách FAQ. */
    @Column(name = "display_order", nullable = false)
    private int displayOrder = 0;

    /** Constructor mặc định cho JPA. */
    public CourseFAQ() {}

    /**
     * Khởi tạo một câu hỏi FAQ đầy đủ thông tin.
     *
     * @param course       khóa học liên kết
     * @param question     nội dung câu hỏi
     * @param answer       nội dung câu trả lời
     * @param displayOrder thứ tự hiển thị
     */
    public CourseFAQ(Course course, String question, String answer, int displayOrder) {
        this.course = course;
        this.question = question;
        this.answer = answer;
        this.displayOrder = displayOrder;
    }

    /** @return ID câu hỏi FAQ. */
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    /** @return Khóa học liên kết. */
    public Course getCourse() { return course; }
    public void setCourse(Course course) { this.course = course; }

    /** @return Nội dung câu hỏi. */
    public String getQuestion() { return question; }
    public void setQuestion(String question) { this.question = question; }

    /** @return Nội dung câu trả lời. */
    public String getAnswer() { return answer; }
    public void setAnswer(String answer) { this.answer = answer; }

    /** @return Thứ tự hiển thị. */
    public int getDisplayOrder() { return displayOrder; }
    public void setDisplayOrder(int displayOrder) { this.displayOrder = displayOrder; }
}
