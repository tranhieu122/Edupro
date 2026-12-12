package com.hieu.edurepo.assistant.retrieval;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import com.hieu.edurepo.service.FileStorageService;
import static com.hieu.edurepo.assistant.dto.AssistantData.*;

/**
 * Chạy parser tài liệu an toàn với cơ chế 4 tầng (Native + Per-Page Local OCR Fallback + Quality Validation)
 * hoặc JVM con cô lập có giới hạn heap/timeout và @argfile an toàn trên Windows.
 * Parser không được thừa hưởng API key, password hay quyền database của app.
 */
@Component
public class IsolatedDocumentExtractor {
    private static final Logger log = LoggerFactory.getLogger(IsolatedDocumentExtractor.class);
    private final FileStorageService storage;
    private final AssistantProperties properties;
    private final HybridPdfOcrExtractor hybridExtractor;

    public IsolatedDocumentExtractor(FileStorageService storage, AssistantProperties properties) {
        this(storage, properties, null);
    }

    @Autowired
    public IsolatedDocumentExtractor(FileStorageService storage,
                                     AssistantProperties properties,
                                     @Autowired(required = false) HybridPdfOcrExtractor hybridExtractor) {
        this.storage = storage;
        this.properties = properties;
        this.hybridExtractor = hybridExtractor;
    }

    /**
     * Full 4-tier hybrid extraction with automatic per-page OCR fallback and quality metrics.
     */
    public HybridPdfOcrExtractor.HybridResult extractHybrid(Index index, boolean forceOcr) {
        Path input = resolveValidatedPath(index);
        if (hybridExtractor != null) {
            return hybridExtractor.extractHybrid(input, index.fileName(), forceOcr);
        }
        long startedNs = System.nanoTime();
        DocumentTextExtractor.Extracted extracted = extractInChildJvm(index, input);
        long ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNs);
        return new HybridPdfOcrExtractor.HybridResult(
                extracted,
                HybridPdfOcrExtractor.ExtractionMetrics.nativeOnly(extracted.blocks().size(), 1.0, ms));
    }

    public DocumentTextExtractor.Extracted extract(Index index) {
        Path input = resolveValidatedPath(index);
        if (hybridExtractor != null) {
            return hybridExtractor.extractHybrid(input, index.fileName(), false).extracted();
        }
        return extractInChildJvm(index, input);
    }

    private Path resolveValidatedPath(Index index) {
        try {
            Path input = storage.load(index.filePath()).getFile().toPath();
            if (!Files.isRegularFile(input)) {
                throw failure("FILE_NOT_FOUND");
            }
            if (Files.size(input) > properties.getMaxFileBytes()) {
                throw failure("FILE_TOO_LARGE");
            }
            return input;
        } catch (AssistantFailure e) {
            throw e;
        } catch (Exception e) {
            throw failure("FILE_NOT_FOUND");
        }
    }

    private DocumentTextExtractor.Extracted extractInChildJvm(Index index, Path input) {
        Path result = null;
        Path argFile = null;
        Path stderrFile = null;
        Process process = null;
        try {
            if (Files.size(input) > properties.getMaxFileBytes()) throw failure("FILE_TOO_LARGE");
            result = Files.createTempFile("edurepo-extract-", ".bin");
            stderrFile = Files.createTempFile("edurepo-extract-err-", ".log");
            String javaExecutable = Path.of(System.getProperty("java.home"), "bin", "java.exe").toString();
            if (!Files.exists(Path.of(javaExecutable))) {
                javaExecutable = Path.of(System.getProperty("java.home"), "bin", "java").toString();
            }
            String classpath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
            boolean bootJar = classpath.endsWith(".jar") && !classpath.contains(File.pathSeparator);

            argFile = Files.createTempFile("edurepo-cp-", ".argfile");
            String quotedCp = "\"" + classpath.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
            Files.writeString(argFile, "-cp\n" + quotedCp + "\n", StandardCharsets.UTF_8);

            // Pass pure ASCII filename with original extension so Windows locale/codepage never mangles Vietnamese names
            String safeAsciiName = safeAsciiFileName(index.fileName(), input.getFileName().toString());
            var command = new ArrayList<>(List.of(javaExecutable, "-Xmx768m", "-Dfile.encoding=UTF-8", "@" + argFile.toAbsolutePath()));
            if (bootJar) command.add("-Dloader.main=" + DocumentTextExtractor.class.getName());
            command.addAll(List.of(
                    bootJar ? "org.springframework.boot.loader.launch.PropertiesLauncher" : DocumentTextExtractor.class.getName(),
                    input.toAbsolutePath().toString(), safeAsciiName, result.toString(),
                    Integer.toString(properties.getMaxPages()), Integer.toString(properties.getMaxExtractedChars())));
            var builder = new ProcessBuilder(command)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(stderrFile.toFile());
            // The parser process does not need API/database credentials.
            builder.environment().keySet().removeIf(k -> k.matches("(?i).*(KEY|TOKEN|SECRET|PASSWORD).*"));
            process = builder.start();
            if (!process.waitFor(properties.getExtractionSeconds(), TimeUnit.SECONDS)) throw failure("INDEX_TIMEOUT");
            if (process.exitValue() != 0) {
                String code = Files.size(result) < 100 ? Files.readString(result, StandardCharsets.UTF_8).strip() : "EXTRACTION_FAILED";
                String errTail = readBoundedError(stderrFile);
                if (!errTail.isBlank()) {
                    log.warn("Child extractor failed for docId={} code={} stderr={}", index.documentId(), code, errTail);
                }
                throw failure(code.matches("[A-Z_]{3,60}") ? code : "EXTRACTION_FAILED");
            }
            if (Files.size(result) > properties.getMaxExtractedChars() * 16L + 4_000_000L) throw failure("TEXT_LIMIT");
            try (var in = new DataInputStream(Files.newInputStream(result))) {
                boolean partial = in.readBoolean();
                int count = in.readInt();
                if (count < 1 || count > properties.getMaxExtractedChars()) throw failure("EXTRACTION_FAILED");
                var blocks = new ArrayList<DocumentTextExtractor.Block>();
                long total = 0;
                for (int i = 0; i < count; i++) {
                    int page = in.readInt();
                    String section = in.readUTF();
                    long start = in.readLong(), end = in.readLong();
                    int paragraph = in.readInt(), table = in.readInt(), startLine = in.readInt(), endLine = in.readInt();
                    String locationType = in.readUTF();
                    double pageWidth = in.readDouble(), pageHeight = in.readDouble();
                    int blockIndex = in.readInt();
                    int spanCount = in.readInt();
                    if (spanCount < 0 || spanCount > properties.getMaxExtractedChars()) throw failure("TEXT_LIMIT");
                    var spans = new ArrayList<DocumentTextExtractor.TextSpan>(spanCount);
                    for (int s = 0; s < spanCount; s++) {
                        spans.add(new DocumentTextExtractor.TextSpan(
                                in.readInt(), in.readInt(), in.readDouble(), in.readDouble(),
                                in.readDouble(), in.readDouble(), in.readInt()));
                    }
                    int size = in.readInt();
                    if (size < 0 || size > properties.getMaxExtractedChars() * 4L) throw failure("TEXT_LIMIT");
                    byte[] bytes = in.readNBytes(size);
                    if (bytes.length != size) throw failure("EXTRACTION_FAILED");
                    String text = new String(bytes, StandardCharsets.UTF_8);
                    total += text.length();
                    if (total > properties.getMaxExtractedChars()) throw failure("TEXT_LIMIT");
                    blocks.add(new DocumentTextExtractor.Block(page == 0 ? null : page, section, text, start, end,
                            paragraph == 0 ? null : paragraph, table == 0 ? null : table, startLine == 0 ? null : startLine,
                            endLine == 0 ? null : endLine, locationType,
                            pageWidth > 0 ? pageWidth : null, pageHeight > 0 ? pageHeight : null,
                            blockIndex >= 0 ? blockIndex : null, List.copyOf(spans)));
                }
                return new DocumentTextExtractor.Extracted(List.copyOf(blocks), partial);
            }
        } catch (AssistantFailure e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw failure("EXTRACTION_INTERRUPTED");
        } catch (IOException e) {
            throw failure("FILE_NOT_FOUND");
        } finally {
            if (process != null && process.isAlive()) {
                process.destroyForcibly();
                try {
                    process.waitFor(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            deleteQuietly(result);
            deleteQuietly(argFile);
            deleteQuietly(stderrFile);
        }
    }

    private static String safeAsciiFileName(String preferredName, String diskName) {
        String source = (preferredName != null && preferredName.contains(".")) ? preferredName : diskName;
        if (source == null) return "document.pdf";
        int dot = source.lastIndexOf('.');
        String ext = (dot >= 0 && dot < source.length() - 1) ? source.substring(dot).toLowerCase(Locale.ROOT) : ".pdf";
        ext = ext.replaceAll("[^.a-z0-9]", "");
        return "document" + (ext.isBlank() ? ".pdf" : ext);
    }

    private static String readBoundedError(Path stderrFile) {
        if (stderrFile == null || !Files.exists(stderrFile)) return "";
        try {
            byte[] bytes = Files.readAllBytes(stderrFile);
            int limit = Math.min(bytes.length, 4096);
            return new String(bytes, 0, limit, StandardCharsets.UTF_8).replaceAll("\\s+", " ").strip();
        } catch (IOException ignored) {
            return "";
        }
    }

    private static void deleteQuietly(Path p) {
        if (p != null) {
            try {
                Files.deleteIfExists(p);
            } catch (IOException ignored) {
            }
        }
    }

    private static AssistantFailure failure(String code) {
        return new AssistantFailure(409, code, "Không thể xử lý tài liệu (" + code + ").");
    }
}
