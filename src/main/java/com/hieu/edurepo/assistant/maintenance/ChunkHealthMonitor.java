package com.hieu.edurepo.assistant.maintenance;

import com.hieu.edurepo.assistant.maintenance.MaintenanceModels.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;

/**
 * Chunk Health Monitor (§6, Weight 10).
 *
 * <p>Audits chunk integrity and quality across the repository without altering active chunking strategies:
 * detects empty chunks, garbage-only chunks, Unicode replacement/mojibake defects, abnormal duplicates,
 * too-short/too-long chunks, orphan chunks, missing/invalid page numbers, outdated version references,
 * and Parent-Child chunk desynchronization. Recommends re-chunking ONLY when concrete defects exist.</p>
 */
@Service
public class ChunkHealthMonitor {

    public static final int MIN_CHUNK_CHARS = 25;
    public static final int MAX_CHUNK_CHARS = 4500;

    public record ChunkSample(
            String chunkId,
            Long documentId,
            boolean documentExists,
            Integer pageNumber,
            Integer totalDocumentPages,
            String content,
            String contentHash,
            String parentChunkId,
            boolean parentExists,
            Integer chunkDocVersion,
            Integer latestDocVersion
    ) {}

    private final JdbcTemplate jdbcTemplate;
    private final MaintenancePolicy policy;

    @Autowired
    public ChunkHealthMonitor(
            @Autowired(required = false) JdbcTemplate jdbcTemplate,
            MaintenancePolicy policy
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.policy = policy;
    }

    /** Paginated/bounded read-only inspection against live DB (never loads entire corpus into RAM, §25). */
    public ComponentHealthResult inspect() {
        String now = Instant.now().toString();
        double weight = policy.weightOf(HealthComponent.CHUNK_HEALTH);
        if (jdbcTemplate == null) {
            return new ComponentHealthResult(HealthComponent.CHUNK_HEALTH, false, -1.0, weight, 0.0,
                    false, null, "UNAVAILABLE", Map.of("reason", "JdbcTemplate unavailable"), List.of(), now);
        }
        try {
            Long totalChunks = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM ai_document_chunks", Long.class);
            long total = totalChunks == null ? 0L : totalChunks;
            List<ChunkSample> sample = jdbcTemplate.query(
                    "SELECT c.id, i.document_id, c.page_number, c.content, c.text_hash, i.version_number "
                            + "FROM ai_document_chunks c LEFT JOIN ai_document_indexes i ON c.index_id = i.id "
                            + "ORDER BY c.id DESC LIMIT 200",
                    (rs, rowNum) -> new ChunkSample(
                            rs.getString("id"),
                            rs.getObject("document_id") != null ? rs.getLong("document_id") : null,
                            rs.getObject("document_id") != null,
                            rs.getObject("page_number") != null ? rs.getInt("page_number") : null,
                            null,
                            rs.getString("content"),
                            rs.getString("text_hash"),
                            null, true,
                            rs.getObject("version_number") != null ? rs.getInt("version_number") : null,
                            rs.getObject("version_number") != null ? rs.getInt("version_number") : null
                    ));
            ComponentHealthResult res = evaluateChunks(sample);
            Map<String, Object> mergedMetrics = new LinkedHashMap<>(res.metrics());
            mergedMetrics.put("totalChunksInDb", total);
            return new ComponentHealthResult(res.component(), res.measured(), res.scorePercent(), res.weight(),
                    res.weightedContribution(), res.criticalCondition(), res.criticalReason(),
                    res.statusLabel(), mergedMetrics, res.findings(), res.checkedAtUtc());
        } catch (Exception ex) {
            return new ComponentHealthResult(HealthComponent.CHUNK_HEALTH, false, -1.0, weight, 0.0,
                    false, null, "ERROR", Map.of("error", String.valueOf(ex.getMessage())), List.of(), now);
        }
    }

    public ComponentHealthResult evaluateChunks(List<ChunkSample> chunks) {
        String now = Instant.now().toString();
        double weight = policy.weightOf(HealthComponent.CHUNK_HEALTH);
        List<MaintenanceFinding> findings = new ArrayList<>();
        int total = chunks == null ? 0 : chunks.size();

        int emptyCount = 0;
        int garbageCount = 0;
        int unicodeBrokenCount = 0;
        int duplicateCount = 0;
        int abnormalLengthCount = 0;
        int orphanCount = 0;
        int missingOrInvalidPageCount = 0;
        int versionMismatchCount = 0;
        int parentChildDesyncCount = 0;

        Map<String, Integer> seenContentByDoc = new HashMap<>();
        Set<Long> docsNeedingRechunk = new LinkedHashSet<>();

        if (chunks != null) {
            for (ChunkSample c : chunks) {
                String txt = c.content() == null ? "" : c.content().strip();
                boolean defective = false;

                if (txt.isEmpty()) {
                    emptyCount++;
                    defective = true;
                } else {
                    if (txt.contains("\uFFFD")) {
                        unicodeBrokenCount++;
                        defective = true;
                    }
                    if (isMostlyGarbage(txt)) {
                        garbageCount++;
                        defective = true;
                    }
                    if (txt.length() < MIN_CHUNK_CHARS || txt.length() > MAX_CHUNK_CHARS) {
                        abnormalLengthCount++;
                    }
                    String dedupKey = (c.documentId() == null ? "0" : c.documentId()) + "|"
                            + (c.contentHash() != null && !c.contentHash().isBlank() ? c.contentHash() : Integer.toHexString(txt.hashCode()));
                    if (seenContentByDoc.merge(dedupKey, 1, Integer::sum) > 1) {
                        duplicateCount++;
                    }
                }

                if (!c.documentExists() || c.documentId() == null) {
                    orphanCount++;
                    defective = true;
                }
                if (c.pageNumber() == null || c.pageNumber() <= 0
                        || (c.totalDocumentPages() != null && c.totalDocumentPages() > 0 && c.pageNumber() > c.totalDocumentPages())) {
                    missingOrInvalidPageCount++;
                }
                if (c.chunkDocVersion() != null && c.latestDocVersion() != null
                        && !c.chunkDocVersion().equals(c.latestDocVersion())) {
                    versionMismatchCount++;
                    defective = true;
                }
                if (c.parentChunkId() != null && !c.parentChunkId().isBlank() && !c.parentExists()) {
                    parentChildDesyncCount++;
                    defective = true;
                }
                if (defective && c.documentId() != null) {
                    docsNeedingRechunk.add(c.documentId());
                }
            }
        }

        if (emptyCount > 0) {
            findings.add(finding(FindingSeverity.ERROR, "EMPTY_CHUNKS", "chunks:empty",
                    "Phát hiện " + emptyCount + " chunk rỗng không có nội dung.",
                    "Đề xuất tạo lại chunk cho các tài liệu bị lỗi sau khi Admin phê duyệt.", false, now));
        }
        if (garbageCount > 0 || unicodeBrokenCount > 0) {
            findings.add(finding(FindingSeverity.ERROR, "GARBAGE_OR_UNICODE_CHUNKS", "chunks:encoding",
                    "Phát hiện " + garbageCount + " chunk ký tự rác và " + unicodeBrokenCount + " chunk lỗi mã hóa Unicode (U+FFFD).",
                    "Kiểm tra font/encoding PDF nguồn và cân nhắc Force OCR cho tài liệu lỗi.", false, now));
        }
        if (duplicateCount > 0) {
            findings.add(finding(FindingSeverity.WARNING, "DUPLICATE_CHUNKS", "chunks:dup",
                    "Phát hiện " + duplicateCount + " chunk trùng lặp bất thường trong cùng tài liệu.",
                    "Kiểm tra trùng lặp chỉ mục trước khi tối ưu hóa.", false, now));
        }
        if (orphanCount > 0) {
            findings.add(finding(FindingSeverity.ERROR, "ORPHAN_CHUNKS", "chunks:orphan",
                    "Phát hiện " + orphanCount + " chunk mất liên kết với tài liệu gốc.",
                    "Đánh dấu chunk mồ côi để dọn dẹp có phê duyệt.", false, now));
        }
        if (missingOrInvalidPageCount > 0) {
            findings.add(finding(FindingSeverity.WARNING, "INVALID_CHUNK_PAGE", "chunks:page",
                    "Phát hiện " + missingOrInvalidPageCount + " chunk thiếu hoặc sai metadata số trang PDF.",
                    "Kiểm tra bộ trích xuất trang cho các tài liệu liên quan.", false, now));
        }
        if (parentChildDesyncCount > 0) {
            findings.add(finding(FindingSeverity.ERROR, "PARENT_CHILD_DESYNC", "chunks:hierarchy",
                    "Phát hiện " + parentChildDesyncCount + " child chunk mất liên kết với parent chunk tương ứng.",
                    "Đề xuất đồng bộ lại cấu trúc Parent-Child cho tài liệu bị ảnh hưởng.", false, now));
        }
        if (versionMismatchCount > 0) {
            findings.add(finding(FindingSeverity.WARNING, "CHUNK_VERSION_STALE", "chunks:version",
                    "Phát hiện " + versionMismatchCount + " chunk tham chiếu đến phiên bản tài liệu cũ.",
                    "Đề xuất cập nhật lại chỉ mục theo phiên bản tài liệu mới nhất.", false, now));
        }

        double score = 100.0;
        score -= Math.min(25.0, emptyCount * 6.0);
        score -= Math.min(20.0, (garbageCount + unicodeBrokenCount) * 6.0);
        score -= Math.min(20.0, orphanCount * 8.0);
        score -= Math.min(15.0, parentChildDesyncCount * 6.0);
        score -= Math.min(10.0, duplicateCount * 3.0);
        score -= Math.min(10.0, missingOrInvalidPageCount * 2.5);
        score -= Math.min(10.0, versionMismatchCount * 3.0);
        score -= Math.min(5.0, abnormalLengthCount * 1.0);
        score = Math.max(0.0, Math.min(100.0, Math.round(score * 10.0) / 10.0));

        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("chunksChecked", total);
        metrics.put("emptyChunks", emptyCount);
        metrics.put("garbageChunks", garbageCount);
        metrics.put("unicodeBrokenChunks", unicodeBrokenCount);
        metrics.put("duplicateChunks", duplicateCount);
        metrics.put("abnormalLengthChunks", abnormalLengthCount);
        metrics.put("orphanChunks", orphanCount);
        metrics.put("missingOrInvalidPageChunks", missingOrInvalidPageCount);
        metrics.put("versionMismatchChunks", versionMismatchCount);
        metrics.put("parentChildDesyncChunks", parentChildDesyncCount);
        metrics.put("recommendedRechunkDocIds", List.copyOf(docsNeedingRechunk));

        return new ComponentHealthResult(
                HealthComponent.CHUNK_HEALTH, true, score, weight,
                Math.round((score * weight / 100.0) * 100.0) / 100.0,
                orphanCount > 0 && total > 0 && orphanCount == total,
                (orphanCount > 0 && orphanCount == total) ? "Toàn bộ mẫu chunk đều mất liên kết tài liệu gốc." : null,
                score >= 85 ? "HEALTHY" : (score >= 70 ? "WARNING" : "DEGRADED"),
                metrics, findings, now);
    }

    private static boolean isMostlyGarbage(String txt) {
        int alnum = 0;
        for (int i = 0; i < txt.length(); i++) {
            if (Character.isLetterOrDigit(txt.charAt(i))) alnum++;
        }
        return txt.length() >= 8 && ((double) alnum / txt.length()) < 0.25;
    }

    private static MaintenanceFinding finding(FindingSeverity sev, String cat, String ref, String sum, String rec, boolean safeFix, String now) {
        return new MaintenanceFinding("f_chk_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10),
                HealthComponent.CHUNK_HEALTH, sev, cat, ref, sum, rec, safeFix, now);
    }
}
