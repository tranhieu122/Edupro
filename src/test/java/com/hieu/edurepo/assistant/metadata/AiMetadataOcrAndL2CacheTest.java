package com.hieu.edurepo.assistant.metadata;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.metadata.AiMetadataDtos.*;
import com.hieu.edurepo.assistant.retrieval.DocumentChunker;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import tools.jackson.databind.ObjectMapper;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AiMetadataOcrAndL2CacheTest {

    /**
     * Tạo PDF chỉ chứa hình ảnh (không có lớp văn bản số) để mô phỏng PDF scan thực tế.
     */
    private static byte[] createImageOnlyScanPdf(String[] lines) throws IOException {
        BufferedImage img = new BufferedImage(1200, 1600, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, img.getWidth(), img.getHeight());
        g.setColor(Color.BLACK);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setFont(new Font("SansSerif", Font.BOLD, 34));
        int y = 160;
        for (String line : lines) {
            g.drawString(line, 80, y);
            y += 70;
        }
        g.dispose();

        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            PDImageXObject pdImage = LosslessFactory.createFromImage(doc, img);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.drawImage(pdImage, 0, 0, PDRectangle.A4.getWidth(), PDRectangle.A4.getHeight());
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    @Test
    @DisplayName("Chọn trang đại diện OCR phân bố đầu - thân - cuối cho PDF scan nhiều trang")
    void selectsRepresentativePagesForLargeScanPdf() {
        List<Integer> small = PdfOcrFallbackService.selectRepresentativePages(5, 12);
        assertEquals(List.of(1, 2, 3, 4, 5), small);

        List<Integer> large = PdfOcrFallbackService.selectRepresentativePages(100, 12);
        assertEquals(12, large.size());
        assertTrue(large.contains(1) && large.contains(2) && large.contains(3));
        assertTrue(large.contains(99) && large.contains(100));
        assertTrue(large.stream().anyMatch(p -> p >= 30 && p <= 70));
    }

    @Test
    @DisplayName("OCR tự động bằng Tesseract local trích xuất được văn bản từ PDF scan dạng ảnh")
    void ocrExtractsTextFromImageOnlyScannedPdf() throws Exception {
        AiMetadataProperties metaProps = new AiMetadataProperties();
        PdfOcrFallbackService ocrService = new PdfOcrFallbackService(metaProps);
        assertTrue(ocrService.isAvailable(), "Local Tesseract binary at tools/tesseract/tesseract.exe should be available");

        AssistantProperties assistantProps = new AssistantProperties();
        DocumentChunker chunker = new DocumentChunker(assistantProps);
        DocumentMetadataExtractionService extraction = new DocumentMetadataExtractionService(chunker, metaProps, ocrService);

        byte[] scanPdf = createImageOnlyScanPdf(new String[]{
                "PHP Web Programming Guide",
                "Author: John Smith",
                "Chapter 1: Introduction to Modern PHP and MySQL",
                "This textbook covers object oriented programming,",
                "PDO database security, sessions and REST APIs."
        });
        MockMultipartFile file = new MockMultipartFile("file", "scanned-php.pdf", "application/pdf", scanPdf);

        DocumentMetadataExtractionService.StagedPdf staged = extraction.stageAndValidate(file);
        try {
            ExtractionResult result = extraction.extractAndChunk(staged);
            assertEquals(1, result.totalPages());
            assertFalse(result.chunks().isEmpty());
            String combined = result.chunks().getFirst().content().toLowerCase();
            assertTrue(result.chunks().getFirst().section().contains("(OCR)"));
            assertTrue(combined.contains("php"), "OCR output should contain 'php', got: " + combined);
            assertTrue(combined.contains("mysql") || combined.contains("programming"),
                    "OCR output should contain document keywords, got: " + combined);
        } finally {
            DocumentMetadataExtractionService.deleteQuietly(staged.tempPath());
        }
    }

    @Test
    @DisplayName("L2 Persistent Cache phục hồi kết quả sau khi mất L1 (restart) và cô lập tuyệt đối theo ownerId")
    void l2CacheSurvivesL1EvictionAndEnforcesOwnerIsolation() {
        AiMetadataProperties props = new AiMetadataProperties();
        ObjectMapper mapper = new ObjectMapper();
        AiMetadataCacheRepository repo = mock(AiMetadataCacheRepository.class);
        AtomicReference<AiMetadataCacheEntity> stored = new AtomicReference<>();

        when(repo.save(any(AiMetadataCacheEntity.class))).thenAnswer(inv -> {
            AiMetadataCacheEntity e = inv.getArgument(0);
            stored.set(e);
            return e;
        });
        when(repo.findByCacheKeyAndOwnerIdAndExpiresAtAfter(anyString(), anyLong(), any(LocalDateTime.class)))
                .thenAnswer(inv -> {
                    String k = inv.getArgument(0);
                    Long owner = inv.getArgument(1);
                    LocalDateTime now = inv.getArgument(2);
                    AiMetadataCacheEntity e = stored.get();
                    if (e != null && e.getCacheKey().equals(k)
                            && e.getOwnerId().equals(owner)
                            && e.getExpiresAt().isAfter(now)) {
                        return Optional.of(e);
                    }
                    return Optional.empty();
                });

        AiMetadataCacheService cache = new AiMetadataCacheService(props, Clock.systemUTC(), repo, mapper);
        String key = cache.buildKey(42L, "sha-abc", "v1", "gpt-5-nano", "mc=20", "tax-1");
        AiMetadataResponse sample = new AiMetadataResponse(
                "Modern PHP Guide", "Jane Doe", "Detailed PHP description...", "Summary", "PHP, MySQL",
                1L, "Web", "TEXTBOOK", null, "INTERMEDIATE", "en",
                10L, "FIT", 101L, "SE", "php.pdf", 12, 24, 20,
                List.of(), List.of("licenseType"), Map.of(),
                new UsageMetrics("gpt-5-nano", 1500, 400, 1900, 1100L, 0.00031, false),
                AiMetadataValidationService.PRIVACY_NOTICE
        );

        cache.put(key, 42L, "sha-abc", "gpt-5-nano", "v1", sample);
        verify(repo, times(1)).save(any(AiMetadataCacheEntity.class));
        assertNotNull(stored.get());
        assertEquals(42L, stored.get().getOwnerId());

        // Mô phỏng khởi động lại server: L1 trống hoàn toàn
        cache.invalidateL1();
        assertEquals(0, cache.size());

        // Đúng chủ sở hữu -> khôi phục từ L2 và promote lên L1
        Optional<AiMetadataResponse> recovered = cache.get(key, 42L);
        assertTrue(recovered.isPresent());
        assertEquals("Modern PHP Guide", recovered.get().title());
        assertTrue(recovered.get().usage().cacheHit());
        assertEquals(0, recovered.get().usage().inputTokens());
        assertEquals(1, cache.size(), "L2 hit should be promoted into L1");

        // Người dùng khác -> không bao giờ đọc được bản ghi L2 của owner 42
        cache.invalidateL1();
        Optional<AiMetadataResponse> unauthorized = cache.get(key, 99L);
        assertTrue(unauthorized.isEmpty(), "Different owner must not access L2 cache entry");
    }
}
