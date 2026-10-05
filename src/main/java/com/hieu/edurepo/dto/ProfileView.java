package com.hieu.edurepo.dto;

import com.hieu.edurepo.entity.User;

/**
 * DTO chứa toàn bộ thông tin hiển thị hồ sơ cá nhân của người học trên giao diện.
 *
 * @param fullName Họ và tên đầy đủ
 * @param email Địa chỉ email
 * @param phoneNumber Số điện thoại
 * @param affiliation Đơn vị công tác / trường đại học
 * @param bio Giới thiệu ngắn về bản thân
 * @param avatarRevision Mã phiên bản avatar để chống caching trên trình duyệt
 */
public record ProfileView(String fullName, String email, String phoneNumber,
                          String affiliation, String bio, String avatarRevision) {

    /**
     * Chuyển đổi từ thực thể User sang ProfileView.
     * @param user thực thể người dùng
     * @return đối tượng view hồ sơ
     */
    public static ProfileView from(User user) {
        return new ProfileView(user.getFullName(), user.getEmail(), user.getPhoneNumber(),
                user.getAffiliation(), user.getBio(), user.getAvatarKey() == null ? "default" : user.getAvatarKey());
    }

    /**
     * Khởi tạo đối tượng form chỉnh sửa từ dữ liệu hồ sơ hiện tại.
     * @return đối tượng ProfileForm
     */
    public ProfileForm form() {
        var form = new ProfileForm();
        form.setFullName(fullName); form.setPhoneNumber(phoneNumber);
        form.setAffiliation(affiliation); form.setBio(bio);
        return form;
    }
}
