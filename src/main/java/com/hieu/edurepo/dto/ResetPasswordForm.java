package com.hieu.edurepo.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Biểu mẫu DTO thiết lập mật khẩu mới sau khi xác thực mã OTP thành công.
 */
public class ResetPasswordForm {

    /** Mật khẩu mới mong muốn (bắt buộc, tối thiểu 8 ký tự) */
    @NotBlank(message = "Mật khẩu không được để trống")
    @Size(min = 8, message = "Mật khẩu phải có ít nhất 8 ký tự")
    private String password;

    /** Xác nhận lại mật khẩu mới để đảm bảo tính chính xác */
    @NotBlank(message = "Vui lòng xác nhận mật khẩu")
    private String confirmPassword;

    public String getPassword() { return password; }
    public void setPassword(String password) { this.password = password; }
    public String getConfirmPassword() { return confirmPassword; }
    public void setConfirmPassword(String confirmPassword) { this.confirmPassword = confirmPassword; }
}
