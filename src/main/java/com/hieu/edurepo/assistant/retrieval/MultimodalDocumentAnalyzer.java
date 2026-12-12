package com.hieu.edurepo.assistant.retrieval;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.graphics.PDXObject;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Local Multimodal RAG Document Analyzer (Component #10).
 * Extracts structured multimodal elements from academic documents completely locally (0 paid Vision APIs)
 * and attaches complete 8-field provenance metadata:
 * {@code documentId, pageNumber, boundingBox, contentType, extractionMethod, ocrConfidence, imageReference, tableReference}.
 *
 * <p>Hardware boundary transparency (RTX 2050 4 GB VRAM): performs deterministic PDFBox/POI layout,
 * table, caption, formula, code-block, and embedded raster image analysis + local CPU Tesseract OCR.
 * Does NOT equate OCR with full neural Vision-Language reasoning on complex unlabeled diagrams.</p>
 */
@Service
public class MultimodalDocumentAnalyzer {

    public enum ElementType {
        TABLE,
        FIGURE_CAPTION,
        DIAGRAM_CAPTION,
        CHART_CAPTION,
        FORMULA_BLOCK,
        CODE_BLOCK,
        EMBEDDED_IMAGE_PAGE
    }

    public record MultimodalElement(
            Long documentId,
            ElementType type,
            Integer pageNumber,
            String boundingBox,
            String contentType,
            String extractionMethod,
            Double ocrConfidence,
            String imageReference,
            String tableReference,
            String label,
            String structuredContent,
            int imageCountOnPage
    ) {}

    public record MultimodalSummary(
            Long documentId,
            int totalTables,
            int totalFiguresAndDiagrams,
            int totalFormulas,
            int totalCodeBlocks,
            int pagesWithEmbeddedImages,
            String hardwareLimitationNote,
            List<MultimodalElement> elements
    ) {}

    private static final String HARDWARE_NOTE =
            "Chế độ Local Multimodal (CPU PDFBox/POI + Tesseract OCR): hỗ trợ bảng biểu, chú thích hình/sơ đồ/biểu đồ, công thức, mã nguồn và OCR chữ trong ảnh; chưa bật Vision LLM đa phương thức nặng do giới hạn 4GB VRAM (dành trọn cho Ollama edurepo-qwen35:v2).";

    private static final Pattern FIGURE_CAPTION = Pattern.compile(
            "(?im)^\\s*((?:Hình|Hinh|Figure|Fig\\.)\\s*\\d+(?:[.\\-]\\d+)*\\s*[:.\\-–]?\\s*.{4,180})$");
    private static final Pattern DIAGRAM_OR_CHART_CAPTION = Pattern.compile(
            "(?im)^\\s*((?:Sơ đồ|So do|Biểu đồ|Bieu do|Đồ thị|Do thi|Diagram|Chart|Graph|Flowchart)\\s*(?:\\d+(?:[.\\-]\\d+)*)?\\s*[:.\\-–]\\s*.{4,180})$");
    private static final Pattern TABLE_CAPTION = Pattern.compile(
            "(?im)^\\s*((?:Bảng|Bang|Table)\\s*\\d+(?:[.\\-]\\d+)*\\s*[:.\\-–]?\\s*.{4,180})$");
    private static final Pattern MULTI_SPACE_COLUMNS = Pattern.compile("\\s{2,}|\\t+|\\s*\\|\\s*");
    private static final Pattern MATH_FORMULA_LINE = Pattern.compile(
            "(?m)^\\s*.{0,40}(?:[=≈≤≥≠∑∫√∞∈∀∃]|\\bO\\([^)]+\\)|\\bP\\([^)]+\\|[^)]+\\)|\\b[a-zA-Z]\\([a-zA-Z0-9, ]+\\)\\s*=).{2,120}$");
    private static final Pattern CODE_SNIPPET_LINE = Pattern.compile(
            "(?m)^\\s*(?:public\\s+(?:class|interface|static)|private\\s+|def\\s+[a-zA-Z_]|SELECT\\s+.+\\s+FROM\\s+|import\\s+[a-zA-Z0-9_.]+|@RestController|@Service|function\\s+[a-zA-Z_]).{4,140}$");

    public MultimodalSummary analyzeBlocks(List<DocumentTextExtractor.Block> blocks) {
        return analyzeDocument(null, blocks, null);
    }

    public MultimodalSummary analyzeDocument(Long documentId, List<DocumentTextExtractor.Block> blocks, Path pdfPath) {
        List<MultimodalElement> elements = new ArrayList<>();
        int tables = 0, figures = 0, formulas = 0, codeBlocks = 0;

        Map<Integer, Integer> embeddedByPage = pdfPath != null ? inspectPdfEmbeddedImages(pdfPath, 150) : Map.of();

        if (blocks != null) {
            for (var block : blocks) {
                if (block == null || block.text() == null || block.text().isBlank()) continue;
                String text = block.text();
                Integer page = block.page();
                boolean isOcr = block.section() != null && block.section().contains("(OCR)");
                String method = isOcr ? "TESSERACT_OCR_LOCAL" : "PDFBOX_POI_NATIVE";
                Double ocrConf = isOcr ? DocumentContentQualityValidator.evaluatePage(text).qualityScore() : null;
                String bbox = (block.pageWidth() != null && block.pageHeight() != null)
                        ? String.format(Locale.ROOT, "0,0,%.1f,%.1f", block.pageWidth(), block.pageHeight())
                        : "PAGE_FULL";
                String pageImgRef = (documentId != null && page != null)
                        ? "/view/" + documentId + "#page=" + page : null;
                int imgsOnPage = page != null ? embeddedByPage.getOrDefault(page, 0) : 0;

                // 1. Figure captions
                Matcher fm = FIGURE_CAPTION.matcher(text);
                while (fm.find()) {
                    String cap = fm.group(1).strip();
                    elements.add(new MultimodalElement(
                            documentId, ElementType.FIGURE_CAPTION, page, bbox, "IMAGE_CAPTION",
                            method, ocrConf, pageImgRef, null, cap,
                            "[HÌNH ẢNH / FIGURE - Trang " + (page == null ? "?" : page) + "] " + cap, imgsOnPage));
                    figures++;
                }

                // 2. Diagram / Chart captions
                Matcher dm = DIAGRAM_OR_CHART_CAPTION.matcher(text);
                while (dm.find()) {
                    String cap = dm.group(1).strip();
                    String low = cap.toLowerCase(Locale.ROOT);
                    ElementType t = (low.contains("biểu đồ") || low.contains("chart") || low.contains("graph"))
                            ? ElementType.CHART_CAPTION : ElementType.DIAGRAM_CAPTION;
                    elements.add(new MultimodalElement(
                            documentId, t, page, bbox, t == ElementType.CHART_CAPTION ? "CHART" : "DIAGRAM",
                            method, ocrConf, pageImgRef, null, cap,
                            "[SƠ ĐỒ / BIỂU ĐỒ - Trang " + (page == null ? "?" : page) + "] " + cap, imgsOnPage));
                    figures++;
                }

                // 3. Structured tables
                List<String> extractedTables = extractStructuredTables(text);
                String tableCaption = findFirstMatch(TABLE_CAPTION, text);
                int tblIdx = 0;
                for (String mdTable : extractedTables) {
                    tblIdx++;
                    String label = tableCaption != null ? tableCaption : "Bảng dữ liệu (Trang " + (page == null ? "?" : page) + ")";
                    String tblRef = (documentId != null ? "doc-" + documentId : "doc") + "-p" + (page == null ? 0 : page) + "-t" + tblIdx;
                    elements.add(new MultimodalElement(
                            documentId, ElementType.TABLE, page, bbox, "TABLE_MARKDOWN",
                            method, ocrConf, pageImgRef, tblRef, label,
                            "[BẢNG BIỂU - " + label + "]\n" + mdTable, imgsOnPage));
                    tables++;
                }

                // 4. Mathematical / Complexity formulas
                Matcher mm = MATH_FORMULA_LINE.matcher(text);
                int formulasOnPage = 0;
                while (mm.find() && formulasOnPage < 5) {
                    String expr = mm.group().strip();
                    if (expr.length() >= 8 && expr.length() <= 160) {
                        elements.add(new MultimodalElement(
                                documentId, ElementType.FORMULA_BLOCK, page, bbox, "FORMULA",
                                method, ocrConf, pageImgRef, null,
                                "Công thức (Trang " + (page == null ? "?" : page) + ")", expr, imgsOnPage));
                        formulas++;
                        formulasOnPage++;
                    }
                }

                // 5. Source code snippets
                Matcher cm = CODE_SNIPPET_LINE.matcher(text);
                int codeOnPage = 0;
                while (cm.find() && codeOnPage < 3) {
                    String snippet = cm.group().strip();
                    elements.add(new MultimodalElement(
                            documentId, ElementType.CODE_BLOCK, page, bbox, "CODE_SNIPPET",
                            method, ocrConf, pageImgRef, null,
                            "Mã nguồn (Trang " + (page == null ? "?" : page) + ")", snippet, imgsOnPage));
                    codeBlocks++;
                    codeOnPage++;
                }
            }
        }

        // 6. Add page-level embedded raster image references
        for (var entry : embeddedByPage.entrySet()) {
            int p = entry.getKey();
            int count = entry.getValue();
            String pageImgRef = documentId != null ? "/view/" + documentId + "#page=" + p : null;
            elements.add(new MultimodalElement(
                    documentId, ElementType.EMBEDDED_IMAGE_PAGE, p, "PAGE_FULL", "EMBEDDED_RASTER_IMAGE",
                    "PDFBOX_XOBJECT_SCAN", null, pageImgRef, null,
                    "Trang " + p + " có " + count + " hình ảnh/sơ đồ nhúng",
                    "[ẢNH NHÚNG - Trang " + p + "] Phát hiện " + count + " hình ảnh/biểu đồ/sơ đồ nhúng.", count));
        }

        return new MultimodalSummary(documentId, tables, figures, formulas, codeBlocks,
                embeddedByPage.size(), HARDWARE_NOTE, List.copyOf(elements));
    }

    public Map<Integer, Integer> inspectPdfEmbeddedImages(Path pdfPath, int maxPages) {
        if (pdfPath == null || !Files.isRegularFile(pdfPath)) return Map.of();
        Map<Integer, Integer> imagesPerPage = new LinkedHashMap<>();
        try (PDDocument pdf = Loader.loadPDF(pdfPath.toFile())) {
            int limit = Math.min(pdf.getNumberOfPages(), Math.max(1, maxPages));
            for (int p = 0; p < limit; p++) {
                PDPage page = pdf.getPage(p);
                PDResources resources = page.getResources();
                if (resources == null) continue;
                int count = 0;
                for (COSName name : resources.getXObjectNames()) {
                    try {
                        PDXObject xobj = resources.getXObject(name);
                        if (xobj instanceof PDImageXObject img) {
                            if (img.getWidth() >= 80 && img.getHeight() >= 80) {
                                count++;
                            }
                        }
                    } catch (IOException ignored) {}
                }
                if (count > 0) {
                    imagesPerPage.put(p + 1, count);
                }
            }
        } catch (Exception ignored) {
            return Map.of();
        }
        return Map.copyOf(imagesPerPage);
    }

    public static List<String> extractStructuredTables(String text) {
        if (text == null || text.isBlank()) return List.of();
        String[] lines = text.split("\n");
        List<String> tables = new ArrayList<>();
        List<String[]> currentRows = new ArrayList<>();
        int expectedCols = 0;

        for (String raw : lines) {
            String line = raw.strip();
            if (line.isEmpty()) {
                flushTable(currentRows, tables);
                expectedCols = 0;
                continue;
            }
            boolean hasPipe = line.contains("|");
            String[] cols = hasPipe
                    ? Arrays.stream(line.replaceAll("^\\||\\|$", "").split("\\|")).map(String::strip).filter(s -> !s.isEmpty()).toArray(String[]::new)
                    : Arrays.stream(MULTI_SPACE_COLUMNS.split(line)).map(String::strip).filter(s -> !s.isEmpty()).toArray(String[]::new);

            if (hasPipe && line.matches("^[|\\s:\\-]+$")) {
                continue;
            }

            if (cols.length >= 2 && cols.length <= 8 && (hasPipe || line.contains("\t") || line.contains("   "))) {
                if (expectedCols == 0) {
                    expectedCols = cols.length;
                    currentRows.add(cols);
                } else if (Math.abs(cols.length - expectedCols) <= 1) {
                    currentRows.add(cols);
                } else {
                    flushTable(currentRows, tables);
                    expectedCols = cols.length;
                    currentRows.add(cols);
                }
            } else {
                flushTable(currentRows, tables);
                expectedCols = 0;
            }
        }
        flushTable(currentRows, tables);
        return tables;
    }

    private static void flushTable(List<String[]> rows, List<String> out) {
        if (rows.size() >= 2) {
            int cols = rows.stream().mapToInt(r -> r.length).max().orElse(2);
            StringBuilder md = new StringBuilder();
            for (int r = 0; r < rows.size(); r++) {
                String[] cells = rows.get(r);
                md.append("| ");
                for (int c = 0; c < cols; c++) {
                    String val = c < cells.length ? cells[c].replace("|", "\\|") : "";
                    md.append(val).append(" | ");
                }
                md.append('\n');
                if (r == 0) {
                    md.append("| ");
                    for (int c = 0; c < cols; c++) md.append("--- | ");
                    md.append('\n');
                }
            }
            out.add(md.toString().strip());
        }
        rows.clear();
    }

    private static String findFirstMatch(Pattern p, String text) {
        Matcher m = p.matcher(text);
        return m.find() ? m.group(1).strip() : null;
    }
}
