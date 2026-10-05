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
 * Kỹ năng đạt được sau khóa học (Course Acquired Skill - dạng nhãn tag/chip).
 * <p>
 * Lưu trữ danh sách kỹ năng thực tế mà người học tích lũy được (vd: "Spring Boot", "RESTful API", "Prompt Engineering").
 * Giúp học viên tìm kiếm và lọc các khóa học phù hợp với định hướng nghề nghiệp.
 * </p>
 * <p>Bảng CSDL: {@code course_skills}</p>
 */
@Entity
@Table(name = "course_skills")
public class CourseSkill {

    /** Khóa chính tự động tăng của kỹ năng khóa học. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Khóa học cung cấp kỹ năng này. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "course_id", nullable = false)
    private Course course;

    /** Tên kỹ năng (vd: Java Core, Git, Docker, tối đa 100 ký tự). */
    @Column(name = "skill_name", nullable = false, length = 100)
    private String skillName;

    /** Thứ tự hiển thị kỹ năng trong giao diện khóa học. */
    @Column(name = "display_order", nullable = false)
    private int displayOrder = 0;

    /** Constructor mặc định cho JPA. */
    public CourseSkill() {}

    /**
     * Khởi tạo kỹ năng khóa học với tên và thứ tự hiển thị.
     *
     * @param course       khóa học liên kết
     * @param skillName    tên kỹ năng
     * @param displayOrder thứ tự sắp xếp
     */
    public CourseSkill(Course course, String skillName, int displayOrder) {
        this.course = course;
        this.skillName = skillName;
        this.displayOrder = displayOrder;
    }

    /** @return ID kỹ năng. */
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    /** @return Khóa học liên kết. */
    public Course getCourse() { return course; }
    public void setCourse(Course course) { this.course = course; }

    /** @return Tên kỹ năng. */
    public String getSkillName() { return skillName; }
    public void setSkillName(String skillName) { this.skillName = skillName; }

    /** @return Thứ tự sắp xếp hiển thị. */
    public int getDisplayOrder() { return displayOrder; }
    public void setDisplayOrder(int displayOrder) { this.displayOrder = displayOrder; }
}
