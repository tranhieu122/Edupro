package com.hieu.edurepo.assistant.maintenance;

import com.hieu.edurepo.assistant.maintenance.MaintenanceModels.*;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.repository.DocumentRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.text.Normalizer;
import java.time.Instant;
import java.util.*;

/**
 * Document Health Monitor (§5, Weight 15).
 *
 * <p>Strictly READ-ONLY inspection of catalog documents: detects missing source files, invalid storage paths,
 * corrupt/unreadable PDFs (missing %PDF magic header or 0 bytes), scanned PDFs needing OCR, missing covers,
 * missing summary/keywords/metadata, checksum changes, suspected duplicates, and out-of-sync statuses.
 * NEVER deletes, replaces, or alters document approval statuses.</p>
 */
@Service
public class DocumentHealthMonitor {

    public record DocumentProbeItem(
            long documentId,
            String title,
            DocumentStatus status,
            String filePath,
            String fileType,
            String manualCoverKey,
            String summary,
            String keywords,
            String authorName,
            String expectedChecksumSha256,
            String indexErrorCode,
            boolean hasExtractedText
    ) {}

    private final DocumentRepository documentRepository;
    private final MaintenancePolicy policy;

    @Autowired
    public DocumentHealthMonitor(
            @Autowired(required = false) DocumentRepository documentRepository,
            MaintenancePolicy policy
    ) {
        this.documentRepository = documentRepository;
        this.policy = policy;
    }

    public ComponentHealthResult inspect(Path storageBaseDir) {
        String now = Instant.now().toString();
        double weight = policy.weightOf(HealthComponent.DOCUMENT_HEALTH);
        if (documentRepository == null) {
            return new ComponentHealthResult(HealthComponent.DOCUMENT_HEALTH, false, -1.0, weight, 0.0,
                    false, null, "UNAVAILABLE", Map.of("reason", "DocumentRepository unavailable"), List.of(), now);
        }
        try {
            List<Document> docs = documentRepository.findByStatus(DocumentStatus.PUBLISHED);
            List<DocumentProbeItem> items = new ArrayList<>();
            for (Document d : docs) {
                items.add(new DocumentProbeItem(
                        d.getId() == null ? 0L : d.getId(),
                        d.getTitle(),
                        d.getStatus(),
                        d.getFilePath(),
                        d.getFileType(),
                        d.getManualCoverKey(),
                        d.getSummary(),
                        d.getKeywords(),
                        d.getAuthorName(),
                        null,
                        null,
                        true
                ));
            }
            return evaluateDocuments(items, storageBaseDir);
        } catch (Exception ex) {
            return new ComponentHealthResult(HealthComponent.DOCUMENT_HEALTH, false, -1.0, weight, 0.0,
                    false, null, "ERROR", Map.of("error", String.valueOf(ex.getMessage())), List.of(), now);
        }
    }

    /** Strictly read-only inspection of document list against filesystem &amp; metadata integrity rules. */
    public ComponentHealthResult evaluateDocuments(List<DocumentProbeItem> items, Path storageBaseDir) {
        String now = Instant.now().toString();
        double weight = policy.weightOf(HealthComponent.DOCUMENT_HEALTH);
        List<MaintenanceFinding> findings = new ArrayList<>();
        int total = items == null ? 0 : items.size();

        int missingFiles = 0;
        int invalidPaths = 0;
        int corruptFiles = 0;
        int scannedOcrNeeded = 0;
        int missingCover = 0;
        int missingSummary = 0;
        int missingKeywords = 0;
        int missingMetadata = 0;
        int checksumChanged = 0;
        int suspectedDuplicates = 0;
        int statusDesync = 0;

        Map<String, List<Long>> byNormTitle = new LinkedHashMap<>();

        if (items != null) {
            for (DocumentProbeItem doc : items) {
                String ref = "doc:" + doc.documentId();
                // 1. Metadata & duplicate grouping
                String norm = normalize(doc.title());
                if (!norm.isBlank()) {
                    byNormTitle.computeIfAbsent(norm, k -> new ArrayList<>()).add(doc.documentId());
                } else {
                    missingMetadata++;
                    findings.add(finding(FindingSeverity.WARNING, "MISSING_METADATA", ref,
                            "Tài liệu #" + doc.documentId() + " bị thiếu tiêu đề/metadata quan trọng.",
                            "Bổ sung tiêu đề và metadata chuẩn cho tài liệu.", false, now));
                }
                if (isBlank(doc.summary())) missingSummary++;
                if (isBlank(doc.keywords())) missingKeywords++;
                if (isBlank(doc.manualCoverKey())) missingCover++;
                if (isBlank(doc.authorName())) missingMetadata++;

                // 2. Read-only physical file & PDF header check
                if (isBlank(doc.filePath())) {
                    invalidPaths++;
                    findings.add(finding(FindingSeverity.ERROR, "INVALID_STORAGE_PATH", ref,
                            "Tài liệu #" + doc.documentId() + " không có đường dẫn tệp lưu trữ hợp lệ.",
                            "Kiểm tra lại bản ghi lưu trữ (không tự ý xóa tài liệu).", false, now));
                } else if (doc.filePath().contains("..")) {
                    invalidPaths++;
                    findings.add(finding(FindingSeverity.CRITICAL, "PATH_TRAVERSAL_STORAGE_PATH", ref,
                            "Đường dẫn tệp tài liệu #" + doc.documentId() + " chứa ký tự vượt thư mục không hợp lệ.",
                            "Kiểm tra an toàn đường dẫn lưu trữ ngay lập tức.", false, now));
                } else {
                    Path resolved = resolveReadOnlyPath(storageBaseDir, doc.filePath());
                    if (resolved == null) {
                        invalidPaths++;
                    } else if (!Files.exists(resolved) || !Files.isRegularFile(resolved)) {
                        missingFiles++;
                        findings.add(finding(FindingSeverity.CRITICAL, "MISSING_SOURCE_FILE", ref,
                                "Tài liệu #" + doc.documentId() + " (" + safe(doc.title()) + ") bị thiếu tệp gốc vật lý.",
                                "Khôi phục tệp gốc từ bản sao lưu; tuyệt đối không tự động xóa bản ghi tài liệu.", false, now));
                    } else {
                        try {
                            long size = Files.size(resolved);
                            boolean isPdf = isPdf(doc.fileType(), doc.filePath());
                            if (size == 0L || (isPdf && !hasValidPdfMagicHeader(resolved))) {
                                corruptFiles++;
                                findings.add(finding(FindingSeverity.ERROR, "CORRUPT_OR_UNREADABLE_FILE", ref,
                                        "Tệp tài liệu #" + doc.documentId() + " bị hỏng (0 byte hoặc sai định dạng PDF).",
                                        "Kiểm tra tệp gốc và thay thế bằng bản PDF hợp lệ sau khi Admin duyệt.", false, now));
                            } else if (!isBlank(doc.expectedChecksumSha256())) {
                                String actualHash = sha256File(resolved);
                                if (!doc.expectedChecksumSha256().equalsIgnoreCase(actualHash)) {
                                    checksumChanged++;
                                    findings.add(finding(FindingSeverity.WARNING, "CHECKSUM_DRIFT", ref,
                                            "Tài liệu #" + doc.documentId() + " có checksum thay đổi so với lần lập chỉ mục trước.",
                                            "Đề xuất Admin phê duyệt lập chỉ mục lại tài liệu này.", false, now));
                                }
                            }
                        } catch (Exception ioEx) {
                            corruptFiles++;
                            findings.add(finding(FindingSeverity.ERROR, "UNREADABLE_FILE", ref,
                                    "Không thể đọc tệp tài liệu #" + doc.documentId() + ": " + ioEx.getMessage(),
                                    "Kiểm tra quyền đọc tệp và tình trạng ổ đĩa.", false, now));
                        }
                    }
                }

                // 3. PDF Scan / OCR need & Status desync
                String err = doc.indexErrorCode() == null ? "" : doc.indexErrorCode().toUpperCase(Locale.ROOT);
                if (!doc.hasExtractedText() || err.contains("SCANNED_PDF") || err.contains("OCR_NEEDED") || err.contains("EMPTY_TEXT")) {
                    scannedOcrNeeded++;
                    findings.add(finding(FindingSeverity.WARNING, "SCANNED_PDF_NEEDS_OCR", ref,
                            "Tài liệu #" + doc.documentId() + " là PDF scan chưa trích xuất được chữ (cần OCR cục bộ).",
                            "Đề xuất lập chỉ mục Force OCR (cần Admin phê duyệt).", false, now));
                }
                if (doc.status() == DocumentStatus.PUBLISHED && "UNPUBLISHED_CONFLICT".equals(err)) {
                    statusDesync++;
                    findings.add(finding(FindingSeverity.WARNING, "STATUS_DESYNC", ref,
                            "Tài liệu #" + doc.documentId() + " có trạng thái không đồng bộ giữa DB và chỉ mục.",
                            "Đối chiếu trạng thái tài liệu trước khi đồng bộ chỉ mục.", false, now));
                }
            }
        }

        // 4. Suspected duplicates
        for (Map.Entry<String, List<Long>> e : byNormTitle.entrySet()) {
            if (e.getValue().size() > 1) {
                suspectedDuplicates++;
                findings.add(finding(FindingSeverity.INFO, "SUSPECTED_DUPLICATE_DOCUMENT",
                        "docs:" + e.getValue(),
                        "Phát hiện " + e.getValue().size() + " tài liệu nghi ngờ trùng tiêu đề chuẩn hóa.",
                        "Chuyển Quản trị viên xem xét (không tự động xóa).", false, now));
            }
        }

        if (missingSummary > 0 || missingKeywords > 0) {
            findings.add(finding(FindingSeverity.INFO, "QUALITY_METADATA_IMPROVEMENT", "catalog:metadata",
                    "Đề xuất cải thiện chất lượng: " + missingSummary + " tài liệu thiếu tóm tắt, "
                            + missingKeywords + " thiếu từ khóa, " + missingCover + " thiếu ảnh bìa thủ công.",
                    "Bổ sung metadata không ghi đè dữ liệu gốc qua Night Agent.", true, now));
        }

        double score = 100.0;
        score -= Math.min(40.0, missingFiles * 20.0);
        score -= Math.min(25.0, corruptFiles * 12.0);
        score -= Math.min(15.0, invalidPaths * 8.0);
        score -= Math.min(15.0, scannedOcrNeeded * 5.0);
        score -= Math.min(10.0, checksumChanged * 5.0);
        score -= Math.min(10.0, statusDesync * 5.0);
        if (total > 0) {
            double metaGapRatio = (double) (missingSummary + missingKeywords) / (2.0 * total);
            score -= Math.min(10.0, metaGapRatio * 10.0);
        }
        score = Math.max(0.0, Math.min(100.0, Math.round(score * 10.0) / 10.0));

        boolean critical = missingFiles > 0;
        String criticalReason = critical ? ("Mất tệp gốc vật lý của " + missingFiles + " tài liệu trong kho.") : null;

        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("documentsChecked", total);
        metrics.put("missingFiles", missingFiles);
        metrics.put("invalidPaths", invalidPaths);
        metrics.put("corruptFiles", corruptFiles);
        metrics.put("scannedOcrNeeded", scannedOcrNeeded);
        metrics.put("missingCover", missingCover);
        metrics.put("missingSummary", missingSummary);
        metrics.put("missingKeywords", missingKeywords);
        metrics.put("missingMetadata", missingMetadata);
        metrics.put("checksumChanged", checksumChanged);
        metrics.put("suspectedDuplicates", suspectedDuplicates);
        metrics.put("statusDesync", statusDesync);

        return new ComponentHealthResult(
                HealthComponent.DOCUMENT_HEALTH, true, score, weight,
                Math.round((score * weight / 100.0) * 100.0) / 100.0,
                critical, criticalReason, critical ? "CRITICAL" : (score >= 85 ? "HEALTHY" : "WARNING"),
                metrics, findings, now);
    }

    private static Path resolveReadOnlyPath(Path baseDir, String rawPath) {
        try {
            Path p = Path.of(rawPath);
            if (p.isAbsolute()) return p.normalize();
            return baseDir != null ? baseDir.resolve(p).normalize() : p.toAbsolutePath().normalize();
        } catch (InvalidPathException ex) {
            return null;
        }
    }

    private static boolean isPdf(String fileType, String filePath) {
        String ft = fileType == null ? "" : fileType.toLowerCase(Locale.ROOT);
        String fp = filePath == null ? "" : filePath.toLowerCase(Locale.ROOT);
        return ft.contains("pdf") || fp.endsWith(".pdf");
    }

    private static boolean hasValidPdfMagicHeader(Path path) {
        try (InputStream is = Files.newInputStream(path)) {
            byte[] header = is.readNBytes(5);
            return header.length >= 4 && header[0] == '%' && header[1] == 'P' && header[2] == 'D' && header[3] == 'F';
        } catch (Exception ex) {
            return false;
        }
    }

    private static String sha256File(Path path) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream is = Files.newInputStream(path)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) md.update(buf, 0, n);
        }
        return HexFormat.of().formatHex(md.digest());
    }

    private static String normalize(String s) {
        if (s == null) return "";
        String n = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        return n.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim();
    }

    private static boolean isBlank(String s) { return s == null || s.isBlank(); }
    private static String safe(String s) { return s == null ? "" : s; }

    private static MaintenanceFinding finding(FindingSeverity sev, String cat, String ref, String sum, String rec, boolean safeFix, String now) {
        return new MaintenanceFinding("f_doc_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10),
                HealthComponent.DOCUMENT_HEALTH, sev, cat, ref, sum, rec, safeFix, now);
    }
}
