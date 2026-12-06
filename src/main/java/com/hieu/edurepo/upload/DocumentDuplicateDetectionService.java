package com.hieu.edurepo.upload;

import com.hieu.edurepo.assistant.service.AssistantQueryRouter;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.upload.SmartUploadDtos.DuplicateMatch;
import com.hieu.edurepo.upload.SmartUploadDtos.DuplicateReport;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/**
 * Hệ thống phát hiện trùng lặp tài liệu nhiều tầng (V3):
 * <ol>
 *   <li>SHA-256 File Hash — tệp PDF giống hệt nhau.</li>
 *   <li>Normalized Text Hash — tài liệu bị đổi tên nhưng nội dung văn bản giữ nguyên.</li>
 *   <li>64-bit SimHash (3-gram shingles) — gần trùng lặp / phiên bản mới của tài liệu cũ.</li>
 *   <li>Metadata Similarity (tiêu đề &amp; từ khóa) — phân biệt cùng chủ đề với sao chép.</li>
 * </ol>
 * Bảo mật: Không bao giờ tiết lộ tiêu đề/ID tài liệu chưa công bố thuộc người dùng khác.
 */
@Service
public class DocumentDuplicateDetectionService {

    private static final int SIMHASH_NEAR_DUPLICATE_HAMMING = 8;
    private static final int SIMHASH_NEW_VERSION_HAMMING = 14;

    private final DocumentRepository documentRepository;
    private final DocumentIngestionReportRepository reportRepository;

    public DocumentDuplicateDetectionService(DocumentRepository documentRepository,
                                             DocumentIngestionReportRepository reportRepository) {
        this.documentRepository = documentRepository;
        this.reportRepository = reportRepository;
    }

    public String computeNormalizedTextHash(String fullText) {
        if (fullText == null || fullText.isBlank()) return null;
        String norm = normalizeForFingerprint(fullText);
        if (norm.length() < 40) return null;
        return sha256Hex(norm);
    }

    public Long computeSimHash64(String fullText) {
        if (fullText == null || fullText.isBlank()) return null;
        String norm = normalizeForFingerprint(fullText);
        String[] tokens = norm.split(" ");
        if (tokens.length < 12) return null;

        int[] bitWeights = new int[64];
        int shingleLimit = Math.min(tokens.length - 2, 2000);
        for (int i = 0; i < shingleLimit; i++) {
            String shingle = tokens[i] + " " + tokens[i + 1] + " " + tokens[i + 2];
            long h = fnv1a64(shingle);
            for (int b = 0; b < 64; b++) {
                if (((h >>> b) & 1L) == 1L) bitWeights[b]++;
                else bitWeights[b]--;
            }
        }
        long fingerprint = 0L;
        for (int b = 0; b < 64; b++) {
            if (bitWeights[b] > 0) fingerprint |= (1L << b);
        }
        return fingerprint;
    }

    public static int hammingDistance(long a, long b) {
        return Long.bitCount(a ^ b);
    }

    /**
     * Kiểm tra trùng lặp đa tầng với lọc quyền truy cập nghiêm ngặt.
     */
    public DuplicateReport inspect(long actorId,
                                   boolean isAdmin,
                                   String fileSha256,
                                   String normalizedTextHash,
                                   Long simhash64,
                                   String proposedTitle,
                                   String proposedKeywords,
                                   Long excludeDocumentId) {
        Map<Long, DuplicateMatch> byDocId = new LinkedHashMap<>();
        String highestSeverity = "NONE";

        // Layer 1: Exact SHA-256 File Hash
        if (fileSha256 != null && !fileSha256.isBlank()) {
            for (DocumentIngestionReportEntity r : reportRepository.findByFileSha256(fileSha256)) {
                if (Objects.equals(r.getDocumentId(), excludeDocumentId)) continue;
                Optional<Document> docOpt = documentRepository.findById(r.getDocumentId());
                if (docOpt.isEmpty()) continue;
                DuplicateMatch match = buildSafeMatch(docOpt.get(), actorId, isAdmin,
                        "EXACT_FILE_MATCH",
                        "Tệp PDF giống hệt hoàn toàn (trùng mã băm SHA-256) với tài liệu đã tồn tại.");
                byDocId.putIfAbsent(docOpt.get().getId(), match);
                highestSeverity = maxSeverity(highestSeverity, "BLOCKING");
            }
        }

        // Layer 2: Normalized Text Hash (renamed file with identical content)
        if (normalizedTextHash != null && !normalizedTextHash.isBlank()) {
            for (DocumentIngestionReportEntity r : reportRepository.findByNormalizedTextHash(normalizedTextHash)) {
                if (Objects.equals(r.getDocumentId(), excludeDocumentId)) continue;
                if (byDocId.containsKey(r.getDocumentId())) continue;
                Optional<Document> docOpt = documentRepository.findById(r.getDocumentId());
                if (docOpt.isEmpty()) continue;
                DuplicateMatch match = buildSafeMatch(docOpt.get(), actorId, isAdmin,
                        "RENAMED_EXACT_CONTENT",
                        "Nội dung văn bản giống hệt tài liệu đã có (có thể chỉ đổi tên tệp).");
                byDocId.put(docOpt.get().getId(), match);
                highestSeverity = maxSeverity(highestSeverity, "BLOCKING");
            }
        }

        // Layer 3: 64-bit SimHash (Near-Duplicate / New Version)
        if (simhash64 != null) {
            for (DocumentIngestionReportEntity r : reportRepository.findTop200BySimhash64IsNotNullOrderByCreatedAtDesc()) {
                if (r.getSimhash64() == null || Objects.equals(r.getDocumentId(), excludeDocumentId)) continue;
                if (byDocId.containsKey(r.getDocumentId())) continue;
                int dist = hammingDistance(simhash64, r.getSimhash64());
                if (dist <= SIMHASH_NEW_VERSION_HAMMING) {
                    Optional<Document> docOpt = documentRepository.findById(r.getDocumentId());
                    if (docOpt.isEmpty()) continue;
                    boolean nearDup = dist <= SIMHASH_NEAR_DUPLICATE_HAMMING;
                    String matchType = nearDup ? "NEAR_DUPLICATE" : "NEW_VERSION_CANDIDATE";
                    String reason = nearDup
                            ? "Nội dung gần trùng lặp với tài liệu hiện có (SimHash Hamming = " + dist + ")."
                            : "Có thể là phiên bản mới hoặc bản cập nhật của tài liệu hiện có (SimHash Hamming = " + dist + ").";
                    byDocId.put(docOpt.get().getId(), buildSafeMatch(docOpt.get(), actorId, isAdmin, matchType, reason));
                    highestSeverity = maxSeverity(highestSeverity, nearDup ? "WARNING" : "INFO");
                }
            }
        }

        // Layer 4: Metadata similarity (Title + Keywords Jaccard on published/owned documents)
        if (proposedTitle != null && proposedTitle.trim().length() >= 6) {
            Set<String> queryTitleTokens = tokenize(proposedTitle);
            Set<String> queryKwTokens = tokenize(proposedKeywords);
            if (!queryTitleTokens.isEmpty()) {
                List<Document> candidates = documentRepository.findAll();
                for (Document doc : candidates) {
                    if (doc == null || Objects.equals(doc.getId(), excludeDocumentId)) continue;
                    if (byDocId.containsKey(doc.getId())) continue;
                    if (!canUserSeeDocument(doc, actorId, isAdmin)) continue;

                    double titleSim = jaccard(queryTitleTokens, tokenize(doc.getTitle()));
                    double kwSim = queryKwTokens.isEmpty() ? 0.0 : jaccard(queryKwTokens, tokenize(doc.getKeywords()));
                    if (titleSim >= 0.80) {
                        byDocId.put(doc.getId(), buildSafeMatch(doc, actorId, isAdmin,
                                "NEW_VERSION_CANDIDATE",
                                "Tiêu đề rất giống tài liệu hiện có — hãy kiểm tra xem đây có phải bản cập nhật mới không."));
                        highestSeverity = maxSeverity(highestSeverity, "WARNING");
                    } else if (titleSim >= 0.45 && kwSim >= 0.40) {
                        byDocId.put(doc.getId(), buildSafeMatch(doc, actorId, isAdmin,
                                "SAME_TOPIC",
                                "Tài liệu cùng chủ đề học thuật với học liệu đã có trong kho (không phải sao chép)."));
                        highestSeverity = maxSeverity(highestSeverity, "INFO");
                    }
                    if (byDocId.size() >= 5) break;
                }
            }
        }

        List<DuplicateMatch> matches = List.copyOf(byDocId.values());
        boolean hasDup = !matches.isEmpty();
        return new DuplicateReport(hasDup, highestSeverity, fileSha256, normalizedTextHash, simhash64, matches);
    }

    private DuplicateMatch buildSafeMatch(Document doc, long actorId, boolean isAdmin, String matchType, String reason) {
        boolean visible = canUserSeeDocument(doc, actorId, isAdmin);
        if (!visible) {
            // Bảo mật: KHÔNG tiết lộ tên, ID hay link của tài liệu nội bộ chưa công bố thuộc người khác
            return new DuplicateMatch(null, "Một tài liệu khác trên hệ thống (không công khai)",
                    matchType, reason, false, null);
        }
        String url = doc.getStatus() == DocumentStatus.PUBLISHED
                ? "/repository/" + doc.getId()
                : "/documents/" + doc.getId();
        return new DuplicateMatch(doc.getId(), doc.getTitle(), matchType, reason, true, url);
    }

    private boolean canUserSeeDocument(Document doc, long actorId, boolean isAdmin) {
        if (isAdmin) return true;
        if (doc.getStatus() == DocumentStatus.PUBLISHED) return true;
        return doc.getCreatedBy() != null && Objects.equals(doc.getCreatedBy().getId(), actorId);
    }

    private static String maxSeverity(String current, String incoming) {
        int c = severityRank(current);
        int n = severityRank(incoming);
        return n > c ? incoming : current;
    }

    private static int severityRank(String s) {
        return switch (s == null ? "NONE" : s) {
            case "BLOCKING" -> 3;
            case "WARNING" -> 2;
            case "INFO" -> 1;
            default -> 0;
        };
    }

    private static String normalizeForFingerprint(String text) {
        return AssistantQueryRouter.removeDiacritics(text.toLowerCase(Locale.ROOT))
                .replaceAll("[^a-z0-9]+", " ")
                .trim();
    }

    private static Set<String> tokenize(String text) {
        if (text == null || text.isBlank()) return Set.of();
        String norm = normalizeForFingerprint(text);
        if (norm.isEmpty()) return Set.of();
        Set<String> set = new HashSet<>();
        for (String t : norm.split(" ")) {
            if (t.length() >= 3) set.add(t);
        }
        return set;
    }

    private static double jaccard(Set<String> a, Set<String> b) {
        if (a.isEmpty() || b.isEmpty()) return 0.0;
        int inter = 0;
        for (String x : a) {
            if (b.contains(x)) inter++;
        }
        int union = a.size() + b.size() - inter;
        return union == 0 ? 0.0 : (double) inter / union;
    }

    private static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception ex) {
            return null;
        }
    }

    private static long fnv1a64(String s) {
        long hash = 0xcbf29ce484222325L;
        for (int i = 0; i < s.length(); i++) {
            hash ^= s.charAt(i);
            hash *= 0x100000001b3L;
        }
        return hash;
    }
}
