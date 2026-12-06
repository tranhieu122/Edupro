package com.hieu.edurepo.assistant.metadata;

import com.hieu.edurepo.assistant.retrieval.DocumentTextExtractor;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.TimeUnit;

/**
 * Dịch vụ OCR tự động bằng Tesseract local cho PDF scan dạng ảnh không có lớp văn bản số.
 * <p>
 * Chọn tối đa {@code ocrMaxPages} trang đại diện xuyên suốt PDF (trang đầu, thân và cuối),
 * render bằng PDFBox ở độ phân giải vừa phải, chạy Tesseract với timeout an toàn và luôn xóa ảnh tạm.
 */
@Service
public class PdfOcrFallbackService {

    private static final Logger log = LoggerFactory.getLogger(PdfOcrFallbackService.class);

    private final AiMetadataProperties properties;

    public PdfOcrFallbackService(AiMetadataProperties properties) {
        this.properties = properties;
    }

    public boolean isAvailable() {
        return properties.isOcrEnabled() && resolveBinary().isPresent();
    }

    /**
     * Thực hiện OCR trên các trang đại diện của tệp PDF scan.
     *
     * @return {@link Optional#empty()} nếu OCR bị tắt, thiếu binary, hoặc không trích xuất được văn bản có nghĩa.
     */
    public Optional<DocumentTextExtractor.Extracted> extractWithOcr(Path pdfPath) {
        if (!properties.isOcrEnabled()) {
            return Optional.empty();
        }
        Optional<Path> binaryOpt = resolveBinary();
        if (binaryOpt.isEmpty()) {
            log.debug("Tesseract OCR binary not found at {}", properties.getOcrBinaryPath());
            return Optional.empty();
        }
        Path binary = binaryOpt.get();
        Optional<Path> tessdataOpt = resolveTessdataDir(binary);
        String language = resolveEffectiveLanguage(tessdataOpt.orElse(null));

        long deadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(properties.getOcrTotalTimeoutSeconds());
        List<DocumentTextExtractor.Block> blocks = new ArrayList<>();
        boolean partial = false;
        int totalChars = 0;

        try (PDDocument pdf = Loader.loadPDF(pdfPath.toFile())) {
            int totalPages = pdf.getNumberOfPages();
            if (totalPages <= 0) return Optional.empty();

            List<Integer> pagesToOcr = selectRepresentativePages(totalPages, properties.getOcrMaxPages());
            if (pagesToOcr.size() < totalPages) {
                partial = true;
            }
            PDFRenderer renderer = new PDFRenderer(pdf);

            for (int pageNum : pagesToOcr) {
                if (Thread.currentThread().isInterrupted() || System.nanoTime() >= deadlineNanos) {
                    partial = true;
                    break;
                }
                String pageText = ocrSinglePage(renderer, pageNum - 1, binary, tessdataOpt.orElse(null), language, deadlineNanos);
                if (pageText == null || pageText.length() < 20) {
                    continue;
                }
                if (totalChars + pageText.length() > properties.getMaxExtractedChars()) {
                    int remaining = properties.getMaxExtractedChars() - totalChars;
                    if (remaining >= 20) {
                        pageText = pageText.substring(0, remaining).trim();
                        blocks.add(new DocumentTextExtractor.Block(pageNum, "Trang " + pageNum + " (OCR)", pageText));
                    }
                    partial = true;
                    break;
                }
                totalChars += pageText.length();
                blocks.add(new DocumentTextExtractor.Block(pageNum, "Trang " + pageNum + " (OCR)", pageText));
            }
        } catch (IOException ex) {
            log.warn("OCR fallback failed to render PDF: {}", ex.getClass().getSimpleName());
            return Optional.empty();
        }

        if (blocks.isEmpty()) {
            return Optional.empty();
        }
        log.info("PDF OCR fallback succeeded: pagesExtracted={} totalChars={} partial={}", blocks.size(), totalChars, partial);
        return Optional.of(new DocumentTextExtractor.Extracted(List.copyOf(blocks), partial));
    }

    /**
     * Chọn danh sách trang đại diện (1-based) xuyên suốt tài liệu để tránh OCR hàng trăm trang gây chậm.
     */
    static List<Integer> selectRepresentativePages(int totalPages, int maxPages) {
        if (totalPages <= 0) return List.of();
        int limit = Math.max(1, maxPages);
        if (totalPages <= limit) {
            List<Integer> all = new ArrayList<>(totalPages);
            for (int p = 1; p <= totalPages; p++) all.add(p);
            return all;
        }
        TreeSet<Integer> selected = new TreeSet<>();
        // 3 trang đầu (bìa, tiêu đề, mục lục)
        for (int p = 1; p <= Math.min(3, totalPages) && selected.size() < limit; p++) {
            selected.add(p);
        }
        // 2 trang cuối (kết luận, tổng kết)
        for (int p = Math.max(1, totalPages - 1); p <= totalPages && selected.size() < limit; p++) {
            selected.add(p);
        }
        // Rải đều phần thân
        int remaining = limit - selected.size();
        int bodyStart = 4;
        int bodyEnd = totalPages - 2;
        if (remaining > 0 && bodyStart <= bodyEnd) {
            int span = bodyEnd - bodyStart + 1;
            for (int i = 0; i < remaining; i++) {
                int p = bodyStart + (int) Math.floor((double) i * span / remaining);
                selected.add(Math.min(bodyEnd, Math.max(bodyStart, p)));
            }
        }
        return new ArrayList<>(selected);
    }

    private String ocrSinglePage(PDFRenderer renderer, int pageIndexZeroBased, Path binary,
                                 Path tessdataDir, String language, long deadlineNanos) {
        Path tempImg = null;
        Process process = null;
        try {
            BufferedImage image = renderer.renderImageWithDPI(pageIndexZeroBased, properties.getOcrDpi(), ImageType.GRAY);
            tempImg = Files.createTempFile("edurepo-ocr-page-", ".png");
            ImageIO.write(image, "png", tempImg.toFile());

            List<String> cmd = new ArrayList<>();
            cmd.add(binary.toAbsolutePath().toString());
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

            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.redirectErrorStream(false);
            process = pb.start();

            long remainingSec = Math.max(1L, TimeUnit.NANOSECONDS.toSeconds(deadlineNanos - System.nanoTime()));
            long waitSec = Math.min(properties.getOcrPageTimeoutSeconds(), remainingSec);

            byte[] stdoutBytes = process.getInputStream().readAllBytes();
            boolean finished = process.waitFor(waitSec, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                return null;
            }
            if (process.exitValue() != 0) {
                return null;
            }
            String raw = new String(stdoutBytes, StandardCharsets.UTF_8);
            return raw.replace("\u0000", "").replace("\r\n", "\n").strip();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            if (process != null) process.destroyForcibly();
            return null;
        } catch (IOException e) {
            return null;
        } finally {
            if (process != null && process.isAlive()) {
                process.destroyForcibly();
            }
            DocumentMetadataExtractionService.deleteQuietly(tempImg);
        }
    }

    Optional<Path> resolveBinary() {
        String configured = properties.getOcrBinaryPath();
        if (configured != null && !configured.isBlank()) {
            Path p = Path.of(configured).toAbsolutePath().normalize();
            if (Files.isRegularFile(p)) return Optional.of(p);
            // Hỗ trợ chạy từ thư mục cha BLTcongngheJAVA hoặc EduRepo
            Path alt = Path.of("EduRepo").resolve(configured).toAbsolutePath().normalize();
            if (Files.isRegularFile(alt)) return Optional.of(alt);
        }
        return Optional.empty();
    }

    private Optional<Path> resolveTessdataDir(Path binary) {
        String configured = properties.getOcrTessdataDir();
        if (configured != null && !configured.isBlank()) {
            Path p = Path.of(configured).toAbsolutePath().normalize();
            if (Files.isDirectory(p)) return Optional.of(p);
            Path alt = Path.of("EduRepo").resolve(configured).toAbsolutePath().normalize();
            if (Files.isDirectory(alt)) return Optional.of(alt);
        }
        Path sibling = binary.getParent() != null ? binary.getParent().resolve("tessdata") : null;
        if (sibling != null && Files.isDirectory(sibling)) return Optional.of(sibling);
        return Optional.empty();
    }

    private String resolveEffectiveLanguage(Path tessdataDir) {
        String requested = properties.getOcrLanguage();
        if (tessdataDir == null || requested == null || requested.isBlank()) {
            return "eng";
        }
        List<String> available = new ArrayList<>();
        for (String lang : requested.split("\\+")) {
            String trimmed = lang.trim();
            if (!trimmed.isEmpty() && Files.isRegularFile(tessdataDir.resolve(trimmed + ".traineddata"))) {
                available.add(trimmed);
            }
        }
        return available.isEmpty() ? "eng" : String.join("+", available);
    }
}
