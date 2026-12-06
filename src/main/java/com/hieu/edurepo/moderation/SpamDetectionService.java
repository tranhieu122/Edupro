package com.hieu.edurepo.moderation;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Anti-Spam & Sliding-Window Rate Limiting Engine:
 * - Role-aware per-minute & per-hour sliding window limits (returns exact Retry-After seconds)
 * - Exact duplicate detection (SHA-256 hash within cooldown)
 * - Near-duplicate detection (Jaccard similarity >= 0.82)
 * - Repeated char spam, excessive emoji spam, max length guard
 */
@Service
public class SpamDetectionService {

    public record SpamCheckResult(
            boolean blocked,
            boolean rateLimited,
            long retryAfterSeconds,
            int riskScore,
            String reasonCode,
            String userMessage
    ) {
        public static SpamCheckResult ok() {
            return new SpamCheckResult(false, false, 0L, 0, "OK", null);
        }
    }

    private static final Pattern CHAR_FLOOD = Pattern.compile("(.)\\1{9,}");
    private static final Pattern EMOJI_PATTERN = Pattern.compile("[\\uD83C-\\uDBFF\\uDC00-\\uDFFF]+");

    private record RecentEntry(String hash, Set<String> tokens, long timestampMs) {}

    private final ModerationPolicyService policyService;
    private final ConcurrentHashMap<String, Deque<Long>> rateWindows = new ConcurrentHashMap<>();
    private final Cache<String, List<RecentEntry>> recentContentCache = Caffeine.newBuilder()
            .maximumSize(10_000)
            .expireAfterWrite(15, TimeUnit.MINUTES)
            .build();

    public SpamDetectionService(ModerationPolicyService policyService) {
        this.policyService = policyService;
    }

    public SpamCheckResult checkRateAndSpam(
            String actorKey,
            String contentType,
            String roleName,
            TextNormalizationService.NormalizedView view,
            boolean checkDuplicates
    ) {
        long nowMs = System.currentTimeMillis();

        // 1. Length validation
        int maxLen = "REVIEW_COMMENT".equals(contentType)
                ? policyService.getInt(ModerationPolicyService.KEY_COMMENT_MAX_LEN, 2000)
                : policyService.getInt(ModerationPolicyService.KEY_CHAT_MAX_LEN, 4000);
        if (view != null && view.original().length() > maxLen) {
            return new SpamCheckResult(true, false, 0L, 50, "CONTENT_TOO_LONG",
                    "Nội dung vượt quá giới hạn tối đa " + maxLen + " ký tự.");
        }

        // 2. Sliding-window rate limit (role-aware; ADMIN has unlimited total chatbot questions)
        String role = roleName == null ? "USER" : roleName.toUpperCase(Locale.ROOT);
        int perMinLimit;
        int perHourLimit;
        if ("REVIEW_COMMENT".equals(contentType)) {
            perMinLimit = policyService.getInt(ModerationPolicyService.KEY_COMMENT_PER_MIN, 5);
            perHourLimit = policyService.getInt(ModerationPolicyService.KEY_COMMENT_PER_HOUR, 30);
        } else if ("SEARCH_QUERY".equals(contentType)) {
            perMinLimit = policyService.getInt(ModerationPolicyService.KEY_SEARCH_PER_MIN, 30);
            perHourLimit = perMinLimit * 30;
        } else {
            // Chatbot limits by role
            if (role.contains("ADMIN")) {
                perMinLimit = Integer.MAX_VALUE;
                perHourLimit = Integer.MAX_VALUE;
            } else if (role.contains("REVIEWER")) {
                perMinLimit = policyService.getInt(ModerationPolicyService.KEY_CHAT_REVIEWER_PER_MIN, 20);
                perHourLimit = perMinLimit * 6;
            } else if (role.contains("SUBMITTER")) {
                perMinLimit = policyService.getInt(ModerationPolicyService.KEY_CHAT_SUBMITTER_PER_MIN, 15);
                perHourLimit = perMinLimit * 6;
            } else {
                perMinLimit = policyService.getInt(ModerationPolicyService.KEY_CHAT_USER_PER_MIN, 10);
                perHourLimit = policyService.getInt(ModerationPolicyService.KEY_CHAT_USER_PER_HOUR, 60);
            }
        }

        if (perMinLimit < Integer.MAX_VALUE) {
            long retrySec = recordAndCheckWindow(actorKey + ":" + contentType, nowMs, perMinLimit, perHourLimit);
            if (retrySec > 0) {
                return new SpamCheckResult(true, true, retrySec, 65, "RATE_LIMIT_EXCEEDED",
                        "Bạn đang gửi nội dung quá nhanh. Vui lòng thử lại sau " + retrySec + " giây.");
            }
        }

        if (view == null || view.original().isBlank()) {
            return SpamCheckResult.ok();
        }

        // 3. Character flood & Emoji flood spam
        if (CHAR_FLOOD.matcher(view.original()).find()) {
            return new SpamCheckResult(true, false, 0L, 65, "CHAR_FLOOD_SPAM",
                    "Nội dung chứa quá nhiều ký tự lặp lại bất thường. Vui lòng chỉnh sửa.");
        }
        long emojiCount = EMOJI_PATTERN.matcher(view.original()).results().count();
        if (emojiCount >= 12) {
            return new SpamCheckResult(true, false, 0L, 60, "EMOJI_FLOOD_SPAM",
                    "Nội dung chứa quá nhiều biểu tượng cảm xúc liên tiếp. Vui lòng điều chỉnh.");
        }

        // 4. Exact & Near-Duplicate Spam Detection (Jaccard similarity)
        if (checkDuplicates && view.deobfuscated().length() >= 8) {
            int cooldownSec = policyService.getInt(ModerationPolicyService.KEY_DUPLICATE_COOLDOWN_SEC, 600);
            long cooldownMs = cooldownSec * 1000L;
            String dupKey = actorKey + ":" + contentType;
            List<RecentEntry> history = recentContentCache.get(dupKey, k -> Collections.synchronizedList(new ArrayList<>()));
            Set<String> currentTokens = tokenize(view.deobfuscated());

            synchronized (history) {
                history.removeIf(e -> nowMs - e.timestampMs() > cooldownMs);
                for (RecentEntry prev : history) {
                    if (prev.hash().equals(view.sha256Hash())) {
                        long wait = Math.max(1L, (cooldownMs - (nowMs - prev.timestampMs())) / 1000L);
                        return new SpamCheckResult(true, false, wait, 70, "EXACT_DUPLICATE_SPAM",
                                "Bạn vừa gửi nội dung giống hệt trước đó. Vui lòng không spam lặp lại.");
                    }
                    double jaccard = jaccardSimilarity(currentTokens, prev.tokens());
                    if (currentTokens.size() >= 4 && jaccard >= 0.82d) {
                        return new SpamCheckResult(true, false, 30L, 65, "NEAR_DUPLICATE_SPAM",
                                "Nội dung quá giống với bình luận bạn vừa gửi gần đây. Vui lòng chỉnh sửa.");
                    }
                }
                history.add(new RecentEntry(view.sha256Hash(), currentTokens, nowMs));
                if (history.size() > 25) history.remove(0);
            }
        }

        return SpamCheckResult.ok();
    }

    public void clearStateForTests() {
        rateWindows.clear();
        recentContentCache.invalidateAll();
    }

    private long recordAndCheckWindow(String key, long nowMs, int maxPerMin, int maxPerHour) {
        Deque<Long> deque = rateWindows.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (deque) {
            long oneHourAgo = nowMs - 3_600_000L;
            while (!deque.isEmpty() && deque.peekFirst() < oneHourAgo) {
                deque.pollFirst();
            }
            if (deque.size() >= maxPerHour) {
                long oldest = deque.peekFirst();
                return Math.max(1L, (oldest + 3_600_000L - nowMs) / 1000L);
            }
            long oneMinAgo = nowMs - 60_000L;
            int inLastMin = 0;
            long earliestInMin = nowMs;
            for (Long ts : deque) {
                if (ts >= oneMinAgo) {
                    inLastMin++;
                    if (ts < earliestInMin) earliestInMin = ts;
                }
            }
            if (inLastMin >= maxPerMin) {
                return Math.max(1L, (earliestInMin + 60_000L - nowMs) / 1000L);
            }
            deque.addLast(nowMs);
            return 0L;
        }
    }

    private Set<String> tokenize(String text) {
        Set<String> out = new HashSet<>();
        for (String t : text.split("[^a-z0-9]+")) {
            if (t.length() >= 2) out.add(t);
        }
        return out;
    }

    static double jaccardSimilarity(Set<String> a, Set<String> b) {
        if (a.isEmpty() || b.isEmpty()) return 0.0d;
        int inter = 0;
        for (String s : a) if (b.contains(s)) inter++;
        int union = a.size() + b.size() - inter;
        return union == 0 ? 0.0d : (double) inter / union;
    }
}
