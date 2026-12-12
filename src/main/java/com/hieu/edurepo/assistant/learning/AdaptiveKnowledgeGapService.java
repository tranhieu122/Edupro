package com.hieu.edurepo.assistant.learning;

import com.hieu.edurepo.assistant.knowledge.KnowledgeAgentService;
import com.hieu.edurepo.assistant.learning.AdaptiveLearningModels.*;
import com.hieu.edurepo.assistant.selfhealing.SelfHealingAgentService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentLinkedDeque;

/**
 * Module 06 – Adaptive Knowledge Gap Detection (EduRepo Agent 8.0 – Phase 08, §8).
 *
 * <p>Classifies all 9 distinct gap situations cleanly, routes genuine technical indexing/retrieval
 * gaps to Phase 07 {@link SelfHealingAgentService}, cooperates with Phase 05 {@link KnowledgeAgentService},
 * produces structured Admin gap reports, and NEVER fabricates knowledge to fill gaps.</p>
 */
@Service
public class AdaptiveKnowledgeGapService {

    public record GapContextInput(
            String topic,
            String category,
            String question,
            boolean userHasAccess,
            boolean inRepositoryDomain,
            boolean matchingPublishedDocExists,
            Long matchingDocumentId,
            boolean documentIndexed,
            boolean indexingFailed,
            int retrievedChunkCount,
            double topEvidenceScore,
            boolean conflictingSourcesDetected,
            boolean modelCapabilityExceeded
    ) {}

    private static final int MAX_ASSESSMENTS = 500;

    private final KnowledgeAgentService knowledgeAgent;
    private final SelfHealingAgentService selfHealingAgent;
    private final Deque<AdaptiveGapAssessment> assessments = new ConcurrentLinkedDeque<>();

    @Autowired
    public AdaptiveKnowledgeGapService(
            @Lazy @Autowired(required = false) KnowledgeAgentService knowledgeAgent,
            @Lazy @Autowired(required = false) SelfHealingAgentService selfHealingAgent
    ) {
        this.knowledgeAgent = knowledgeAgent;
        this.selfHealingAgent = selfHealingAgent;
    }

    /** Classifies the exact §8 KnowledgeGapSituation without ever fabricating answers. */
    public AdaptiveGapAssessment assessGap(GapContextInput ctx) {
        KnowledgeGapSituation situation = classifySituation(ctx);
        boolean routeToReindex = (situation == KnowledgeGapSituation.UNINDEXED_DOCUMENT
                || situation == KnowledgeGapSituation.INDEXING_FAILED_DOCUMENT
                || situation == KnowledgeGapSituation.RETRIEVAL_MISS);

        if (routeToReindex && selfHealingAgent != null) {
            try {
                selfHealingAgent.handleRetrievalGapFromKnowledgeAgent(
                        ctx.topic(), ctx.matchingDocumentId(), false, "adaptive-learning-gap");
            } catch (Exception ignored) {}
        }

        String userSafeMsg = switch (situation) {
            case ACCESS_DENIED -> "Bạn không có quyền truy cập tài liệu chứa nội dung này.";
            case OUT_OF_SCOPE -> "Câu hỏi nằm ngoài phạm vi kho học liệu EduRepo hiện tại.";
            case CONFLICTING_DOCUMENTS -> "Các tài liệu trong kho có thông tin chưa thống nhất về chủ đề này — vui lòng đối chiếu nguồn gốc đã trích dẫn.";
            case MODEL_CAPABILITY_LIMIT -> "Câu hỏi vượt giới hạn suy luận an toàn của mô hình cục bộ hiện tại; vui lòng chia nhỏ câu hỏi hoặc tham khảo tài liệu gốc.";
            case UNINDEXED_DOCUMENT, INDEXING_FAILED_DOCUMENT, RETRIEVAL_MISS ->
                    "Kho học liệu có tài liệu liên quan nhưng chỉ mục truy xuất chưa đầy đủ; hệ thống đã ghi nhận để bảo trì và không tự suy diễn nội dung.";
            case INSUFFICIENT_EVIDENCE ->
                    "Các đoạn tài liệu truy xuất được chưa đủ bằng chứng để trả lời đầy đủ; hệ thống không tự bịa thêm thông tin.";
            case NO_RELEVANT_DOCUMENT ->
                    "Hiện chưa có học liệu công bố phù hợp cho chủ đề này trong kho EduRepo. Hệ thống đã ghi nhận đề xuất bổ sung cho Quản trị viên.";
        };

        String adminRec = switch (situation) {
            case NO_RELEVANT_DOCUMENT -> "Bổ sung giáo trình/tài liệu PUBLISHED cho chủ đề '" + ctx.topic() + "' (danh mục: " + ctx.category() + ").";
            case UNINDEXED_DOCUMENT, INDEXING_FAILED_DOCUMENT -> "Lập chỉ mục lại tài liệu #" + ctx.matchingDocumentId() + " và kiểm tra OCR/embedding.";
            case RETRIEVAL_MISS -> "Kiểm tra chất lượng chunk/embedding và từ khóa của tài liệu #" + ctx.matchingDocumentId() + ".";
            case INSUFFICIENT_EVIDENCE -> "Bổ sung tài liệu chuyên sâu hơn hoặc ví dụ thực hành cho chủ đề '" + ctx.topic() + "'.";
            case CONFLICTING_DOCUMENTS -> "Rà soát và chuẩn hóa nguồn đáng tin cậy hơn cho chủ đề '" + ctx.topic() + "'.";
            case OUT_OF_SCOPE -> "Không cần nhập tài liệu (câu hỏi ngoài phạm vi đào tạo EduRepo).";
            case MODEL_CAPABILITY_LIMIT -> "Xem xét bổ sung ví dụ chuẩn vào Dataset Candidate cho loại câu hỏi phức tạp này.";
            case ACCESS_DENIED -> "Đúng chính sách phân quyền RBAC — không bổ sung tài liệu công khai từ nguồn riêng tư.";
        };

        AdaptiveGapAssessment res = new AdaptiveGapAssessment(
                "agap_" + UUID.randomUUID().toString().substring(0, 10),
                ctx.topic() == null ? "GENERAL" : ctx.topic().strip(),
                ctx.category() == null ? "Chưa phân loại" : ctx.category().strip(),
                situation,
                ctx.matchingDocumentId(),
                routeToReindex,
                false, // NEVER fabricate knowledge!
                userSafeMsg,
                adminRec,
                Instant.now().toString()
        );
        assessments.addFirst(res);
        while (assessments.size() > MAX_ASSESSMENTS) assessments.pollLast();
        return res;
    }

    public KnowledgeGapSituation classifySituation(GapContextInput ctx) {
        if (ctx == null) return KnowledgeGapSituation.NO_RELEVANT_DOCUMENT;
        if (!ctx.userHasAccess()) return KnowledgeGapSituation.ACCESS_DENIED;
        if (!ctx.inRepositoryDomain()) return KnowledgeGapSituation.OUT_OF_SCOPE;
        if (ctx.conflictingSourcesDetected()) return KnowledgeGapSituation.CONFLICTING_DOCUMENTS;
        if (ctx.modelCapabilityExceeded()) return KnowledgeGapSituation.MODEL_CAPABILITY_LIMIT;
        if (ctx.matchingPublishedDocExists()) {
            if (ctx.indexingFailed()) return KnowledgeGapSituation.INDEXING_FAILED_DOCUMENT;
            if (!ctx.documentIndexed()) return KnowledgeGapSituation.UNINDEXED_DOCUMENT;
            if (ctx.retrievedChunkCount() <= 0) return KnowledgeGapSituation.RETRIEVAL_MISS;
            if (ctx.topEvidenceScore() < 0.45) return KnowledgeGapSituation.INSUFFICIENT_EVIDENCE;
        }
        if (ctx.retrievedChunkCount() > 0 && ctx.topEvidenceScore() < 0.45) {
            return KnowledgeGapSituation.INSUFFICIENT_EVIDENCE;
        }
        return KnowledgeGapSituation.NO_RELEVANT_DOCUMENT;
    }

    /** Builds the §8 Admin Knowledge Gap Report reusing Phase 05 KnowledgeAgent metrics when available. */
    public Map<String, Object> buildAdminGapReport() {
        Map<String, Integer> bySituation = new LinkedHashMap<>();
        Map<String, Integer> byTopic = new LinkedHashMap<>();
        Map<String, Integer> byCategory = new LinkedHashMap<>();
        Set<Long> docsNeedingReindex = new LinkedHashSet<>();

        for (AdaptiveGapAssessment a : assessments) {
            bySituation.merge(a.situation().name(), 1, Integer::sum);
            if (a.situation() != KnowledgeGapSituation.ACCESS_DENIED && a.situation() != KnowledgeGapSituation.OUT_OF_SCOPE) {
                byTopic.merge(a.topic(), 1, Integer::sum);
                byCategory.merge(a.category(), 1, Integer::sum);
            }
            if (a.routedToReindex() && a.documentId() != null) {
                docsNeedingReindex.add(a.documentId());
            }
        }

        List<String> frequentUnansweredTopics = byTopic.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                .limit(10)
                .map(e -> e.getKey() + " (" + e.getValue() + ")")
                .toList();

        Map<String, Object> report = new LinkedHashMap<>();
        report.put("totalAssessments", assessments.size());
        report.put("bySituation", bySituation);
        report.put("frequentUnansweredTopics", frequentUnansweredTopics);
        report.put("underCoveredCategories", byCategory);
        report.put("documentsNeedingReindex", List.copyOf(docsNeedingReindex));
        report.put("recentRecommendations", assessments.stream().limit(10).map(AdaptiveGapAssessment::adminRecommendationVi).toList());
        if (knowledgeAgent != null) {
            try {
                report.put("phase05KnowledgeOverview", knowledgeAgent.getAdminOverview(null, null, null));
            } catch (Exception ignored) {}
        }
        return report;
    }

    public List<AdaptiveGapAssessment> listRecent(int limit) {
        return assessments.stream().limit(Math.max(1, limit)).toList();
    }
}
