package com.hieu.edurepo.controller;

import com.hieu.edurepo.dto.ProfileView;
import com.hieu.edurepo.repository.UserRepository;
import com.hieu.edurepo.security.CustomUserPrincipal;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

/**
 * Bộ bổ sung thuộc tính tài khoản toàn cục cho các View (Account Model Advice).
 * <p>
 * Tự động nạp thông tin người dùng đang đăng nhập hiện tại vào Model dưới thuộc tính {@code currentAccount},
 * giúp các trang Thymeleaf có thể hiển thị avatar, họ tên, vai trò và trạng thái người dùng mà không cần
 * lặp lại mã truy vấn trong từng Controller riêng lẻ.
 * </p>
 */
@ControllerAdvice
public class AccountModelAdvice {

    private final UserRepository users;

    /**
     * Khởi tạo advice với UserRepository để truy vấn thông tin người dùng.
     *
     * @param users Repository thao tác bảng người dùng
     */
    public AccountModelAdvice(UserRepository users) {
        this.users = users;
    }

    /**
     * Tự động trích xuất thông tin tài khoản hiện tại từ phiên đăng nhập Spring Security.
     *
     * @param authentication Đối tượng xác thực chứa thông tin phiên đăng nhập
     * @return Đối tượng {@link ProfileView} chứa thông tin hiển thị của tài khoản, hoặc {@code null} nếu chưa đăng nhập
     */
    @ModelAttribute("currentAccount")
    public ProfileView currentAccount(Authentication authentication) {
        if (authentication != null && authentication.getPrincipal() instanceof CustomUserPrincipal principal)
            return users.findById(principal.getId()).map(ProfileView::from).orElse(null);
        return null;
    }
}
