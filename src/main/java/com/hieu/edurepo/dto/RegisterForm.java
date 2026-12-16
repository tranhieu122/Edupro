package com.hieu.edurepo.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDate;

/**
 * Biểu mẫu DTO đăng ký tài khoản thành viên mới trong hệ sinh thái EduRepo.
 * <p>
 * Yêu cầu người dùng cung cấp họ tên, email hợp lệ, mật khẩu tối thiểu 8 ký tự và xác nhận mật khẩu khớp,
 * kèm các trường thông tin cá nhân bổ sung (số điện thoại, ngày sinh, giới tính).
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

    /** Số điện thoại liên hệ (tùy chọn, tối đa 20 ký tự, 9-15 chữ số khi cung cấp) */
    @Size(max = 20, message = "Số điện thoại không được vượt quá 20 ký tự")
    private String phoneNumber;

    /** Ngày sinh (tùy chọn, định dạng yyyy-MM-dd, phải là ngày trong quá khứ) */
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    private LocalDate dateOfBirth;

    /** Giới tính (tùy chọn: MALE, FEMALE, OTHER) */
    @Size(max = 20, message = "Giới tính không hợp lệ")
    private String gender;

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
    public String getPhoneNumber() { return phoneNumber; }
    public void setPhoneNumber(String phoneNumber) { this.phoneNumber = phoneNumber == null ? null : phoneNumber.trim(); }
    public LocalDate getDateOfBirth() { return dateOfBirth; }
    public void setDateOfBirth(LocalDate dateOfBirth) { this.dateOfBirth = dateOfBirth; }
    public String getGender() { return gender; }
    public void setGender(String gender) { this.gender = gender == null ? null : gender.trim(); }
    public String getPassword() { return password; }
    public void setPassword(String password) { this.password = password; }
    public String getConfirmPassword() { return confirmPassword; }
    public void setConfirmPassword(String confirmPassword) { this.confirmPassword = confirmPassword; }
}
