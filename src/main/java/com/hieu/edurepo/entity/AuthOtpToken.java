package com.hieu.edurepo.entity;

import com.hieu.edurepo.enums.OtpPurpose;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

/**
 * Thực thể lưu trữ mã xác thực OTP dùng một lần (Auth OTP Token).
 * <p>
 * Phục vụ quy trình xác thực email khi đăng ký tài khoản mới và cấp quyền đặt lại mật khẩu an toàn.
 * Mã OTP được mã hóa bằng hàm băm mật mã (codeHash), hỗ trợ cơ chế giới hạn số lần thử (rate-limiting / attempts),
 * thời gian hết hạn (expiresAt), thời gian chờ gửi lại (resendAvailableAt) và ghi nhận thời điểm sử dụng (consumedAt).
 * </p>
 * <p>Bảng CSDL: {@code auth_otp_tokens}</p>
 */
@Entity
@Table(name = "auth_otp_tokens")
public class AuthOtpToken {

    /** Khóa chính tự động tăng của bản ghi OTP. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Địa chỉ email của người dùng yêu cầu mã OTP. */
    @Column(nullable = false, length = 255)
    private String email;

    /** Mục đích phát hành OTP (REGISTER_VERIFY hoặc PASSWORD_RESET). */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private OtpPurpose purpose;

    /** Chuỗi băm mật mã của mã OTP (không lưu OTP dạng văn bản thuần nhằm bảo mật tối đa). */
    @Column(nullable = false, length = 88)
    private String codeHash;

    /** Số lần người dùng đã nhập sai mã OTP (dùng để chống tấn công brute-force). */
    @Column(nullable = false)
    private int attempts;

    /** Thời điểm mã OTP hết hiệu lực (thường là 5-15 phút sau khi tạo). */
    @Column(nullable = false)
    private LocalDateTime expiresAt;

    /** Thời điểm sớm nhất người dùng được phép yêu cầu gửi lại OTP (cooldown, thường 60 giây). */
    @Column(nullable = false)
    private LocalDateTime resendAvailableAt;

    /** Thời điểm tạo mã OTP. */
    @Column(nullable = false)
    private LocalDateTime createdAt;

    /** Thời điểm cập nhật trạng thái bản ghi gần nhất. */
    @Column(nullable = false)
    private LocalDateTime updatedAt;

    /** Thời điểm mã OTP đã được người dùng sử dụng thành công (null nếu chưa dùng). */
    private LocalDateTime consumedAt;

    /** @return ID bản ghi OTP. */
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    /** @return Địa chỉ email yêu cầu. */
    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }

    /** @return Mục đích phát hành OTP. */
    public OtpPurpose getPurpose() { return purpose; }
    public void setPurpose(OtpPurpose purpose) { this.purpose = purpose; }

    /** @return Chuỗi băm mật mã của mã OTP. */
    public String getCodeHash() { return codeHash; }
    public void setCodeHash(String codeHash) { this.codeHash = codeHash; }

    /** @return Số lần đã nhập sai. */
    public int getAttempts() { return attempts; }
    public void setAttempts(int attempts) { this.attempts = attempts; }

    /** @return Thời điểm hết hạn. */
    public LocalDateTime getExpiresAt() { return expiresAt; }
    public void setExpiresAt(LocalDateTime expiresAt) { this.expiresAt = expiresAt; }

    /** @return Thời điểm có thể gửi lại. */
    public LocalDateTime getResendAvailableAt() { return resendAvailableAt; }
    public void setResendAvailableAt(LocalDateTime resendAvailableAt) { this.resendAvailableAt = resendAvailableAt; }

    /** @return Thời điểm tạo. */
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    /** @return Thời điểm cập nhật. */
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }

    /** @return Thời điểm đã sử dụng. */
    public LocalDateTime getConsumedAt() { return consumedAt; }
    public void setConsumedAt(LocalDateTime consumedAt) { this.consumedAt = consumedAt; }
}
