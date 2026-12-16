package com.hieu.edurepo.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.core.session.SessionRegistryImpl;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.security.web.header.writers.StaticHeadersWriter;
import org.springframework.security.web.session.HttpSessionEventPublisher;

/**
 * Cấu hình bảo mật Spring Security cho hệ thống EduRepo.
 *
 * <p>
 * Cung cấp các bean quan trọng:
 * </p>
 * <ul>
 * <li>{@link #passwordEncoder()} – Mã hóa mật khẩu BCrypt.</li>
 * <li>{@link #applicationClock()} – Đồng hồ UTC dùng trong toàn ứng dụng.</li>
 * <li>{@link #securityFilterChain(HttpSecurity, com.hieu.edurepo.repository.UserRepository,
 * com.hieu.edurepo.security.LoginAuthenticationSuccessHandler,
 * com.hieu.edurepo.security.LoginAuthenticationFailureHandler,
 * com.hieu.edurepo.security.AuditLogoutSuccessHandler)} – Cấu hình chuỗi filter
 * bảo mật.</li>
 * </ul>
 *
 * <h3>Phân quyền truy cập:</h3>
 * <ul>
 * <li>Public: trang chủ, kho tài liệu, đăng nhập/đăng ký/OTP, static
 * resources.</li>
 * <li>ADMIN only: {@code /admin/**}, Actuator endpoints (trừ health
 * check).</li>
 * <li>REVIEWER/ADMIN: {@code /moderation/**}, {@code /reviews/**}.</li>
 * <li>SUBMITTER/ADMIN: {@code /documents/**}.</li>
 * <li>USER: có thể gửi yêu cầu Submitter.</li>
 * </ul>
 *
 * <p>
 * Bảo vệ bổ sung: {@code AccountSessionFilter} kiểm tra tài khoản mỗi request
 * để
 * phát hiện bị khóa/vô hiệu hóa sau khi đăng nhập.
 * </p>
 */
@Configuration
@EnableMethodSecurity
public class SecurityConfig {

        /**
         * Bean mã hóa mật khẩu dùng BCrypt với strength mặc định (10 rounds).
         * Được inject vào {@code UserService} và {@code AuthController}.
         *
         * @return BCryptPasswordEncoder instance.
         */
        @Bean
        public PasswordEncoder passwordEncoder() {
                return new BCryptPasswordEncoder();
        }

        /**
         * Bean đồng hồ UTC của ứng dụng, dùng trong các service liên quan đến thời gian
         * như OTP, Rate Limiter, lockout, để dễ test và môi trường cloud đa timezone.
         *
         * @return {@code Clock.systemUTC()} – đồng hồ UTC hệ thống.
         */
        @Bean
        public java.time.Clock applicationClock() {
                return java.time.Clock.systemUTC();
        }

        @Bean
        public SessionRegistry sessionRegistry() {
                return new SessionRegistryImpl();
        }

        @Bean
        public HttpSessionEventPublisher httpSessionEventPublisher() {
                return new HttpSessionEventPublisher();
        }

        /**
         * Cấu hình chuỗi bộ lọc bảo mật chính (SecurityFilterChain) cho ứng dụng
         * EduRepo.
         * <p>
         * Thiết lập các chính sách bảo mật bao gồm:
         * <ul>
         * <li>CSRF: Bảo vệ các yêu cầu thay đổi dữ liệu;
         * bổ sung filter khởi tạo trước token.</li>
         * <li>Session validation: Kiểm tra trạng thái tài khoản theo thời gian thực qua
         * {@link com.hieu.edurepo.security.AccountSessionFilter}.</li>
         * <li>Phân quyền (RBAC): Bảo vệ nghiêm ngặt các route admin, moderation, tài
         * liệu và tiến độ học tập.</li>
         * <li>Đăng nhập form login tùy chỉnh: URL /login với success/failure handler
         * chuyên dụng.</li>
         * <li>Đăng xuất: Xóa phiên, cookie JSESSIONID và ghi log audit đăng xuất.</li>
         * <li>X-Frame-Options: Giới hạn SAMEORIGIN phục vụ hiển thị file PDF nội bộ an
         * toàn.</li>
         * </ul>
         * </p>
         *
         * @param http                 Đối tượng cấu hình HttpSecurity của Spring
         *                             Security
         * @param users                Repository người dùng phục vụ xác thực phiên tức
         *                             thời
         * @param successHandler       Xử lý đăng nhập thành công (chuyển hướng theo
         *                             role, reset đếm sai pass)
         * @param failureHandler       Xử lý đăng nhập thất bại (ghi nhận brute-force,
         *                             thông báo lỗi)
         * @param logoutSuccessHandler Xử lý sau khi người dùng đăng xuất (ghi log kiểm
         *                             toán)
         * @return Chuỗi bộ lọc bảo mật SecurityFilterChain đã cấu hình
         * @throws Exception nếu xảy ra lỗi cấu hình bảo mật
         */
        @Bean
        public SecurityFilterChain securityFilterChain(HttpSecurity http,
                        com.hieu.edurepo.security.AccountSessionCacheService accountSessionCacheService,
                        com.hieu.edurepo.security.SecurityRateLimitFilter rateLimitFilter,
                        SessionRegistry sessionRegistry,
                        com.hieu.edurepo.security.LoginAuthenticationSuccessHandler successHandler,
                        com.hieu.edurepo.security.LoginAuthenticationFailureHandler failureHandler,
                        com.hieu.edurepo.security.AuditLogoutSuccessHandler logoutSuccessHandler,
                        @Value("${app.security.session.max-concurrent:5}") int maxConcurrentSessions) throws Exception {
                http
                                .addFilterBefore(rateLimitFilter, UsernamePasswordAuthenticationFilter.class)
                                // Khởi tạo trước CSRF token trước khi ghi response để tránh commit response
                                // trước session
                                .addFilterAfter(new org.springframework.web.filter.OncePerRequestFilter() {
                                        @Override
                                        protected void doFilterInternal(jakarta.servlet.http.HttpServletRequest request,
                                                        jakarta.servlet.http.HttpServletResponse response,
                                                        jakarta.servlet.FilterChain filterChain)
                                                        throws jakarta.servlet.ServletException, java.io.IOException {
                                                org.springframework.security.web.csrf.CsrfToken csrfToken = (org.springframework.security.web.csrf.CsrfToken) request
                                                                .getAttribute(org.springframework.security.web.csrf.CsrfToken.class
                                                                                .getName());
                                                if (csrfToken != null) {
                                                        csrfToken.getToken();
                                                }
                                                filterChain.doFilter(request, response);
                                        }
                                }, org.springframework.security.web.csrf.CsrfFilter.class)
                                // Mỗi request động đã đăng nhập được xác thực qua Caffeine cache TTL ngắn +
                                // hủy cache chủ động ngay khi khóa tài khoản, đổi mật khẩu hoặc đổi quyền.
                                .addFilterBefore(new com.hieu.edurepo.security.AccountSessionFilter(accountSessionCacheService),
                                                org.springframework.security.web.access.intercept.AuthorizationFilter.class)
                                .authorizeHttpRequests(auth -> auth
                                                // The initial SSE request is authenticated; completion may happen after
                                                // logout.
                                                .dispatcherTypeMatchers(jakarta.servlet.DispatcherType.ASYNC)
                                                .permitAll()
                                                // Các trang công khai: xem kho, khám phá, tải/xem tài liệu đã
                                                // publish, SEO, đăng nhập/đăng ký/OTP.
                                                .requestMatchers("/", "/explore", "/explore/**", "/repository/**", "/download/**", "/view/**",
                                                                "/robots.txt", "/sitemap.xml", "/favicon.ico",
                                                                "/api/search/**", "/api/rankings/**",
                                                                "/api/recommendations/**",
                                                                "/login", "/register", "/register/verify",
                                                                "/register/verify/resend",
                                                                "/forgot-password", "/forgot-password/verify",
                                                                "/forgot-password/verify/resend",
                                                                "/reset-password", "/access-denied", "/error/**",
                                                                "/css/**", "/js/**", "/images/**", "/webjars/**")
                                                .permitAll()
                                                .requestMatchers("/actuator/health", "/actuator/health/liveness",
                                                                "/actuator/health/readiness")
                                                .permitAll()
                                                .requestMatchers("/actuator/**").hasRole("ADMIN")
                                                // Phân quyền theo vai trò nghiệp vụ của hệ thống EduRepo.
                                                .requestMatchers("/moderation/**").hasAnyRole("REVIEWER", "ADMIN")
                                                .requestMatchers("/admin/**", "/api/admin/**").hasRole("ADMIN")
                                                .requestMatchers(org.springframework.http.HttpMethod.POST,
                                                                "/submitter-request")
                                                .hasRole("USER")
                                                .requestMatchers("/reviews/**", "/api/reviews/ai/**").hasAnyRole("REVIEWER", "ADMIN")
                                                .requestMatchers("/documents/**", "/api/documents/ai-metadata/**").hasAnyRole("SUBMITTER", "ADMIN")
                                                .anyRequest().authenticated())
                                .formLogin(form -> form
                                                .loginPage("/login")
                                                .usernameParameter("email")
                                                .successHandler(successHandler)
                                                .failureHandler(failureHandler)
                                                .permitAll())
                                .logout(logout -> logout
                                                .invalidateHttpSession(true)
                                                .clearAuthentication(true)
                                                .deleteCookies("JSESSIONID")
                                                .logoutSuccessHandler(logoutSuccessHandler)
                                                .permitAll())
                                .exceptionHandling(exception -> exception
                                                .authenticationEntryPoint((request, response, error) -> {
                                                        if (com.hieu.edurepo.assistant.security.AssistantSecurity.isApi(request)) {
                                                                com.hieu.edurepo.assistant.security.AssistantSecurity.reject(response, 401);
                                                                return;
                                                        }
                                                        // API realtime/SSE cần mã 401 để client tự xử lý hết phiên,
                                                        // còn request HTML thông thường chuyển về trang login.
                                                        if (request.getRequestURI()
                                                                        .substring(request.getContextPath().length())
                                                                        .startsWith("/events/"))
                                                                response.setStatus(401);
                                                        else
                                                                new org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint(
                                                                                "/login")
                                                                                .commence(request, response, error);
                                                })
                                                .accessDeniedHandler((request, response, error) -> {
                                                        if (com.hieu.edurepo.assistant.security.AssistantSecurity.isApi(request)) {
                                                                com.hieu.edurepo.assistant.security.AssistantSecurity.reject(response, 403);
                                                                return;
                                                        }
                                                        var handler = new org.springframework.security.web.access.AccessDeniedHandlerImpl();
                                                        handler.setErrorPage("/access-denied");
                                                        handler.handle(request, response, error);
                                                }))
                                .sessionManagement(session -> {
                                                session.sessionFixation(fixation -> fixation.migrateSession());
                                                if (maxConcurrentSessions > 0) {
                                                        session.maximumSessions(maxConcurrentSessions)
                                                                        .sessionRegistry(sessionRegistry)
                                                                        .expiredUrl("/login?expired");
                                                }
                                        })
                                // Security headers chuẩn Production: giữ SAMEORIGIN cho PDF iframe và microphone=(self) cho Voice Engine.
                                .headers(headers -> headers
                                                .contentTypeOptions(Customizer.withDefaults())
                                                .frameOptions(frameOptions -> frameOptions.sameOrigin())
                                                .referrerPolicy(referrer -> referrer
                                                                .policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.STRICT_ORIGIN_WHEN_CROSS_ORIGIN))
                                                .httpStrictTransportSecurity(hsts -> hsts
                                                                .includeSubDomains(true)
                                                                .maxAgeInSeconds(31_536_000L))
                                                .addHeaderWriter(new StaticHeadersWriter("Permissions-Policy",
                                                                "camera=(), geolocation=(), payment=(), usb=(), microphone=(self)"))
                                                .contentSecurityPolicy(csp -> csp
                                                                .reportOnly()
                                                                .policyDirectives(
                                                                                "default-src 'self'; "
                                                                                + "script-src 'self' 'unsafe-inline' 'unsafe-eval' blob:; "
                                                                                + "style-src 'self' 'unsafe-inline'; "
                                                                                + "img-src 'self' data: blob: https:; "
                                                                                + "font-src 'self' data:; "
                                                                                + "connect-src 'self' ws: wss: blob:; "
                                                                                + "worker-src 'self' blob:; "
                                                                                + "frame-src 'self' blob:; "
                                                                                + "object-src 'self' blob:; "
                                                                                + "frame-ancestors 'self'; "
                                                                                + "base-uri 'self'; "
                                                                                + "form-action 'self'")));
                return http.build();
        }
}
