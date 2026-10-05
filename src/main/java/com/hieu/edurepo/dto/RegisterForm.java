package com.hieu.edurepo.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Biểu mẫu DTO đăng ký tài khoản thành viên mới trong hệ sinh thái EduRepo.
 * <p>
 * Yêu cầu người dùng cung cấp họ tên, email hợp lệ, mật khẩu tối thiểu 8 ký tự và xác nhận mật khẩu khớp.
 * </p>
 */
public class RegisterForm {

    /** Họ và tên đầy đủ của người đăng ký (bắt buộc, tối đa 255 ký tự) */
    @NotBlank(message = "Họ tên không được để trống")
    @Size(max = 255, message = "Họ tên không được vượt quá 255 ký tự")
    private String fullName;

    /** Địa chỉ email đăng ký (bắt buộc, đúng định dạng email, tối đa 255 ký tự) */
    @NotBlank(message = "Email không được để trống")
    @Email(message = "Email không đúng định dạng")
    @Size(max = 255, message = "Email không được vượt quá 255 ký tự")
    private String email;

    /** Mật khẩu đăng nhập (bắt buộc, tối thiểu 8 ký tự) */
    @NotBlank(message = "Mật khẩu không được để trống")
    @Size(min = 8, message = "Mật khẩu phải có ít nhất 8 ký tự")
    private String password;

    /** Chuỗi xác nhận lại mật khẩu để kiểm tra trùng khớp */
    @NotBlank(message = "Vui lòng xác nhận mật khẩu")
    private String confirmPassword;

    public String getFullName() { return fullName; }
    public void setFullName(String fullName) { this.fullName = fullName; }
    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email == null ? null : email.trim(); }
    public String getPassword() { return password; }
    public void setPassword(String password) { this.password = password; }
    public String getConfirmPassword() { return confirmPassword; }
    public void setConfirmPassword(String confirmPassword) { this.confirmPassword = confirmPassword; }
}
