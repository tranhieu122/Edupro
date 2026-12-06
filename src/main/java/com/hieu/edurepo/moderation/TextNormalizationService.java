package com.hieu.edurepo.moderation;

import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Vietnamese & English Text Normalization Pipeline for Content Moderation.
 * Produces normalized views strictly for inspection — NEVER alters the user's original text.
 */
@Service
public class TextNormalizationService {

    /** Zero-width & invisible formatting characters commonly used to bypass filters. */
    private static final Pattern INVISIBLE_CHARS = Pattern.compile("[\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u206F\\uFEFF\\u00AD\\p{Cf}]");
    private static final Pattern MULTI_SPACE = Pattern.compile("\\s+");
    /** Collapses 3+ identical consecutive letters (e.g., "nguuuuu" -> "ngu"). */
    private static final Pattern ELONGATED_CHARS = Pattern.compile("([a-z])\\1{2,}");
    /** Detects single letters separated by spaces/dots/asterisks/underscores (e.g., "d . u . m . a" or "f u c k"). */
    private static final Pattern SPACED_OBFUSCATION = Pattern.compile("(?<=^|[\\s])([a-z])(?:[\\s._*\\-]{1,3}([a-z])){2,}(?=$|[\\s])");
    /** Removes inline symbols inserted inside a word (e.g., "đ*m", "f@ck", "v.c.l"). */
    private static final Pattern INLINE_SYMBOL_NOISE = Pattern.compile("(?<=[a-z0-9])[.*_\\-~`'^]+(?=[a-z0-9])");

    public record NormalizedView(
            String original,
            String unicodeClean,
            String foldedNoDiacritics,
            String deobfuscated,
            String collapsedSpacing,
            String sha256Hash
    ) {}

    public NormalizedView normalize(String raw) {
        String safe = raw == null ? "" : raw;
        // NFKC collapses fullwidth Latin / compatibility variants before NFC + diacritic folding
        String nfkc = Normalizer.normalize(safe, Normalizer.Form.NFKC);
        String nfc = Normalizer.normalize(nfkc, Normalizer.Form.NFC);
        String noHomoglyphs = mapConfusableHomoglyphs(nfc);
        String noInvisible = INVISIBLE_CHARS.matcher(noHomoglyphs).replaceAll("");
        String cleanLower = MULTI_SPACE.matcher(noInvisible.trim().toLowerCase(Locale.ROOT)).replaceAll(" ");

        String folded = stripDiacritics(cleanLower);
        String leetDecoded = decodeLeetspeak(folded);
        String deSym = INLINE_SYMBOL_NOISE.matcher(leetDecoded).replaceAll("");
        String deElongated = ELONGATED_CHARS.matcher(deSym).replaceAll("$1");
        String deobfuscated = MULTI_SPACE.matcher(deElongated).replaceAll(" ").trim();

        String collapsedSpacing = collapseSpacedLetters(deobfuscated);
        String hash = sha256(deobfuscated);

        return new NormalizedView(safe, cleanLower, folded, deobfuscated, collapsedSpacing, hash);
    }

    /** Maps common Cyrillic/Greek lookalike homoglyphs used to evade text filters back to Latin. */
    private String mapConfusableHomoglyphs(String input) {
        if (input == null || input.isEmpty()) return "";
        StringBuilder sb = new StringBuilder(input.length());
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            switch (c) {
                case '\u0430', '\u0410' -> sb.append('a');
                case '\u0435', '\u0415' -> sb.append('e');
                case '\u043E', '\u041E' -> sb.append('o');
                case '\u0440', '\u0420' -> sb.append('p');
                case '\u0441', '\u0421' -> sb.append('c');
                case '\u0445', '\u0425' -> sb.append('x');
                case '\u0443', '\u0423' -> sb.append('y');
                case '\u0456', '\u0406' -> sb.append('i');
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }

    public String stripDiacritics(String input) {
        if (input == null || input.isEmpty()) return "";
        String nfd = Normalizer.normalize(input.toLowerCase(Locale.ROOT), Normalizer.Form.NFD);
        return nfd.replaceAll("\\p{InCombiningDiacriticalMarks}+", "").replace('đ', 'd');
    }

    public String normalizeKeyword(String term) {
        if (term == null) return "";
        return MULTI_SPACE.matcher(stripDiacritics(INVISIBLE_CHARS.matcher(term.trim()).replaceAll("")))
                .replaceAll(" ").trim();
    }

    private String decodeLeetspeak(String text) {
        if (text.isEmpty()) return text;
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            // Only substitute leetspeak digits when adjacent to letters (so pure numbers like "1000" stay numbers)
            boolean nearLetter = (i > 0 && Character.isLetter(text.charAt(i - 1)))
                    || (i + 1 < text.length() && Character.isLetter(text.charAt(i + 1)));
            if (c == '@') sb.append('a');
            else if (c == '$') sb.append('s');
            else if (nearLetter && c == '0') sb.append('o');
            else if (nearLetter && c == '1') sb.append('i');
            else if (nearLetter && c == '3') sb.append('e');
            else if (nearLetter && c == '4') sb.append('a');
            else if (nearLetter && c == '5') sb.append('s');
            else if (nearLetter && c == '7') sb.append('t');
            else if (nearLetter && c == '!') sb.append('i');
            else sb.append(c);
        }
        return sb.toString();
    }

    private String collapseSpacedLetters(String text) {
        if (text.isEmpty()) return text;
        var m = SPACED_OBFUSCATION.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String compact = m.group(0).replaceAll("[\\s._*\\-]+", "");
            m.appendReplacement(sb, compact);
        }
        m.appendTail(sb);
        return sb.toString();
    }

    public String sha256(String value) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest((value == null ? "" : value).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(Character.forDigit((b >>> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
