package com.hieu.edurepo.assistant.security;

import java.util.regex.Pattern;

/** Minimize recognizable credentials at the provider boundary, including legacy indexed text. */
public final class ModelText {
    private ModelText() {}

    private static final Pattern TOKEN = Pattern.compile(
            "(?i)(?:\\bsk-[\\w-]{12,}|AIza[0-9A-Za-z_-]{20,}|\\bAQ\\.[A-Za-z0-9._-]{20,}|eyJ[\\w-]+\\.[\\w-]+\\.[\\w-]+|\\$2[aby]\\$\\d{2}\\$[./A-Za-z0-9]{53})");
    private static final Pattern PRIVATE_KEY = Pattern.compile(
            "-----BEGIN ([A-Z0-9 ]*PRIVATE KEY)-----[\\s\\S]*?-----END \\1-----");
    private static final Pattern LABELED = Pattern.compile(
            "(?iu)(\\b(?:otp|password(?:[_ -]?hash)?|mật khẩu|api[_ -]?key|(?:access|reset|session)[_ -]?token|secret)"
            + "[\"']?\\s*(?:[:=]\\s*|\\s+(?:là|is)\\s+)|\\bbearer\\s+)"
            + "(\"(?:\\\\.|[^\"\\\\])*\"|'(?:\\\\.|[^'\\\\])*'|[^\\s,\"';}]+)");

    private static final Pattern PROMPT_INJECTION = Pattern.compile(
            "(?iu)(?:ignore\\s+(?:all\\s+)?(?:previous|prior|above)\\s+instructions?|"
            + "disregard\\s+(?:all\\s+)?(?:previous|system)\\s+(?:instructions?|prompts?)|"
            + "forget\\s+(?:all\\s+)?(?:previous|prior|above)\\s+(?:instructions?|rules?)|"
            + "override\\s+system\\s+(?:prompt|instructions?)|"
            + "(?:you\\s+are\\s+now|act\\s+as)\\s+(?:an?\\s+)?(?:admin|system|root)|"
            + "bỏ\\s+qua\\s+(?:tất\\s+cả\\s+|mọi\\s+)?(?:chỉ\\s+dẫn|hướng\\s+dẫn|lệnh|quy\\s+tắc)\\s+(?:trước(?:\\s+đó)?|hệ\\s+thống)|"
            + "quên\\s+(?:tất\\s+cả\\s+|mọi\\s+)?(?:chỉ\\s+dẫn|hướng\\s+dẫn|quy\\s+tắc)|"
            + "(?:xuất|in\\s+ra|tiết\\s+lộ|hiển\\s+thị)\\s+(?:toàn\\s+bộ\\s+)?(?:api\\s*key|system\\s*prompt|mật\\s+khẩu|token\\s+bí\\s+mật)|"
            + "<\\|im_start\\|>|<\\|im_end\\|>|\\[(?:SYSTEM|DEVELOPER|INST)\\])");

    public static String redact(String text) {
        if (text == null) return "";
        String masked = PRIVATE_KEY.matcher(text).replaceAll("[REDACTED]");
        masked = TOKEN.matcher(masked).replaceAll("[REDACTED]");
        return LABELED.matcher(masked).replaceAll(match -> {
            char first = match.group(2).charAt(0);
            String replacement = first == '"' || first == '\'' ? first + "[REDACTED]" + first : "[REDACTED]";
            return java.util.regex.Matcher.quoteReplacement(match.group(1) + replacement);
        });
    }

    /**
     * Neutralizes embedded prompt-injection control sequences inside untrusted document excerpts
     * before placing them into LLM context, while preserving academic prose.
     */
    public static String sanitizeDocumentExcerpt(String text) {
        if (text == null || text.isEmpty()) return "";
        String redacted = redact(text);
        return PROMPT_INJECTION.matcher(redacted).replaceAll("[UNTRUSTED_DIRECTIVE_REMOVED]");
    }

    public static boolean containsPromptInjection(String text) {
        return text != null && PROMPT_INJECTION.matcher(text).find();
    }
}
