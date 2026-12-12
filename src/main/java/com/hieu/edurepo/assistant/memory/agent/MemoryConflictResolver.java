package com.hieu.edurepo.assistant.memory.agent;

import com.hieu.edurepo.assistant.memory.agent.MemoryAgentModels.*;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.repository.DocumentRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Memory Conflict Resolution Engine (§8).
 *
 * <p>Resolves contradictions by comparing verification status, reliability score, timestamp,
 * and live MySQL ground truth (e.g., stale catalog count "322 tài liệu" vs live 350 PUBLISHED docs).</p>
 */
@Service
public class MemoryConflictResolver {

    private static final Pattern DOC_COUNT_PATTERN = Pattern.compile(
            "(?i)(?:kho\\s+(?:hiện\\s+)?có|tổng\\s+số|có\\s+tất\\s+cả)\\s*(\\d{1,7})\\s*(?:tài\\s*liệu|học\\s*liệu)");

    private final DocumentRepository documentRepository;

    @Autowired
    public MemoryConflictResolver(@Autowired(required = false) DocumentRepository documentRepository) {
        this.documentRepository = documentRepository;
    }

    public record ResolutionOutcome(
            MemoryRecord winner,
            MemoryRecord superseded,
            ConflictRecord conflictRecord,
            boolean liveMysqlCorrected,
            String correctedStatement
    ) {}

    /**
     * Checks a memory record claiming a published document count against live MySQL (§8).
     * If outdated (e.g. memory says 322, live MySQL has 350), flags the stale record and returns the live value.
     */
    public Optional<ResolutionOutcome> reconcileAgainstLiveMysql(MemoryRecord record) {
        if (record == null || record.content() == null || documentRepository == null) {
            return Optional.empty();
        }
        Matcher m = DOC_COUNT_PATTERN.matcher(record.content());
        if (!m.find()) return Optional.empty();
        long claimed = Long.parseLong(m.group(1));
        long livePublished = documentRepository.countByStatus(DocumentStatus.PUBLISHED);
        if (livePublished <= 0 || claimed == livePublished) {
            return Optional.empty();
        }
        String now = Instant.now().toString();
        MemoryRecord staleOld = new MemoryRecord(
                record.memoryId(), record.memoryType(), record.ownerId(), record.sessionId(),
                record.agentId(), record.visibilityScope(), record.sourceReference(), record.contentHash(),
                record.topic(), record.content(), record.importanceScore(), Math.max(0.1, record.reliabilityScore() - 0.4),
                record.usageCount(), record.successCount(), LifecycleStatus.STALE, "OUTDATED_BY_MYSQL",
                record.embeddingVersion(), record.embeddingVector(), record.modelVersion(),
                record.createdAtUtc(), now, record.lastAccessedAtUtc(), record.expirationAtUtc(), record.versionNumber() + 1);
        String corrected = "Theo dữ liệu MySQL hiện hành, kho EduRepo hiện có " + livePublished + " tài liệu đã công bố (PUBLISHED).";
        ConflictRecord conflict = new ConflictRecord(
                "conf_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12),
                record.memoryId(), null, "LIVE_MYSQL_COUNT_MISMATCH",
                "Bộ nhớ cũ ghi " + claimed + " tài liệu, nhưng MySQL thực tế có " + livePublished + " tài liệu PUBLISHED — đã đánh dấu STALE và dùng số liệu thật.",
                "MYSQL_LIVE_TRUTH", now);
        return Optional.of(new ResolutionOutcome(null, staleOld, conflict, true, corrected));
    }

    /**
     * Resolves a contradiction between two memories sharing the same topic/scope by prioritizing
     * verified status → reliability score → recency timestamp.
     */
    public ResolutionOutcome resolvePair(MemoryRecord a, MemoryRecord b) {
        boolean aVerified = "VERIFIED".equalsIgnoreCase(a.verificationStatus()) || a.lifecycleStatus() == LifecycleStatus.VERIFIED;
        boolean bVerified = "VERIFIED".equalsIgnoreCase(b.verificationStatus()) || b.lifecycleStatus() == LifecycleStatus.VERIFIED;

        MemoryRecord winner;
        MemoryRecord loser;
        String reason;
        if (aVerified != bVerified) {
            winner = aVerified ? a : b;
            loser = aVerified ? b : a;
            reason = "Ưu tiên bộ nhớ đã được xác minh (VERIFIED).";
        } else if (Math.abs(a.reliabilityScore() - b.reliabilityScore()) >= 0.15) {
            winner = a.reliabilityScore() >= b.reliabilityScore() ? a : b;
            loser = winner == a ? b : a;
            reason = "Ưu tiên nguồn có độ tin cậy cao hơn (" + winner.reliabilityScore() + " vs " + loser.reliabilityScore() + ").";
        } else {
            winner = compareIso(a.updatedAtUtc(), b.updatedAtUtc()) >= 0 ? a : b;
            loser = winner == a ? b : a;
            reason = "Ưu tiên bản ghi cập nhật mới hơn (" + winner.updatedAtUtc() + ").";
        }

        String now = Instant.now().toString();
        MemoryRecord superseded = new MemoryRecord(
                loser.memoryId(), loser.memoryType(), loser.ownerId(), loser.sessionId(),
                loser.agentId(), loser.visibilityScope(), loser.sourceReference(), loser.contentHash(),
                loser.topic(), loser.content(), loser.importanceScore(), loser.reliabilityScore(),
                loser.usageCount(), loser.successCount(), LifecycleStatus.STALE, "SUPERSEDED",
                loser.embeddingVersion(), loser.embeddingVector(), loser.modelVersion(),
                loser.createdAtUtc(), now, loser.lastAccessedAtUtc(), loser.expirationAtUtc(), loser.versionNumber() + 1);

        ConflictRecord conflict = new ConflictRecord(
                "conf_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12),
                loser.memoryId(), winner.memoryId(), "TOPIC_CONTRADICTION", reason, "CONFLICT_RESOLVER", now);
        return new ResolutionOutcome(winner, superseded, conflict, false, winner.content());
    }

    private static int compareIso(String t1, String t2) {
        if (t1 == null && t2 == null) return 0;
        if (t1 == null) return -1;
        if (t2 == null) return 1;
        return t1.compareTo(t2);
    }
}
