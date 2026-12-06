package com.hieu.edurepo.security;

import com.hieu.edurepo.repository.UserRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Filter bảo mật kiểm tra tính hợp lệ của session người dùng tại mỗi request động.
 *
 * <p>Tối ưu Production: bỏ qua hoàn toàn tài nguyên tĩnh ({@code /css/**}, {@code /js/**},
 * {@code /images/**}, {@code /webjars/**}) và sử dụng {@link AccountSessionCacheService}
 * (Caffeine TTL ngắn hạn + chủ động xóa cache ngay khi khóa/đổi quyền/đổi mật khẩu/xóa tài khoản)
 * để giảm mạnh truy vấn DB mà vẫn cưỡng bức đăng xuất tức thì.</p>
 */
public class AccountSessionFilter extends OncePerRequestFilter {

    private final UserRepository users;
    private final AccountSessionCacheService cacheService;

    public AccountSessionFilter(UserRepository users) {
        this.users = users;
        this.cacheService = null;
    }

    public AccountSessionFilter(AccountSessionCacheService cacheService) {
        this.users = null;
        this.cacheService = Objects.requireNonNull(cacheService);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = relativePath(request);
        return path.startsWith("/css/")
                || path.startsWith("/js/")
                || path.startsWith("/images/")
                || path.startsWith("/webjars/")
                || path.equals("/favicon.ico")
                || path.equals("/robots.txt")
                || path.equals("/sitemap.xml");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof CustomUserPrincipal principal) {
            boolean valid = isPrincipalValid(request, principal);
            if (!valid) {
                new SecurityContextLogoutHandler().logout(request, response, authentication);
                if (com.hieu.edurepo.assistant.security.AssistantSecurity.isApi(request)) {
                    com.hieu.edurepo.assistant.security.AssistantSecurity.reject(response, 401);
                    return;
                }
                if (relativePath(request).startsWith("/events/")) {
                    response.setStatus(401);
                } else {
                    response.sendRedirect(request.getContextPath() + "/login?expired");
                }
                return;
            }
        }
        chain.doFilter(request, response);
    }

    private boolean isPrincipalValid(HttpServletRequest request, CustomUserPrincipal principal) {
        if (cacheService != null) {
            boolean sensitiveMutation = isSensitiveMutation(request);
            var snapshot = cacheService.getOrLoad(principal.getId(), sensitiveMutation);
            return snapshot != null && snapshot.matches(principal);
        }
        var account = users.findById(principal.getId()).orElse(null);
        var sessionRoles = principal.getAuthorities().stream()
                .map(authority -> authority.getAuthority())
                .collect(Collectors.toSet());
        return account != null && account.isEnabled() && account.getDeletedAt() == null
                && Objects.equals(account.getPassword(), principal.getPassword())
                && Objects.equals(account.getEmail(), principal.getUsername())
                && account.getRoles().stream()
                .map(role -> "ROLE_" + role.getName().name())
                .collect(Collectors.toSet())
                .equals(sessionRoles);
    }

    private boolean isSensitiveMutation(HttpServletRequest request) {
        String method = request.getMethod();
        if ("GET".equalsIgnoreCase(method) || "HEAD".equalsIgnoreCase(method) || "OPTIONS".equalsIgnoreCase(method)) {
            return false;
        }
        String path = relativePath(request);
        return path.startsWith("/admin/users")
                || path.startsWith("/profile/password")
                || path.startsWith("/profile/delete")
                || path.startsWith("/actuator/");
    }

    private String relativePath(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String ctx = request.getContextPath();
        if (ctx != null && !ctx.isEmpty() && uri.startsWith(ctx)) {
            return uri.substring(ctx.length());
        }
        return uri;
    }
}
