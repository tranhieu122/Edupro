package com.hieu.edurepo.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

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

    public String getAffiliation() { return affiliation; }
    public void setAffiliation(String value) { affiliation = value; }

    public String getBio() { return bio; }
    public void setBio(String value) { bio = value; }
}
