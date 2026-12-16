package com.hieu.edurepo.moderation;

import com.hieu.edurepo.repository.DocumentReviewRepository;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Real-data analytics service for the Admin "Kiểm duyệt nội dung" dashboard (/admin/moderation).
 * Computes all 7 KPIs and 5 charts directly from MySQL — zero fake data.
 */
@Service
public class AdminModerationAnalyticsService {

    private final ModerationEventRepository eventRepository;
    private final UserRestrictionRepository restrictionRepository;
    private final ModerationPolicyService policyService;
    private final DocumentReviewRepository reviewRepository;

    public AdminModerationAnalyticsService(
            ModerationEventRepository eventRepository,
            UserRestrictionRepository restrictionRepository,
            ModerationPolicyService policyService,
            DocumentReviewRepository reviewRepository
    ) {
        this.eventRepository = eventRepository;
        this.restrictionRepository = restrictionRepository;
        this.policyService = policyService;
        this.reviewRepository = reviewRepository;
    }

    public Map<String, Object> buildAnalytics(String period) {
        String normPeriod = period == null ? "WEEK" : period.trim().toUpperCase(Locale.ROOT);
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime from = switch (normPeriod) {
            case "DAY" -> now.minusDays(1);
            case "MONTH" -> now.minusDays(30);
            case "YEAR" -> now.minusDays(365);
            default -> { normPeriod = "WEEK"; yield now.minusDays(7); }
        };

        List<ModerationEventEntity> events = eventRepository.findByPeriod(from, now);
        DateTimeFormatter fmt = switch (normPeriod) {
            case "DAY" -> DateTimeFormatter.ofPattern("HH:00");
            case "YEAR" -> DateTimeFormatter.ofPattern("MM/yyyy");
            default -> DateTimeFormatter.ofPattern("dd/MM");
        };

        long totalChecked = events.size();
        long blockedComments = 0;
        long blockedChatbot = 0;
        long preventedSpam = 0;
        long adminRestored = eventRepository.countByRestoredByAdminTrue();
        long activeRestrictedUsers = restrictionRepository.countActiveRestrictedUsers(now);
        long pendingReviewComments = reviewRepository.countByModerationStatus("PENDING_REVIEW");

        Map<String, long[]> timeline = new LinkedHashMap<>(); // [0]=violations, [1]=spam
        Map<String, Long> byViolationType = new LinkedHashMap<>();
        long[] hourlyViolations = new long[24];

        for (ModerationEventEntity ev : events) {
            boolean isViolation = !ContentModerationService.DECISION_ALLOW.equals(ev.getDecision());
            LocalDateTime createdAt = ev.getCreatedAt();
            long[] slot = null;
            if (createdAt != null) {
                String bucket = createdAt.format(fmt);
                slot = timeline.computeIfAbsent(bucket, k -> new long[2]);
            }
            if (isViolation) {
                if (slot != null) {
                    slot[0]++;
                }
                if (createdAt != null) {
                    hourlyViolations[createdAt.getHour()]++;
                }
                String violationType = (ev.getViolationType() != null && !ev.getViolationType().isBlank())
                        ? ev.getViolationType() : "UNKNOWN";
                byViolationType.merge(violationType, 1L, Long::sum);
                String contentType = ev.getContentType();
                if ("REVIEW_COMMENT".equals(contentType)) blockedComments++;
                if (contentType != null && contentType.startsWith("CHATBOT")) blockedChatbot++;
                if ("SPAM".equals(violationType) || "SPAM_AD".equals(violationType)
                        || ContentModerationService.DECISION_RATE_LIMITED.equals(ev.getDecision())) {
                    preventedSpam++;
                    if (slot != null) {
                        slot[1]++;
                    }
                }
            }
        }

        Map<String, Object> kpis = new LinkedHashMap<>();
        kpis.put("totalChecked", totalChecked);
        kpis.put("blockedComments", blockedComments);
        kpis.put("blockedChatbot", blockedChatbot);
        kpis.put("preventedSpam", preventedSpam);
        kpis.put("pendingReviewComments", pendingReviewComments);
        kpis.put("activeRestrictedUsers", activeRestrictedUsers);
        kpis.put("adminRestoredFalsePositives", adminRestored);

        List<String> labels = new ArrayList<>(timeline.keySet());
        List<Long> violationSeries = timeline.values().stream().map(a -> a[0]).toList();
        List<Long> spamSeries = timeline.values().stream().map(a -> a[1]).toList();
        List<String> hourLabels = new ArrayList<>();
        List<Long> hourCounts = new ArrayList<>();
        for (int h = 0; h < 24; h++) {
            hourLabels.add(String.format("%02d:00", h));
            hourCounts.add(hourlyViolations[h]);
        }

        Map<String, Object> charts = new LinkedHashMap<>();
        charts.put("timelineLabels", labels);
        charts.put("violationsTimeline", violationSeries);
        charts.put("spamTimeline", spamSeries);
        charts.put("violationTypes", byViolationType);
        charts.put("commentVsChatbot", Map.of("comments", blockedComments, "chatbot", blockedChatbot));
        charts.put("peakHours", Map.of("labels", hourLabels, "counts", hourCounts));

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("period", normPeriod);
        res.put("kpis", kpis);
        res.put("charts", charts);
        res.put("policies", policyService.getAllPolicies());
        return res;
    }
}
