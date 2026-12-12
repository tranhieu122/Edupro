package com.hieu.edurepo.assistant.controller;

import com.hieu.edurepo.assistant.service.ConversationService;
import com.hieu.edurepo.assistant.retrieval.AssistantStore;
import com.hieu.edurepo.assistant.retrieval.CitationValidationService;
import com.hieu.edurepo.assistant.dto.AssistantData;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.security.CustomUserPrincipal;
import com.hieu.edurepo.service.FileStorageService;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.ExceptionHandler;
import tools.jackson.databind.ObjectMapper;

@Controller
public class AssistantSourceViewerController {
    static final String PDFJS_VERSION = "4.10.38";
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
            viewerPayload.put("highlightBoxes", source.highlightBoxes() != null ? source.highlightBoxes() : List.of());
            // Escape '</' so serialized JSON embedded in a <script type="application/json"> tag can never break out.
            String safeJson = json.writeValueAsString(viewerPayload).replace("</", "<\\/");
            model.addAttribute("pdfViewerPayloadJson", safeJson);
        }
        model.addAttribute("chunks", pdf ? List.of() : store.query(
            "select * from assistant_chunks where index_id=? order by ordinal", AssistantStore.CHUNK, index.id()));
        response.setHeader("Cache-Control", "no-store");
        return "assistant/source";
    }

    public static long requireAuthenticatedUserId(CustomUserPrincipal principal) {
        if (principal == null) {
            throw new AssistantFailure(401, "AUTH_REQUIRED", "Bạn cần đăng nhập.");
        }
        return principal.getId();
    }

    static ResponseEntity<Resource> serveIndexFile(AssistantData.Index index, FileStorageService storage) {
        boolean pdf = index.fileName().toLowerCase(Locale.ROOT).endsWith(".pdf");
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .contentType(pdf ? MediaType.APPLICATION_PDF : MediaType.APPLICATION_OCTET_STREAM)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        (pdf ? ContentDisposition.inline() : ContentDisposition.attachment())
                                .filename(index.fileName(), StandardCharsets.UTF_8).build().toString())
                .body(storage.load(index.filePath()));
    }

    static String renderDraftEvidenceViewer(long documentId,
                                            Long versionId,
                                            int versionNumber,
                                            String documentTitle,
                                            AssistantData.Index index,
                                            AssistantData.Chunk chunk,
                                            String fileUrl,
                                            AssistantStore store,
                                            ObjectMapper json,
                                            Model model,
                                            HttpServletResponse response) {
        boolean pdf = index.fileName().toLowerCase(Locale.ROOT).endsWith(".pdf");
        // Evidence access has already applied the checksum policy for its scope.
        // Reuse the same chunk and PDF coordinate validation as chat citations.
        List<AssistantData.HighlightBox> boxes = CitationValidationService.resolvePdfHighlightBoxes(index, chunk, true);
        String highlightStatus = CitationValidationService.resolveHighlightStatus(index, chunk, true);
        String quote = chunk.content() == null ? "" : chunk.content().replaceAll("\\s+", " ").trim();
        if (quote.length() > 360) quote = quote.substring(0, 360).trim() + "…";

        AssistantData.Source sourceView = new AssistantData.Source(
                chunk.ordinal() + 1,
                documentTitle,
                versionNumber,
                chunk.pageNumber(),
                chunk.section(),
                quote,
                fileUrl,
                documentId,
                chunk.id(),
                index.id(),
                "vi",
                "vi",
                chunk.startOffset(),
                chunk.endOffset(),
                chunk.paragraphNumber(),
                chunk.tableIndex(),
                chunk.startLine(),
                chunk.endLine(),
                chunk.locationType(),
                chunk.textHash(),
                highlightStatus,
                versionId,
                chunk.pageWidth(),
                chunk.pageHeight(),
                boxes
        );

        String location = chunk.pageNumber() != null
                ? "Trang " + chunk.pageNumber()
                : chunk.section() != null && !chunk.section().isBlank()
                ? chunk.section()
                : "Đoạn #" + (chunk.ordinal() + 1);

        model.addAttribute("source", sourceView);
        model.addAttribute("location", location);
        model.addAttribute("pdf", pdf);
        model.addAttribute("partial", index.partialContent());
        model.addAttribute("pdfjsVersion", PDFJS_VERSION);

        if (pdf) {
            Map<String, Object> viewerPayload = new LinkedHashMap<>();
            viewerPayload.put("documentId", documentId);
            viewerPayload.put("versionId", versionId);
            viewerPayload.put("version", versionNumber);
            viewerPayload.put("indexId", index.id());
            viewerPayload.put("chunkId", chunk.id());
            viewerPayload.put("page", chunk.pageNumber());
            viewerPayload.put("section", chunk.section());
            viewerPayload.put("locationType", chunk.locationType());
            viewerPayload.put("quote", quote);
            viewerPayload.put("fileUrl", fileUrl);
            viewerPayload.put("highlightStatus", highlightStatus);
            viewerPayload.put("pageWidth", chunk.pageWidth());
            viewerPayload.put("pageHeight", chunk.pageHeight());
            viewerPayload.put("highlightBoxes", boxes);
            model.addAttribute("pdfViewerPayloadJson", json.writeValueAsString(viewerPayload).replace("</", "<\\/"));
        }

        model.addAttribute("chunks", pdf ? List.of() : store.query(
                "select * from assistant_chunks where index_id = ? order by ordinal",
                AssistantStore.CHUNK, index.id()));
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
