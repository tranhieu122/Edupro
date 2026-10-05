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
 * Công cụ / phần mềm / công nghệ được học và thực hành trong khóa học (Course Tool / Tech Stack).
 * <p>
 * Lưu trữ danh sách công cụ phần mềm hoặc thư viện sử dụng trong khóa học (vd: "IntelliJ IDEA", "Postman", "Maven", "MySQL").
 * Giúp người học chuẩn bị môi trường thực hành trước khi tham gia khóa học.
 * </p>
 * <p>Bảng CSDL: {@code course_tools}</p>
 */
@Entity
@Table(name = "course_tools")
public class CourseTool {

    /** Khóa chính tự động tăng của công cụ khóa học. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Khóa học sử dụng công cụ này. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "course_id", nullable = false)
    private Course course;

    /** Tên công cụ / công nghệ (tối đa 100 ký tự). */
    @Column(name = "tool_name", nullable = false, length = 100)
    private String toolName;

    /** Thứ tự hiển thị công cụ trong trang chi tiết khóa học. */
    @Column(name = "display_order", nullable = false)
    private int displayOrder = 0;

    /** Constructor mặc định cho JPA. */
    public CourseTool() {}

    /**
     * Khởi tạo công cụ khóa học với tên và thứ tự hiển thị.
     *
     * @param course       khóa học liên kết
     * @param toolName     tên công cụ phần mềm
     * @param displayOrder thứ tự sắp xếp hiển thị
     */
    public CourseTool(Course course, String toolName, int displayOrder) {
        this.course = course;
        this.toolName = toolName;
        this.displayOrder = displayOrder;
    }

    /** @return ID công cụ. */
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    /** @return Khóa học liên kết. */
    public Course getCourse() { return course; }
    public void setCourse(Course course) { this.course = course; }

    /** @return Tên công cụ. */
    public String getToolName() { return toolName; }
    public void setToolName(String toolName) { this.toolName = toolName; }

    /** @return Thứ tự sắp xếp hiển thị. */
    public int getDisplayOrder() { return displayOrder; }
    public void setDisplayOrder(int displayOrder) { this.displayOrder = displayOrder; }
}
