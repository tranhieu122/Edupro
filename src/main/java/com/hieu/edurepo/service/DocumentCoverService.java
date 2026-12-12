package com.hieu.edurepo.service;

import jakarta.annotation.PreDestroy;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Creates one bounded JPEG per PDF file key; requests only read an existing image. */
@Service
public class DocumentCoverService implements AutoCloseable {
    private static final Logger LOGGER = LoggerFactory.getLogger(DocumentCoverService.class);
    private static final long MAX_PDF_BYTES = 100L * 1024 * 1024;
    private static final int MAX_IMAGE_BYTES = 1200 * 1024;
    private static final int MAX_WIDTH = 1200;
    private static final int MAX_HEIGHT = 1800;
    private static final String AUTO_COVER_VERSION = "v2:";
    private static final Set<String> IMAGE_TYPES = Set.of("jpeg", "jpg", "png");

    private final FileStorageService files;
    private final Path coverRoot;
    private final boolean storageAvailable;
    private final Set<String> pending = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final Set<String> cancelled = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final Set<String> failedKeys = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final java.util.concurrent.atomic.AtomicLong generated = new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicLong failed = new java.util.concurrent.atomic.AtomicLong();
    private final ThreadPoolExecutor workers = new ThreadPoolExecutor(1, 2, 30, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(100), runnable -> {
                Thread thread = new Thread(runnable, "document-cover");
                thread.setDaemon(true);
                return thread;
            }, new ThreadPoolExecutor.AbortPolicy());

    public DocumentCoverService(FileStorageService files, @Value("${app.upload.dir:uploads}") String uploadDir) {
        this.files = files;
        this.coverRoot = Path.of(uploadDir).toAbsolutePath().normalize().resolve("covers");
        boolean ready;
        try {
            Files.createDirectories(coverRoot);
            if (Files.isSymbolicLink(coverRoot)) throw new IOException("Symbolic cover directory");
            ready = true;
        } catch (IOException exception) {
            LOGGER.warn("Kho ảnh bìa chưa sẵn sàng ({})", exception.getClass().getSimpleName());
            ready = false;
        }
        this.storageAvailable = ready;
    }

    public boolean isPdf(String fileType, String filePath) {
        // Stored filenames are validated on upload; legacy MIME metadata can be wrong.
        return filePath != null && filePath.toLowerCase(java.util.Locale.ROOT).endsWith(".pdf");
    }

    /** The key is derived from the immutable stored PDF name, never from a document title. */
    public String automaticKey(String filePath) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest((AUTO_COVER_VERSION + filePath).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return "auto-" + HexFormat.of().formatHex(digest) + ".jpg";
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    public String chosenKey(String manualKey, String filePath, String fileType) {
        if (manualKey != null && exists(manualKey)) return manualKey;
        if (!isPdf(fileType, filePath)) return null;
        String key = automaticKey(filePath);
        return exists(key) ? key : null;
    }

    public boolean exists(String key) {
        if (key == null || !storageAvailable) return false;
        try {
            Path path = resolve(key);
            return Files.isRegularFile(path, java.nio.file.LinkOption.NOFOLLOW_LINKS);
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    public Resource load(String key) {
        if (!storageAvailable) throw new com.hieu.edurepo.exception.ResourceNotFoundException("Ảnh bìa chưa sẵn sàng");
        Path path = resolve(key);
        if (!Files.isRegularFile(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            throw new com.hieu.edurepo.exception.ResourceNotFoundException("Ảnh bìa chưa sẵn sàng");
        }
        return new org.springframework.core.io.FileSystemResource(path);
    }

    public String storeManual(MultipartFile upload) throws IOException {
        if (!storageAvailable) throw new IOException("Kho ảnh bìa chưa sẵn sàng");
        if (upload == null || upload.isEmpty() || upload.getSize() > 5L * 1024 * 1024) {
            throw new IOException("Ảnh bìa phải nhỏ hơn 5 MB");
        }
        BufferedImage image;
        try (ImageInputStream input = ImageIO.createImageInputStream(upload.getInputStream())) {
            if (input == null) throw new IOException("Không đọc được ảnh bìa");
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw new IOException("Ảnh bìa không hợp lệ");
            ImageReader reader = readers.next();
            try {
                reader.setInput(input);
                if (!IMAGE_TYPES.contains(reader.getFormatName().toLowerCase(java.util.Locale.ROOT))) {
                    throw new IOException("Chỉ nhận ảnh JPEG hoặc PNG");
                }
                int width = reader.getWidth(0), height = reader.getHeight(0);
                if (width <= 0 || height <= 0 || width > 4000 || height > 4000
                        || (long) width * height > 12_000_000L) {
                    throw new IOException("Kích thước ảnh bìa không hợp lệ");
                }
                image = reader.read(0);
            } finally {
                reader.dispose();
            }
        }
        String key = "manual-" + UUID.randomUUID() + ".jpg";
        writeJpeg(image, key);
        return key;
    }

    public void delete(String key) {
        if (key == null || !storageAvailable) return;
        cancelled.add(key);
        try { Files.deleteIfExists(resolve(key)); }
        catch (IllegalArgumentException exception) { LOGGER.warn("Bỏ qua khóa ảnh bìa không hợp lệ"); }
        catch (IOException exception) { LOGGER.warn("Không thể xóa ảnh bìa cũ ({})", exception.getClass().getSimpleName()); }
        if (!pending.contains(key)) cancelled.remove(key);
    }

    public boolean enqueue(String filePath, String fileType) {
        if (!storageAvailable || !isPdf(fileType, filePath)) return false;
        String key = automaticKey(filePath);
        if (exists(key) || failedKeys.contains(key) || !pending.add(key)) return false;
        try {
            workers.execute(() -> {
                long started = System.nanoTime();
                try {
                    if (cancelled.contains(key)) return;
                    generate(filePath, key);
                    if (cancelled.contains(key)) { delete(key); return; }
                    generated.incrementAndGet();
                    LOGGER.info("Đã tạo ảnh bìa PDF: key={}, elapsedMs={}", key,
                            TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
                } catch (Exception exception) {
                    failedKeys.add(key);
                    failed.incrementAndGet();
                    LOGGER.warn("Không tạo được ảnh bìa PDF: reason={}", exception.getClass().getSimpleName());
                } finally {
                    pending.remove(key);
                    cancelled.remove(key);
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException exception) {
            pending.remove(key);
            LOGGER.warn("Hàng đợi tạo ảnh bìa đã đầy");
            return false;
        }
        return true;
    }

    public boolean isPending(String filePath, String fileType) {
        return storageAvailable && isPdf(fileType, filePath)
                && !failedKeys.contains(automaticKey(filePath))
                && !exists(automaticKey(filePath));
    }

    public java.util.Map<String, Long> statistics() {
        return java.util.Map.of("generated", generated.get(), "failed", failed.get(),
                "pending", (long) pending.size());
    }

    private void generate(String filePath, String key) throws IOException {
        if (exists(key)) return;
        Resource source = files.load(filePath);
        Path path = source.getFile().toPath();
        if (Files.isSymbolicLink(path)) throw new IOException("Symbolic PDF source");
        if (Files.size(path) > MAX_PDF_BYTES || Files.size(path) == 0) throw new IOException("PDF size limit");
        try (var pdf = Loader.loadPDF(path.toFile())) {
            // Loader.loadPDF without password already rejects user-password-protected PDFs;
            // owner-only encrypted PDFs are publicly viewable and can render a page-1 cover.
            if (pdf.getNumberOfPages() == 0) throw new IOException("PDF unavailable");
            var page = pdf.getPage(0);
            var box = page.getCropBox();
            float width = box.getWidth(), height = box.getHeight();
            if (!Float.isFinite(width) || !Float.isFinite(height) || width < 1 || height < 1
                    || width > 4000 || height > 4000) throw new IOException("PDF page dimensions");
            if (page.getRotation() % 180 != 0) { float swap = width; width = height; height = swap; }
            float scale = Math.min(MAX_WIDTH / width, MAX_HEIGHT / height);
            if ((long) Math.ceil(width * scale) * (long) Math.ceil(height * scale) > 2_500_000L) {
                throw new IOException("PDF pixel limit");
            }
            BufferedImage image = new PDFRenderer(pdf).renderImage(0, scale, ImageType.RGB);
            writeJpeg(image, key);
        }
    }

    private void writeJpeg(BufferedImage source, String key) throws IOException {
        Path destination = resolve(key);
        Path staged = Files.createTempFile(coverRoot, ".cover-", ".tmp");
        try {
            BufferedImage image = fit(source);
            for (float quality : new float[]{0.92f, 0.84f, 0.74f}) {
                try (var raw = Files.newOutputStream(staged, java.nio.file.StandardOpenOption.TRUNCATE_EXISTING);
                     ImageOutputStream output = ImageIO.createImageOutputStream(raw)) {
                    ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
                    try {
                        writer.setOutput(output);
                        ImageWriteParam parameters = writer.getDefaultWriteParam();
                        parameters.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                        parameters.setCompressionQuality(quality);
                        writer.write(null, new IIOImage(image, null, null), parameters);
                    } finally { writer.dispose(); }
                }
                if (Files.size(staged) <= MAX_IMAGE_BYTES) {
                    try { Files.move(staged, destination, StandardCopyOption.ATOMIC_MOVE); }
                    catch (AtomicMoveNotSupportedException exception) { Files.move(staged, destination); }
                    return;
                }
                image = resize(image, Math.max(1, image.getWidth() * 3 / 4),
                        Math.max(1, image.getHeight() * 3 / 4));
            }
            throw new IOException("Cover size limit");
        } finally { Files.deleteIfExists(staged); }
    }

    private BufferedImage fit(BufferedImage image) {
        double scale = Math.min(1.0, Math.min((double) MAX_WIDTH / image.getWidth(),
                (double) MAX_HEIGHT / image.getHeight()));
        return resize(image, Math.max(1, (int) Math.round(image.getWidth() * scale)),
                Math.max(1, (int) Math.round(image.getHeight() * scale)));
    }

    private BufferedImage resize(BufferedImage source, int width, int height) {
        BufferedImage current = source;
        int curW = current.getWidth();
        int curH = current.getHeight();
        // Multi-step progressive downscale preserves crisp text & cover edges when shrinking >2x
        while (curW / 2 > width && curH / 2 > height) {
            curW = Math.max(width, curW / 2);
            curH = Math.max(height, curH / 2);
            current = drawScaled(current, curW, curH);
        }
        return drawScaled(current, width, height);
    }

    private BufferedImage drawScaled(BufferedImage source, int width, int height) {
        BufferedImage result = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = result.createGraphics();
        try {
            graphics.setColor(java.awt.Color.WHITE);
            graphics.fillRect(0, 0, width, height);
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            graphics.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            graphics.setRenderingHint(RenderingHints.KEY_COLOR_RENDERING, RenderingHints.VALUE_COLOR_RENDER_QUALITY);
            graphics.drawImage(source, 0, 0, width, height, null);
        } finally { graphics.dispose(); }
        return result;
    }

    private Path resolve(String key) {
        if (Files.isSymbolicLink(coverRoot)) throw new IllegalArgumentException("Symbolic cover directory");
        if (key == null || !key.matches("(?:auto-[0-9a-f]{64}|manual-[0-9a-f-]{36})\\.jpg")) {
            throw new IllegalArgumentException("Invalid cover key");
        }
        Path path = coverRoot.resolve(key).normalize();
        if (!path.getParent().equals(coverRoot)) throw new IllegalArgumentException("Invalid cover path");
        return path;
    }

    @PreDestroy
    @Override
    public void close() { workers.shutdown(); }
}
