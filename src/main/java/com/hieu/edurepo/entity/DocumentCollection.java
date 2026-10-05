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

import java.time.LocalDateTime;

/**
 * Thực thể bộ sưu tập học liệu theo chuyên đề do sinh viên tự tổ chức và quản lý (Personal Library Collection).
 * <p>
 * Người dùng có thể nhóm các tài liệu quan tâm theo từng thư mục/bộ sưu tập riêng (vd: "Ôn thi Giải tích", "Tài liệu Đồ án tốt nghiệp"),
 * kèm mô tả và kiểm soát thời gian cập nhật. Ràng buộc tên bộ sưu tập là duy nhất đối với mỗi tài khoản.
 * </p>
 * <p>Bảng CSDL: {@code document_collections}</p>
 */
@Entity
@Table(name = "document_collections", uniqueConstraints =
        @UniqueConstraint(name = "uk_collection_owner_name", columnNames = {"owner_id", "name"}))
public class DocumentCollection {

    /** Khóa chính tự động tăng của bộ sưu tập. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Người dùng sở hữu bộ sưu tập này. */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "owner_id", nullable = false)
    private User owner;

    /** Tên bộ sưu tập (tối đa 150 ký tự, không được trùng lặp trong cùng một tài khoản). */
    @Column(nullable = false, length = 150)
    private String name;

    /** Mô tả tóm tắt mục đích hoặc nội dung của bộ sưu tập. */
    @Column(length = 500)
    private String description;

    /** Thời điểm khởi tạo bộ sưu tập. */
    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    /** Thời điểm chỉnh sửa hoặc thêm tài liệu gần nhất. */
    @Column(nullable = false)
    private LocalDateTime updatedAt;

    /** Callback JPA gán thời điểm tạo và cập nhật ban đầu. */
    @PrePersist
    void onCreate() { createdAt = updatedAt = LocalDateTime.now(); }

    /** Callback JPA cập nhật thời điểm sửa đổi. */
    @PreUpdate
    void onUpdate() { updatedAt = LocalDateTime.now(); }

    /** @return ID bộ sưu tập. */
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    /** @return Người dùng sở hữu bộ sưu tập. */
    public User getOwner() { return owner; }
    public void setOwner(User owner) { this.owner = owner; }

    /** @return Tên bộ sưu tập. */
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    /** @return Mô tả bộ sưu tập. */
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    /** @return Thời điểm tạo. */
    public LocalDateTime getCreatedAt() { return createdAt; }

    /** @return Thời điểm cập nhật gần nhất. */
    public LocalDateTime getUpdatedAt() { return updatedAt; }
}
