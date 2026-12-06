package com.hieu.edurepo.assistant.provider;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import java.time.Instant;
import java.util.Comparator;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Service;
import static com.hieu.edurepo.assistant.dto.AssistantData.Source;

/**
 * Dịch đoạn trích nguồn tài liệu sang tiếng Việt bằng {@link TranslationProvider}.
 * <p>
 * Đảm bảo:
 * <ul>
 *   <li>Chỉ gọi bộ dịch LibreTranslate tự lưu trữ trên máy; không gửi đoạn trích cho Gemini/OpenAI.</li>
 *   <li>Kiểm tra giới hạn ký tự trước khi gọi API để kiểm soát chi phí.</li>
 *   <li>Truyền mã ngôn ngữ nguồn hợp lệ nếu đã biết chắc chắn; nếu chưa xác định ({@code und}), để API tự nhận diện.</li>
 *   <li>Cache có thời hạn (TTL) gắn chặt với bộ ba {@code (nội dung nguồn, ngôn ngữ nguồn, ngôn ngữ đích)}
 *       để tránh gọi lặp và không bao giờ trả nhầm bản dịch khi tài liệu hoặc phiên bản thay đổi.</li>
 * </ul>
 */
@Service
public class SourceTranslationService {

    public static final String TARGET_LANGUAGE = "vi";

    private record CacheKey(String content, String sourceLanguage, String targetLanguage) {}
    private record CacheEntry(String translatedText, Instant createdAt, Instant expiresAt) {}

    private final AssistantProperties properties;
    private final TranslationProvider translationProvider;
    private final ConcurrentHashMap<CacheKey, CacheEntry> cache = new ConcurrentHashMap<>();

    public SourceTranslationService(AssistantProperties properties, TranslationProvider translationProvider) {
        this.properties = properties;
        this.translationProvider = translationProvider;
    }

    public String translate(Source source) {
        return translate(source, null, null);
    }

    public String translate(Source source, Runnable beforeRemoteCall, Runnable afterRemoteCall) {
        if (!properties.isEnabled()) {
            throw new AssistantFailure(503, "DISABLED", "Chatbot đang tắt.");
        }
        if (source == null || source.quote() == null || source.quote().isBlank()) {
            throw new AssistantFailure(400, "TRANSLATION_EMPTY", "Đoạn trích trống nên không thể dịch.");
        }

        String originalQuote = source.quote();
        String trimmedQuote = originalQuote.strip();
        int maxChars = Math.max(1, properties.getTranslateMaxChars());
        if (trimmedQuote.length() > maxChars) {
            throw new AssistantFailure(413, "TRANSLATION_TOO_LONG",
                    "Đoạn trích vượt quá giới hạn " + maxChars + " ký tự cho phép để dịch tự động.");
        }

        String sourceLanguage = resolveKnownLanguage(source.language(), source.documentLanguage());
        if (isVietnamese(sourceLanguage)) {
            return originalQuote;
        }

        CacheKey key = new CacheKey(
                trimmedQuote,
                sourceLanguage != null ? sourceLanguage : "auto",
                TARGET_LANGUAGE
        );
        String cached = getCached(key);
        if (cached != null) {
            return cached;
        }

        if (!properties.isTranslateEnabled() || !translationProvider.configured()) {
            throw new AssistantFailure(503, "TRANSLATION_NOT_CONFIGURED",
                    "Hiện chưa dịch được đoạn trích này do dịch vụ dịch tự động chưa được cấu hình. Bạn vẫn có thể đọc nguyên văn bên trên.");
        }

        if (beforeRemoteCall != null) {
            beforeRemoteCall.run();
        }

        TranslationProvider.TranslationResult result =
                translationProvider.translate(trimmedQuote, sourceLanguage, TARGET_LANGUAGE);

        if (afterRemoteCall != null) {
            afterRemoteCall.run();
        }

        if (result == null || result.translatedText() == null || result.translatedText().isBlank()) {
            throw new AssistantFailure(502, "TRANSLATION_INVALID_RESPONSE",
                    "Hiện chưa dịch được đoạn trích này. Bạn vẫn có thể đọc nguyên văn bên trên.");
        }

        String translated = result.translatedText().strip();
        putCache(key, translated);
        return translated;
    }

    public void clearCache() {
        cache.clear();
    }

    static String resolveKnownLanguage(String chunkLanguage, String documentLanguage) {
        String normalizedChunk = normalizeLanguageTag(chunkLanguage);
        if (normalizedChunk != null) {
            return normalizedChunk;
        }
        return normalizeLanguageTag(documentLanguage);
    }

    static String normalizeLanguageTag(String raw) {
        if (raw == null) return null;
        String cleaned = raw.strip().replace('_', '-').toLowerCase(Locale.ROOT);
        if (cleaned.isEmpty() || "und".equals(cleaned) || "auto".equals(cleaned) || "unknown".equals(cleaned)) {
            return null;
        }
        if (!cleaned.matches("[a-z]{2,3}(-[a-z0-9]{2,8})*")) {
            return null;
        }
        return cleaned;
    }

    private static boolean isVietnamese(String languageTag) {
        return languageTag != null && (languageTag.equals("vi") || languageTag.startsWith("vi-"));
    }

    private String getCached(CacheKey key) {
        if (properties.getTranslateCacheTtlMinutes() <= 0 || properties.getTranslateCacheMaxEntries() <= 0) {
            return null;
        }
        Instant now = Instant.now();
        CacheEntry entry = cache.get(key);
        if (entry == null) {
            return null;
        }
        if (!now.isBefore(entry.expiresAt())) {
            cache.remove(key, entry);
            return null;
        }
        return entry.translatedText();
    }

    private void putCache(CacheKey key, String translatedText) {
        int ttlMinutes = properties.getTranslateCacheTtlMinutes();
        int maxEntries = properties.getTranslateCacheMaxEntries();
        if (ttlMinutes <= 0 || maxEntries <= 0) {
            return;
        }
        Instant now = Instant.now();
        cache.entrySet().removeIf(e -> !now.isBefore(e.getValue().expiresAt()));
        while (cache.size() >= maxEntries) {
            var oldest = cache.entrySet().stream()
                    .min(Comparator.comparing(e -> e.getValue().createdAt()))
                    .map(Map.Entry::getKey)
                    .orElse(null);
            if (oldest == null) break;
            cache.remove(oldest);
        }
        cache.put(key, new CacheEntry(translatedText, now, now.plusSeconds(ttlMinutes * 60L)));
    }
}
