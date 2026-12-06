package com.hieu.edurepo.assistant.metadata;

import com.hieu.edurepo.assistant.dto.AssistantData.Chunk;
import com.hieu.edurepo.assistant.metadata.AiMetadataDtos.ExtractionResult;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.assistant.retrieval.DocumentChunker;
import com.hieu.edurepo.assistant.retrieval.DocumentTextExtractor;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Dịch vụ kiểm tra, trích xuất văn bản PDF và chia chunk phục vụ AI Auto-Fill Metadata.
 * Tái sử dụng trực tiếp {@link DocumentTextExtractor} và {@link DocumentChunker} hiện có,
 * xử lý trong tệp tạm riêng biệt và không tạo chỉ mục RAG công khai.
 */
@Service
public class DocumentMetadataExtractionService {

    private static final byte[] PDF_MAGIC = new byte[]{'%', 'P', 'D', 'F', '-'};

    private final DocumentChunker chunker;
    private final AiMetadataProperties properties;
    private final PdfOcrFallbackService ocrFallbackService;

    public DocumentMetadataExtractionService(DocumentChunker chunker, AiMetadataProperties properties) {
        this(chunker, properties, null);
    }

    @Autowired
    public DocumentMetadataExtractionService(DocumentChunker chunker,
                                             AiMetadataProperties properties,
                                             @Autowired(required = false) PdfOcrFallbackService ocrFallbackService) {
        this.chunker = chunker;
        this.properties = properties;
        this.ocrFallbackService = ocrFallbackService;
    }

    /**
     * Kiểm tra cơ bản tệp PDF tải lên, ghi vào tệp tạm cô lập và tính SHA-256.
     */
    public StagedPdf stageAndValidate(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new AssistantFailure(400, "EMPTY_FILE", "Vui lòng chọn tệp PDF để phân tích.");
        }
        String safeName = sanitizeFileName(file.getOriginalFilename());
        if (!safeName.toLowerCase(Locale.ROOT).endsWith(".pdf")) {
            throw new AssistantFailure(400, "PDF_ONLY", "Tính năng phân tích AI hiện chỉ hỗ trợ tệp PDF (.pdf).");
        }
        long size = file.getSize();
        if (size <= 0) {
            throw new AssistantFailure(400, "EMPTY_FILE", "Tệp PDF rỗng, không có dữ liệu để phân tích.");
        }
        if (size > properties.getMaxFileBytes()) {
            long maxMb = Math.max(1L, properties.getMaxFileBytes() / (1024L * 1024L));
            throw new AssistantFailure(413, "FILE_TOO_LARGE",
                    "Tệp PDF vượt quá giới hạn " + maxMb + " MB cho phân tích AI.");
        }

        Path tempFile = null;
        try {
            tempFile = Files.createTempFile("edurepo-ai-meta-", ".pdf");
            try (InputStream in = file.getInputStream()) {
                Files.copy(in, tempFile, StandardCopyOption.REPLACE_EXISTING);
            }
            if (!hasPdfMagicHeader(tempFile)) {
                deleteQuietly(tempFile);
                throw new AssistantFailure(400, "INVALID_PDF_HEADER",
                        "Tệp không đúng định dạng PDF hợp lệ.");
            }
            String sha256 = sha256Hex(tempFile);
            return new StagedPdf(tempFile, safeName, size, sha256);
        } catch (AssistantFailure e) {
            deleteQuietly(tempFile);
            throw e;
        } catch (IOException e) {
            deleteQuietly(tempFile);
            throw new AssistantFailure(422, "FILE_READ_ERROR", "Không thể đọc tệp PDF tải lên.");
        }
    }

    /**
     * Trích xuất nội dung văn bản và chia chunk từ tệp PDF tạm đã kiểm tra.
     */
    public ExtractionResult extractAndChunk(StagedPdf staged) {
        int totalPages;
        try (var pdf = Loader.loadPDF(staged.tempPath().toFile())) {
            if (pdf.isEncrypted()) {
                throw new AssistantFailure(422, "PDF_ENCRYPTED",
                        "Tệp PDF đang được bảo vệ bằng mật khẩu nên AI không thể đọc nội dung.");
            }
            totalPages = pdf.getNumberOfPages();
            if (totalPages <= 0) {
                throw new AssistantFailure(422, "PDF_EMPTY", "Tệp PDF không có trang nội dung nào.");
            }
        } catch (AssistantFailure e) {
            throw e;
        } catch (InvalidPasswordException e) {
            throw new AssistantFailure(422, "PDF_ENCRYPTED",
                    "Tệp PDF đang được bảo vệ bằng mật khẩu nên AI không thể đọc nội dung.");
        } catch (IOException e) {
            throw new AssistantFailure(422, "PDF_CORRUPTED",
                    "Tệp PDF bị lỗi cấu trúc hoặc không thể mở bằng trình đọc PDF.");
        }

        DocumentTextExtractor.Extracted extracted;
        try {
            extracted = DocumentTextExtractor.extract(
                    staged.tempPath(),
                    staged.fileName(),
                    properties.getMaxPages(),
                    properties.getMaxExtractedChars()
            );
        } catch (IOException e) {
            String msg = e.getMessage() == null ? "" : e.getMessage();
            if ("ENCRYPTED".equals(msg)) {
                throw new AssistantFailure(422, "PDF_ENCRYPTED",
                        "Tệp PDF đang được bảo vệ bằng mật khẩu nên AI không thể đọc nội dung.");
            }
            if ("NO_TEXT_OCR_REQUIRED".equals(msg)) {
                if (ocrFallbackService != null && ocrFallbackService.isAvailable()) {
                    var ocrExtracted = ocrFallbackService.extractWithOcr(staged.tempPath());
                    if (ocrExtracted.isPresent()) {
                        extracted = ocrExtracted.get();
                    } else {
                        throw new AssistantFailure(422, "PDF_SCAN_NO_TEXT",
                                "Tệp PDF dạng ảnh scan không trích xuất được văn bản (kể cả sau khi chạy OCR). Bạn vẫn có thể nhập thông tin thủ công.");
                    }
                } else {
                    throw new AssistantFailure(422, "PDF_SCAN_NO_TEXT",
                            "Tệp PDF dạng ảnh scan không có văn bản số để trích xuất. Bạn vẫn có thể nhập thông tin thủ công.");
                }
            } else {
                throw new AssistantFailure(422, "PDF_EXTRACTION_FAILED",
                        "Không thể trích xuất văn bản từ tệp PDF. Bạn vẫn có thể nhập thông tin thủ công.");
            }
        }

        String ephemeralIndexId = "meta-" + UUID.randomUUID();
        List<Chunk> chunks = chunker.chunks(ephemeralIndexId, extracted);
        if (chunks.isEmpty()) {
            throw new AssistantFailure(422, "PDF_SCAN_NO_TEXT",
                    "Không trích xuất được đoạn văn bản có ý nghĩa từ tệp PDF.");
        }

        return new ExtractionResult(
                staged.fileName(),
                staged.sha256(),
                staged.sizeBytes(),
                totalPages,
                extracted.partial(),
                chunks
        );
    }

    public static void deleteQuietly(Path path) {
        if (path == null) return;
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
        }
    }

    private static boolean hasPdfMagicHeader(Path path) throws IOException {
        byte[] header = new byte[1024];
        int read;
        try (InputStream in = Files.newInputStream(path)) {
            read = in.read(header);
        }
        if (read < PDF_MAGIC.length) {
            return false;
        }
        for (int i = 0; i <= read - PDF_MAGIC.length; i++) {
            boolean match = true;
            for (int j = 0; j < PDF_MAGIC.length; j++) {
                if (header[i + j] != PDF_MAGIC[j]) {
                    match = false;
                    break;
                }
            }
            if (match) return true;
        }
        return false;
    }

    private static String sha256Hex(Path path) throws IOException {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[8192];
            try (InputStream in = Files.newInputStream(path)) {
                int len;
                while ((len = in.read(buffer)) != -1) {
                    md.update(buffer, 0, len);
                }
            }
            return HexFormat.of().formatHex(md.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    private static String sanitizeFileName(String original) {
        if (original == null || original.isBlank()) {
            return "document.pdf";
        }
        String name = Path.of(original.replace('\\', '/')).getFileName().toString().trim();
        return name.length() > 255 ? name.substring(name.length() - 255) : name;
    }

    public record StagedPdf(Path tempPath, String fileName, long sizeBytes, String sha256) {
    }
}
