package com.hieu.edurepo.security;

import com.hieu.edurepo.config.SampleDataInitializer;
import com.hieu.edurepo.controller.admin.SampleDataAdminController;
import com.hieu.edurepo.entity.Role;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.DocumentReviewRepository;
import com.hieu.edurepo.repository.UserRepository;
import com.hieu.edurepo.service.DocumentRankingService;
import com.hieu.edurepo.service.SampleDataService;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Set;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ProductionHardeningSecurityTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private SecurityRateLimitFilter rateLimitFilter;

    @Test
    @DisplayName("Security Headers đầy đủ trên trang công khai: CSP-Report-Only, X-Frame-Options, Referrer-Policy, Permissions-Policy")
    void publicPagesEmitHardenedSecurityHeaders() throws Exception {
        mockMvc.perform(get("/login"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "SAMEORIGIN"))
                .andExpect(header().string("Referrer-Policy", "strict-origin-when-cross-origin"))
                .andExpect(header().string("Permissions-Policy", containsString("microphone=(self)")))
                .andExpect(header().string("Permissions-Policy", containsString("camera=()")))
                .andExpect(header().string("Content-Security-Policy-Report-Only", containsString("default-src 'self'")))
                .andExpect(header().string("Content-Security-Policy-Report-Only", containsString("frame-ancestors 'self'")));
    }

    @Test
    @DisplayName("SampleDataInitializer và SampleDataAdminController khóa hoàn toàn trên profile prod")
    void sampleDataSeedingBlockedInProduction() {
        SampleDataService sampleDataService = mock(SampleDataService.class);
        DocumentRankingService rankingService = mock(DocumentRankingService.class);
        DocumentRepository documentRepository = mock(DocumentRepository.class);
        DocumentReviewRepository reviewRepository = mock(DocumentReviewRepository.class);
        ApplicationContext ctx = mock(ApplicationContext.class);

        MockEnvironment prodEnv = new MockEnvironment().withProperty("app.seed.sample-data", "true");
        prodEnv.setActiveProfiles("prod");
        when(ctx.getEnvironment()).thenReturn(prodEnv);

        SampleDataInitializer initializer = new SampleDataInitializer(
                sampleDataService, rankingService, documentRepository, reviewRepository, ctx,
                true, true, false);
        ReflectionTestUtils.setField(initializer, "environment", prodEnv);
        initializer.run();
        verify(sampleDataService, never()).seedSampleDocuments(anyBoolean());

        SampleDataAdminController adminController = new SampleDataAdminController(sampleDataService);
        ReflectionTestUtils.setField(adminController, "environment", prodEnv);
        var response = adminController.seedSampleDataJson();
        assertEquals(403, response.getStatusCode().value());
        verify(sampleDataService, never()).seedSampleDocuments(anyBoolean());
    }

    @Test
    @DisplayName("SecurityRateLimitFilter trả HTTP 429 kèm Retry-After khi vượt ngưỡng và không tin X-Forwarded-For giả")
    void rateLimitFilterEnforces429WithRetryAfterAndIgnoresUntrustedForwardedFor() throws Exception {
        Clock fixedClock = Clock.fixed(Instant.parse("2026-12-06T06:00:00Z"), ZoneOffset.UTC);
        SecurityRateLimitFilter filter = new SecurityRateLimitFilter(fixedClock, true);
        FilterChain chain = mock(FilterChain.class);

        for (int i = 0; i < 10; i++) {
            MockHttpServletRequest req = new MockHttpServletRequest("POST", "/forgot-password");
            req.setRemoteAddr("198.51.100.25");
            // Spoofed header must not bypass remoteAddr bucket
            req.addHeader("X-Forwarded-For", "10.0.0." + i);
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter.doFilter(req, res, chain);
            assertEquals(200, res.getStatus(), "Request #" + (i + 1) + " should pass");
        }

        MockHttpServletRequest blockedReq = new MockHttpServletRequest("POST", "/forgot-password");
        blockedReq.setRemoteAddr("198.51.100.25");
        blockedReq.addHeader("X-Forwarded-For", "203.0.113.99");
        MockHttpServletResponse blockedRes = new MockHttpServletResponse();
        filter.doFilter(blockedReq, blockedRes, chain);

        assertEquals(429, blockedRes.getStatus());
        assertNotNull(blockedRes.getHeader("Retry-After"));
        verify(chain, times(10)).doFilter(any(), any());
    }

    @Test
    @DisplayName("AccountSessionFilter bỏ qua static resources, dùng Caffeine cache giảm truy vấn DB và thu hồi ngay khi admin khóa")
    void accountSessionFilterCachesLookupsAndRevokesImmediatelyOnInvalidation() throws Exception {
        UserRepository userRepo = mock(UserRepository.class);
        Role userRole = new Role();
        userRole.setName(RoleName.USER);

        User account = new User();
        account.setId(77L);
        account.setEmail("student@edurepo.local");
        account.setPassword("$2a$10$encodedhash");
        account.setEnabled(true);
        account.setRoles(Set.of(userRole));
        when(userRepo.findById(77L)).thenReturn(Optional.of(account));

        AccountSessionCacheService cacheService = new AccountSessionCacheService(userRepo, 10, 1000);
        AccountSessionFilter filter = new AccountSessionFilter(cacheService);

        CustomUserPrincipal principal = CustomUserPrincipal.from(account);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, principal.getPassword(), principal.getAuthorities()));

        try {
            FilterChain chain = mock(FilterChain.class);

            // Static resource skips filter completely (0 DB calls)
            MockHttpServletRequest staticReq = new MockHttpServletRequest("GET", "/css/style.css");
            filter.doFilter(staticReq, new MockHttpServletResponse(), chain);
            verify(userRepo, never()).findById(77L);

            // 5 dynamic requests -> only 1 DB lookup thanks to Caffeine cache
            for (int i = 0; i < 5; i++) {
                MockHttpServletRequest dynReq = new MockHttpServletRequest("GET", "/repository");
                MockHttpServletResponse dynRes = new MockHttpServletResponse();
                filter.doFilter(dynReq, dynRes, chain);
                assertEquals(200, dynRes.getStatus());
            }
            verify(userRepo, times(1)).findById(77L);

            // Admin disables account & invalidates cache -> immediately logged out on next request
            account.setEnabled(false);
            cacheService.invalidate(77L);

            MockHttpServletRequest lockedReq = new MockHttpServletRequest("GET", "/repository");
            MockHttpServletResponse lockedRes = new MockHttpServletResponse();
            filter.doFilter(lockedReq, lockedRes, chain);
            assertEquals(302, lockedRes.getStatus());
            assertTrue(lockedRes.getRedirectedUrl().endsWith("/login?expired"));
            verify(userRepo, times(2)).findById(77L);
        } finally {
            SecurityContextHolder.clearContext();
            rateLimitFilter.clearAll();
        }
    }
}
