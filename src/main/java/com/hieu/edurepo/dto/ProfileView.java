package com.hieu.edurepo.dto;

import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.CareerTrack;
import com.hieu.edurepo.enums.Gender;

import java.time.LocalDate;

/**
 * DTO chứa toàn bộ thông tin hiển thị hồ sơ cá nhân của người học trên giao diện.
 *
 * @param fullName Họ và tên đầy đủ
 * @param email Địa chỉ email
 * @param phoneNumber Số điện thoại
 * @param dateOfBirth Ngày sinh
 * @param gender Mã giới tính (MALE/FEMALE/OTHER)
 * @param careerTrack Mã định hướng nghề nghiệp
 * @param affiliation Đơn vị công tác / trường đại học
 * @param bio Giới thiệu ngắn về bản thân
 * @param avatarRevision Mã phiên bản avatar để chống caching trên trình duyệt
 */
public record ProfileView(String fullName, String email, String phoneNumber,
                          LocalDate dateOfBirth, String gender, String careerTrack,
                          String affiliation, String bio, String avatarRevision) {

    /** Constructor 6 tham số tương thích ngược với các bài kiểm thử hiện có. */
    public ProfileView(String fullName, String email, String phoneNumber,
                       String affiliation, String bio, String avatarRevision) {
        this(fullName, email, phoneNumber, null, null, null, affiliation, bio, avatarRevision);
    }

    /**
     * Chuyển đổi từ thực thể User sang ProfileView.
     * @param user thực thể người dùng
     * @return đối tượng view hồ sơ
     */
    public static ProfileView from(User user) {
        return new ProfileView(
                user.getFullName(),
                user.getEmail(),
                user.getPhoneNumber(),
                user.getDateOfBirth(),
                user.getGender(),
                user.getCareerTrack(),
                user.getAffiliation(),
                user.getBio(),
                user.getAvatarKey() == null ? "default" : user.getAvatarKey());
    }

    /** Alias cho {@code affiliation}. */
    public String organization() {
        return affiliation;
    }

    /** Nhãn hiển thị tiếng Việt cho giới tính. */
    public String genderLabel() {
        return Gender.labelOf(gender);
    }

    /** Nhãn hiển thị chuẩn cho định hướng nghề nghiệp. */
    public String careerTrackLabel() {
        return CareerTrack.labelOf(careerTrack);
    }

    /**
     * Khởi tạo đối tượng form chỉnh sửa từ dữ liệu hồ sơ hiện tại.
     * @return đối tượng ProfileForm
     */
    public ProfileForm form() {
        var form = new ProfileForm();
        form.setFullName(fullName);
        form.setPhoneNumber(phoneNumber);
        form.setDateOfBirth(dateOfBirth);
        form.setGender(gender);
        form.setCareerTrack(careerTrack);
        form.setAffiliation(affiliation);
        form.setBio(bio);
        return form;
    }
}
