package com.hieu.edurepo.assistant.retrieval;

import com.hieu.edurepo.assistant.cache.MultilingualLocalEmbeddingService;
import com.hieu.edurepo.assistant.cache.QuestionNormalizer;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.controller.AdminIndexingController;
import com.hieu.edurepo.assistant.dto.AssistantData;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.assistant.provider.LocalEmbeddingProvider;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.security.access.prepost.PreAuthorize;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Comprehensive verification suite for the upgraded 4-Tier Hybrid Document Extraction
 * and Local RAG Indexing Pipeline (Section 10).
 */
class HybridDocumentIndexingTest {

    @TempDir
    Path tempDir;

    private HybridPdfOcrExtractor newExtractor() {
        AssistantProperties props = new AssistantProperties();
        props.setMaxPages(50);
        props.setMaxExtractedChars(500_000);
        props.setMaxFileBytes(50_000_000L);
        return new HybridPdfOcrExtractor(props, null);
    }

    private DocumentChunker newChunker() {
        AssistantProperties props = new AssistantProperties();
        props.setChunkChars(500);
        props.setOverlapChars(80);
        return new DocumentChunker(props, null);
    }

    private Path createNativePdf(String filename, List<String> pageLines) throws IOException {
        Path pdfPath = tempDir.resolve(filename);
        try (PDDocument doc = new PDDocument()) {
            PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            for (String body : pageLines) {
                PDPage page = new PDPage(PDRectangle.A4);
                doc.addPage(page);
                try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                    cs.beginText();
                    cs.setFont(font, 12);
                    cs.newLineAtOffset(50, 750);
                    for (String line : body.split("\n")) {
                        cs.showText(line);
                        cs.newLineAtOffset(0, -18);
                    }
                    cs.endText();
                }
            }
            doc.save(pdfPath.toFile());
        }
        return pdfPath;
    }

    private BufferedImage renderTextScanImage(List<String> lines) {
        BufferedImage img = new BufferedImage(1240, 1754, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, img.getWidth(), img.getHeight());
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(Color.BLACK);
        g.setFont(new Font("SansSerif", Font.PLAIN, 36));
        int y = 160;
        for (String line : lines) {
            g.drawString(line, 90, y);
            y += 64;
        }
        g.dispose();
        return img;
    }

    private Path createScannedPdf(String filename, List<List<String>> pagesOfLines) throws IOException {
        Path pdfPath = tempDir.resolve(filename);
        try (PDDocument doc = new PDDocument()) {
            for (List<String> lines : pagesOfLines) {
                PDPage page = new PDPage(PDRectangle.A4);
                doc.addPage(page);
                BufferedImage scan = renderTextScanImage(lines);
                var pdImg = LosslessFactory.createFromImage(doc, scan);
                try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                    cs.drawImage(pdImg, 0, 0, PDRectangle.A4.getWidth(), PDRectangle.A4.getHeight());
                }
                scan.flush();
            }
            doc.save(pdfPath.toFile());
        }
        return pdfPath;
    }

    @Test
    void tier1NativePdfExtractsTextAndPreservesPageCitations() throws IOException {
        Path pdf = createNativePdf("normal.pdf", List.of(
                "Chapter 1: Operating Systems Overview\nProcesses, threads, scheduling, and memory management form the core of modern operating systems.",
                "Chapter 2: Virtual Memory and Paging\nPage tables map virtual addresses to physical memory frames with hardware TLB caching support."
        ));

        var res = newExtractor().extractHybrid(pdf, "normal.pdf", false);
        assertEquals(2, res.metrics().totalPages());
        assertEquals(2, res.metrics().nativePages());
        assertEquals(0, res.metrics().ocrPages());
        assertFalse(res.metrics().ocrUsed());
        assertEquals("TIER1_NATIVE", res.metrics().tierSummary());
        assertEquals(100.0, res.metrics().coveragePercent());

        var chunks = newChunker().chunks("idx-1", res.extracted());
        assertTrue(chunks.size() >= 2);
        assertEquals(1, chunks.get(0).pageNumber());
        assertEquals(2, chunks.get(chunks.size() - 1).pageNumber());
    }

    @Test
    void tier2FullScannedPdfRecoveredViaLocalTesseractOcr() throws IOException {
        var extractor = newExtractor();
        assertTrue(extractor.isOcrAvailable(), "Local Tesseract binary must be installed in EduRepo/tools/tesseract");

        Path scanPdf = createScannedPdf("scanned.pdf", List.of(List.of(
                "EDUREPO LOCAL RAG PIPELINE VERIFICATION",
                "This scanned document contains zero native text layer.",
                "Local Tesseract OCR must extract every paragraph cleanly",
                "without calling any external paid cloud OCR service."
        )));

        var res = extractor.extractHybrid(scanPdf, "scanned.pdf", false);
        assertEquals(1, res.metrics().totalPages());
        assertEquals(0, res.metrics().nativePages());
        assertEquals(1, res.metrics().ocrPages());
        assertTrue(res.metrics().ocrUsed());
        assertEquals("TIER2_OCR_RECOVERED", res.metrics().tierSummary());
        String text = res.extracted().blocks().getFirst().text().toLowerCase();
        assertTrue(text.contains("edurepo") || text.contains("tesseract") || text.contains("scanned"),
                "Expected OCR text to contain document keywords, got: " + text);
        assertTrue(res.extracted().blocks().getFirst().section().contains("(OCR)"));
    }

    @Test
    void hybridPdfCombinesNativePageAndScannedOcrPage() throws IOException {
        var extractor = newExtractor();
        Path hybridPdf = tempDir.resolve("hybrid.pdf");
        try (PDDocument doc = new PDDocument()) {
            // Page 1: native text
            PDPage p1 = new PDPage(PDRectangle.A4);
            doc.addPage(p1);
            try (PDPageContentStream cs = new PDPageContentStream(doc, p1)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                cs.newLineAtOffset(50, 740);
                cs.showText("Page 1 Native Content: Relational Database Normalization and B-Tree Indexes.");
                cs.newLineAtOffset(0, -18);
                cs.showText("Transactions guarantee ACID properties across concurrent database queries.");
                cs.endText();
            }
            // Page 2: pure scanned image
            PDPage p2 = new PDPage(PDRectangle.A4);
            doc.addPage(p2);
            BufferedImage scan = renderTextScanImage(List.of(
                    "PAGE TWO SCANNED APPENDIX",
                    "Query optimization relies on cost based execution plans",
                    "and accurate histogram statistics for join ordering."
            ));
            var pdImg = LosslessFactory.createFromImage(doc, scan);
            try (PDPageContentStream cs = new PDPageContentStream(doc, p2)) {
                cs.drawImage(pdImg, 0, 0, PDRectangle.A4.getWidth(), PDRectangle.A4.getHeight());
            }
            scan.flush();
            doc.save(hybridPdf.toFile());
        }

        var res = extractor.extractHybrid(hybridPdf, "hybrid.pdf", false);
        assertEquals(2, res.metrics().totalPages());
        assertEquals(1, res.metrics().nativePages());
        assertEquals(1, res.metrics().ocrPages());
        assertTrue(res.metrics().ocrUsed());
        assertEquals("HYBRID_NATIVE_AND_OCR", res.metrics().tierSummary());
        assertEquals(1, res.extracted().blocks().get(0).page());
        assertEquals(2, res.extracted().blocks().get(1).page());
    }

    @Test
    void vietnameseDiacriticsPdfPreservesUnicodeNfcAndHighQualityScore() throws IOException {
        Path fontPath = Path.of("C:\\Windows\\Fonts\\arial.ttf");
        if (!Files.exists(fontPath)) {
            // Fallback validation via TXT + Quality Validator if system font is absent
            var q = DocumentContentQualityValidator.evaluatePage(
                    "Giáo trình Hệ quản trị cơ sở dữ liệu quan hệ: Chuẩn hóa dữ liệu, khóa chính, khóa ngoại và giao dịch ACID.");
            assertTrue(q.acceptable());
            assertTrue(q.qualityScore() >= 0.7);
            return;
        }
        Path vnPdf = tempDir.resolve("tieng-viet.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDType0Font unicodeFont = PDType0Font.load(doc, fontPath.toFile());
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(unicodeFont, 12);
                cs.newLineAtOffset(50, 750);
                cs.showText("Chương 1: Cấu trúc dữ liệu và giải thuật nâng cao trong Khoa học máy tính.");
                cs.newLineAtOffset(0, -20);
                cs.showText("Cây nhị phân tìm kiếm cân bằng AVL và thuật toán tìm đường đi ngắn nhất Dijkstra.");
                cs.endText();
            }
            doc.save(vnPdf.toFile());
        }

        var res = newExtractor().extractHybrid(vnPdf, "tieng-viet.pdf", false);
        String text = res.extracted().blocks().getFirst().text();
        assertTrue(text.contains("Cấu trúc dữ liệu"), "Vietnamese diacritics must be preserved: " + text);
        assertTrue(text.contains("Dijkstra"));
        assertTrue(res.metrics().qualityScore() >= 0.65);
    }

    @Test
    void multiPagePdfWithTablesAndMathFormulasMaintainsStructureAndPageNumbers() throws IOException {
        Path pdf = createNativePdf("math-table.pdf", List.of(
                "Page 1: Linear Algebra\nEquation: A * x = b, where det(A) != 0 and ||x||_2 <= 10.5",
                "Page 2: Benchmark Table\n| Algorithm | Time Complexity | Space |\n| QuickSort | O(n log n) | O(log n) |\n| MergeSort | O(n log n) | O(n) |",
                "Page 3: Probability Theory\nBayes Theorem: P(A|B) = P(B|A) * P(A) / P(B) for independent events.",
                "Page 4: Graph Algorithms\nMinimum Spanning Tree with Kruskal and Prim algorithms in weighted graphs.",
                "Page 5: Summary Notes\nAll five pages must retain accurate page numbers for RAG citations."
        ));

        var res = newExtractor().extractHybrid(pdf, "math-table.pdf", false);
        assertEquals(5, res.metrics().totalPages());
        assertEquals(5, res.extracted().blocks().size());
        var chunks = newChunker().chunks("idx-math", res.extracted());
        Set<Integer> pages = new HashSet<>();
        chunks.forEach(c -> pages.add(c.pageNumber()));
        assertEquals(Set.of(1, 2, 3, 4, 5), pages);
        assertTrue(chunks.stream().anyMatch(c -> c.content().contains("O(n log n)")));
        assertTrue(chunks.stream().anyMatch(c -> c.content().contains("P(A|B)")));
    }

    @Test
    void corruptedPdfThrowsCorruptedFileErrorCode() throws IOException {
        Path badPdf = tempDir.resolve("corrupted.pdf");
        Files.writeString(badPdf, "NOT_A_VALID_PDF_BINARY_HEADER_12345", StandardCharsets.UTF_8);

        AssistantFailure ex = assertThrows(AssistantFailure.class,
                () -> newExtractor().extractHybrid(badPdf, "corrupted.pdf", false));
        assertEquals("CORRUPTED_FILE", ex.code);
        assertFalse(AssistantIndexService.isRetryableError(ex.code));
    }

    @Test
    void passwordProtectedAndNoExtractPermissionPdfClassifiedSafely() throws IOException {
        Path lockedPdf = tempDir.resolve("locked.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                cs.newLineAtOffset(50, 750);
                cs.showText("Secret DRM-protected textbook content.");
                cs.endText();
            }
            AccessPermission ap = new AccessPermission();
            ap.setCanExtractContent(false);
            StandardProtectionPolicy spp = new StandardProtectionPolicy("owner-secret", "", ap);
            spp.setEncryptionKeyLength(128);
            doc.protect(spp);
            doc.save(lockedPdf.toFile());
        }

        AssistantFailure ex = assertThrows(AssistantFailure.class,
                () -> newExtractor().extractHybrid(lockedPdf, "locked.pdf", false));
        assertEquals("PASSWORD_PROTECTED", ex.code);
        assertFalse(AssistantIndexService.isRetryableError(ex.code), "PASSWORD_PROTECTED must never retry infinitely");
    }

    @Test
    void docxAndTxtFilesExtractAndValidateCleanly() throws IOException {
        // DOCX
        Path docx = tempDir.resolve("lecture.docx");
        try (XWPFDocument doc = new XWPFDocument(); OutputStream out = Files.newOutputStream(docx)) {
            var p1 = doc.createParagraph();
            p1.createRun().setText("Bài giảng Mạng máy tính: Giao thức TCP/IP và định tuyến gói tin trong mạng LAN/WAN.");
            var table = doc.createTable(2, 2);
            table.getRow(0).getCell(0).setText("Tầng OSI");
            table.getRow(0).getCell(1).setText("Giao thức");
            table.getRow(1).getCell(0).setText("Transport");
            table.getRow(1).getCell(1).setText("TCP, UDP");
            doc.write(out);
        }
        var docxRes = newExtractor().extractHybrid(docx, "lecture.docx", false);
        assertFalse(docxRes.extracted().blocks().isEmpty());
        assertTrue(docxRes.extracted().blocks().stream().anyMatch(b -> b.text().contains("TCP/IP")));

        // TXT
        Path txt = tempDir.resolve("notes.txt");
        Files.writeString(txt,
                "Học máy cơ bản\n\nHồi quy tuyến tính và phân loại logistic là hai nền tảng quan trọng trong học có giám sát.\n\n"
                        + "Đánh giá mô hình sử dụng Cross-Validation và F1-score.",
                StandardCharsets.UTF_8);
        var txtRes = newExtractor().extractHybrid(txt, "notes.txt", false);
        assertFalse(txtRes.extracted().blocks().isEmpty());
        assertTrue(txtRes.extracted().blocks().stream().anyMatch(b -> b.text().contains("Cross-Validation")));
    }

    @Test
    void chunkerDeduplicatesIdenticalChunksAndStaysIdempotentAcrossReindexRuns() {
        String repeatedParagraph = "Tài liệu kỹ thuật phần mềm trình bày quy trình kiểm thử đơn vị và tích hợp liên tục CI/CD.";
        var blocks = List.of(
                new DocumentTextExtractor.Block(1, "Trang 1", repeatedParagraph),
                new DocumentTextExtractor.Block(2, "Trang 2", repeatedParagraph), // Exact duplicate content
                new DocumentTextExtractor.Block(3, "Trang 3", "Chương tiếp theo trình bày kiến trúc Microservices và bảo mật API Gateway.")
        );
        var extracted = new DocumentTextExtractor.Extracted(blocks, false);
        var chunker = newChunker();

        List<AssistantData.Chunk> run1 = chunker.chunks("gen-1", extracted);
        List<AssistantData.Chunk> run2 = chunker.chunks("gen-2", extracted);

        assertEquals(2, run1.size(), "Exact duplicate chunk hash must be deduplicated within generation");
        assertEquals(run1.size(), run2.size(), "Multiple re-index runs must produce identical chunk counts");
        for (int i = 0; i < run1.size(); i++) {
            assertEquals(i, run1.get(i).ordinal(), "Ordinals must stay strictly sequential");
            assertEquals(run1.get(i).textHash(), run2.get(i).textHash());
        }
    }

    @Test
    void retryClassificationExponentialBackoffAndAdminRbacAreEnforced() {
        // Transient errors retry with exponential backoff: 15s -> 45s -> 135s
        assertTrue(AssistantIndexService.isRetryableError("EMBEDDING_FAILED"));
        assertTrue(AssistantIndexService.isRetryableError("INDEX_TIMEOUT"));
        assertTrue(AssistantIndexService.isRetryableError("DATABASE_ERROR"));
        assertEquals(15L, AssistantIndexService.computeBackoffSeconds(1));
        assertEquals(45L, AssistantIndexService.computeBackoffSeconds(2));
        assertEquals(135L, AssistantIndexService.computeBackoffSeconds(3));

        // Permanent errors never retry infinitely
        assertFalse(AssistantIndexService.isRetryableError("PASSWORD_PROTECTED"));
        assertFalse(AssistantIndexService.isRetryableError("CORRUPTED_FILE"));
        assertFalse(AssistantIndexService.isRetryableError("FILE_NOT_FOUND"));
        assertFalse(AssistantIndexService.isRetryableError("UNSUPPORTED_FORMAT"));

        // Admin RBAC strictly enforced at controller class level
        PreAuthorize preAuth = AdminIndexingController.class.getAnnotation(PreAuthorize.class);
        assertNotNull(preAuth, "AdminIndexingController MUST enforce @PreAuthorize");
        assertEquals("hasRole('ADMIN')", preAuth.value());

        // Local 384-dim semantic embedding works cleanly offline for RAG retrieval
        var props = new AssistantProperties();
        var localEmb = new LocalEmbeddingProvider(new MultilingualLocalEmbeddingService(new QuestionNormalizer()), props, null);
        assertTrue(localEmb.configured());
        float[] v1 = localEmb.embedQuery("thuật toán sắp xếp nhanh quicksort");
        float[] v2 = localEmb.embedQuery("quicksort thuật toán sắp xếp");
        float[] v3 = localEmb.embedQuery("công thức nấu ăn phở bò hà nội");
        assertEquals(localEmb.dimensions(), v1.length);
        assertTrue(cosine(v1, v2) > cosine(v1, v3), "Local semantic vectors must rank related academic query higher");
    }

    @Test
    void tier3PreprocessorHandlesLowContrastAndCleanScansWithoutDestroyingImage() {
        BufferedImage scan = renderTextScanImage(List.of("Kiểm thử tiền xử lý ảnh OCR 300 DPI", "Công thức: E = mc^2"));
        BufferedImage processed = HybridOcrPreprocessor.preprocess(scan);
        assertNotNull(processed);
        assertTrue(processed.getWidth() > 0 && processed.getHeight() > 0);
        assertEquals(BufferedImage.TYPE_BYTE_GRAY, processed.getType());
        assertTrue(HybridOcrPreprocessor.computeSafeDpi(595.0, 842.0, 300) >= 200f);
        assertTrue(HybridOcrPreprocessor.computeSafeDpi(2400.0, 3600.0, 300) < 300f, "Huge blueprints must downscale DPI safely");
        scan.flush();
        processed.flush();
    }

    private static double cosine(float[] a, float[] b) {
        double dot = 0, na = 0, nb = 0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
            na += a[i] * a[i];
            nb += b[i] * b[i];
        }
        return dot / (Math.sqrt(na) * Math.sqrt(nb) + 1e-12);
    }
}
