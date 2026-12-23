package com.hieu.edurepo.assistant.controller;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import com.hieu.edurepo.security.CustomUserPrincipal;
/** Trả về template workspace của chatbot; dữ liệu được tải tiếp qua API. */
@Controller
public class AssistantPageController {
    @GetMapping("/assistant")
    public String page(@RequestParam(required = false) String sessionId,
                       @AuthenticationPrincipal CustomUserPrincipal principal, Model model) {
        model.addAttribute("draftOwnerId", principal == null ? null : principal.getId());
        model.addAttribute("restoringSession", sessionId != null && !sessionId.isBlank());
        model.addAttribute("assistantRoles", principal == null ? java.util.Set.of() : principal.getAuthorities().stream()
                .map(authority -> authority.getAuthority()).collect(java.util.stream.Collectors.toSet()));
        return "assistant/workspace";
    }
}
