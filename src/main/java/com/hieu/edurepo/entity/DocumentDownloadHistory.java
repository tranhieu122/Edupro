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
 * Thực thể ghi nhận lịch sử các lượt tải tệp tài liệu về máy tính của người dùng (Document Download Tracking).
 * <p>
 * Lưu lại thông tin người dùng, tài liệu được tải, thời điểm tải gần nhất và tổng số lượt tải
 * của người dùng đó đối với tài liệu cụ thể. Ràng buộc duy nhất theo cặp {@code user_id, document_id}.
 * </p>
 * <p>Bảng CSDL: {@code document_download_history}</p>
 */
@Entity
@Table(name = "document_download_history", uniqueConstraints =
        @UniqueConstraint(name = "uk_download_history_user_document", columnNames = {"user_id", "document_id"}))
public class DocumentDownloadHistory {

    /** Khóa chính tự động tăng của bản ghi lịch sử tải. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Người dùng thực hiện tải tài liệu. */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    /** Tài liệu học liệu được tải xuống. */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "document_id", nullable = false)
    private Document document;

    /** Thời điểm tải tài liệu gần đây nhất. */
    @Column(nullable = false)
    private LocalDateTime downloadedAt;

    /** Số lượt người dùng này đã tải tài liệu này (mặc định là 1). */
    @Column(nullable = false)
    private long downloadCount = 1;

    /** Callback JPA tự động gán thời điểm tải nếu chưa có. */
    @PrePersist
    void onCreate() {
        if (downloadedAt == null) downloadedAt = LocalDateTime.now();
    }

    /** @return ID bản ghi lịch sử tải. */
    public Long getId() { return id; }

    /** @return Người dùng đã tải tài liệu. */
    public User getUser() { return user; }
    public void setUser(User user) { this.user = user; }

    /** @return Tài liệu được tải. */
    public Document getDocument() { return document; }
    public void setDocument(Document document) { this.document = document; }

    /** @return Thời điểm tải gần nhất. */
    public LocalDateTime getDownloadedAt() { return downloadedAt; }
    public void setDownloadedAt(LocalDateTime downloadedAt) { this.downloadedAt = downloadedAt; }

    /** @return Tổng số lượt tải của người dùng. */
    public long getDownloadCount() { return downloadCount; }
    public void setDownloadCount(long downloadCount) { this.downloadCount = downloadCount; }
}
