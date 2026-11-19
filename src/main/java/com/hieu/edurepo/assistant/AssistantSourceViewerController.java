package com.hieu.edurepo.assistant;

import com.hieu.edurepo.security.CustomUserPrincipal;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Locale;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.ExceptionHandler;

@Controller
public class AssistantSourceViewerController {
    private final ConversationService conversations;
    private final AssistantStore store;
    public AssistantSourceViewerController(ConversationService conversations, AssistantStore store) {
        this.conversations = conversations; this.store = store;
    }
    @GetMapping("/api/assistant/messages/{id}/sources/{number}/viewer")
    public String view(@AuthenticationPrincipal CustomUserPrincipal principal, @PathVariable String id,
                       @PathVariable int number, Model model, HttpServletResponse response) {
        if (principal == null) throw AssistantFailure.missing();
        var source = conversations.source(principal.getId(), id, number);
        var index = conversations.sourceIndex(principal.getId(), id, number);
        boolean pdf = index.fileName().toLowerCase(Locale.ROOT).endsWith(".pdf");
        model.addAttribute("source", source);
        model.addAttribute("pdf", pdf);
        model.addAttribute("partial", index.partialContent());
        model.addAttribute("chunks", pdf ? java.util.List.of() : store.query(
            "select * from assistant_chunks where index_id=? order by ordinal", AssistantStore.CHUNK, index.id()));
        response.setHeader("Cache-Control", "no-store");
        return "assistant/source";
    }
    @ExceptionHandler(AssistantFailure.class)
    public String unavailable(AssistantFailure failure, HttpServletResponse response) {
        response.setStatus(failure.status);
        response.setHeader("Cache-Control", "no-store");
        return "assistant/source-unavailable";
    }
}
