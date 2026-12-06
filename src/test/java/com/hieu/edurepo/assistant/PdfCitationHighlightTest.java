package com.hieu.edurepo.assistant;

import com.hieu.edurepo.assistant.service.ConversationService;
import com.hieu.edurepo.assistant.retrieval.AssistantIndexService;
import com.hieu.edurepo.assistant.retrieval.AssistantStore;
import com.hieu.edurepo.assistant.retrieval.DocumentChunker;
import com.hieu.edurepo.assistant.retrieval.DocumentTextExtractor;
import com.hieu.edurepo.assistant.retrieval.IsolatedDocumentExtractor;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.entity.*;
import com.hieu.edurepo.enums.*;
import com.hieu.edurepo.repository.*;
import com.hieu.edurepo.security.CustomUserPrincipal;
import com.hieu.edurepo.service.FileStorageService;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.util.*;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.*;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationHighlight;
import org.apache.pdfbox.pdmodel.graphics.color.PDColor;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceRGB;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.io.FileSystemResource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

import static com.hieu.edurepo.assistant.dto.AssistantData.*;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Comprehensive tests for direct PDF citation highlighting:
 * - Real PDFBox coordinate extraction (single-line, multi-line, bottom-of-page, Unicode, whitespace/newlines, no-text-layer).
 * - End-to-end Source API, PDF.js WebJar serving, viewer payload, and strict HIGHLIGHT_UNAVAILABLE fallbacks.
 * - Security checks: live file checksum tampering, stale index, hash mismatch, missing chunk, cross-message isolation,
 *   foreign user denial, untrusted URL query parameter rejection, and OpenAI malformed JSON error mapping.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:pdf-highlight-it;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "app.assistant.enabled=true",
        "app.assistant.worker-enabled=false",
        "app.assistant.openai-api-key=sk-fake-pdf-highlight-test-key",
        "app.assistant.openai-model=gpt-5-nano",
        "app.assistant.retrieval-mode=KEYWORD",
        "app.assistant.embedding-enabled=false"
})
@AutoConfigureMockMvc
@Sql(scripts = {
        "/db/migration/V25__document_assistant.sql",
        "/db/migration/V26__assistant_hybrid_retrieval.sql",
        "/db/migration/V27__assistant_chunk_language.sql",
        "/db/migration/V28__assistant_term_lookup.sql",
        "/db/migration/V29__assistant_source_locations_and_private_files.sql",
        "/db/migration/V30__assistant_pdf_highlight_boxes.sql",
        "/db/migration/V32__assistant_nullable_session_document.sql",
        "/db/migration/V34__assistant_review_private_scope.sql"
}, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
class PdfCitationHighlightTest {

    @TempDir Path tempDir;

    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired DocumentRepository documents;
    @Autowired DocumentVersionRepository versions;
    @Autowired AssistantStore store;
    @Autowired AssistantIndexService indexes;
    @Autowired DocumentChunker chunker;
    @Autowired IsolatedDocumentExtractor isolatedExtractor;
    @Autowired ConversationService conversations;
    @Autowired AssistantProperties properties;
    @Autowired ObjectMapper json;

    @MockitoBean FileStorageService storage;

    private HttpServer mockOpenAi;
    private volatile String mockChatBody;
    private User owner;
    private User foreignUser;

    @BeforeEach
    void setUp() throws Exception {
        mockChatBody = json.writeValueAsString(Map.of(
                "id", "chatcmpl-pdf-test",
                "choices", List.of(Map.of("message", Map.of(
                        "role", "assistant",
                        "content", "{\"answer\":\"Spring Boot auto-configuration simplifies setup [S1].\",\"status\":\"ANSWER\"}"
                )))
        ));
        mockOpenAi = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockOpenAi.createContext("/chat/completions", exchange -> {
            byte[] bytes = mockChatBody.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            try (var os = exchange.getResponseBody()) { os.write(bytes); }
        });
        mockOpenAi.start();

        properties.setEnabled(true);
        properties.setOpenAiApiKey("sk-fake-pdf-highlight-test-key");
        properties.setOpenAiModel("gpt-5-nano");
        properties.setOpenAiBaseUrl("http://127.0.0.1:" + mockOpenAi.getAddress().getPort());
        properties.setEmbeddingEnabled(false);
        properties.setRetrievalMode("KEYWORD");
        properties.setRequestsPerMinute(100);

        owner = createUser(RoleName.USER);
        foreignUser = createUser(RoleName.USER);
    }

    @AfterEach
    void tearDown() {
        if (mockOpenAi != null) mockOpenAi.stop(0);
        store.update("update assistant_indexes set status='INDEX_FAILED' where status in ('QUEUED','PROCESSING')");
    }

    private User createUser(RoleName roleName) {
        var u = new User();
        String email = "pdf-" + UUID.randomUUID() + "@example.test";
        u.setUsername(email);
        u.setEmail(email);
        u.setPassword("unused");
        u.setEnabled(true);
        u.setRoles(Set.of(roles.findByName(roleName).orElseThrow()));
        return users.saveAndFlush(u);
    }

    private Path createRealPdf(String filename, List<List<PageLine>> pages) throws Exception {
        Path file = tempDir.resolve(filename);
        Path ttfCandidate = Path.of("C:\\Windows\\Fonts\\arial.ttf");
        boolean hasTtf = Files.exists(ttfCandidate);
        try (var pdf = new PDDocument()) {
            PDFont font = hasTtf
                    ? PDType0Font.load(pdf, ttfCandidate.toFile())
                    : new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            for (List<PageLine> pageLines : pages) {
                PDPage page = new PDPage(PDRectangle.A4);
                pdf.addPage(page);
                if (!pageLines.isEmpty()) {
                    try (var out = new PDPageContentStream(pdf, page)) {
                        for (PageLine line : pageLines) {
                            String text = hasTtf ? line.text() : line.asciiFallback();
                            out.beginText();
                            out.setFont(font, 12);
                            out.newLineAtOffset(line.x(), line.y());
                            out.showText(text);
                            out.endText();
                        }
                    }
                }
            }
            pdf.save(file.toFile());
        }
        return file;
    }

    private record PageLine(float x, float y, String text, String asciiFallback) {
        PageLine(float x, float y, String text) { this(x, y, text, text); }
    }

    @Test
    void existingYellowPdfAnnotationDoesNotValidateMissingEduRepoCoordinates() throws Exception {
        Path pdfFile = createRealPdf("annotated-middle-page.pdf", List.of(
                List.of(new PageLine(60, 740, "Introduction to the sample document.")),
                List.of(new PageLine(60, 720, "First line of cited evidence in the middle page."),
                        new PageLine(60, 700, "Second line of cited evidence in the middle page.")),
                List.of(new PageLine(60, 740, "References for the sample document."))));
        try (var pdf = org.apache.pdfbox.Loader.loadPDF(pdfFile.toFile())) {
            var highlight = new PDAnnotationHighlight();
            highlight.setRectangle(new PDRectangle(55, 690, 350, 40));
            highlight.setQuadPoints(new float[] {55, 730, 405, 730, 55, 690, 405, 690});
            highlight.setColor(new PDColor(new float[] {1, 1, 0}, PDDeviceRGB.INSTANCE));
            highlight.constructAppearances(pdf);
            pdf.getPage(1).getAnnotations().add(highlight);
            pdf.save(pdfFile.toFile());
        }
        try (var pdf = org.apache.pdfbox.Loader.loadPDF(pdfFile.toFile())) {
            assertEquals(1, pdf.getPage(1).getAnnotations().size());
            var renderer = new PDFRenderer(pdf);
            var withAnnotation = renderer.renderImage(1, 1f);
            renderer.setAnnotationsFilter(annotation -> false);
            var withoutAnnotation = renderer.renderImage(1, 1f);
            int changedPixels = 0;
            for (int y = 0; y < withAnnotation.getHeight(); y++)
                for (int x = 0; x < withAnnotation.getWidth(); x++)
                    if (withAnnotation.getRGB(x, y) != withoutAnnotation.getRGB(x, y)) changedPixels++;
            assertTrue(changedPixels > 0, "The yellow PDF annotation should paint independently of EduRepo overlays");
        }
        var extracted = DocumentTextExtractor.extract(pdfFile, "annotated-middle-page.pdf", 10, 50000);
        var chunk = chunker.chunks("annotated-index", extracted).stream()
                .filter(c -> Integer.valueOf(2).equals(c.pageNumber())).findFirst().orElseThrow();
        assertFalse(DocumentChunker.parseBoxes(chunk.highlightBoxesJson()).isEmpty());
        var withoutCoordinates = new Chunk(chunk.id(), chunk.indexId(), chunk.ordinal(), chunk.pageNumber(),
                chunk.section(), chunk.content(), chunk.startOffset(), chunk.endOffset(), chunk.paragraphNumber(),
                chunk.tableIndex(), chunk.startLine(), chunk.endLine(), chunk.locationType(), chunk.textHash(),
                chunk.pageWidth(), chunk.pageHeight(), null);
        var index = new Index(chunk.indexId(), 1L, null, "test", pdfFile.toString(), pdfFile.getFileName().toString(),
                1, "READY", 0, null, null, 1, false, "PENDING", null, null, "test");
        assertEquals("HIGHLIGHT_UNAVAILABLE",
                com.hieu.edurepo.assistant.retrieval.CitationValidationService.resolveHighlightStatus(index, withoutCoordinates, true));
    }

    private Document createPublishedPdfDoc(String title, Path pdfFile, String checksum) {
        String storedKey = pdfFile.getFileName().toString();
        when(storage.load(storedKey)).thenReturn(new FileSystemResource(pdfFile));
        when(storage.checksum(storedKey)).thenReturn(checksum);

        var d = new Document();
        d.setTitle(title);
        d.setStatus(DocumentStatus.PUBLISHED);
        d.setFileName(storedKey);
        d.setFilePath(storedKey);
        d = documents.saveAndFlush(d);

        var v = new DocumentVersion();
        v.setDocument(d);
        v.setVersionNumber(1);
        v.setFileName(storedKey);
        v.setFilePath(storedKey);
        v.setChecksum(checksum);
        v.setCurrentVersion(true);
        versions.saveAndFlush(v);
        return d;
    }

    // -------------------------------------------------------------------------
    // 1. PDFBox Extraction Scenarios (Single-Line, Multi-Line, Bottom-of-Page, Unicode, Whitespace, No-Text-Layer)
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("Extracts deterministic bounding boxes for single-line, multi-line, end-of-page, Unicode, and whitespace PDFs; rejects scan-only PDF")
    void extractsDeterministicBoundingBoxesAcrossAllPdfLayouts() throws Exception {
        // Page 1: single line; Page 2: multi-line with whitespace & Unicode; Page 3: bottom of page
        Path pdf = createRealPdf("layouts.pdf", List.of(
                List.of(new PageLine(60, 740, "Spring Boot auto-configuration simplifies Java development.")),
                List.of(
                        new PageLine(60, 720, "Đa hình   trong Java   cho phép mở rộng linh hoạt.",
                                "Polymorphism   in Java   enables flexible extension."),
                        new PageLine(60, 700, "Dòng thứ hai chứa ký tự đặc biệt: café résumé.",
                                "Second line contains accented Unicode: café résumé.")
                ),
                List.of(new PageLine(60, 65, "Footer paragraph placed near the bottom edge of page three."))
        ));

        var extracted = DocumentTextExtractor.extract(pdf, "layouts.pdf", 200, 50000);
        assertEquals(3, extracted.blocks().size());
        assertFalse(extracted.partial());

        var chunks = chunker.chunks("idx-layouts", extracted);
        assertEquals(3, chunks.size());

        // Single-line chunk (page 1)
        Chunk c1 = chunks.get(0);
        assertEquals(1, c1.pageNumber());
        assertEquals("PAGE", c1.locationType());
        assertNotNull(c1.pageWidth());
        assertNotNull(c1.pageHeight());
        var boxes1 = DocumentChunker.parseBoxes(c1.highlightBoxesJson());
        assertEquals(1, boxes1.size(), "Single-line chunk should merge cleanly into 1 box");
        assertEquals(1, boxes1.getFirst().page());
        assertTrue(boxes1.getFirst().x() >= 55 && boxes1.getFirst().width() > 150);
        assertTrue(boxes1.getFirst().y() < 150, "Top line should be near top of page in top-down coordinates");

        // Multi-line + Unicode + whitespace chunk (page 2)
        Chunk c2 = chunks.get(1);
        assertEquals(2, c2.pageNumber());
        var boxes2 = DocumentChunker.parseBoxes(c2.highlightBoxesJson());
        assertTrue(boxes2.size() >= 2, "Multi-line chunk must produce distinct boxes per line");
        assertTrue(boxes2.stream().allMatch(b -> b.page() == 2));
        assertTrue(boxes2.get(1).y() > boxes2.get(0).y(), "Second line y must be below first line y");
        assertTrue(c2.content().contains("café") || c2.content().contains("Đa hình"));

        // End-of-page chunk (page 3, PDF baseline y=65 from bottom => top-down y ≈ 842 - 65 = 777)
        Chunk c3 = chunks.get(2);
        assertEquals(3, c3.pageNumber());
        var boxes3 = DocumentChunker.parseBoxes(c3.highlightBoxesJson());
        assertEquals(1, boxes3.size());
        assertTrue(boxes3.getFirst().y() > c3.pageHeight() * 0.85,
                "Bottom-of-page chunk must have top-down y near pageHeight, got " + boxes3.getFirst().y());

        // Isolated child JVM IPC preserves all spans & pageWidth/pageHeight identically
        when(storage.load("layouts.pdf")).thenReturn(new FileSystemResource(pdf));
        Index fakeJob = new Index("idx-ipc", 1L, 1L, "fp", "layouts.pdf", "layouts.pdf", 1,
                "PROCESSING", 1, "tok", null, 0, false, "PENDING", null, null, "hybrid-v4-pdfbox-openai-test");
        var ipcExtracted = isolatedExtractor.extract(fakeJob);
        assertEquals(3, ipcExtracted.blocks().size());
        assertFalse(ipcExtracted.blocks().get(1).spans().isEmpty());
        assertNotNull(ipcExtracted.blocks().get(1).pageWidth());

        // PDF without text layer (blank/scan page) -> NO_TEXT_OCR_REQUIRED
        Path noTextPdf = createRealPdf("scan-only.pdf", List.of(List.of()));
        var ex = assertThrows(java.io.IOException.class,
                () -> DocumentTextExtractor.extract(noTextPdf, "scan-only.pdf", 200, 50000));
        assertEquals("NO_TEXT_OCR_REQUIRED", ex.getMessage());
    }

    // -------------------------------------------------------------------------
    // 2. End-to-End Citation Highlight, PDF.js WebJar, Checksum Tampering, Security & Malformed OpenAI JSON
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("Full citation flow returns verified PDF bounding boxes, serves PDF.js viewer cleanly, rejects tampering/untrusted params/cross-message/foreign owner, and maps malformed OpenAI JSON")
    void endToEndPdfHighlightFlowAndSecurityGuards() throws Exception {
        Path pdfFile = createRealPdf("spring-guide.pdf", List.of(
                List.of(new PageLine(60, 740, "Cover page introduction for the Spring reference manual.")),
                List.of(
                        new PageLine(60, 720, "Spring Boot auto-configuration configures beans automatically."),
                        new PageLine(60, 700, "Developers can override defaults using application properties.")
                ),
                List.of(new PageLine(60, 740, "References and further reading for the Spring guide."))
        ));
        Document doc = createPublishedPdfDoc("Spring Boot Guide", pdfFile, "checksum-v1-abc");

        var queued = indexes.enqueue(doc.getId(), false);
        store.update("update assistant_indexes set next_attempt_at=? where id=?",
                LocalDateTime.now().minusSeconds(1), queued.id());
        var job = indexes.claim();
        assertNotNull(job);
        var extracted = isolatedExtractor.extract(job);
        indexes.complete(job, chunker.chunks(job.id(), extracted), extracted.partial());

        String sessionId = conversations.create(owner.getId(), doc.getId()).id();
        var answer1 = conversations.ask(owner.getId(), sessionId,
                new Ask("Spring Boot auto-configuration hoạt động thế nào?", UUID.randomUUID().toString()));
        assertEquals("COMPLETED", answer1.status());

        // 1. Source API returns complete verified PDF metadata & bounding boxes on page 2
        mvc.perform(get("/api/assistant/messages/{id}/sources/1", answer1.messageId())
                        .with(user(CustomUserPrincipal.from(owner))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.documentId").value(doc.getId()))
                .andExpect(jsonPath("$.versionId").isNumber())
                .andExpect(jsonPath("$.indexId").value(job.id()))
                .andExpect(jsonPath("$.chunkId").isNotEmpty())
                .andExpect(jsonPath("$.page").value(2))
                .andExpect(jsonPath("$.startOffset").isNumber())
                .andExpect(jsonPath("$.endOffset").isNumber())
                .andExpect(jsonPath("$.textHash").isNotEmpty())
                .andExpect(jsonPath("$.locationType").value("PAGE"))
                .andExpect(jsonPath("$.highlightStatus").value("AVAILABLE"))
                .andExpect(jsonPath("$.pageWidth").value(greaterThan(500.0)))
                .andExpect(jsonPath("$.pageHeight").value(greaterThan(800.0)))
                .andExpect(jsonPath("$.highlightBoxes", hasSize(greaterThanOrEqualTo(2))))
                .andExpect(jsonPath("$.highlightBoxes[0].page").value(2));

        // 2. PDF.js WebJar asset is served offline from same origin with JavaScript MIME
        mvc.perform(get("/webjars/pdfjs-dist/4.10.38/build/pdf.min.mjs"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", containsString("javascript")));

        // 3. Viewer renders PDF.js root (NO raw <iframe>) and ignores malicious URL query params
        String viewerHtml = mvc.perform(get("/api/assistant/messages/{id}/sources/1/viewer", answer1.messageId())
                        .param("page", "99")
                        .param("chunkId", "forged-chunk")
                        .param("documentId", "9999")
                        .param("quote", "<script>alert(1)</script>")
                        .with(user(CustomUserPrincipal.from(owner))))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(content().string(containsString("id=\"pdf-viewer-root\"")))
                .andExpect(content().string(containsString("assistant-pdf-viewer.js")))
                .andExpect(content().string(containsString("id=\"pdf-source-payload\"")))
                .andExpect(content().string(not(containsString("<iframe"))))
                .andReturn().getResponse().getContentAsString();
        assertFalse(viewerHtml.contains("<script>alert(1)</script>"));
        assertFalse(viewerHtml.contains("forged-chunk"));
        assertTrue(viewerHtml.contains("assistant-pdf-viewer.js?v=20261203-1"));
        assertTrue(viewerHtml.contains("assistant-source.css?v=20261204-2"));
        assertTrue(viewerHtml.contains("Highlight đã xác thực"));
        assertEquals("AVAILABLE", embeddedPayload(viewerHtml).path("highlightStatus").asString());
        assertTrue(embeddedPayload(viewerHtml).path("highlightBoxes").size() >= 2);
        assertTrue(viewerHtml.contains("toàn bộ đoạn trích đã lập chỉ mục"));

        // 4. Cross-message isolation: a second message with no source #2 (or direct metadata answer with no sources)
        // cannot open answer1's sources
        var answer2 = conversations.ask(owner.getId(), sessionId,
                new Ask("Tài liệu này có bao nhiêu lượt xem?", UUID.randomUUID().toString()));
        mvc.perform(get("/api/assistant/messages/{id}/sources/1", answer2.messageId())
                        .with(user(CustomUserPrincipal.from(owner))))
                .andExpect(status().isNotFound());

        // 5. Foreign user cannot open source API, file, or viewer
        mvc.perform(get("/api/assistant/messages/{id}/sources/1", answer1.messageId())
                        .with(user(CustomUserPrincipal.from(foreignUser))))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/assistant/messages/{id}/sources/1/viewer", answer1.messageId())
                        .with(user(CustomUserPrincipal.from(foreignUser))))
                .andExpect(status().isNotFound());

        // 6. Live PDF file checksum tampering on disk -> HIGHLIGHT_UNAVAILABLE & empty highlightBoxes
        when(storage.checksum("spring-guide.pdf")).thenReturn("tampered-checksum-on-disk");
        mvc.perform(get("/api/assistant/messages/{id}/sources/1", answer1.messageId())
                        .with(user(CustomUserPrincipal.from(owner))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.highlightStatus").value("HIGHLIGHT_UNAVAILABLE"))
                .andExpect(jsonPath("$.highlightBoxes", hasSize(0)))
                .andExpect(jsonPath("$.quote", containsString("auto-configuration")));
        String unavailableHtml = mvc.perform(get("/api/assistant/messages/{id}/sources/1/viewer", answer1.messageId())
                        .with(user(CustomUserPrincipal.from(owner))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertTrue(unavailableHtml.contains("HIGHLIGHT_UNAVAILABLE"));
        assertEquals("HIGHLIGHT_UNAVAILABLE", embeddedPayload(unavailableHtml).path("highlightStatus").asString());
        assertEquals(0, embeddedPayload(unavailableHtml).path("highlightBoxes").size());

        // Restore live checksum -> AVAILABLE again
        when(storage.checksum("spring-guide.pdf")).thenReturn("checksum-v1-abc");

        // 7. Missing bounding boxes -> HIGHLIGHT_UNAVAILABLE (never guesses)
        String chunkId = answer1.sources().getFirst().chunkId();
        String savedBoxes = store.jdbc().queryForObject("select highlight_boxes from assistant_chunks where id=?", String.class, chunkId);
        store.update("update assistant_chunks set highlight_boxes=null where id=?", chunkId);
        mvc.perform(get("/api/assistant/messages/{id}/sources/1", answer1.messageId())
                        .with(user(CustomUserPrincipal.from(owner))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.highlightStatus").value("HIGHLIGHT_UNAVAILABLE"))
                .andExpect(jsonPath("$.highlightBoxes", hasSize(0)));

        // Restore boxes, corrupt text_hash -> HIGHLIGHT_UNAVAILABLE
        store.update("update assistant_chunks set highlight_boxes=?, text_hash='wrong-hash' where id=?", savedBoxes, chunkId);
        mvc.perform(get("/api/assistant/messages/{id}/sources/1", answer1.messageId())
                        .with(user(CustomUserPrincipal.from(owner))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.highlightStatus").value("HIGHLIGHT_UNAVAILABLE"))
                .andExpect(jsonPath("$.highlightBoxes", hasSize(0)));

        // 8. Deleted chunk / source -> 404
        store.update("delete from assistant_sources where message_id=?", answer1.messageId());
        mvc.perform(get("/api/assistant/messages/{id}/sources/1", answer1.messageId())
                        .with(user(CustomUserPrincipal.from(owner))))
                .andExpect(status().isNotFound());

        // 9. Malformed OpenAI JSON response -> 502 PROVIDER_INVALID_RESPONSE
        mockChatBody = "{not-valid-json-from-provider";
        mvc.perform(post("/api/assistant/sessions/{id}/messages", sessionId)
                        .with(user(CustomUserPrincipal.from(owner))).with(csrf())
                        .contentType("application/json")
                        .content(json.writeValueAsString(new Ask("Spring Boot auto-configuration?", UUID.randomUUID().toString()))))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("PROVIDER_INVALID_RESPONSE"));
    }

    private tools.jackson.databind.JsonNode embeddedPayload(String html) {
        var matcher = java.util.regex.Pattern.compile(
                "<script[^>]*id=\"pdf-source-payload\"[^>]*>(.*?)</script>", java.util.regex.Pattern.DOTALL)
                .matcher(html);
        assertTrue(matcher.find(), "PDF viewer payload is missing");
        return json.readTree(matcher.group(1));
    }
}
