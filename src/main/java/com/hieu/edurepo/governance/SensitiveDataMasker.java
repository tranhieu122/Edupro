package com.hieu.edurepo.governance;

import java.util.regex.Pattern;

/**
 * Sensitive Data Masking Utility (Phase 17).
 * Masks emails, phone numbers, API keys, bearer tokens, and ID numbers in logs or privacy views.
 */
public final class SensitiveDataMasker {

    private static final Pattern API_KEY_PATTERN = Pattern.compile("(sk-[A-Za-z0-9_\\-]{8,}|Bearer\\s+[A-Za-z0-9._\\-]{10,})");
    private static final Pattern CCCD_PATTERN = Pattern.compile("\\b\\d{9,12}\\b");

    private SensitiveDataMasker() {}

    public static String maskEmail(String email) {
        if (email == null || email.isBlank() || !email.contains("@")) return "***";
        int at = email.indexOf('@');
        String local = email.substring(0, at);
        String domain = email.substring(at);
        if (local.length() <= 2) return local.charAt(0) + "***" + domain;
        return local.substring(0, 2) + "***" + domain;
    }

    public static String maskPhone(String phone) {
        if (phone == null || phone.isBlank()) return "";
        String digits = phone.replaceAll("\\s+", "");
        if (digits.length() <= 4) return "****";
        return "*".repeat(digits.length() - 4) + digits.substring(digits.length() - 4);
    }

    public static String maskFreeTextSecrets(String text) {
        if (text == null || text.isBlank()) return "";
        String masked = API_KEY_PATTERN.matcher(text).replaceAll("[REDACTED_SECRET]");
        return CCCD_PATTERN.matcher(masked).replaceAll("[REDACTED_ID]");
    }
}
