package com.hieu.edurepo.entity;

import com.hieu.edurepo.enums.FeedbackRating;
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
 * Entity lưu trữ phản hồi đánh giá (Thumbs Up / Thumbs Down) của người dùng cho câu trả lời của trợ lý AI EduBot.
 * <p>
 * Thu thập dữ liệu chất lượng câu trả lời gồm: xếp hạng (UP / DOWN), lý do gắn cờ (sai kiến thức,
 * không liên quan, trích dẫn không chính xác), nhận xét chi tiết, địa chỉ IP của client
 * và tài khoản người dùng gửi phản hồi (nếu đã đăng nhập). Dữ liệu này dùng để tinh chỉnh mô hình và cải thiện prompt.
 * </p>
 * <p>Bảng CSDL: {@code chat_message_feedback}</p>
 */
@Entity
@Table(name = "chat_message_feedback", indexes = {
        @Index(name = "idx_feedback_message_id", columnList = "message_id"),
        @Index(name = "idx_feedback_user_id", columnList = "user_id")
})
public class ChatMessageFeedback {

    /** Khóa chính tự động tăng của bản ghi phản hồi. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Mã định danh của tin nhắn AI được phản hồi. */
    @Column(name = "message_id", nullable = false, length = 128)
    private String messageId;

    /** Người dùng gửi phản hồi (null nếu là khách vãng lai). */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id")
    private User user;

    /** Địa chỉ IP của client gửi phản hồi (hỗ trợ phân tích chống spam). */
    @Column(name = "client_ip", length = 64)
    private String clientIp;

    /** Mức đánh giá: UP (hữu ích) hoặc DOWN (chưa tốt). */
    @Enumerated(EnumType.STRING)
    @Column(name = "rating", nullable = false, length = 16)
    private FeedbackRating rating;

    /** Lý do cụ thể khi đánh giá không tốt (vd: INACCURATE, OUT_OF_SCOPE, NOT_HELPFUL). */
    @Column(name = "reason", length = 64)
    private String reason;

    /** Nhận xét góp ý chi tiết của người dùng. */
    @Column(name = "comment", length = 1000)
    private String comment;

    /** Thời điểm gửi phản hồi. */
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    /** Thời điểm cập nhật phản hồi gần nhất. */
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    /** Constructor mặc định cho JPA. */
    public ChatMessageFeedback() {
    }

    /**
     * Khởi tạo bản ghi đánh giá phản hồi đầy đủ thông tin.
     *
     * @param messageId mã tin nhắn AI
     * @param user      người dùng gửi phản hồi
     * @param clientIp  địa chỉ IP của client
     * @param rating    mức đánh giá UP/DOWN
     * @param reason    lý do đánh giá
     * @param comment   ý kiến đóng góp chi tiết
     */
    public ChatMessageFeedback(String messageId, User user, String clientIp, FeedbackRating rating, String reason, String comment) {
        this.messageId = messageId;
        this.user = user;
        this.clientIp = clientIp;
        this.rating = rating;
        this.reason = reason;
        this.comment = comment;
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

    /** @return ID bản ghi phản hồi. */
    public Long getId() {
        return id;
    }

    /** @return Mã tin nhắn AI được đánh giá. */
    public String getMessageId() {
        return messageId;
    }

    public void setMessageId(String messageId) {
        this.messageId = messageId;
    }

    /** @return Người dùng gửi đánh giá. */
    public User getUser() {
        return user;
    }

    public void setUser(User user) {
        this.user = user;
    }

    /** @return Địa chỉ IP client. */
    public String getClientIp() {
        return clientIp;
    }

    public void setClientIp(String clientIp) {
        this.clientIp = clientIp;
    }

    /** @return Mức đánh giá (UP/DOWN). */
    public FeedbackRating getRating() {
        return rating;
    }

    public void setRating(FeedbackRating rating) {
        this.rating = rating;
    }

    /** @return Lý do phản hồi. */
    public String getReason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = reason;
    }

    /** @return Ý kiến góp ý. */
    public String getComment() {
        return comment;
    }

    public void setComment(String comment) {
        this.comment = comment;
    }

    /** @return Thời điểm tạo. */
    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    /** @return Thời điểm cập nhật gần nhất. */
    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }
}
