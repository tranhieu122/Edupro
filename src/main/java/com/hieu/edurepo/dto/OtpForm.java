package com.hieu.edurepo.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/**
 * Biểu mẫu DTO nhập mã OTP 6 số để xác thực tài khoản hoặc lấy lại mật khẩu đã quên.
 */
public class OtpForm {

    /** Mã OTP gồm đúng 6 chữ số (bắt buộc) */
    @NotBlank(message = "Vui lòng nhập mã OTP")
    @Pattern(regexp = "\\d{6}", message = "Mã OTP gồm 6 chữ số")
    private String code;

    public String getCode() { return code; }
    public void setCode(String code) { this.code = code == null ? null : code.trim(); }
}
