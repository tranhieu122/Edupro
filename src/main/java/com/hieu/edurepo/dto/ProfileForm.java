package com.hieu.edurepo.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDate;

/**
 * Đối tượng truyền dữ liệu (DTO) biểu mẫu chỉnh sửa thông tin hồ sơ cá nhân của người dùng.
 * <p>
 * Lưu ý thiết kế bảo mật: Cố tình loại trừ các trường nhạy cảm (mật khẩu, quyền hạn role, email, avatarKey)
 * để ngăn chặn hoàn toàn nguy cơ tấn công Mass Assignment.
 * </p>
 */
public class ProfileForm {

    /** Họ và tên đầy đủ của người dùng (bắt buộc, tối đa 150 ký tự) */
    @NotBlank(message = "Vui lòng nhập họ tên.")
    @Size(max = 150, message = "Họ tên tối đa 150 ký tự.")
    private String fullName;

    /** Số điện thoại liên hệ (tối đa 30 ký tự, hỗ trợ ký tự số và dấu gạch) */
    @Size(max = 30, message = "Số điện thoại tối đa 30 ký tự.")
    @Pattern(regexp = "[0-9+() .-]*", message = "Số điện thoại không hợp lệ.")
    private String phoneNumber;

    /** Ngày sinh (định dạng ISO yyyy-MM-dd) */
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    private LocalDate dateOfBirth;

    /** Giới tính (MALE, FEMALE, OTHER) */
    @Size(max = 20, message = "Giới tính không hợp lệ.")
    private String gender;

    /** Định hướng nghề nghiệp (mã enum CareerTrack) */
    @Size(max = 64, message = "Định hướng nghề nghiệp không hợp lệ.")
    private String careerTrack;

    /** Đơn vị công tác, trường đại học hoặc khoa (tối đa 150 ký tự) */
    @Size(max = 150, message = "Đơn vị tối đa 150 ký tự.")
    private String affiliation;

    /** Tiểu sử tóm tắt giới thiệu bản thân (tối đa 1000 ký tự) */
    @Size(max = 1000, message = "Giới thiệu tối đa 1000 ký tự.")
    private String bio;

    public String getFullName() { return fullName; }
    public void setFullName(String value) { fullName = value; }

    public String getPhoneNumber() { return phoneNumber; }
    public void setPhoneNumber(String value) { phoneNumber = value; }

    public LocalDate getDateOfBirth() { return dateOfBirth; }
    public void setDateOfBirth(LocalDate value) { dateOfBirth = value; }

    public String getGender() { return gender; }
    public void setGender(String value) { gender = value; }

    public String getCareerTrack() { return careerTrack; }
    public void setCareerTrack(String value) { careerTrack = value; }

    public String getAffiliation() { return affiliation; }
    public void setAffiliation(String value) { affiliation = value; }

    /** Alias cho {@code affiliation} để hỗ trợ trường {@code organization} từ giao diện. */
    public String getOrganization() { return affiliation; }
    public void setOrganization(String value) { affiliation = value; }

    public String getBio() { return bio; }
    public void setBio(String value) { bio = value; }
}
