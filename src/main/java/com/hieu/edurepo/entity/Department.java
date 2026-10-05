package com.hieu.edurepo.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Thực thể thông tin Bộ môn / Chuyên ngành đào tạo trực thuộc Khoa viện (Academic Department).
 * <p>
 * Đại diện cho các đơn vị chuyên môn trực tiếp quản lý chương trình giảng dạy và tài liệu chuyên ngành.
 * Bộ môn liên kết nhiều-một với {@link Faculty}. Hỗ trợ cờ kích hoạt {@code active} để tạm ngưng sử dụng khi tái cơ cấu.
 * </p>
 * <p>Bảng CSDL: {@code departments}</p>
 */
@Entity
@Table(name = "departments")
public class Department {

    /** Khóa chính tự động tăng của bộ môn. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Tên bộ môn (duy nhất, không được để trống, tối đa 150 ký tự). */
    @Column(nullable = false, unique = true)
    @NotBlank(message = "Tên bộ môn không được để trống")
    @Size(max = 150, message = "Tên bộ môn không được vượt quá 150 ký tự")
    private String name;

    /** Mô tả chi tiết về bộ môn hoặc định hướng chuyên môn. */
    @Size(max = 255, message = "Mô tả không được vượt quá 255 ký tự")
    private String description;

    /** Trạng thái hoạt động của bộ môn (true: đang hoạt động, false: tạm khóa). */
    private boolean active = true;

    /** Khoa viện đào tạo cấp trên mà bộ môn này trực thuộc. */
    @ManyToOne
    @JoinColumn(name = "faculty_id")
    private Faculty faculty;

    /** @return ID bộ môn. */
    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    /** @return Tên bộ môn. */
    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    /** @return Mô tả bộ môn. */
    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    /** @return Trạng thái hoạt động. */
    public boolean isActive() {
        return active;
    }

    public void setActive(boolean active) {
        this.active = active;
    }

    /** @return Khoa trực thuộc. */
    public Faculty getFaculty() { return faculty; }
    public void setFaculty(Faculty faculty) { this.faculty = faculty; }
}
