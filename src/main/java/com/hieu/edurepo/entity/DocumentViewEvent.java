package com.hieu.edurepo.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

/**
 * Sự kiện lượt xem học liệu theo thời gian thực tế để phục vụ thống kê và xếp hạng theo kỳ.
 *
 * <p>Khác với {@link DocumentViewHistory} (chỉ lưu lần xem gần nhất của từng tài khoản cho trang
 * "Đã xem gần đây"), bảng {@code document_view_events} lưu từng sự kiện xem hợp lệ đã qua
 * bộ lọc chống spam cho cả người dùng đăng nhập và khách vãng lai.</p>
 */
@Entity
@Table(
        name = "document_view_events",
        indexes = {
                @Index(name = "idx_view_events_time_doc", columnList = "occurred_at, document_id"),
                @Index(name = "idx_view_events_doc_time", columnList = "document_id, occurred_at"),
                @Index(name = "idx_view_events_dedup", columnList = "document_id, actor_fingerprint, occurred_at")
        }
)
public class DocumentViewEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "document_id", nullable = false)
    private Document document;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id")
    private User user;

    @Column(name = "actor_fingerprint", nullable = false, length = 64)
    private String actorFingerprint;

    @Column(name = "occurred_at", nullable = false, updatable = false)
    private LocalDateTime occurredAt;

    @PrePersist
    void onCreate() {
        if (occurredAt == null) {
            occurredAt = LocalDateTime.now();
        }
    }

    public Long getId() {
        return id;
    }

    public Document getDocument() {
        return document;
    }

    public void setDocument(Document document) {
        this.document = document;
    }

    public User getUser() {
        return user;
    }

    public void setUser(User user) {
        this.user = user;
    }

    public String getActorFingerprint() {
        return actorFingerprint;
    }

    public void setActorFingerprint(String actorFingerprint) {
        this.actorFingerprint = actorFingerprint;
    }

    public LocalDateTime getOccurredAt() {
        return occurredAt;
    }

    public void setOccurredAt(LocalDateTime occurredAt) {
        this.occurredAt = occurredAt;
    }
}
