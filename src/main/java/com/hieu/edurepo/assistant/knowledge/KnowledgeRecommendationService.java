package com.hieu.edurepo.assistant.knowledge;

import com.hieu.edurepo.assistant.knowledge.KnowledgeModels.*;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;

/**
 * Knowledge Recommendation Engine (§11).
 *
 * <p>Produces structured, explainable supplementation plans for confirmed Knowledge Gaps.
 * Strictly NEVER fabricates book titles, authors, DOIs, or URLs, NEVER auto-downloads or
 * auto-publishes copyrighted/external materials, and NEVER triggers Internet search unless
 * explicitly authorized by an Admin.</p>
 */
@Service
public class KnowledgeRecommendationService {

    public KnowledgeRecommendation generateRecommendation(
            KnowledgeGapRecord gap,
            SkillLevel requestedLevel,
            String requestedLanguage
    ) {
        SkillLevel level = requestedLevel == null ? SkillLevel.GENERAL : requestedLevel;
        String lang = (requestedLanguage == null || requestedLanguage.isBlank()) ? "vi" : requestedLanguage.toLowerCase(Locale.ROOT);
        RecommendationAction action = selectAction(gap.gapType(), level);

        String rationale = buildRationale(gap);
        String currentDocs = gap.relatedDocumentCount() == 0
                ? "Hiện chưa có tài liệu PUBLISHED nào phủ trực tiếp chủ đề " + gap.topicName() + "."
                : "Hiện có " + gap.relatedDocumentCount() + " tài liệu PUBLISHED liên quan (độ bao phủ " + gap.coverageScore() + "/100).";
        String missingOutline = buildMissingOutline(gap, level, lang);
        String expectedImpact = "Dự kiến nâng độ bao phủ chủ đề " + gap.topicName()
                + " và đáp ứng nhu cầu của " + Math.max(1, gap.uniqueUserCount()) + " người dùng (" + gap.questionCount() + " câu hỏi).";
        String verificationPlan = "Sau khi Admin kiểm duyệt, công bố (PUBLISHED) và lập chỉ mục xong, chạy lại tập truy vấn kiểm chứng RAG + xác nhận bởi Reflection Agent trước khi chuyển sang RESOLVED.";

        return new KnowledgeRecommendation(
                "rec_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12),
                gap.gapId(),
                gap.topicId(),
                gap.topicName(),
                gap.domainName(),
                action,
                level,
                lang,
                gap.priorityTier(),
                rationale,
                currentDocs,
                missingOutline,
                expectedImpact,
                verificationPlan,
                "RECOMMENDED",
                Instant.now().toString()
        );
    }

    private static RecommendationAction selectAction(KnowledgeGapType type, SkillLevel level) {
        return switch (type) {
            case MISSING_KNOWLEDGE -> RecommendationAction.ADD_TEXTBOOK;
            case INSUFFICIENT_KNOWLEDGE -> RecommendationAction.ADD_PDF_DOCUMENT;
            case OUTDATED_KNOWLEDGE -> RecommendationAction.ADD_UPDATED_EDITION;
            case LOW_QUALITY_KNOWLEDGE -> RecommendationAction.IMPROVE_METADATA;
            case RETRIEVAL_GAP -> RecommendationAction.CHECK_OR_IMPROVE_INDEXING;
            case LANGUAGE_GAP -> RecommendationAction.ADD_BILINGUAL_MATERIAL;
            case SKILL_LEVEL_GAP -> level == SkillLevel.ADVANCED
                    ? RecommendationAction.ADD_ADVANCED_MATERIAL
                    : RecommendationAction.ADD_BEGINNER_MATERIAL;
            case PRACTICAL_EXAMPLE_GAP -> RecommendationAction.ADD_PRACTICAL_GUIDE;
            case KNOWLEDGE_CONFLICT -> RecommendationAction.ADD_PDF_DOCUMENT;
            case LEARNING_PATH_GAP -> RecommendationAction.ADD_TEXTBOOK;
        };
    }

    private static String buildRationale(KnowledgeGapRecord gap) {
        return switch (gap.gapType()) {
            case MISSING_KNOWLEDGE -> "Kho học liệu chưa có tài liệu PUBLISHED đáp ứng chủ đề " + gap.topicName() + ".";
            case INSUFFICIENT_KNOWLEDGE -> "Tài liệu hiện có chưa đủ chiều sâu để trả lời trọn vẹn câu hỏi về " + gap.topicName() + ".";
            case OUTDATED_KNOWLEDGE -> "Tài liệu hiện có cũ hơn phiên bản/kiến thức người dùng đang cần hỏi (đã đối chiếu thông tin phiên bản).";
            case LOW_QUALITY_KNOWLEDGE -> "Nội dung hoặc metadata hiện có thiếu rõ ràng, làm suy giảm chất lượng bằng chứng truy xuất.";
            case RETRIEVAL_GAP -> "Tài liệu đã tồn tại trong kho nhưng gặp sự cố lập chỉ mục/embedding/truy xuất — cần kiểm tra kỹ thuật qua Maintenance Agent trước khi mua/nhập thêm tài liệu.";
            case LANGUAGE_GAP -> "Kho chưa có học liệu bằng đúng ngôn ngữ người học yêu cầu cho chủ đề " + gap.topicName() + ".";
            case SKILL_LEVEL_GAP -> "Kho thiếu học liệu phân cấp trình độ phù hợp cho chủ đề " + gap.topicName() + ".";
            case PRACTICAL_EXAMPLE_GAP -> "Kho đã có lý thuyết nhưng thiếu bài tập, ví dụ thực hành hoặc mã nguồn minh họa cho " + gap.topicName() + ".";
            case KNOWLEDGE_CONFLICT -> "Các tài liệu hiện có tồn tại thông tin mâu thuẫn cần nguồn chuẩn xác minh từ giảng viên/Admin.";
            case LEARNING_PATH_GAP -> "Chuỗi lộ trình học tập bị đứt đoạn do thiếu kiến thức nền tảng/tiên quyết liên quan đến " + gap.topicName() + ".";
        };
    }

    private static String buildMissingOutline(KnowledgeGapRecord gap, SkillLevel level, String lang) {
        return switch (gap.gapType()) {
            case PRACTICAL_EXAMPLE_GAP -> "Cần bổ sung bài tập thực hành có lời giải, ví dụ triển khai từng bước và mã nguồn mẫu cho " + gap.topicName() + " (không bịa tên sách/URL).";
            case RETRIEVAL_GAP -> "Kiểm tra trạng thái lập chỉ mục, chunk và embedding của tài liệu hiện có trên Maintenance Agent.";
            case LANGUAGE_GAP -> "Bổ sung tài liệu chủ đề " + gap.topicName() + " bằng ngôn ngữ [" + lang + "].";
            case SKILL_LEVEL_GAP -> "Bổ sung học liệu chủ đề " + gap.topicName() + " thiết kế riêng cho trình độ " + level.name() + ".";
            default -> "Cần bổ sung học liệu chuẩn học thuật (PDF/giáo trình đã kiểm duyệt) bao phủ các khái niệm cốt lõi và từ khóa: "
                    + String.join(", ", gap.relatedKeywords()) + ".";
        };
    }
}
