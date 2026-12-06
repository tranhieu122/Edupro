package com.hieu.edurepo.security;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Bộ lọc giới hạn tần suất đa chiều (IP / Endpoint / Tài khoản) bảo vệ các endpoint nhạy cảm:
 * đăng nhập, đăng ký, quên mật khẩu, xác thực OTP, gợi ý tìm kiếm, và tải lên phân tích AI.
 *
 * <p>Sử dụng Caffeine cache có giới hạn dung lượng và TTL tự động thu hồi để tránh rò rỉ bộ nhớ.
 * Trả về HTTP 429 kèm header {@code Retry-After} mà không làm lộ sự tồn tại của tài khoản.</p>
 */
@Component
public class SecurityRateLimitFilter extends OncePerRequestFilter {

    private record Rule(String bucket, int maxRequests, long windowSeconds, boolean includeEmailDimension) {}

    private static final class WindowCounter {
        volatile long windowEpoch;
        final AtomicInteger count = new AtomicInteger(0);

        WindowCounter(long windowEpoch) {
            this.windowEpoch = windowEpoch;
        }
    }

    private final boolean enabled;
    private final Clock clock;
    private final Cache<String, WindowCounter> counters;

    @Autowired
    public SecurityRateLimitFilter(
            Clock clock,
            @Value("${app.security.rate-limit.enabled:true}") boolean enabled) {
        this.clock = Objects.requireNonNull(clock);
        this.enabled = enabled;
        this.counters = Caffeine.newBuilder()
                .maximumSize(50_000)
                .expireAfterAccess(Duration.ofMinutes(10))
                .build();
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if (!enabled) {
            return true;
        }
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
                                    FilterChain filterChain) throws ServletException, IOException {
        Rule rule = matchRule(request.getMethod(), relativePath(request));
        if (rule == null) {
            filterChain.doFilter(request, response);
            return;
        }

        // Chỉ tin cậy request.getRemoteAddr() (Spring ForwardedHeaderFilter đã xử lý ở prod nếu cấu hình).
        String clientIp = request.getRemoteAddr() == null || request.getRemoteAddr().isBlank()
                ? "unknown"
                : request.getRemoteAddr().trim();

        long nowSec = clock.instant().getEpochSecond();
        long retryAfter = checkAndIncrement(rule.bucket() + ":ip:" + clientIp, rule.maxRequests(), rule.windowSeconds(), nowSec);

        if (retryAfter <= 0 && rule.includeEmailDimension()) {
            String email = normalizeEmail(request.getParameter("email"));
            if (!email.isEmpty()) {
                int perEmailLimit = Math.max(5, rule.maxRequests() / 2);
                retryAfter = checkAndIncrement(rule.bucket() + ":ip-email:" + clientIp + ":" + email,
                        perEmailLimit, rule.windowSeconds(), nowSec);
            }
        }

        if (retryAfter > 0) {
            writeTooManyRequests(request, response, rule.maxRequests(), retryAfter);
            return;
        }

        filterChain.doFilter(request, response);
    }

    private long checkAndIncrement(String key, int maxRequests, long windowSeconds, long nowSec) {
        long currentWindow = nowSec / windowSeconds;
        WindowCounter counter = counters.get(key, k -> new WindowCounter(currentWindow));
        if (counter == null) {
            return 0L;
        }
        synchronized (counter) {
            if (counter.windowEpoch != currentWindow) {
                counter.windowEpoch = currentWindow;
                counter.count.set(0);
            }
            int current = counter.count.incrementAndGet();
            if (current > maxRequests) {
                long windowEnd = (currentWindow + 1) * windowSeconds;
                return Math.max(1L, windowEnd - nowSec);
            }
            return 0L;
        }
    }

    private Rule matchRule(String method, String path) {
        if ("POST".equalsIgnoreCase(method)) {
            if ("/login".equals(path)) {
                return new Rule("auth-login", 20, 60, true);
            }
            if ("/register".equals(path) || "/forgot-password".equals(path)) {
                return new Rule("auth-account-action", 10, 60, true);
            }
            if ("/register/verify".equals(path)
                    || "/register/verify/resend".equals(path)
                    || "/forgot-password/verify".equals(path)
                    || "/forgot-password/verify/resend".equals(path)
                    || "/reset-password".equals(path)) {
                return new Rule("auth-otp", 15, 60, false);
            }
            if (path.startsWith("/api/documents/ai-metadata")
                    || path.equals("/api/assistant/private-files")
                    || path.equals("/api/assistant/chat/image")) {
                return new Rule("ai-upload", 20, 60, false);
            }
        } else if ("GET".equalsIgnoreCase(method)) {
            if ("/api/search/suggestions".equals(path)) {
                return new Rule("search-suggestions", 60, 60, false);
            }
        }
        return null;
    }

    private void writeTooManyRequests(HttpServletRequest request,
                                      HttpServletResponse response,
                                      int limit,
                                      long retryAfterSeconds) throws IOException {
        response.setStatus(429);
        response.setHeader("Retry-After", String.valueOf(retryAfterSeconds));
        response.setHeader("X-RateLimit-Limit", String.valueOf(limit));
        response.setHeader("X-RateLimit-Remaining", "0");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());

        String path = relativePath(request);
        String accept = request.getHeader("Accept");
        boolean wantsJson = path.startsWith("/api/")
                || (accept != null && accept.toLowerCase(Locale.ROOT).contains(MediaType.APPLICATION_JSON_VALUE));
        if (wantsJson) {
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write("{\"code\":\"RATE_LIMITED\",\"message\":\"Bạn thao tác quá nhanh. Vui lòng thử lại sau "
                    + retryAfterSeconds + " giây.\",\"retryAfterSeconds\":" + retryAfterSeconds + "}");
        } else {
            response.setContentType("text/plain;charset=UTF-8");
            response.getWriter().write("Quá nhiều yêu cầu trong thời gian ngắn. Vui lòng thử lại sau "
                    + retryAfterSeconds + " giây.");
        }
    }

    private String relativePath(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String ctx = request.getContextPath();
        if (ctx != null && !ctx.isEmpty() && uri.startsWith(ctx)) {
            return uri.substring(ctx.length());
        }
        return uri;
    }

    private String normalizeEmail(String email) {
        if (email == null || email.isBlank()) {
            return "";
        }
        String trimmed = email.trim().toLowerCase(Locale.ROOT);
        return trimmed.length() > 120 ? trimmed.substring(0, 120) : trimmed;
    }

    public void clearAll() {
        counters.invalidateAll();
    }
}
