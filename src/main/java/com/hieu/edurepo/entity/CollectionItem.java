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
 * Thực thể liên kết giữa tài liệu học liệu và bộ sưu tập cá nhân của người học.
 * <p>
 * Lưu trữ mối quan hệ nhiều-nhiều giữa {@link DocumentCollection} và {@link Document},
 * kèm ràng buộc duy nhất (unique constraint) đảm bảo một tài liệu chỉ xuất hiện một lần trong một bộ sưu tập.
 * </p>
 * <p>Bảng CSDL: {@code collection_items}</p>
 */
@Entity
@Table(name = "collection_items", uniqueConstraints =
        @UniqueConstraint(name = "uk_collection_item", columnNames = {"collection_id", "document_id"}))
public class CollectionItem {

    /** Khóa chính tự động tăng của mục trong bộ sưu tập. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Bộ sưu tập chứa tài liệu này. */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "collection_id", nullable = false)
    private DocumentCollection collection;

    /** Tài liệu học liệu được lưu vào bộ sưu tập. */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "document_id", nullable = false)
    private Document document;

    /** Thời điểm tài liệu được thêm vào bộ sưu tập. */
    @Column(nullable = false, updatable = false)
    private LocalDateTime addedAt;

    /** Callback JPA gán thời điểm thêm. */
    @PrePersist
    void onCreate() { addedAt = LocalDateTime.now(); }

    /** @return ID mục bộ sưu tập. */
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    /** @return Bộ sưu tập sở hữu. */
    public DocumentCollection getCollection() { return collection; }
    public void setCollection(DocumentCollection collection) { this.collection = collection; }

    /** @return Tài liệu học liệu liên kết. */
    public Document getDocument() { return document; }
    public void setDocument(Document document) { this.document = document; }

    /** @return Thời điểm thêm vào bộ sưu tập. */
    public LocalDateTime getAddedAt() { return addedAt; }
}
