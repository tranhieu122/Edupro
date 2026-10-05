package com.hieu.edurepo.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

/**
 * DTO tiếp nhận thông tin xác thực đăng nhập (email và mật khẩu) từ người dùng.
 */
public class LoginRequest {

    /** Địa chỉ email tài khoản (bắt buộc, đúng định dạng email) */
    @NotBlank(message = "Email không được để trống")
    @Email(message = "Email không đúng định dạng")
    private String email;

    /** Mật khẩu đăng nhập (bắt buộc) */
    @NotBlank(message = "Mật khẩu không được để trống")
    private String password;

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }
}
