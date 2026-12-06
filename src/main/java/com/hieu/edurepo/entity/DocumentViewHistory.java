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
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.LocalDateTime;

/**
 * Thực thể lưu vết lịch sử các tài liệu người học đã mở đọc gần đây (Recently Viewed Documents).
 * <p>
 * Phục vụ tính năng gợi ý tài liệu học tập, hiển thị danh sách "Tài liệu xem gần đây" trên trang cá nhân
 * và tính toán độ phổ biến của tài liệu. Ràng buộc duy nhất theo cặp {@code user_id, document_id}.
 * </p>
 * <p>Bảng CSDL: {@code document_view_history}</p>
 */
@Entity
@Table(name = "document_view_history", uniqueConstraints =
        @UniqueConstraint(name = "uk_view_history_user_document", columnNames = {"user_id", "document_id"}))
public class DocumentViewHistory {

    /** Khóa chính tự động tăng của bản ghi lịch sử xem. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Người dùng đã xem tài liệu. */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    /** Tài liệu học liệu được xem. */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "document_id", nullable = false)
    private Document document;

    /** Thời điểm xem tài liệu gần nhất. */
    @Column(nullable = false)
    private LocalDateTime viewedAt;

    /** Số lượt người dùng này đã mở xem tài liệu (mặc định là 1). */
    @Column(nullable = false)
    private long viewCount = 1;

    /** Callback JPA tự động gán thời điểm xem nếu chưa có. */
    @PrePersist
    void onCreate() {
        if (viewedAt == null) viewedAt = LocalDateTime.now();
    }

    /** @return ID bản ghi lịch sử xem. */
    public Long getId() { return id; }

    /** @return Người dùng đã xem tài liệu. */
    public User getUser() { return user; }
    public void setUser(User user) { this.user = user; }

    /** @return Tài liệu học liệu được xem. */
    public Document getDocument() { return document; }
    public void setDocument(Document document) { this.document = document; }

    /** @return Thời điểm xem gần nhất. */
    public LocalDateTime getViewedAt() { return viewedAt; }
    public void setViewedAt(LocalDateTime viewedAt) { this.viewedAt = viewedAt; }

    /** @return Tổng số lượt xem của người dùng với tài liệu này. */
    public long getViewCount() { return viewCount; }
    public void setViewCount(long viewCount) { this.viewCount = viewCount; }
}
