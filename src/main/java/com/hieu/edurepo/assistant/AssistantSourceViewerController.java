package com.hieu.edurepo.assistant;

import com.hieu.edurepo.security.CustomUserPrincipal;
import jakarta.servlet.http.HttpServletResponse;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.ExceptionHandler;
import tools.jackson.databind.ObjectMapper;

@Controller
public class AssistantSourceViewerController {
    private static final String PDFJS_VERSION = "4.10.38";
    private final ConversationService conversations;
    private final AssistantStore store;
    private final ObjectMapper json;

    public AssistantSourceViewerController(ConversationService conversations, AssistantStore store, ObjectMapper json) {
        this.conversations = conversations;
        this.store = store;
        this.json = json;
    }

    @GetMapping("/api/assistant/messages/{id}/sources/{number}/viewer")
    public String view(@AuthenticationPrincipal CustomUserPrincipal principal, @PathVariable String id,
                       @PathVariable int number, Model model, HttpServletResponse response) {
        if (principal == null) throw AssistantFailure.missing();
        var source = conversations.source(principal.getId(), id, number);
        var index = conversations.sourceIndex(principal.getId(), id, number);
        boolean pdf = index.fileName().toLowerCase(Locale.ROOT).endsWith(".pdf");
        model.addAttribute("source", source);
        model.addAttribute("location", location(source));
        model.addAttribute("pdf", pdf);
        model.addAttribute("partial", index.partialContent());
        model.addAttribute("pdfjsVersion", PDFJS_VERSION);
        if (pdf) {
            Map<String, Object> viewerPayload = new LinkedHashMap<>();
            viewerPayload.put("messageId", id);
            viewerPayload.put("sourceNumber", source.number());
            viewerPayload.put("documentId", source.documentId());
            viewerPayload.put("versionId", source.versionId());
            viewerPayload.put("version", source.version());
            viewerPayload.put("indexId", source.indexId());
            viewerPayload.put("chunkId", source.chunkId());
            viewerPayload.put("page", source.page());
            viewerPayload.put("section", source.section());
            viewerPayload.put("locationType", source.locationType());
            viewerPayload.put("quote", source.quote());
            viewerPayload.put("fileUrl", "/api/assistant/messages/" + id + "/sources/" + number + "/file");
            viewerPayload.put("highlightStatus", source.highlightStatus());
            viewerPayload.put("pageWidth", source.pageWidth());
            viewerPayload.put("pageHeight", source.pageHeight());
            viewerPayload.put("highlightBoxes", source.highlightBoxes() != null ? source.highlightBoxes() : java.util.List.of());
            // Escape '</' so serialized JSON embedded in a <script type="application/json"> tag can never break out.
            String safeJson = json.writeValueAsString(viewerPayload).replace("</", "<\\/");
            model.addAttribute("pdfViewerPayloadJson", safeJson);
        }
        model.addAttribute("chunks", pdf ? java.util.List.of() : store.query(
            "select * from assistant_chunks where index_id=? order by ordinal", AssistantStore.CHUNK, index.id()));
        response.setHeader("Cache-Control", "no-store");
        return "assistant/source";
    }
    private static String location(AssistantData.Source source) {
        return switch(source.locationType()==null?"UNKNOWN":source.locationType()) {
            case "PAGE" -> source.page()==null?"Vị trí chưa xác định":"Trang "+source.page();
            case "PARAGRAPH" -> source.paragraphNumber()==null?source.section():"Đoạn "+source.paragraphNumber();
            case "LINE" -> source.startLine()==null?source.section():"Dòng "+source.startLine()+(source.endLine()!=null&&!source.endLine().equals(source.startLine())?"–"+source.endLine():"");
            case "SECTION" -> "Mục: "+source.section();
            default -> source.section()==null?"Vị trí chưa xác định":source.section();
        };
    }
    @ExceptionHandler(AssistantFailure.class)
    public String unavailable(AssistantFailure failure, HttpServletResponse response) {
        response.setStatus(failure.status);
        response.setHeader("Cache-Control", "no-store");
        return "assistant/source-unavailable";
    }
}
