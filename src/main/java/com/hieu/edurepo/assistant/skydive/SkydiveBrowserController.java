package com.hieu.edurepo.assistant.skydive;

import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.security.CustomUserPrincipal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;
import java.util.Map;

@RestController
@RequestMapping("/api/assistant/skydive/browser")
@PreAuthorize("hasRole('ADMIN')")
public class SkydiveBrowserController {
    private final SkydiveBrowserService browser;
    public SkydiveBrowserController(SkydiveBrowserService browser) { this.browser = browser; }
    public record Request(@NotBlank @Size(max=1200) String instruction) {}
    private long actor(CustomUserPrincipal principal) {
        if (principal == null || !principal.isEnabled() || principal.getAuthorities().stream().noneMatch(a -> "ROLE_ADMIN".equals(a.getAuthority())))
            throw new AssistantFailure(403, "AUTH_FORBIDDEN", "Chỉ admin được dùng trình duyệt Skydive.");
        return principal.getId();
    }
    @PostMapping("/run") public JsonNode run(@AuthenticationPrincipal CustomUserPrincipal principal, @Valid @RequestBody Request request) {
        return browser.run(actor(principal), request.instruction());
    }
    @GetMapping("/status") public JsonNode status(@AuthenticationPrincipal CustomUserPrincipal principal) { return browser.diagnostics(actor(principal)); }
    @PostMapping("/stop") public Map<String, Boolean> stop(@AuthenticationPrincipal CustomUserPrincipal principal) { browser.stop(actor(principal)); return Map.of("ok", true); }
}
