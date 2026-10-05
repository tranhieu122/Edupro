package com.hieu.edurepo.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Thực thể đại diện cho Khoa viện đào tạo trong trường đại học (Academic Faculty / School).
 * <p>
 * Quản lý danh mục các khoa đầu ngành (ví dụ: Khoa Công nghệ thông tin, Khoa Kinh tế, v.v.),
 * là đơn vị cha chứa các {@link Department} (Bộ môn) và liên kết với các tài liệu, khóa học trực thuộc.
 * </p>
 * <p>Bảng CSDL: {@code faculties}</p>
 */
@Entity
@Table(name = "faculties")
public class Faculty {

    /** Khóa chính tự động tăng của Khoa viện. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Tên khoa viện đào tạo (duy nhất, không được để trống, tối đa 150 ký tự). */
    @NotBlank(message = "Tên khoa không được để trống")
    @Size(max = 150, message = "Tên khoa không được vượt quá 150 ký tự")
    @Column(nullable = false, unique = true)
    private String name;

    /** Mô tả ngắn gọn về khoa viện đào tạo. */
    @Size(max = 255, message = "Mô tả không được vượt quá 255 ký tự")
    private String description;

    /** Trạng thái hoạt động (true: đang hoạt động, false: đã ngưng sử dụng). */
    private boolean active = true;

    /** @return ID khoa viện. */
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    /** @return Tên khoa viện. */
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    /** @return Mô tả khoa viện. */
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    /** @return Trạng thái hoạt động. */
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
}
