package com.hieu.edurepo.moderation;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * Progressive User Violation & Temporary Feature Restriction Service.
 * - Escalates gradually: 1st/2nd warning -> 3rd: 5 min -> 5th: 30 min -> 7+: 24 hr -> Admin review.
 * - Never auto-permabans accounts.
 * - Deduplicates rapid retries within 3 seconds.
 * - Supports independent COMMENT vs CHATBOT restrictions, auto-expiration, and Admin unlock.
 */
@Service
public class UserViolationService {

    private final UserViolationRepository violationRepository;
    private final UserRestrictionRepository restrictionRepository;
    private final ModerationPolicyService policyService;

    public UserViolationService(
            UserViolationRepository violationRepository,
            UserRestrictionRepository restrictionRepository,
            ModerationPolicyService policyService
    ) {
        this.violationRepository = violationRepository;
        this.restrictionRepository = restrictionRepository;
        this.policyService = policyService;
    }

    public Optional<UserRestrictionEntity> findActiveRestriction(Long userId, String featureScope) {
        if (userId == null || userId <= 0) return Optional.empty();
        List<UserRestrictionEntity> list = restrictionRepository.findActiveForUser(
                userId, featureScope, LocalDateTime.now());
        return list.isEmpty() ? Optional.empty() : Optional.of(list.get(0));
    }

    public long remainingSeconds(UserRestrictionEntity restriction) {
        if (restriction == null || restriction.getRestrictedUntil() == null) return 0L;
        long sec = Duration.between(LocalDateTime.now(), restriction.getRestrictedUntil()).getSeconds();
        return Math.max(0L, sec);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public UserViolationEntity recordViolation(Long userId, String featureScope, int riskScore, String reason) {
        if (userId == null || userId <= 0) return null;
        LocalDateTime now = LocalDateTime.now();
        UserViolationEntity v = violationRepository.findById(userId).orElseGet(() -> new UserViolationEntity(userId));

        // Deduplicate rapid retries within 3 seconds so a single client retry doesn't double-count
        if (v.getLastViolationAt() != null && Duration.between(v.getLastViolationAt(), now).getSeconds() < 3) {
            return v;
        }

        // Decay old risk points by 20 points per 24h of good behavior
        if (v.getLastViolationAt() != null) {
            long daysClean = Math.max(0L, Duration.between(v.getLastViolationAt(), now).toDays());
            if (daysClean > 0) {
                v.setActiveRiskPoints(Math.max(0, v.getActiveRiskPoints() - (int) (daysClean * 20)));
            }
        }

        v.setViolationCount(v.getViolationCount() + 1);
        v.setActiveRiskPoints(Math.min(500, v.getActiveRiskPoints() + Math.max(10, riskScore / 2)));
        v.setLastViolationAt(now);
        UserViolationEntity saved = violationRepository.save(v);

        // Progressive temporary restrictions (never auto-permaban)
        int count = saved.getViolationCount();
        Duration duration = null;
        if (count >= 7) {
            duration = Duration.ofHours(policyService.getInt(ModerationPolicyService.KEY_RESTRICT_LEVEL3_HOURS, 24));
        } else if (count >= 5) {
            duration = Duration.ofMinutes(policyService.getInt(ModerationPolicyService.KEY_RESTRICT_LEVEL2_MIN, 30));
        } else if (count >= 3) {
            duration = Duration.ofMinutes(policyService.getInt(ModerationPolicyService.KEY_RESTRICT_LEVEL1_MIN, 5));
        }

        if (duration != null) {
            UserRestrictionEntity r = new UserRestrictionEntity();
            r.setUserId(userId);
            r.setFeatureScope(featureScope);
            r.setReason(reason);
            r.setRestrictedUntil(now.plus(duration));
            r.setActive(true);
            restrictionRepository.save(r);
        }

        return saved;
    }

    /**
     * Ghi nhận hành vi xúc phạm chatbot; từ lần thứ 3 trở đi tự động tạm khóa chatbot 5 giờ.
     */
    @Transactional
    public int recordChatbotInsult(Long userId, String reason) {
        if (userId == null || userId <= 0) return 1;
        LocalDateTime now = LocalDateTime.now();
        UserViolationEntity v = violationRepository.findById(userId).orElseGet(() -> new UserViolationEntity(userId));
        if (v.getLastViolationAt() != null && Duration.between(v.getLastViolationAt(), now).getSeconds() < 3) {
            return Math.max(1, v.getViolationCount());
        }
        v.setViolationCount(v.getViolationCount() + 1);
        v.setActiveRiskPoints(Math.min(500, v.getActiveRiskPoints() + 25));
        v.setLastViolationAt(now);
        UserViolationEntity saved = violationRepository.save(v);

        int count = saved.getViolationCount();
        if (count >= 3) {
            UserRestrictionEntity r = new UserRestrictionEntity();
            r.setUserId(userId);
            r.setFeatureScope("CHATBOT");
            r.setReason(reason != null ? reason : "CHATBOT_INSULT");
            r.setRestrictedUntil(now.plusHours(5));
            r.setActive(true);
            restrictionRepository.save(r);
        }
        return count;
    }

    public int getViolationCount(Long userId) {
        if (userId == null || userId <= 0) return 1;
        return violationRepository.findById(userId)
                .map(v -> Math.max(1, v.getViolationCount()))
                .orElse(1);
    }

    @Transactional
    public boolean liftRestriction(Long restrictionId, Long adminId) {
        Optional<UserRestrictionEntity> opt = restrictionRepository.findById(restrictionId);
        if (opt.isEmpty()) return false;
        UserRestrictionEntity r = opt.get();
        r.setActive(false);
        r.setLiftedByAdminId(adminId);
        restrictionRepository.save(r);
        return true;
    }

    @Transactional
    public void resetUserViolations(Long userId, Long adminId) {
        violationRepository.findById(userId).ifPresent(v -> {
            v.setViolationCount(0);
            v.setActiveRiskPoints(0);
            violationRepository.save(v);
        });
        for (UserRestrictionEntity r : restrictionRepository.findActiveForUser(userId, "ALL", LocalDateTime.now())) {
            r.setActive(false);
            r.setLiftedByAdminId(adminId);
            restrictionRepository.save(r);
        }
    }
}
