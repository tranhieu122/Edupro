package com.hieu.edurepo.assistant.retrieval;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.metadata.AiMetadataProperties;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * 4-Tier Hybrid Document Extraction Engine for EduRepo Local RAG:
 * <ol>
 *   <li>Tier 1: Native extraction (PDFBox per-page streaming, POI DOCX/PPTX/XLSX, UTF-8/UTF-16 TXT)</li>
 *   <li>Tier 2: Per-page Local Tesseract OCR Fallback (only for scanned / low-quality pages; supports vie+eng and optional CJK)</li>
 *   <li>Tier 3: Conservative CPU Image Preprocessing via {@link HybridOcrPreprocessor} (300 DPI capped, deskew, contrast, speckle clean)</li>
 *   <li>Tier 4: Content Quality Validation via {@link DocumentContentQualityValidator}</li>
 * </ol>
 *
 * <p>Optimized for Windows laptop (16 GB RAM, RTX 2050 4 GB VRAM): 100% CPU-based OCR,
 * bounded OCR semaphore ({@code max 2 concurrent}), explicit per-page/total timeouts, and
 * immediate {@link BufferedImage#flush()} release after each page.
 */
@Service
public class HybridPdfOcrExtractor {

    private static final Logger log = LoggerFactory.getLogger(HybridPdfOcrExtractor.class);
    private static final Semaphore OCR_CPU_GATE = new Semaphore(2);
    private static final int DEFAULT_OCR_DPI = 300;
    private static final int DEFAULT_OCR_MAX_PAGES_PER_DOC = 60;
    private static final int DEFAULT_OCR_PAGE_TIMEOUT_SEC = 20;
    private static final int DEFAULT_OCR_TOTAL_TIMEOUT_SEC = 240;

    public record ExtractionMetrics(
            int totalPages,
            int nativePages,
            int ocrPages,
            int failedPages,
            double coveragePercent,
            double qualityScore,
            boolean ocrUsed,
            long durationMs,
            String tierSummary
    ) {
        public static ExtractionMetrics nativeOnly(int pages, double qualityScore, long durationMs) {
            return new ExtractionMetrics(pages, pages, 0, 0, pages > 0 ? 100.0 : 0.0,
                    qualityScore, false, durationMs, "TIER1_NATIVE");
        }
    }

    public record HybridResult(
            DocumentTextExtractor.Extracted extracted,
            ExtractionMetrics metrics
    ) {}

    private final AssistantProperties properties;
    private final AiMetadataProperties metadataProperties;

    public HybridPdfOcrExtractor(AssistantProperties properties) {
        this(properties, null);
    }

    @Autowired
    public HybridPdfOcrExtractor(AssistantProperties properties,
                                 @Autowired(required = false) AiMetadataProperties metadataProperties) {
        this.properties = properties;
        this.metadataProperties = metadataProperties;
    }

    public boolean isOcrAvailable() {
        return resolveTesseractBinary().isPresent();
    }

    /**
     * Runs Tier-3 preprocessing + local Tesseract OCR on an arbitrary raster image (PNG/JPG/GIF/BMP)
     * for Local Multimodal RAG (pasted screenshots, diagrams, tables, charts) with 0 paid API calls.
     */
    public String ocrImageBytes(byte[] imageBytes) {
        if (imageBytes == null || imageBytes.length == 0) return "";
        Optional<Path> tesseractOpt = resolveTesseractBinary();
        if (tesseractOpt.isEmpty()) return "";
        Optional<Path> tessdataOpt = resolveTessdataDir(tesseractOpt.get());
        String lang = resolveOcrLanguages(tessdataOpt.orElse(null));

        Path tempImg = null;
        Process process = null;
        BufferedImage raw = null;
        BufferedImage clean = null;
        boolean acquired = false;
        try {
            acquired = OCR_CPU_GATE.tryAcquire(10, TimeUnit.SECONDS);
            if (!acquired) return "";
            raw = ImageIO.read(new java.io.ByteArrayInputStream(imageBytes));
            if (raw == null) return "";
            clean = HybridOcrPreprocessor.preprocess(raw);
            raw.flush();
            raw = null;

            tempImg = Files.createTempFile("edurepo-vision-ocr-", ".png");
            ImageIO.write(clean, "png", tempImg.toFile());
            clean.flush();
            clean = null;

            List<String> cmd = new ArrayList<>();
            cmd.add(tesseractOpt.get().toAbsolutePath().toString());
            cmd.add(tempImg.toAbsolutePath().toString());
            cmd.add("stdout");
            if (tessdataOpt.isPresent()) {
                cmd.add("--tessdata-dir");
                cmd.add(tessdataOpt.get().toAbsolutePath().toString());
            }
            cmd.add("-l");
            cmd.add(lang);
            cmd.add("--oem");
            cmd.add("1");
            cmd.add("--psm");
            cmd.add("6");

            var pb = new ProcessBuilder(cmd).redirectErrorStream(false);
            pb.environment().keySet().removeIf(k -> k.matches("(?i).*(KEY|TOKEN|SECRET|PASSWORD).*"));
            process = pb.start();
            byte[] outBytes = process.getInputStream().readAllBytes();
            boolean finished = process.waitFor(20, TimeUnit.SECONDS);
            if (!finished || process.exitValue() != 0) return "";
            return DocumentContentQualityValidator.normalizeAndDeduplicate(
                    new String(outBytes, StandardCharsets.UTF_8));
        } catch (Exception ex) {
            return "";
        } finally {
            if (raw != null) raw.flush();
            if (clean != null) clean.flush();
            if (process != null && process.isAlive()) process.destroyForcibly();
            if (tempImg != null) {
                try { Files.deleteIfExists(tempImg); } catch (IOException ignored) {}
            }
            if (acquired) OCR_CPU_GATE.release();
        }
    }

    /**
     * Executes full 4-tier hybrid extraction on a validated local file path.
     *
     * @param forceOcr if true, forces OCR on PDF pages even when sparse/weak native text exists.
     */
    public HybridResult extractHybrid(Path filePath, String fileName, boolean forceOcr) {
        long startedNs = System.nanoTime();
        if (filePath == null || !Files.isRegularFile(filePath)) {
            throw failure("FILE_NOT_FOUND", "Không tìm thấy tệp tài liệu trên hệ thống lưu trữ.");
        }
        try {
            long size = Files.size(filePath);
            if (size <= 0) {
                throw failure("EMPTY_CONTENT", "Tệp tài liệu rỗng (0 byte).");
            }
            if (size > properties.getMaxFileBytes()) {
                throw failure("FILE_TOO_LARGE", "Tệp vượt quá giới hạn kích thước lập chỉ mục cho phép.");
            }
        } catch (IOException ex) {
            throw failure("FILE_NOT_FOUND", "Không thể đọc thông tin tệp tài liệu.");
        }

        String lowerName = (fileName != null && !fileName.isBlank() ? fileName : filePath.getFileName().toString())
                .toLowerCase(Locale.ROOT);
        if (!lowerName.endsWith(".pdf")) {
            // Non-PDF formats (DOCX, TXT, PPTX, XLSX) use Tier 1 Native + Tier 4 Validation
            return extractNonPdf(filePath, lowerName, startedNs);
        }

        // Verify PDF magic header quickly before handing to PDFBox
        if (!hasPdfMagic(filePath)) {
            throw failure("CORRUPTED_FILE", "Tệp PDF không hợp lệ hoặc bị hỏng phần đầu (thiếu %PDF-).");
        }

        return extractPdfHybrid(filePath, forceOcr, startedNs);
    }

    private HybridResult extractNonPdf(Path filePath, String lowerName, long startedNs) {
        if (!lowerName.endsWith(".docx") && !lowerName.endsWith(".txt")
                && !lowerName.endsWith(".pptx") && !lowerName.endsWith(".xlsx")) {
            throw failure("UNSUPPORTED_FORMAT", "Định dạng tệp chưa được hỗ trợ lập chỉ mục.");
        }
        try {
            DocumentTextExtractor.Extracted raw = DocumentTextExtractor.extract(
                    filePath, lowerName, properties.getMaxPages(), properties.getMaxExtractedChars());
            List<DocumentTextExtractor.Block> validatedBlocks = new ArrayList<>(raw.blocks().size());
            StringBuilder allText = new StringBuilder();
            for (var b : raw.blocks()) {
                String norm = DocumentContentQualityValidator.normalizeAndDeduplicate(b.text());
                if (norm.isBlank()) continue;
                validatedBlocks.add(new DocumentTextExtractor.Block(
                        b.page(), b.section(), norm, -1, -1,
                        b.paragraphNumber(), b.tableIndex(), b.startLine(), b.endLine(),
                        b.locationType(), b.pageWidth(), b.pageHeight(), validatedBlocks.size(), List.of()));
                allText.append(norm).append('\n');
            }
            if (validatedBlocks.isEmpty()) {
                throw failure("EMPTY_CONTENT", "Tài liệu không chứa nội dung văn bản hợp lệ.");
            }
            var q = DocumentContentQualityValidator.evaluateDocument(allText.toString());
            if (!q.acceptable() && allText.length() < 40) {
                throw failure("EMPTY_CONTENT", "Nội dung trích xuất không đủ chất lượng (" + q.reason() + ").");
            }
            var repositioned = repositionBlocks(validatedBlocks);
            long ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNs);
            return new HybridResult(
                    new DocumentTextExtractor.Extracted(repositioned, raw.partial()),
                    new ExtractionMetrics(repositioned.size(), repositioned.size(), 0, 0,
                            raw.partial() ? 80.0 : 100.0, q.qualityScore(), false, ms, "TIER1_NATIVE")
            );
        } catch (AssistantFailure af) {
            throw af;
        } catch (IOException ex) {
            throw classifyIoFailure(ex);
        } catch (Exception ex) {
            throw failure("EXTRACTION_FAILED", "Lỗi trích xuất tệp không phải PDF: " + ex.getClass().getSimpleName());
        }
    }

    private HybridResult extractPdfHybrid(Path pdfPath, boolean forceOcr, long startedNs) {
        int maxPages = Math.max(1, properties.getMaxPages());
        int maxChars = Math.max(10_000, properties.getMaxExtractedChars());
        Optional<Path> tesseractBinOpt = resolveTesseractBinary();
        Optional<Path> tessdataOpt = tesseractBinOpt.flatMap(this::resolveTessdataDir);
        String ocrLanguage = resolveOcrLanguages(tessdataOpt.orElse(null));

        int ocrMaxPages = metadataProperties != null
                ? Math.max(DEFAULT_OCR_MAX_PAGES_PER_DOC, metadataProperties.getOcrMaxPages())
                : DEFAULT_OCR_MAX_PAGES_PER_DOC;
        int ocrPageTimeout = metadataProperties != null
                ? Math.max(DEFAULT_OCR_PAGE_TIMEOUT_SEC, metadataProperties.getOcrPageTimeoutSeconds())
                : DEFAULT_OCR_PAGE_TIMEOUT_SEC;
        long ocrDeadlineNs = System.nanoTime() + TimeUnit.SECONDS.toNanos(DEFAULT_OCR_TOTAL_TIMEOUT_SEC);

        List<DocumentTextExtractor.Block> blocks = new ArrayList<>();
        int totalPages = 0;
        int processedWindowPages = 0;
        int nativePages = 0;
        int ocrPages = 0;
        int ocrAttempts = 0;
        int failedPages = 0;
        int totalChars = 0;
        boolean partial = false;
        double qualitySum = 0.0;
        int qualityCount = 0;
        boolean sawScannedPage = false;

        try (PDDocument pdf = Loader.loadPDF(pdfPath.toFile())) {
            if (pdf.isEncrypted() && !pdf.getCurrentAccessPermission().canExtractContent()) {
                throw failure("PASSWORD_PROTECTED", "Tài liệu PDF được bảo vệ quyền trích xuất hoặc mã hóa mật khẩu.");
            }
            totalPages = pdf.getNumberOfPages();
            if (totalPages <= 0) {
                throw failure("EMPTY_CONTENT", "Tệp PDF không có trang nào.");
            }
            processedWindowPages = Math.min(totalPages, maxPages);
            if (totalPages > maxPages) {
                partial = true;
            }

            PDFRenderer renderer = null;

            for (int page = 1; page <= processedWindowPages; page++) {
                if (Thread.currentThread().isInterrupted()) {
                    throw failure("INDEX_TIMEOUT", "Quá trình trích xuất tài liệu bị gián đoạn.");
                }
                PDPage pdPage = pdf.getPage(page - 1);
                PDRectangle cropBox = pdPage.getCropBox();
                int rotation = Math.floorMod(pdPage.getRotation(), 360);
                boolean swapped = rotation == 90 || rotation == 270;
                double pageWidth = swapped ? cropBox.getHeight() : cropBox.getWidth();
                double pageHeight = swapped ? cropBox.getWidth() : cropBox.getHeight();
                if (pageWidth <= 0 || pageHeight <= 0) {
                    pageWidth = 595.0;
                    pageHeight = 842.0;
                }

                // Tier 1: Native text extraction with position spans
                DocumentTextExtractor.PageExtraction nativePage = forceOcr
                        ? DocumentTextExtractor.PageExtraction.empty()
                        : DocumentTextExtractor.extractSinglePdfPage(pdf, page, pageWidth, pageHeight);

                String nativeText = nativePage.text();
                var nativeQuality = DocumentContentQualityValidator.evaluatePage(nativeText);

                if (!forceOcr && nativeQuality.acceptable()) {
                    int added = appendBlockBounded(blocks, page, "Trang " + page, nativeText,
                            nativePage.spans(), pageWidth, pageHeight, totalChars, maxChars);
                    if (added < 0) {
                        partial = true;
                        break;
                    }
                    totalChars += added;
                    nativePages++;
                    qualitySum += nativeQuality.qualityScore();
                    qualityCount++;
                    continue;
                }

                // Page has no usable native text -> Tier 2 Per-Page Local OCR Fallback
                sawScannedPage = true;
                if (tesseractBinOpt.isPresent() && ocrAttempts < ocrMaxPages && System.nanoTime() < ocrDeadlineNs) {
                    ocrAttempts++;
                    if (renderer == null) {
                        renderer = new PDFRenderer(pdf);
                    }
                    float safeDpi = HybridOcrPreprocessor.computeSafeDpi(pageWidth, pageHeight, DEFAULT_OCR_DPI);
                    String ocrText = runSinglePageOcr(
                            renderer, page - 1, safeDpi,
                            tesseractBinOpt.get(), tessdataOpt.orElse(null),
                            ocrLanguage, ocrPageTimeout, ocrDeadlineNs);
                    String normOcr = DocumentContentQualityValidator.normalizeAndDeduplicate(ocrText);
                    var ocrQuality = DocumentContentQualityValidator.evaluatePage(normOcr);
                    if (ocrQuality.acceptable()) {
                        int added = appendBlockBounded(blocks, page, "Trang " + page + " (OCR)", normOcr,
                                List.of(), pageWidth, pageHeight, totalChars, maxChars);
                        if (added < 0) {
                            partial = true;
                            break;
                        }
                        totalChars += added;
                        ocrPages++;
                        qualitySum += ocrQuality.qualityScore();
                        qualityCount++;
                        continue;
                    }
                }

                // Keep sparse native text (e.g. short cover/chapter title >= 25 chars) if OCR wasn't better
                if (!nativeText.isBlank() && nativeText.length() >= 25 && nativeQuality.validCharRatio() >= 0.70) {
                    int added = appendBlockBounded(blocks, page, "Trang " + page, nativeText,
                            nativePage.spans(), pageWidth, pageHeight, totalChars, maxChars);
                    if (added >= 0) {
                        totalChars += added;
                        nativePages++;
                        qualitySum += nativeQuality.qualityScore();
                        qualityCount++;
                        continue;
                    }
                }
                failedPages++;
            }
        } catch (AssistantFailure af) {
            throw af;
        } catch (InvalidPasswordException ex) {
            throw failure("PASSWORD_PROTECTED", "Tệp PDF được bảo vệ bằng mật khẩu mở tệp.");
        } catch (IOException ex) {
            throw classifyIoFailure(ex);
        } catch (OutOfMemoryError oom) {
            throw failure("EXTRACTION_FAILED", "PDF quá lớn gây thiếu bộ nhớ khi xử lý.");
        } catch (Exception ex) {
            log.warn("Unexpected PDF extraction error on {}: {}", pdfPath.getFileName(), ex.getClass().getSimpleName());
            throw failure("EXTRACTION_FAILED", "Lỗi trích xuất PDF: " + ex.getClass().getSimpleName());
        }

        if (blocks.isEmpty()) {
            if (sawScannedPage) {
                throw failure("PDF_SCAN_ONLY", "Tệp PDF dạng ảnh scan nhưng không nhận dạng được văn bản đạt chuẩn.");
            }
            throw failure("EMPTY_CONTENT", "Không trích xuất được nội dung văn bản hợp lệ từ PDF.");
        }

        int recoveredPages = nativePages + ocrPages;
        double coverage = totalPages > 0 ? Math.min(100.0, (recoveredPages * 100.0) / totalPages) : 0.0;
        // Only flag partial when real content was truncated or >30% of pages could not be read
        // (avoids marking normal books as partial just because of 1-2 blank/cover image pages)
        if (processedWindowPages > 0 && failedPages > Math.max(3, (int) Math.ceil(processedWindowPages * 0.30))) {
            partial = true;
        }
        double avgQuality = qualityCount > 0 ? Math.round((qualitySum / qualityCount) * 1000.0) / 1000.0 : 0.0;
        long durationMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNs);
        String tier = ocrPages > 0 && nativePages > 0 ? "HYBRID_NATIVE_AND_OCR"
                : (ocrPages > 0 ? "TIER2_OCR_RECOVERED" : "TIER1_NATIVE");

        var repositioned = repositionBlocks(blocks);
        return new HybridResult(
                new DocumentTextExtractor.Extracted(repositioned, partial),
                new ExtractionMetrics(totalPages, nativePages, ocrPages, failedPages,
                        Math.round(coverage * 10.0) / 10.0, avgQuality, ocrPages > 0, durationMs, tier)
        );
    }

    private static int appendBlockBounded(
            List<DocumentTextExtractor.Block> blocks,
            int page, String section, String text,
            List<DocumentTextExtractor.TextSpan> spans,
            double pageWidth, double pageHeight,
            int currentChars, int maxChars
    ) {
        if (currentChars >= maxChars) return -1;
        String finalText = text;
        List<DocumentTextExtractor.TextSpan> finalSpans = spans;
        if (currentChars + text.length() > maxChars) {
            int remaining = maxChars - currentChars;
            if (remaining < 20) return -1;
            finalText = text.substring(0, remaining);
            List<DocumentTextExtractor.TextSpan> clipped = new ArrayList<>();
            for (var s : spans) {
                if (s.start() >= remaining) break;
                int end = Math.min(s.end(), remaining);
                if (end > s.start()) {
                    clipped.add(new DocumentTextExtractor.TextSpan(s.start(), end, s.x(), s.y(), s.width(), s.height(), s.lineIndex()));
                }
            }
            finalSpans = List.copyOf(clipped);
        }
        blocks.add(new DocumentTextExtractor.Block(
                page, section, finalText, -1, -1, null, null, null, null,
                "PAGE", pageWidth, pageHeight, blocks.size(), finalSpans));
        return finalText.length();
    }

    private String runSinglePageOcr(
            PDFRenderer renderer,
            int pageIndexZeroBased,
            float dpi,
            Path tesseractBin,
            Path tessdataDir,
            String language,
            int pageTimeoutSec,
            long totalDeadlineNs
    ) {
        Path tempImg = null;
        Process process = null;
        BufferedImage rawImg = null;
        BufferedImage cleanImg = null;
        boolean acquired = false;
        try {
            long remSec = Math.max(1L, TimeUnit.NANOSECONDS.toSeconds(totalDeadlineNs - System.nanoTime()));
            acquired = OCR_CPU_GATE.tryAcquire(Math.min(15L, remSec), TimeUnit.SECONDS);
            if (!acquired) {
                return "";
            }
            rawImg = renderer.renderImageWithDPI(pageIndexZeroBased, dpi, ImageType.GRAY);
            cleanImg = HybridOcrPreprocessor.preprocess(rawImg);
            rawImg.flush();
            rawImg = null;

            tempImg = Files.createTempFile("edurepo-ocr-p" + (pageIndexZeroBased + 1) + "-", ".png");
            ImageIO.write(cleanImg, "png", tempImg.toFile());
            cleanImg.flush();
            cleanImg = null;

            List<String> cmd = new ArrayList<>();
            cmd.add(tesseractBin.toAbsolutePath().toString());
            cmd.add(tempImg.toAbsolutePath().toString());
            cmd.add("stdout");
            if (tessdataDir != null) {
                cmd.add("--tessdata-dir");
                cmd.add(tessdataDir.toAbsolutePath().toString());
            }
            if (language != null && !language.isBlank()) {
                cmd.add("-l");
                cmd.add(language);
            }
            cmd.add("--psm");
            cmd.add("3");
            cmd.add("--oem");
            cmd.add("1");

            ProcessBuilder pb = new ProcessBuilder(cmd);
            // Strip sensitive app env vars before spawning OCR subprocess
            pb.environment().keySet().removeIf(k -> k.matches("(?i).*(KEY|TOKEN|SECRET|PASSWORD).*"));
            pb.environment().put("OMP_THREAD_LIMIT", "2");
            pb.redirectError(ProcessBuilder.Redirect.DISCARD);
            process = pb.start();

            long waitSec = Math.min(pageTimeoutSec, Math.max(1L, TimeUnit.NANOSECONDS.toSeconds(totalDeadlineNs - System.nanoTime())));
            byte[] stdout = process.getInputStream().readAllBytes();
            boolean finished = process.waitFor(waitSec, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                return "";
            }
            if (process.exitValue() != 0) {
                return "";
            }
            return new String(stdout, StandardCharsets.UTF_8);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            if (process != null) process.destroyForcibly();
            return "";
        } catch (Exception ex) {
            log.debug("OCR page {} failed: {}", pageIndexZeroBased + 1, ex.getClass().getSimpleName());
            return "";
        } finally {
            if (acquired) OCR_CPU_GATE.release();
            if (rawImg != null) rawImg.flush();
            if (cleanImg != null) cleanImg.flush();
            if (process != null && process.isAlive()) process.destroyForcibly();
            if (tempImg != null) {
                try { Files.deleteIfExists(tempImg); } catch (IOException ignored) {}
            }
        }
    }

    private static List<DocumentTextExtractor.Block> repositionBlocks(List<DocumentTextExtractor.Block> blocks) {
        List<DocumentTextExtractor.Block> out = new ArrayList<>(blocks.size());
        long cursor = 0;
        for (int i = 0; i < blocks.size(); i++) {
            var b = blocks.get(i);
            long start = cursor;
            long end = start + b.text().length();
            out.add(new DocumentTextExtractor.Block(
                    b.page(), b.section(), b.text(), start, end,
                    b.paragraphNumber(), b.tableIndex(), b.startLine(), b.endLine(),
                    b.locationType(), b.pageWidth(), b.pageHeight(), i,
                    b.spans() == null ? List.of() : b.spans()));
            cursor = end + 2;
        }
        return List.copyOf(out);
    }

    private static boolean hasPdfMagic(Path path) {
        try (var in = Files.newInputStream(path)) {
            byte[] head = in.readNBytes(16);
            if (head.length < 5) return false;
            String ascii = new String(head, StandardCharsets.ISO_8859_1);
            return ascii.contains("%PDF-");
        } catch (IOException ex) {
            return false;
        }
    }

    private static AssistantFailure classifyIoFailure(IOException ex) {
        String msg = ex.getMessage() == null ? "" : ex.getMessage();
        return switch (msg) {
            case "ENCRYPTED", "PASSWORD_PROTECTED" -> failure("PASSWORD_PROTECTED", "Tài liệu được bảo vệ bằng mật khẩu.");
            case "UNSUPPORTED_FORMAT" -> failure("UNSUPPORTED_FORMAT", "Định dạng tài liệu không được hỗ trợ.");
            case "NO_TEXT_OCR_REQUIRED", "PDF_SCAN_ONLY" -> failure("PDF_SCAN_ONLY", "PDF scan không có lớp văn bản.");
            case "TEXT_LIMIT" -> failure("EXTRACTION_FAILED", "Nội dung tài liệu vượt quá giới hạn ký tự.");
            default -> {
                String low = msg.toLowerCase(Locale.ROOT);
                if (low.contains("header") || low.contains("corrupt") || low.contains("eof") || low.contains("trailer") || low.contains("xref")) {
                    yield failure("CORRUPTED_FILE", "Tệp tài liệu bị hỏng cấu trúc.");
                }
                yield failure("EXTRACTION_FAILED", "Không thể đọc nội dung tài liệu.");
            }
        };
    }

    Optional<Path> resolveTesseractBinary() {
        List<String> candidates = new ArrayList<>();
        if (metadataProperties != null && metadataProperties.getOcrBinaryPath() != null && !metadataProperties.getOcrBinaryPath().isBlank()) {
            candidates.add(metadataProperties.getOcrBinaryPath());
        }
        candidates.add("tools/tesseract/tesseract.exe");
        candidates.add("EduRepo/tools/tesseract/tesseract.exe");
        for (String c : candidates) {
            Path p = Path.of(c).toAbsolutePath().normalize();
            if (Files.isRegularFile(p)) return Optional.of(p);
            Path alt = Path.of("EduRepo").resolve(c).toAbsolutePath().normalize();
            if (Files.isRegularFile(alt)) return Optional.of(alt);
        }
        return Optional.empty();
    }

    private Optional<Path> resolveTessdataDir(Path binary) {
        if (metadataProperties != null && metadataProperties.getOcrTessdataDir() != null && !metadataProperties.getOcrTessdataDir().isBlank()) {
            Path p = Path.of(metadataProperties.getOcrTessdataDir()).toAbsolutePath().normalize();
            if (Files.isDirectory(p)) return Optional.of(p);
            Path alt = Path.of("EduRepo").resolve(metadataProperties.getOcrTessdataDir()).toAbsolutePath().normalize();
            if (Files.isDirectory(alt)) return Optional.of(alt);
        }
        Path sibling = binary.getParent() != null ? binary.getParent().resolve("tessdata") : null;
        if (sibling != null && Files.isDirectory(sibling)) return Optional.of(sibling);
        return Optional.empty();
    }

    /** Supports Vietnamese + English by default, and automatically enables CJK packs if installed locally. */
    private String resolveOcrLanguages(Path tessdataDir) {
        if (tessdataDir == null) return "eng";
        List<String> preferred = List.of("vie", "eng", "chi_sim", "jpn", "kor");
        List<String> installed = new ArrayList<>();
        for (String lang : preferred) {
            if (Files.isRegularFile(tessdataDir.resolve(lang + ".traineddata"))) {
                installed.add(lang);
            }
        }
        return installed.isEmpty() ? "eng" : String.join("+", installed);
    }

    private static AssistantFailure failure(String code, String message) {
        return new AssistantFailure(409, code, message);
    }
}
