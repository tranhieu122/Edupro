package com.hieu.edurepo.entity;

import com.hieu.edurepo.enums.ChatScopeType;
import com.hieu.edurepo.enums.ChatSessionStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

/**
 * Entity đại diện cho một phiên hội thoại giữa người dùng và trợ lý AI EduBot.
 * <p>
 * Mỗi phiên chat có thể thuộc phạm vi toàn cục (GLOBAL - hỏi đáp trên toàn bộ kho tài liệu EduRepo)
 * hoặc phạm vi cục bộ trên một tài liệu cụ thể (DOCUMENT - hỏi đáp đào sâu trên nội dung tài liệu được mở).
 * Quản lý trạng thái hoạt động (ACTIVE / ARCHIVED / DELETED) và lịch sử cập nhật tin nhắn.
 * </p>
 * <p>Bảng CSDL: {@code chat_session}</p>
 */
@Entity
@Table(name = "chat_session", indexes = {
        @Index(name = "idx_chat_session_user_status_updated", columnList = "user_id, status, updated_at DESC")
})
public class ChatSession {

    /** Khóa chính tự động tăng của phiên chat. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Người dùng sở hữu phiên hội thoại này. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    /** Tiêu đề của phiên hội thoại (tự động tóm tắt từ câu hỏi đầu tiên hoặc do người dùng sửa). */
    @Column(name = "title", nullable = false, length = 255)
    private String title;

    /** Phạm vi hội thoại: GLOBAL (toàn hệ thống) hoặc DOCUMENT (tài liệu cụ thể). */
    @Enumerated(EnumType.STRING)
    @Column(name = "scope_type", nullable = false, length = 32)
    private ChatScopeType scopeType = ChatScopeType.GLOBAL;

    /** Tài liệu được ghim phạm vi hỏi đáp (nếu scopeType là DOCUMENT, ngược lại null). */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "scoped_document_id")
    private Document scopedDocument;

    /** Trạng thái phiên hội thoại: ACTIVE, ARCHIVED, hoặc DELETED. */
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private ChatSessionStatus status = ChatSessionStatus.ACTIVE;

    /** Thời điểm khởi tạo phiên chat. */
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    /** Thời điểm có tin nhắn mới hoặc cập nhật trạng thái gần nhất. */
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    /** Constructor mặc định cho JPA. */
    public ChatSession() {
    }

    /**
     * Khởi tạo một phiên hội thoại mới với các thông số phạm vi.
     *
     * @param user           người dùng sở hữu phiên
     * @param title          tiêu đề phiên chat
     * @param scopeType      loại phạm vi (GLOBAL / DOCUMENT)
     * @param scopedDocument tài liệu được ghim nếu có
     */
    public ChatSession(User user, String title, ChatScopeType scopeType, Document scopedDocument) {
        this.user = user;
        this.title = title;
        this.scopeType = scopeType != null ? scopeType : ChatScopeType.GLOBAL;
        this.scopedDocument = scopedDocument;
        this.status = ChatSessionStatus.ACTIVE;
    }

    /** Callback gán thời điểm tạo khi persist. */
    @PrePersist
    void onCreate() {
        this.createdAt = LocalDateTime.now();
        this.updatedAt = this.createdAt;
    }

    /** Callback cập nhật thời điểm sửa đổi. */
    @PreUpdate
    void onUpdate() {
        this.updatedAt = LocalDateTime.now();
    }

    /**
     * Làm mới mốc thời gian cập nhật phiên chat khi có tương tác mới.
     */
    public void touch() {
        this.updatedAt = LocalDateTime.now();
    }

    /** @return ID phiên chat. */
    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    /** @return Người dùng sở hữu phiên. */
    public User getUser() {
        return user;
    }

    public void setUser(User user) {
        this.user = user;
    }

    /** @return Tiêu đề phiên chat. */
    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    /** @return Loại phạm vi hội thoại. */
    public ChatScopeType getScopeType() {
        return scopeType;
    }

    public void setScopeType(ChatScopeType scopeType) {
        this.scopeType = scopeType;
    }

    /** @return Tài liệu được ghim phạm vi. */
    public Document getScopedDocument() {
        return scopedDocument;
    }

    public void setScopedDocument(Document scopedDocument) {
        this.scopedDocument = scopedDocument;
    }

    /** @return Trạng thái phiên chat. */
    public ChatSessionStatus getStatus() {
        return status;
    }

    public void setStatus(ChatSessionStatus status) {
        this.status = status;
    }

    /** @return Thời điểm tạo phiên. */
    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    /** @return Thời điểm cập nhật phiên. */
    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}
