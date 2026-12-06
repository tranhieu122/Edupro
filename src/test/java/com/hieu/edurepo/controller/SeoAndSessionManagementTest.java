package com.hieu.edurepo.controller;

import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.security.AccountSessionCacheService;
import com.hieu.edurepo.security.CustomUserPrincipal;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.entity.Role;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.service.AvatarStorageService;
import com.hieu.edurepo.service.ProfileService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.servlet.mvc.support.RedirectAttributesModelMap;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SeoAndSessionManagementTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    @DisplayName("/robots.txt công khai chặn /admin/ và /api/ đồng thời khai báo Sitemap")
    void robotsTxtBlocksPrivatePathsAndDeclaresSitemap() throws Exception {
        mockMvc.perform(get("/robots.txt"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Disallow: /admin/")))
                .andExpect(content().string(containsString("Disallow: /api/")))
                .andExpect(content().string(containsString("Sitemap:")));
    }

    @Test
    @DisplayName("/sitemap.xml chỉ xuất bản URL của tài liệu PUBLISHED, tuyệt đối không lộ DRAFT/SUBMITTED")
    void sitemapIncludesOnlyPublishedDocuments() {
        DocumentRepository repo = mock(DocumentRepository.class);
        Document pub = new Document();
        pub.setId(101L);
        pub.setStatus(DocumentStatus.PUBLISHED);
        pub.setPublishedAt(LocalDateTime.of(2026, 12, 1, 9, 0));

        Document draft = new Document();
        draft.setId(202L);
        draft.setStatus(DocumentStatus.DRAFT);

        when(repo.findByStatusOrderByPublishedAtDesc(eq(DocumentStatus.PUBLISHED), any()))
                .thenReturn(List.of(pub, draft));

        SeoController controller = new SeoController(repo);
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/sitemap.xml");
        req.setScheme("https");
        req.setServerName("edurepo.edu.vn");
        req.setServerPort(443);

        var response = controller.sitemap(req);
        assertEquals(200, response.getStatusCode().value());
        String xml = response.getBody();
        assertNotNull(xml);
        assertTrue(xml.contains("https://edurepo.edu.vn/repository/101"));
        assertFalse(xml.contains("/repository/202"), "Non-PUBLISHED document must never appear in sitemap.xml");
    }

    @Test
    @DisplayName("POST /profile/sessions/logout-others thu hồi toàn bộ phiên khác và giữ phiên hiện tại")
    void logoutOtherSessionsExpiresOtherDevicesWhileKeepingCurrentSession() {
        ProfileService profileService = mock(ProfileService.class);
        AvatarStorageService avatarService = mock(AvatarStorageService.class);
        AccountSessionCacheService cacheService = mock(AccountSessionCacheService.class);

        ProfileController controller = new ProfileController(profileService, avatarService);
        ReflectionTestUtils.setField(controller, "accountSessionCache", cacheService);

        Role role = new Role();
        role.setName(RoleName.USER);
        User user = new User();
        user.setId(55L);
        user.setEmail("member@edurepo.local");
        user.setPassword("hashed");
        user.setEnabled(true);
        user.setRoles(Set.of(role));
        CustomUserPrincipal principal = CustomUserPrincipal.from(user);

        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/profile/sessions/logout-others");
        MockHttpSession session = new MockHttpSession(null, "keep-session-123");
        req.setSession(session);

        String view = controller.logoutOtherSessions(principal, req, new RedirectAttributesModelMap());
        assertEquals("redirect:/profile", view);
        verify(cacheService, times(1)).invalidateAndExpireSessions(55L, "keep-session-123");
    }
}
