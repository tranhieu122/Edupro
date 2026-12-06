package com.hieu.edurepo.v2;

import com.hieu.edurepo.entity.Role;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.repository.RoleRepository;
import com.hieu.edurepo.repository.UserRepository;
import com.hieu.edurepo.security.CustomUserPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.Set;

import static org.hamcrest.Matchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Full Spring Boot + Flyway V1..V57 Integration Test for EduRepo V2.0 APIs & RBAC isolation.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class EduRepoV2EndpointsIntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private RoleRepository roleRepository;
    @Autowired
    private PasswordEncoder passwordEncoder;

    private CustomUserPrincipal regularUser;
    private CustomUserPrincipal adminUser;

    @BeforeEach
    void setUpUsers() {
        Role userRole = roleRepository.findByName(RoleName.USER).orElseGet(() -> {
            Role r = new Role(); r.setName(RoleName.USER); return roleRepository.save(r);
        });
        Role adminRole = roleRepository.findByName(RoleName.ADMIN).orElseGet(() -> {
            Role r = new Role(); r.setName(RoleName.ADMIN); return roleRepository.save(r);
        });

        User u = new User();
        u.setUsername("v2student");
        u.setFullName("Sinh Viên V2");
        u.setEmail("v2student@edurepo.local");
        u.setPassword(passwordEncoder.encode("StrongPass123!"));
        u.setEnabled(true);
        u.setRoles(Set.of(userRole));
        u = userRepository.saveAndFlush(u);
        regularUser = CustomUserPrincipal.from(u);

        User a = new User();
        a.setUsername("v2admin");
        a.setFullName("Quản Trị V2");
        a.setEmail("v2admin@edurepo.local");
        a.setPassword(passwordEncoder.encode("StrongAdmin123!"));
        a.setEnabled(true);
        a.setRoles(Set.of(adminRole));
        a = userRepository.saveAndFlush(a);
        adminUser = CustomUserPrincipal.from(a);
    }

    @Test
    void publicColdStartRecommendationsWorkForAnonymous() throws Exception {
        mockMvc.perform(get("/api/recommendations/documents"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.personalized").value(false))
                .andExpect(jsonPath("$.items").isArray());
    }

    @Test
    void privacyExportRequiresAuthAndNeverLeaksPasswordHash() throws Exception {
        mockMvc.perform(get("/api/privacy/export"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login"));

        mockMvc.perform(get("/api/privacy/export").with(user(regularUser)))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.schemaVersion").value("edurepo-privacy-export-v2"))
                .andExpect(jsonPath("$.profile.emailMasked").value("v2***@edurepo.local"))
                .andExpect(jsonPath("$.retentionPolicy.autoPurgeEnabled").value(false))
                .andExpect(content().string(not(containsString("$2a$"))));
    }

    @Test
    void adminMonitoringAndAiUsageStrictlyRequireAdminRole() throws Exception {
        mockMvc.perform(get("/api/admin/system/monitoring").with(user(regularUser)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/admin/ai-usage/summary").with(user(regularUser)))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/admin/system/monitoring").with(user(adminUser)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.overallStatus").isNotEmpty())
                .andExpect(jsonPath("$.jvm.heapMaxMb").isNumber());

        mockMvc.perform(get("/api/admin/ai-usage/summary").with(user(adminUser)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pricingEffectiveDate").isNotEmpty())
                .andExpect(jsonPath("$.totalRequests").isNumber());
    }

    @Test
    void hramMemoryV4SettingsAddAndTopicDeleteWorkEndToEnd() throws Exception {
        // Add user-confirmed memory item
        mockMvc.perform(post("/api/assistant/memory/items")
                        .with(user(regularUser)).with(csrf())
                        .contentType("application/json")
                        .content("{\"category\":\"PROJECT\",\"memoryLayer\":\"PROJECT\",\"content\":\"Đang làm đồ án Laravel MySQL\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true))
                .andExpect(jsonPath("$.item.memoryLayer").value("PROJECT"))
                .andExpect(jsonPath("$.item.sourceType").value("USER_CONFIRMED"));

        // Toggle conversation history setting
        mockMvc.perform(patch("/api/assistant/memory/settings")
                        .with(user(regularUser)).with(csrf())
                        .contentType("application/json")
                        .content("{\"conversationHistoryEnabled\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.conversationHistoryEnabled").value(false));

        // Delete by topic
        mockMvc.perform(delete("/api/assistant/memory/topics/Laravel")
                        .with(user(regularUser)).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true))
                .andExpect(jsonPath("$.deletedItems").value(1));
    }
}
