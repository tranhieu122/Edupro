package com.hieu.edurepo.assistant.mentor;

import com.hieu.edurepo.assistant.exception.AssistantExceptionHandler;
import com.hieu.edurepo.assistant.mentor.repository.MemoryEventRepository;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.security.CustomUserPrincipal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class LearningMentorControllerTest {

    private CustomUserPrincipal principal(long id) {
        User u = new User();
        u.setId(id);
        u.setEmail("student" + id + "@edurepo.local");
        u.setPassword("test");
        return CustomUserPrincipal.from(u);
    }

    @Test
    @DisplayName("API Learning Mentor chặn 401 chưa đăng nhập và 403 khi truy cập lộ trình của người khác")
    void enforcesAuthAndOwnership() throws Exception {
        LearningProfileService profileService = mock(LearningProfileService.class);
        InterestDetectionService interestService = mock(InterestDetectionService.class);
        SkillGapAnalysisService skillGapService = mock(SkillGapAnalysisService.class);
        LearningRoadmapService roadmapService = mock(LearningRoadmapService.class);
        ProactiveRecommendationService proactiveService = mock(ProactiveRecommendationService.class);
        MemoryEventRepository eventRepo = mock(MemoryEventRepository.class);

        MockMvc mvc = MockMvcBuilders.standaloneSetup(new LearningMentorController(
                        profileService, interestService, skillGapService, roadmapService, proactiveService, eventRepo))
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .setControllerAdvice(new AssistantExceptionHandler())
                .build();

        try {
            SecurityContextHolder.clearContext();
            mvc.perform(get("/api/assistant/mentor/overview"))
                    .andExpect(status().isUnauthorized());

            SecurityContextHolder.getContext().setAuthentication(
                    new UsernamePasswordAuthenticationToken(principal(99L), null, List.of(new SimpleGrantedAuthority("ROLE_USER"))));
            when(roadmapService.getRoadmapDetail(99L, 12L))
                    .thenThrow(new AssistantFailure(403, "ROADMAP_ACCESS_DENIED", "Bạn không có quyền truy cập lộ trình của tài khoản khác."));

            mvc.perform(get("/api/assistant/mentor/roadmaps/12"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("ROADMAP_ACCESS_DENIED"));
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
