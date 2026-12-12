package com.hieu.edurepo.assistant.knowledge;

import com.hieu.edurepo.assistant.knowledge.KnowledgeModels.*;
import com.hieu.edurepo.assistant.memory.agent.MemoryAgentService;
import com.hieu.edurepo.assistant.security.agent.SecurityDecision.AgentIdentity;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;

/**
 * Automatic Knowledge Verification &amp; Lifecycle Engine (§14, §15, §18).
 *
 * <p>Strictly enforces that a Knowledge Gap is NEVER closed ({@code RESOLVED}) merely because
 * an Admin uploaded a file. Resolution requires ALL 6 conditions:
 * (1) Document is PUBLISHED, (2) Document is READY/indexed, (3) Chunks &amp; embeddings are valid,
 * (4) Verification retrieval queries succeed, (5) Coverage improved sufficiently, and
 * (6) Reflection Agent confirmed evidence quality. Supports {@code REOPENED} if a source
 * document is later unpublished or removed.</p>
 */
@Service
public class KnowledgeGapVerificationService {

    public record VerificationInput(
            KnowledgeGapRecord gap,
            Long documentId,
            boolean documentPublished,
            boolean documentIndexedReady,
            boolean chunksAndEmbeddingsValid,
            double coverageAfter,
            int verificationQueriesTested,
            int verificationQueriesPassed,
            boolean reflectionConfirmed
    ) {}

    private final MemoryAgentService memoryAgent;

    @Autowired
    public KnowledgeGapVerificationService(@Autowired(required = false) MemoryAgentService memoryAgent) {
        this.memoryAgent = memoryAgent;
    }

    public KnowledgeVerificationResult verifyAfterDocumentUpdate(VerificationInput in) {
        String now = Instant.now().toString();
        String verId = "ver_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        KnowledgeGapRecord gap = in.gap();

        // Gate 1: Unpublished / unapproved documents NEVER count toward public coverage or resolution (§14, §15)
        if (!in.documentPublished()) {
            return new KnowledgeVerificationResult(
                    verId, gap.gapId(), gap.topicId(), in.documentId(),
                    false, in.documentIndexedReady(), in.chunksAndEmbeddingsValid(),
                    gap.coverageScore(), gap.coverageScore(), 0, 0, false,
                    GapLifecycleStatus.WAITING_FOR_DOCUMENTS, "NOT_PUBLISHED",
                    "Tài liệu chưa được phê duyệt/công bố (PUBLISHED) — không đóng Knowledge Gap.", now);
        }

        // Gate 2: Must be indexed with valid chunks & embeddings (§14, §15)
        if (!in.documentIndexedReady() || !in.chunksAndEmbeddingsValid()) {
            return new KnowledgeVerificationResult(
                    verId, gap.gapId(), gap.topicId(), in.documentId(),
                    true, in.documentIndexedReady(), in.chunksAndEmbeddingsValid(),
                    gap.coverageScore(), gap.coverageScore(), 0, 0, false,
                    GapLifecycleStatus.VERIFYING, "INDEX_OR_EMBEDDING_PENDING",
                    "Tài liệu đã công bố nhưng chưa lập chỉ mục hoàn tất hoặc thiếu chunk/embedding hợp lệ — chờ hoàn tất trước khi kiểm chứng.", now);
        }

        // Gate 3: Verification queries & Reflection Agent confirmation (§14, §15)
        boolean allQueriesPassed = in.verificationQueriesTested() > 0
                && in.verificationQueriesPassed() >= in.verificationQueriesTested();
        boolean partialPassed = in.verificationQueriesTested() > 0 && in.verificationQueriesPassed() > 0;

        GapLifecycleStatus newStatus;
        String verdict;
        String note;
        if (allQueriesPassed && in.reflectionConfirmed() && in.coverageAfter() >= 70.0) {
            newStatus = GapLifecycleStatus.RESOLVED;
            verdict = "RESOLVED_VERIFIED";
            note = String.format("Đóng khoảng trống thành công: độ bao phủ %.1f → %.1f, truy vấn kiểm chứng %d/%d đạt và Reflection Agent đã xác nhận.",
                    gap.coverageScore(), in.coverageAfter(), in.verificationQueriesPassed(), in.verificationQueriesTested());
            persistVerifiedResolutionToMemory(gap, in);
        } else if (partialPassed && in.coverageAfter() > gap.coverageScore()) {
            newStatus = GapLifecycleStatus.PARTIALLY_RESOLVED;
            verdict = "PARTIALLY_RESOLVED";
            note = String.format("Cải thiện một phần (%.1f → %.1f, đạt %d/%d truy vấn kiểm chứng) — cần bổ sung thêm nội dung hoặc xác nhận Reflection.",
                    gap.coverageScore(), in.coverageAfter(), in.verificationQueriesPassed(), in.verificationQueriesTested());
        } else {
            newStatus = GapLifecycleStatus.VERIFYING;
            verdict = "VERIFICATION_FAILED";
            note = "Tài liệu mới chưa đáp ứng đủ truy vấn kiểm chứng hoặc Reflection Agent chưa xác nhận chất lượng bằng chứng.";
        }

        return new KnowledgeVerificationResult(
                verId, gap.gapId(), gap.topicId(), in.documentId(),
                true, true, true,
                gap.coverageScore(), in.coverageAfter(),
                in.verificationQueriesTested(), in.verificationQueriesPassed(),
                in.reflectionConfirmed(), newStatus, verdict, note, now);
    }

    /** Reopens a previously RESOLVED Knowledge Gap when supporting document is removed/unpublished or quality degrades (§14). */
    public KnowledgeGapRecord reopenGap(KnowledgeGapRecord gap, String reason) {
        String now = Instant.now().toString();
        return new KnowledgeGapRecord(
                gap.gapId(), gap.topicId(), gap.topicName(), gap.domainName(),
                gap.gapType(), GapLifecycleStatus.REOPENED, gap.severity(),
                gap.priorityTier(), gap.priorityScore(), gap.demandScore(),
                Math.max(0.0, gap.coverageScore() - 35.0), gap.confidenceScore(),
                gap.questionCount(), gap.uniqueUserCount(), Math.max(0, gap.relatedDocumentCount() - 1),
                gap.relatedKeywords(), gap.evidenceReference(),
                "Mở lại khoảng trống kiến thức: " + (reason == null ? "Tài liệu nguồn bị gỡ hoặc suy giảm chất lượng." : reason),
                gap.routedToMaintenance(), gap.createdAtUtc(), now, now, null);
    }

    private void persistVerifiedResolutionToMemory(KnowledgeGapRecord gap, VerificationInput in) {
        if (memoryAgent == null) return;
        try {
            memoryAgent.recordEpisodicEvent(
                    AgentIdentity.NIGHT_AGENT,
                    "KNOWLEDGE_GAP_RESOLVED",
                    "Chủ đề " + gap.topicName() + " thiếu kiến thức (" + gap.gapType().name() + ")",
                    List.of("knowledge_coverage", "rag_verification", "reflection_agent"),
                    "Bổ sung tài liệu #" + in.documentId() + " (PUBLISHED + Indexed) nâng độ bao phủ "
                            + gap.coverageScore() + " → " + in.coverageAfter(),
                    "RESOLVED",
                    true,
                    "edurepo-qwen35:2b",
                    (int) Math.round(gap.coverageScore()),
                    (int) Math.round(in.coverageAfter()),
                    true
            );
        } catch (Exception ignored) {}
    }
}
