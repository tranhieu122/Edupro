package com.hieu.edurepo.assistant.metadata;

import com.hieu.edurepo.assistant.exception.AssistantExceptionHandler;
import com.hieu.edurepo.assistant.metadata.AiMetadataDtos.JobStatusResponse;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.security.CustomUserPrincipal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class AiMetadataControllerTest {

    private CustomUserPrincipal principal(long id, String role) {
        User u = new User();
        u.setId(id);
        u.setEmail("user" + id + "@edurepo.local");
        u.setPassword("test");
        return CustomUserPrincipal.from(u);
    }

    private void authenticate(CustomUserPrincipal principal, String role) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, List.of(new SimpleGrantedAuthority(role))));
    }

    @Test
    @DisplayName("POST /api/documents/ai-metadata/analyze trả 202 khi job đang chạy và 200 khi cache hit")
    void analyzeReturns202WhenRunningAnd200OnCacheHit() throws Exception {
        AiMetadataGenerationService service = mock(AiMetadataGenerationService.class);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new AiMetadataController(service))
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .setControllerAdvice(new AssistantExceptionHandler())
                .build();

        try {
            authenticate(principal(7L, "ROLE_SUBMITTER"), "ROLE_SUBMITTER");
            MockMultipartFile pdf = new MockMultipartFile("file", "php.pdf", "application/pdf", "%PDF-1.7\n".getBytes());

            when(service.startAnalysis(eq(7L), any(), eq(false))).thenReturn(
                    new JobStatusResponse("job-1", "RUNNING", "VALIDATING_FILE", "Đang kiểm tra tài liệu",
                            1, 7, 10L, "php.pdf", null, null, null, false, null, null, null));

            mvc.perform(multipart("/api/documents/ai-metadata/analyze").file(pdf))
                    .andExpect(status().isAccepted())
                    .andExpect(jsonPath("$.jobId").value("job-1"))
                    .andExpect(jsonPath("$.status").value("RUNNING"));

            when(service.startAnalysis(eq(7L), any(), eq(false))).thenReturn(
                    new JobStatusResponse("job-2", "COMPLETED", "COMPLETED", "Hoàn thành phân tích",
                            7, 7, 5L, "php.pdf", 12, 24, 20, true, null, null, null));

            mvc.perform(multipart("/api/documents/ai-metadata/analyze").file(pdf))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.cacheHit").value(true));
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    @DisplayName("GET /api/documents/ai-metadata/jobs/{jobId} trả 403 khi không phải chủ sở hữu và 401 khi chưa đăng nhập")
    void enforcesAuthAndOwnershipOnJobEndpoints() throws Exception {
        AiMetadataGenerationService service = mock(AiMetadataGenerationService.class);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new AiMetadataController(service))
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .setControllerAdvice(new AssistantExceptionHandler())
                .build();

        try {
            // Chưa đăng nhập -> 401
            SecurityContextHolder.clearContext();
            mvc.perform(get("/api/documents/ai-metadata/jobs/job-99"))
                    .andExpect(status().isUnauthorized());

            // Người khác truy cập job -> 403
            authenticate(principal(88L, "ROLE_SUBMITTER"), "ROLE_SUBMITTER");
            when(service.getJobStatus(88L, "job-99"))
                    .thenThrow(new AssistantFailure(403, "JOB_ACCESS_DENIED", "Bạn không có quyền truy cập tác vụ phân tích này."));
            mvc.perform(get("/api/documents/ai-metadata/jobs/job-99"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("JOB_ACCESS_DENIED"));
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
