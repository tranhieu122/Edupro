package com.hieu.edurepo.entity;

import com.hieu.edurepo.enums.ChatSenderType;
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
import jakarta.persistence.Table;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;

/**
 * Entity lưu trữ từng tin nhắn trong một phiên hội thoại giữa người dùng và trợ lý AI EduBot.
 * <p>
 * Lưu vết người gửi (USER, ASSISTANT, SYSTEM), nội dung văn bản Markdown, các đoạn trích dẫn nguồn
 * học liệu từ kho tài liệu dưới dạng JSON (citationsJson), đánh giá phản hồi (thumbs up/down)
 * và mã tin nhắn client (clientMessageId) phục vụ chống trùng lặp dữ liệu (idempotency).
 * </p>
 * <p>Bảng CSDL: {@code chat_message}</p>
 */
@Entity
@Table(name = "chat_message", indexes = {
        @Index(name = "idx_chat_message_session_created", columnList = "session_id, created_at ASC"),
        @Index(name = "idx_chat_message_client_id", columnList = "client_message_id")
})
public class ChatMessage {

    /** Khóa chính tự động tăng của tin nhắn. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Phiên hội thoại chứa tin nhắn này. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "session_id", nullable = false)
    private ChatSession session;

    /** Loại chủ thể gửi tin nhắn: USER, ASSISTANT hoặc SYSTEM. */
    @Enumerated(EnumType.STRING)
    @Column(name = "sender_type", nullable = false, length = 32)
    private ChatSenderType senderType;

    /** Nội dung tin nhắn dạng văn bản/Markdown (lưu dưới dạng MEDIUMTEXT). */
    @Column(name = "content", nullable = false, columnDefinition = "MEDIUMTEXT")
    private String content;

    /** Chuỗi JSON lưu trữ danh sách trích dẫn nguồn tài liệu học thuật tham khảo. */
    @Column(name = "citations_json", columnDefinition = "JSON")
    private String citationsJson;

    /** Điểm đánh giá độ hữu ích của câu trả lời (+1 Thumbs Up, -1 Thumbs Down, null nếu chưa đánh giá). */
    @Column(name = "feedback_rating")
    @JdbcTypeCode(SqlTypes.TINYINT)
    private Integer feedbackRating;

    /** Mã định danh tin nhắn phía Client sinh ra nhằm chống gửi trùng lặp mạng (idempotency key). */
    @Column(name = "client_message_id", length = 128)
    private String clientMessageId;

    /** Thời điểm tin nhắn được tạo trong hệ thống. */
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    /** Constructor mặc định cho JPA. */
    public ChatMessage() {
    }

    /**
     * Khởi tạo một tin nhắn chat đầy đủ thông tin.
     *
     * @param session         phiên hội thoại liên kết
     * @param senderType      loại chủ thể gửi tin nhắn
     * @param content         nội dung tin nhắn
     * @param citationsJson   danh sách trích dẫn nguồn định dạng JSON
     * @param clientMessageId mã định danh phía client
     */
    public ChatMessage(ChatSession session, ChatSenderType senderType, String content, String citationsJson, String clientMessageId) {
        this.session = session;
        this.senderType = senderType;
        this.content = content;
        this.citationsJson = citationsJson;
        this.clientMessageId = clientMessageId;
    }

    /** Callback gán thời điểm tạo khi persist. */
    @PrePersist
    void onCreate() {
        this.createdAt = LocalDateTime.now();
    }

    /** @return ID tin nhắn. */
    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    /** @return Phiên hội thoại. */
    public ChatSession getSession() {
        return session;
    }

    public void setSession(ChatSession session) {
        this.session = session;
    }

    /** @return Loại chủ thể gửi. */
    public ChatSenderType getSenderType() {
        return senderType;
    }

    public void setSenderType(ChatSenderType senderType) {
        this.senderType = senderType;
    }

    /** @return Nội dung tin nhắn. */
    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
    }

    /** @return JSON trích dẫn nguồn tài liệu. */
    public String getCitationsJson() {
        return citationsJson;
    }

    public void setCitationsJson(String citationsJson) {
        this.citationsJson = citationsJson;
    }

    /** @return Điểm đánh giá phản hồi. */
    public Integer getFeedbackRating() {
        return feedbackRating;
    }

    public void setFeedbackRating(Integer feedbackRating) {
        this.feedbackRating = feedbackRating;
    }

    /** @return Mã định danh phía client. */
    public String getClientMessageId() {
        return clientMessageId;
    }

    public void setClientMessageId(String clientMessageId) {
        this.clientMessageId = clientMessageId;
    }

    /** @return Thời điểm gửi tin nhắn. */
    public LocalDateTime getCreatedAt() {
        return createdAt;
    }
}
