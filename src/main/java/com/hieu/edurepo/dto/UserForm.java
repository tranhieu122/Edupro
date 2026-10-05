package com.hieu.edurepo.dto;

import com.hieu.edurepo.enums.RoleName;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.util.HashSet;
import java.util.Set;

/**
 * Biểu mẫu DTO dùng cho Quản trị viên cập nhật thông tin và phân quyền vai trò người dùng trong hệ thống.
 * <p>
 * Cho phép quản lý họ tên, email, mật khẩu (khi đổi mới), trạng thái kích hoạt tài khoản và danh sách các vai trò ({@link RoleName}).
 * </p>
 */
public class UserForm {

    /** ID của người dùng (null nếu tạo mới, có giá trị nếu cập nhật) */
    private Long id;

    /** Họ và tên người dùng (bắt buộc, tối đa 255 ký tự) */
    @NotBlank(message = "Họ tên không được để trống")
    @Size(max = 255, message = "Họ tên không được vượt quá 255 ký tự")
    private String fullName;

    /** Địa chỉ email định danh tài khoản (bắt buộc, đúng định dạng, tối đa 255 ký tự) */
    @NotBlank(message = "Email không được để trống")
    @Email(message = "Email không đúng định dạng")
    @Size(max = 255, message = "Email không được vượt quá 255 ký tự")
    private String email;

    /** Mật khẩu mới thiết lập (để trống nếu không muốn thay đổi mật khẩu hiện tại) */
    private String password;

    /** Cờ kích hoạt tài khoản cho phép đăng nhập hay bị khóa */
    private boolean enabled = true;

    /** Tập hợp các quyền hạn / vai trò được gán cho người dùng (bắt buộc chọn ít nhất một vai trò) */
    @NotEmpty(message = "Vui lòng chọn ít nhất một vai trò")
    private Set<RoleName> roles = new HashSet<>();

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getFullName() { return fullName; }
    public void setFullName(String fullName) { this.fullName = fullName; }
    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email == null ? null : email.trim(); }
    public String getPassword() { return password; }
    public void setPassword(String password) { this.password = password; }
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public Set<RoleName> getRoles() { return roles; }
    public void setRoles(Set<RoleName> roles) {
        this.roles = roles == null ? new HashSet<>() : new HashSet<>(roles);
    }
}
