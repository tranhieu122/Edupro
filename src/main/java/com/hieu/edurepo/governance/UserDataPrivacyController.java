package com.hieu.edurepo.governance;

import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.security.CustomUserPrincipal;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * Self-Service Data Governance & Privacy REST API (Phase 17).
 * Strictly binds to @AuthenticationPrincipal — a user can ONLY export or wipe their own data.
 */
@RestController
@RequestMapping("/api/privacy")
public class UserDataPrivacyController {

    private final DataGovernanceService governanceService;

    public UserDataPrivacyController(DataGovernanceService governanceService) {
        this.governanceService = governanceService;
    }

    private long requireUser(CustomUserPrincipal principal) {
        if (principal == null) {
            throw new AssistantFailure(401, "AUTH_REQUIRED", "Bạn cần đăng nhập để truy cập quyền riêng tư dữ liệu.");
        }
        return principal.getId();
    }

    @GetMapping("/export")
    public ResponseEntity<Map<String, Object>> exportMyData(@AuthenticationPrincipal CustomUserPrincipal principal) {
        long userId = requireUser(principal);
        Map<String, Object> payload = governanceService.exportUserData(userId);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename("edurepo-my-data.json", StandardCharsets.UTF_8).build().toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(MediaType.APPLICATION_JSON)
                .body(payload);
    }

    @DeleteMapping("/memory")
    public ResponseEntity<Map<String, Object>> wipeMyMemory(@AuthenticationPrincipal CustomUserPrincipal principal) {
        return ResponseEntity.ok(governanceService.wipePersonalAiMemory(requireUser(principal)));
    }

    @GetMapping("/retention-policy")
    public ResponseEntity<Map<String, Object>> retentionPolicy(@AuthenticationPrincipal CustomUserPrincipal principal) {
        requireUser(principal);
        return ResponseEntity.ok(governanceService.getRetentionPolicy());
    }
}
