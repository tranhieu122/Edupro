package com.hieu.edurepo.assistant.model;

import java.text.Normalizer;
import java.util.Locale;

/** Conservative hints, not a translation step. Unknown text stays undetermined. */
public final class TextLanguage {
    private TextLanguage() {}
    public static String detect(String text) {
        String value = Normalizer.normalize(text == null ? "" : text, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
        if (value.codePoints().anyMatch(c -> Character.UnicodeScript.of(c) == Character.UnicodeScript.HIRAGANA
                || Character.UnicodeScript.of(c) == Character.UnicodeScript.KATAKANA)) return "ja";
        if (value.codePoints().anyMatch(c -> Character.UnicodeScript.of(c) == Character.UnicodeScript.HANGUL)) return "ko";
        // Han alone also occurs in Japanese: do not guess Chinese from script alone.
        if (value.matches("(?s).*[đơưạ-ỹ].*")
                || value.matches("(?s).*(?:^|\\s)(là|gì|của|và|có)(?:\\s|[?.,!]|$).*")) return "vi";
        if (value.matches("(?s).*\\b(the|this|with|provides|application|framework)\\b.*")) return "en";
        return "und";
    }
    public static String resolve(String detected, String declared) {
        if (!"und".equals(detected)) return detected;
        if (declared == null || !declared.matches("(?i)[a-z]{2,3}([-_][a-z]{2,4})?")) return "und";
        return declared.replace('_', '-').toLowerCase(Locale.ROOT);
    }
}
