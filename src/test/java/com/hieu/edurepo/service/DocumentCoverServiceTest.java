package com.hieu.edurepo.service;

import com.hieu.edurepo.service.impl.FileStorageServiceImpl;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class DocumentCoverServiceTest {
    @TempDir Path uploadRoot;

    @Test
    void createsOnlyFirstPdfPageAndReusesItsCover() throws Exception {
        try (DocumentCoverService covers = service()) {
            assertTrue(covers.isPdf("application/octet-stream", "first-page.pdf"));
            Path pdfFile = uploadRoot.resolve("first-page.pdf");
            try (PDDocument pdf = new PDDocument()) {
                addPage(pdf, Color.RED, new PDRectangle(400, 600));
                addPage(pdf, Color.BLUE, new PDRectangle(400, 600));
                pdf.save(pdfFile.toFile());
            }
            assertTrue(covers.enqueue("first-page.pdf", "application/pdf"));
            String key = covers.automaticKey("first-page.pdf");
            waitUntilReady(covers, key);
            assertFalse(covers.isPending("first-page.pdf", "application/pdf"));
            BufferedImage image = ImageIO.read(covers.load(key).getInputStream());
            assertNotNull(image);
            assertEquals(1200, image.getWidth());
            assertEquals(1800, image.getHeight());
            Color center = new Color(image.getRGB(600, 900));
            assertTrue(center.getRed() > 180 && center.getBlue() < 80);
            assertTrue(Files.size(uploadRoot.resolve("covers").resolve(key)) <= 1200 * 1024);
            assertFalse(covers.enqueue("first-page.pdf", "application/pdf"));
        }
    }

    @Test
    void handlesLandscapeManualPriorityAndUnsupportedFiles() throws Exception {
        try (DocumentCoverService covers = service()) {
            Path pdfFile = uploadRoot.resolve("wide.pdf");
            try (PDDocument pdf = new PDDocument()) {
                addPage(pdf, Color.GREEN, new PDRectangle(900, 400));
                pdf.save(pdfFile.toFile());
            }
            assertTrue(covers.enqueue("wide.pdf", "application/pdf"));
            String autoKey = covers.automaticKey("wide.pdf");
            waitUntilReady(covers, autoKey);
            BufferedImage landscape = ImageIO.read(covers.load(autoKey).getInputStream());
            assertEquals(1200, landscape.getWidth());
            assertTrue(landscape.getHeight() < 600);

            BufferedImage source = new BufferedImage(300, 450, BufferedImage.TYPE_INT_RGB);
            source.setRGB(150, 225, Color.ORANGE.getRGB());
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            ImageIO.write(source, "png", bytes);
            String manualKey = covers.storeManual(new MockMultipartFile("cover", "cover.png", "image/png", bytes.toByteArray()));
            assertEquals(manualKey, covers.chosenKey(manualKey, "wide.pdf", "application/pdf"));
            assertEquals(autoKey, covers.chosenKey("manual-00000000-0000-0000-0000-000000000000.jpg", "wide.pdf", "application/pdf"));
            assertFalse(covers.enqueue("other.docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"));
            assertNull(covers.chosenKey(null, "other.docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"));
        }
    }

    @Test
    void corruptPdfDoesNotCreateImage() throws Exception {
        try (DocumentCoverService covers = service()) {
            Files.writeString(uploadRoot.resolve("broken.pdf"), "not a PDF");
            assertTrue(covers.enqueue("broken.pdf", "application/pdf"));
            for (int i = 0; i < 100 && covers.statistics().get("pending") > 0; i++) Thread.sleep(50);
            assertFalse(covers.exists(covers.automaticKey("broken.pdf")));
            assertEquals(1L, covers.statistics().get("failed"));
        }
    }

    @Test
    void rotatedPdfAndMissingFileHaveBoundedFallback() throws Exception {
        try (DocumentCoverService covers = service()) {
            try (PDDocument pdf = new PDDocument()) {
                PDPage page = new PDPage(new PDRectangle(400, 800));
                page.setRotation(90);
                pdf.addPage(page);
                pdf.save(uploadRoot.resolve("rotated.pdf").toFile());
            }
            assertTrue(covers.enqueue("rotated.pdf", "application/pdf"));
            String key = covers.automaticKey("rotated.pdf");
            waitUntilReady(covers, key);
            BufferedImage image = ImageIO.read(covers.load(key).getInputStream());
            assertTrue(image.getWidth() > image.getHeight());
            assertTrue(image.getWidth() <= 1200 && image.getHeight() <= 1800);

            assertTrue(covers.enqueue("missing.pdf", "application/pdf"));
            for (int i = 0; i < 100 && covers.statistics().get("pending") > 0; i++) Thread.sleep(50);
            assertNull(covers.chosenKey(null, "missing.pdf", "application/pdf"));
            assertEquals(1L, covers.statistics().get("failed"));
            assertThrows(java.io.IOException.class, () -> covers.storeManual(
                    new MockMultipartFile("cover", "fake.png", "image/png", "not an image".getBytes())));
        }
    }

    @Test
    void rendersOwnerOnlyEncryptedPdfAndRejectsUserPasswordPdf() throws Exception {
        try (DocumentCoverService covers = service()) {
            Path ownerOnly = uploadRoot.resolve("owner-only.pdf");
            try (PDDocument pdf = new PDDocument()) {
                addPage(pdf, Color.BLUE, new PDRectangle(400, 600));
                pdf.protect(new StandardProtectionPolicy("owner-secret", "", new AccessPermission()));
                pdf.save(ownerOnly.toFile());
            }
            assertTrue(covers.enqueue("owner-only.pdf", "application/pdf"));
            String ownerKey = covers.automaticKey("owner-only.pdf");
            waitUntilReady(covers, ownerKey);
            BufferedImage rendered = ImageIO.read(covers.load(ownerKey).getInputStream());
            assertNotNull(rendered);
            assertEquals(1200, rendered.getWidth());

            Path userLocked = uploadRoot.resolve("user-locked.pdf");
            try (PDDocument pdf = new PDDocument()) {
                addPage(pdf, Color.RED, new PDRectangle(400, 600));
                pdf.protect(new StandardProtectionPolicy("owner-secret", "reader-secret", new AccessPermission()));
                pdf.save(userLocked.toFile());
            }
            assertTrue(covers.enqueue("user-locked.pdf", "application/pdf"));
            for (int i = 0; i < 100 && covers.statistics().get("pending") > 0; i++) Thread.sleep(50);
            assertFalse(covers.exists(covers.automaticKey("user-locked.pdf")));
            assertEquals(1L, covers.statistics().get("failed"));
        }
    }

    private DocumentCoverService service() throws Exception {
        FileStorageServiceImpl storage = new FileStorageServiceImpl(uploadRoot.toString());
        storage.initialize();
        return new DocumentCoverService(storage, uploadRoot.toString());
    }

    private void waitUntilReady(DocumentCoverService covers, String key) throws Exception {
        for (int i = 0; i < 100 && !covers.exists(key); i++) Thread.sleep(50);
        assertTrue(covers.exists(key));
    }

    private void addPage(PDDocument pdf, Color color, PDRectangle size) throws Exception {
        PDPage page = new PDPage(size);
        pdf.addPage(page);
        try (PDPageContentStream stream = new PDPageContentStream(pdf, page)) {
            stream.setNonStrokingColor(color);
            stream.addRect(0, 0, size.getWidth(), size.getHeight());
            stream.fill();
        }
    }
}
