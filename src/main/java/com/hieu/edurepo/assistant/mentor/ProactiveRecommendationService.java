package com.hieu.edurepo.assistant.mentor;

import com.hieu.edurepo.assistant.mentor.MentorDtos.StructuredBlock;
import com.hieu.edurepo.assistant.mentor.MentorDtos.SuggestedAction;
import com.hieu.edurepo.assistant.mentor.entity.LearningRecommendationEntity;
import com.hieu.edurepo.assistant.mentor.entity.LearningRoadmapEntity;
import com.hieu.edurepo.assistant.mentor.entity.UserInterestEntity;
import com.hieu.edurepo.assistant.mentor.repository.LearningRecommendationRepository;
import com.hieu.edurepo.assistant.mentor.repository.LearningRoadmapRepository;
import com.hieu.edurepo.assistant.mentor.repository.UserInterestRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;

/**
 * Context-aware Proactive Recommendation Engine:
 * - Tôn trọng cờ bật/tắt proactive suggestions và long-term memory.
 * - Kiểm soát tần suất (cooldown 10 phút) để không spam ở mọi câu trả lời.
 * - Ghi nhớ đề xuất đã bị từ chối (DISMISSED) và không lặp lại.
 * - Không tự tạo lộ trình khi người dùng chưa đồng ý.
 */
@Service
public class ProactiveRecommendationService {

    private static final int COOLDOWN_MINUTES = 10;
    private static final int MIN_MENTIONS_FOR_ROADMAP_OFFER = 3;

    private final LearningRecommendationRepository recommendationRepository;
    private final UserInterestRepository interestRepository;
    private final LearningRoadmapRepository roadmapRepository;
    private final LearningProfileService profileService;

    public ProactiveRecommendationService(
            LearningRecommendationRepository recommendationRepository,
            UserInterestRepository interestRepository,
            LearningRoadmapRepository roadmapRepository,
            LearningProfileService profileService
    ) {
        this.recommendationRepository = recommendationRepository;
        this.interestRepository = interestRepository;
        this.roadmapRepository = roadmapRepository;
        this.profileService = profileService;
    }

    /**
     * Đánh giá xem có nên đính kèm 1 gợi ý chủ động phù hợp ngữ cảnh sau câu trả lời chính hay không.
     */
    @Transactional
    public Optional<StructuredBlock> evaluateProactiveOffer(long userId, UserInterestEntity latestInterest) {
        if (userId <= 0 || latestInterest == null || !profileService.isProactiveEnabled(userId)) {
            return Optional.empty();
        }
        if (UserInterestEntity.TYPE_DISMISSED.equals(latestInterest.getInterestType())) {
            return Optional.empty();
        }
        // Kiểm tra cooldown tần suất (không gợi ý liên tục trong 10 phút gần nhất)
        List<LearningRecommendationEntity> recent = recommendationRepository
                .findByUserIdAndShownAtAfterOrderByShownAtDesc(userId, LocalDateTime.now().minusMinutes(COOLDOWN_MINUTES));
        if (!recent.isEmpty()) {
            return Optional.empty();
        }

        // Chỉ gợi ý lộ trình khi người dùng đã hỏi lặp lại >= 3 lần về chủ đề này và chưa có lộ trình ACTIVE cho nó
        if (latestInterest.getMentionCount() < MIN_MENTIONS_FOR_ROADMAP_OFFER) {
            return Optional.empty();
        }

        String recKey = "roadmap_offer:" + latestInterest.getTopicKey();
        Optional<LearningRecommendationEntity> prior = recommendationRepository
                .findTopByUserIdAndRecKeyOrderByShownAtDesc(userId, recKey);
        if (prior.isPresent() && (LearningRecommendationEntity.STATUS_DISMISSED.equals(prior.get().getStatus())
                || LearningRecommendationEntity.STATUS_ACCEPTED.equals(prior.get().getStatus()))) {
            return Optional.empty();
        }

        boolean alreadyHasActiveRoadmapForTopic = roadmapRepository.findByUserIdOrderByUpdatedAtDesc(userId).stream()
                .anyMatch(r -> LearningRoadmapEntity.STATUS_ACTIVE.equals(r.getStatus())
                        && r.getTitle() != null
                        && r.getTitle().toLowerCase(Locale.ROOT).contains(latestInterest.getTopicLabel().toLowerCase(Locale.ROOT)));
        if (alreadyHasActiveRoadmapForTopic) {
            return Optional.empty();
        }

        String message = "Qua các câu hỏi gần đây, tôi nhận thấy bạn đang tìm hiểu khá sâu về **"
                + latestInterest.getTopicLabel()
                + "**. Nếu bạn muốn học bài bản hơn, tôi có thể xây dựng lộ trình cá nhân hóa từ nền tảng đến thực hành dự án.";

        LearningRecommendationEntity rec = new LearningRecommendationEntity();
        rec.setUserId(userId);
        rec.setRecKey(recKey);
        rec.setRecType("ROADMAP_OFFER");
        rec.setTopic(latestInterest.getTopicLabel());
        rec.setMessage(message);
        rec.setStatus(LearningRecommendationEntity.STATUS_SHOWN);
        LearningRecommendationEntity saved = recommendationRepository.save(rec);

        List<SuggestedAction> actions = List.of(
                new SuggestedAction("accept_roadmap", "Xây dựng lộ trình " + latestInterest.getTopicLabel(),
                        "SEND_PROMPT", "Hãy xây dựng lộ trình học tập cá nhân hóa về " + latestInterest.getTopicLabel(),
                        Map.of("recommendationId", saved.getId())),
                new SuggestedAction("quiz_first", "Kiểm tra trình độ trước",
                        "SEND_PROMPT", "Hãy tạo bài kiểm tra ngắn đánh giá trình độ của tôi về " + latestInterest.getTopicLabel(),
                        Map.of("recommendationId", saved.getId())),
                new SuggestedAction("dismiss_offer", "Không cần, bỏ qua",
                        "DISMISS_RECOMMENDATION", "",
                        Map.of("recommendationId", saved.getId()))
        );

        return Optional.of(new StructuredBlock(
                "memory_confirmation",
                "Gợi ý học tập chủ động",
                Map.of(
                        "recommendationId", saved.getId(),
                        "interestId", latestInterest.getId(),
                        "topic", latestInterest.getTopicLabel(),
                        "message", message,
                        "actions", actions
                )
        ));
    }

    @Transactional
    public Optional<LearningRecommendationEntity> respond(long userId, long recommendationId, String decision) {
        Optional<LearningRecommendationEntity> opt = recommendationRepository.findByIdAndUserId(recommendationId, userId);
        if (opt.isEmpty()) return Optional.empty();
        LearningRecommendationEntity rec = opt.get();
        String normalized = "ACCEPTED".equalsIgnoreCase(decision)
                ? LearningRecommendationEntity.STATUS_ACCEPTED
                : LearningRecommendationEntity.STATUS_DISMISSED;
        rec.setStatus(normalized);
        rec.setRespondedAt(LocalDateTime.now());
        return Optional.of(recommendationRepository.save(rec));
    }
}
