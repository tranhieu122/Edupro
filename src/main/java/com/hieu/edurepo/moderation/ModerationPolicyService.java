package com.hieu.edurepo.moderation;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.concurrent.TimeUnit;

/**
 * Runtime-configurable Moderation Policy & Dictionary Manager (backed by MySQL + Caffeine Cache).
 * Seeds sensible default Vietnamese/English profanity, academic whitelist, and EduRepo rate limits on first boot.
 */
@Service
public class ModerationPolicyService {

    private static final Logger log = LoggerFactory.getLogger(ModerationPolicyService.class);

    public static final String KEY_COMMENT_PER_MIN = "rate.comment.per_minute";
    public static final String KEY_COMMENT_PER_HOUR = "rate.comment.per_hour";
    public static final String KEY_COMMENT_MAX_LEN = "limit.comment.max_length";
    public static final String KEY_DUPLICATE_COOLDOWN_SEC = "spam.duplicate.cooldown_seconds";
    public static final String KEY_CHAT_USER_PER_MIN = "rate.chat.user.per_minute";
    public static final String KEY_CHAT_USER_PER_HOUR = "rate.chat.user.per_hour";
    public static final String KEY_CHAT_SUBMITTER_PER_MIN = "rate.chat.submitter.per_minute";
    public static final String KEY_CHAT_REVIEWER_PER_MIN = "rate.chat.reviewer.per_minute";
    public static final String KEY_CHAT_MAX_LEN = "limit.chat.max_length";
    public static final String KEY_SEARCH_PER_MIN = "rate.search.per_minute";
    public static final String KEY_RISK_PENDING = "risk.threshold.pending";
    public static final String KEY_RISK_REJECT = "risk.threshold.reject";
    public static final String KEY_RESTRICT_LEVEL1_MIN = "restriction.level1.minutes";
    public static final String KEY_RESTRICT_LEVEL2_MIN = "restriction.level2.minutes";
    public static final String KEY_RESTRICT_LEVEL3_HOURS = "restriction.level3.hours";

    private static final Map<String, String> DEFAULT_POLICIES = Map.ofEntries(
            Map.entry(KEY_COMMENT_PER_MIN, "5"),
            Map.entry(KEY_COMMENT_PER_HOUR, "30"),
            Map.entry(KEY_COMMENT_MAX_LEN, "2000"),
            Map.entry(KEY_DUPLICATE_COOLDOWN_SEC, "600"),
            Map.entry(KEY_CHAT_USER_PER_MIN, "10"),
            Map.entry(KEY_CHAT_USER_PER_HOUR, "60"),
            Map.entry(KEY_CHAT_SUBMITTER_PER_MIN, "15"),
            Map.entry(KEY_CHAT_REVIEWER_PER_MIN, "20"),
            Map.entry(KEY_CHAT_MAX_LEN, "4000"),
            Map.entry(KEY_SEARCH_PER_MIN, "30"),
            Map.entry(KEY_RISK_PENDING, "30"),
            Map.entry(KEY_RISK_REJECT, "60"),
            Map.entry(KEY_RESTRICT_LEVEL1_MIN, "5"),
            Map.entry(KEY_RESTRICT_LEVEL2_MIN, "30"),
            Map.entry(KEY_RESTRICT_LEVEL3_HOURS, "24")
    );

    private final ModerationPolicyRepository policyRepository;
    private final ModerationKeywordRepository keywordRepository;
    private final ModerationWhitelistRepository whitelistRepository;
    private final TextNormalizationService normalizer;

    private final Cache<String, Map<String, String>> policyCache = Caffeine.newBuilder()
            .expireAfterWrite(5, TimeUnit.MINUTES).maximumSize(4).build();
    private final Cache<String, List<ModerationKeywordEntity>> keywordCache = Caffeine.newBuilder()
            .expireAfterWrite(5, TimeUnit.MINUTES).maximumSize(4).build();
    private final Cache<String, Set<String>> whitelistCache = Caffeine.newBuilder()
            .expireAfterWrite(5, TimeUnit.MINUTES).maximumSize(4).build();

    public ModerationPolicyService(
            ModerationPolicyRepository policyRepository,
            ModerationKeywordRepository keywordRepository,
            ModerationWhitelistRepository whitelistRepository,
            TextNormalizationService normalizer
    ) {
        this.policyRepository = policyRepository;
        this.keywordRepository = keywordRepository;
        this.whitelistRepository = whitelistRepository;
        this.normalizer = normalizer;
    }

    @PostConstruct
    void initDefaults() {
        try {
            seedPoliciesIfMissing();
            seedKeywordsIfEmpty();
            seedWhitelistIfEmpty();
        } catch (Exception ex) {
            log.warn("Moderation default seeding skipped gracefully: {}", ex.getMessage());
        }
    }

    public int getInt(String key, int fallback) {
        String raw = getAllPolicies().get(key);
        if (raw == null) return fallback;
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    public Map<String, String> getAllPolicies() {
        return policyCache.get("ALL", k -> {
            Map<String, String> merged = new LinkedHashMap<>(DEFAULT_POLICIES);
            try {
                for (ModerationPolicyEntity e : policyRepository.findAll()) {
                    merged.put(e.getPolicyKey(), e.getPolicyValue());
                }
            } catch (Exception ignored) {}
            return Collections.unmodifiableMap(merged);
        });
    }

    @Transactional
    public void updatePolicies(Map<String, String> updates) {
        if (updates == null || updates.isEmpty()) return;
        for (var entry : updates.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) continue;
            ModerationPolicyEntity entity = policyRepository.findById(entry.getKey())
                    .orElseGet(() -> new ModerationPolicyEntity(entry.getKey(), entry.getValue(), entry.getKey()));
            entity.setPolicyValue(entry.getValue().trim());
            policyRepository.save(entity);
        }
        invalidateCaches();
    }

    public List<ModerationKeywordEntity> getActiveKeywords() {
        return keywordCache.get("ACTIVE", k -> {
            try {
                return List.copyOf(keywordRepository.findByActiveTrue());
            } catch (Exception e) {
                return List.of();
            }
        });
    }

    public Set<String> getActiveWhitelistTerms() {
        return whitelistCache.get("ACTIVE", k -> {
            Set<String> set = new HashSet<>();
            try {
                for (ModerationWhitelistEntity w : whitelistRepository.findByActiveTrue()) {
                    set.add(w.getNormalizedTerm());
                }
            } catch (Exception ignored) {}
            return Collections.unmodifiableSet(set);
        });
    }

    @Transactional
    public ModerationKeywordEntity addKeyword(String term, String category, String severity, boolean isRegex) {
        String norm = normalizer.normalizeKeyword(term);
        String safeCat = category == null || category.isBlank() ? "PROFANITY" : category.trim().toUpperCase(Locale.ROOT);
        ModerationKeywordEntity e = keywordRepository.findByNormalizedTermAndCategory(norm, safeCat)
                .orElseGet(ModerationKeywordEntity::new);
        e.setTerm(term.trim());
        e.setNormalizedTerm(norm);
        e.setCategory(safeCat);
        e.setSeverity(severity == null || severity.isBlank() ? "HIGH" : severity.trim().toUpperCase(Locale.ROOT));
        e.setRegex(isRegex);
        e.setActive(true);
        ModerationKeywordEntity saved = keywordRepository.save(e);
        invalidateCaches();
        return saved;
    }

    @Transactional
    public boolean deleteKeyword(Long id) {
        if (!keywordRepository.existsById(id)) return false;
        keywordRepository.deleteById(id);
        invalidateCaches();
        return true;
    }

    @Transactional
    public ModerationWhitelistEntity addWhitelist(String term, String domainNote) {
        String norm = normalizer.normalizeKeyword(term);
        ModerationWhitelistEntity e = whitelistRepository.findByNormalizedTerm(norm)
                .orElseGet(ModerationWhitelistEntity::new);
        e.setTerm(term.trim());
        e.setNormalizedTerm(norm);
        e.setDomainNote(domainNote);
        e.setActive(true);
        ModerationWhitelistEntity saved = whitelistRepository.save(e);
        invalidateCaches();
        return saved;
    }

    @Transactional
    public boolean deleteWhitelist(Long id) {
        if (!whitelistRepository.existsById(id)) return false;
        whitelistRepository.deleteById(id);
        invalidateCaches();
        return true;
    }

    public void invalidateCaches() {
        policyCache.invalidateAll();
        keywordCache.invalidateAll();
        whitelistCache.invalidateAll();
    }

    private void seedPoliciesIfMissing() {
        for (var entry : DEFAULT_POLICIES.entrySet()) {
            if (!policyRepository.existsById(entry.getKey())) {
                policyRepository.save(new ModerationPolicyEntity(entry.getKey(), entry.getValue(), entry.getKey()));
            }
        }
    }

    private void seedKeywordsIfEmpty() {
        if (keywordRepository.count() > 0) return;
        List<String[]> seeds = List.of(
                new String[]{"địt mẹ", "PROFANITY", "CRITICAL"},
                new String[]{"đụ má", "PROFANITY", "CRITICAL"},
                new String[]{"đm", "PROFANITY", "HIGH"},
                new String[]{"đcm", "PROFANITY", "HIGH"},
                new String[]{"vcl", "PROFANITY", "HIGH"},
                new String[]{"vl", "PROFANITY", "MEDIUM"},
                new String[]{"đéo", "PROFANITY", "HIGH"},
                new String[]{"con cặc", "PROFANITY", "CRITICAL"},
                new String[]{"cái lồn", "PROFANITY", "CRITICAL"},
                new String[]{"óc chó", "INSULT", "HIGH"},
                new String[]{"đồ ngu", "INSULT", "HIGH"},
                new String[]{"ngu ngốc", "INSULT", "HIGH"},
                new String[]{"ngu vl", "INSULT", "CRITICAL"},
                new String[]{"thằng ngu", "INSULT", "HIGH"},
                new String[]{"con đĩ", "HARASSMENT", "CRITICAL"},
                new String[]{"chết đi", "THREAT", "CRITICAL"},
                new String[]{"giết mày", "THREAT", "CRITICAL"},
                new String[]{"fuck", "PROFANITY", "CRITICAL"},
                new String[]{"motherfucker", "PROFANITY", "CRITICAL"},
                new String[]{"bitch", "INSULT", "HIGH"},
                new String[]{"asshole", "INSULT", "HIGH"},
                new String[]{"cá độ bóng đá", "SPAM_AD", "HIGH"},
                new String[]{"nhà cái uy tín", "SPAM_AD", "HIGH"},
                new String[]{"tài xỉu online", "SPAM_AD", "HIGH"},
                new String[]{"inbox zalo nhận tiền", "SPAM_AD", "HIGH"}
        );
        for (String[] s : seeds) {
            addKeyword(s[0], s[1], s[2], false);
        }
    }

    private void seedWhitelistIfEmpty() {
        if (whitelistRepository.count() > 0) return;
        List<String[]> academic = List.of(
                new String[]{"giải phẫu", "Y khoa / Sinh học"},
                new String[]{"tấn công mạng", "An ninh mạng"},
                new String[]{"sql injection", "An ninh mạng"},
                new String[]{"cross site scripting", "An ninh mạng"},
                new String[]{"khai thác lỗ hổng", "An ninh mạng"},
                new String[]{"vi rút", "Sinh học / CNTT"},
                new String[]{"độc tố", "Y khoa / Hóa sinh"},
                new String[]{"sinh sản", "Sinh học"},
                new String[]{"phá hủy tế bào", "Sinh học"},
                new String[]{"chết tế bào theo chương trình", "Sinh học (Apoptosis)"},
                new String[]{"bắn phá hạt nhân", "Vật lý hạt nhân"},
                new String[]{"lỗi bảo mật", "An toàn thông tin"}
        );
        for (String[] a : academic) {
            addWhitelist(a[0], a[1]);
        }
    }
}
