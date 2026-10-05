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
 * Thực thể lưu trữ lịch sử các phiên bản tệp tin đính kèm của tài liệu (Document Versioning).
 * <p>
 * Cho phép tác giả cập nhật bản thảo tài liệu mới mà vẫn bảo tồn lịch sử các phiên bản trước đó
 * (versionNumber, filePath, fileSize, mã băm toàn vẹn checksum SHA-256, ghi chú thay đổi changeNote
 * và cờ đánh dấu phiên bản hiện hành currentVersion).
 * </p>
 * <p>Bảng CSDL: {@code document_versions}</p>
 */
@Entity
@Table(name = "document_versions", uniqueConstraints =
        @UniqueConstraint(name = "uk_document_version_number", columnNames = {"document_id", "version_number"}))
public class DocumentVersion {

    /** Khóa chính tự động tăng của bản ghi phiên bản. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Tài liệu học liệu mà phiên bản này trực thuộc. */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "document_id", nullable = false)
    private Document document;

    /** Số thứ tự phiên bản (1, 2, 3...). */
    @Column(name = "version_number", nullable = false)
    private int versionNumber;

    /** Tên tệp tin gốc khi tải lên. */
    @Column(nullable = false)
    private String fileName;

    /** Đường dẫn lưu trữ tệp tin trên hệ thống máy chủ / cloud storage. */
    @Column(nullable = false)
    private String filePath;

    /** Loại MIME của tệp tin (vd: application/pdf). */
    private String fileType;

    /** Kích thước tệp tin tính bằng byte. */
    private Long fileSize;

    /** Chuỗi mã băm kiểm tra tính toàn vẹn của tệp (SHA-256). */
    @Column(length = 64)
    private String checksum;

    /** Ghi chú giải thích những nội dung đã thay đổi trong phiên bản này. */
    @Column(length = 1000)
    private String changeNote;

    /** Cờ đánh dấu đây có phải là phiên bản mới nhất đang được công bố hay không. */
    @Column(nullable = false)
    private boolean currentVersion;

    /** Người dùng đã đăng tải phiên bản này. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by")
    private User createdBy;

    /** Thời điểm phiên bản được tạo. */
    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    /** Callback JPA tự động gán thời điểm tạo nếu chưa có. */
    @PrePersist
    void onCreate() {
        if (createdAt == null) createdAt = LocalDateTime.now();
    }

    /** @return ID phiên bản. */
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    /** @return Tài liệu gốc. */
    public Document getDocument() { return document; }
    public void setDocument(Document document) { this.document = document; }

    /** @return Số thứ tự phiên bản. */
    public int getVersionNumber() { return versionNumber; }
    public void setVersionNumber(int versionNumber) { this.versionNumber = versionNumber; }

    /** @return Tên tệp gốc. */
    public String getFileName() { return fileName; }
    public void setFileName(String fileName) { this.fileName = fileName; }

    /** @return Đường dẫn tệp. */
    public String getFilePath() { return filePath; }
    public void setFilePath(String filePath) { this.filePath = filePath; }

    /** @return Loại MIME tệp. */
    public String getFileType() { return fileType; }
    public void setFileType(String fileType) { this.fileType = fileType; }

    /** @return Kích thước tệp (bytes). */
    public Long getFileSize() { return fileSize; }
    public void setFileSize(Long fileSize) { this.fileSize = fileSize; }

    /** @return Mã băm SHA-256. */
    public String getChecksum() { return checksum; }
    public void setChecksum(String checksum) { this.checksum = checksum; }

    /** @return Ghi chú thay đổi. */
    public String getChangeNote() { return changeNote; }
    public void setChangeNote(String changeNote) { this.changeNote = changeNote; }

    /** @return Có phải phiên bản hiện hành không. */
    public boolean isCurrentVersion() { return currentVersion; }
    public void setCurrentVersion(boolean currentVersion) { this.currentVersion = currentVersion; }

    /** @return Người tạo phiên bản. */
    public User getCreatedBy() { return createdBy; }
    public void setCreatedBy(User createdBy) { this.createdBy = createdBy; }

    /** @return Thời điểm tạo phiên bản. */
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
