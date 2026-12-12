package com.hieu.edurepo.assistant.retrieval;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Tier 4 Content Validation & Normalization for extracted native/OCR document text.
 *
 * <p>Validates character integrity, text density, encoding corruption (mojibake/replacement chars),
 * and repeated boilerplate lines without stripping Vietnamese diacritics or mathematical notation.
 */
public final class DocumentContentQualityValidator {

    private static final Pattern WHITESPACE = Pattern.compile("\\s+");
    private static final Pattern WORD_TOKEN = Pattern.compile("[\\p{L}\\p{N}]{2,}");
    private static final Pattern CONTROL_ARTIFACTS = Pattern.compile("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F\\x7F]");
    private static final Pattern MOJIBAKE_RUN = Pattern.compile("[\\uFFFD\\u00A4\\u00B6\\u00A7]{2,}|(?:Ã.|Â.|Ä.|Æ.|Ð.){3,}");
    private static final Pattern MATH_OR_PUNCT = Pattern.compile("[\\p{P}\\p{S}\\s0-9+=\\-*/^()\\[\\]{}<>.,:;!?%$€£¥±×÷≤≥≠≈∑∫√π∞αβγδεθλμσφω]");

    public record QualityReport(
            double qualityScore,
            double validCharRatio,
            double mojibakeRatio,
            double duplicateLineRatio,
            int totalChars,
            int meaningfulWords,
            boolean acceptable,
            String reason
    ) {}

    private DocumentContentQualityValidator() {}

    /**
     * Normalizes Unicode (NFC so Vietnamese diacritics stay canonical), strips illegal control bytes,
     * removes standalone page-number noise, and collapses excessive consecutive duplicate lines.
     */
    public static String normalizeAndDeduplicate(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String cleaned = DocumentTextExtractor.stripNoiseLines(raw);
        cleaned = CONTROL_ARTIFACTS.matcher(cleaned).replaceAll("");
        cleaned = Normalizer.normalize(cleaned, Normalizer.Form.NFC);

        // Collapse consecutive identical non-empty lines (common OCR/header-footer artifact)
        String[] lines = cleaned.split("\n", -1);
        StringBuilder out = new StringBuilder(cleaned.length());
        String prevNorm = null;
        int consecutiveDupes = 0;
        for (String line : lines) {
            String trimmed = line.strip();
            if (trimmed.isEmpty()) {
                out.append('\n');
                prevNorm = null;
                consecutiveDupes = 0;
                continue;
            }
            String norm = WHITESPACE.matcher(trimmed.toLowerCase(Locale.ROOT)).replaceAll(" ");
            if (norm.equals(prevNorm)) {
                consecutiveDupes++;
                if (consecutiveDupes >= 1) {
                    continue;
                }
            } else {
                consecutiveDupes = 0;
            }
            prevNorm = norm;
            out.append(trimmed).append('\n');
        }
        return out.toString().replaceAll("\\n{3,}", "\n\n").strip();
    }

    /** Evaluates quality of a single page (native or OCR). */
    public static QualityReport evaluatePage(String text) {
        return evaluate(text, 20, 4);
    }

    /** Evaluates quality of a full extracted document. */
    public static QualityReport evaluateDocument(String text) {
        return evaluate(text, 40, 8);
    }

    public static QualityReport evaluate(String text, int minChars, int minWords) {
        if (text == null || text.isBlank()) {
            return new QualityReport(0.0, 0.0, 0.0, 0.0, 0, 0, false, "EMPTY_CONTENT");
        }
        String stripped = text.strip();
        int totalNonSpace = 0;
        int validChars = 0;
        int letterOrDigit = 0;
        int badEncoding = 0;

        for (int i = 0; i < stripped.length(); ) {
            int cp = stripped.codePointAt(i);
            i += Character.charCount(cp);
            if (Character.isWhitespace(cp)) continue;
            totalNonSpace++;
            if (cp == 0xFFFD || Character.getType(cp) == Character.PRIVATE_USE || Character.getType(cp) == Character.UNASSIGNED) {
                badEncoding++;
                continue;
            }
            if (Character.isLetterOrDigit(cp)) {
                validChars++;
                letterOrDigit++;
            } else if (isAllowedSymbolOrPunct(cp)) {
                validChars++;
            } else {
                badEncoding++;
            }
        }

        if (totalNonSpace == 0) {
            return new QualityReport(0.0, 0.0, 0.0, 0.0, 0, 0, false, "EMPTY_CONTENT");
        }

        double validRatio = (double) validChars / totalNonSpace;
        double letterRatio = (double) letterOrDigit / totalNonSpace;
        int mojibakeHits = 0;
        var mm = MOJIBAKE_RUN.matcher(stripped);
        while (mm.find()) mojibakeHits += mm.group().length();
        double mojibakeRatio = Math.min(1.0, (double) (badEncoding + mojibakeHits) / totalNonSpace);

        int words = 0;
        var wm = WORD_TOKEN.matcher(stripped);
        while (wm.find()) words++;

        // Duplicate line ratio
        String[] lines = stripped.split("\n");
        int nonEmptyLines = 0;
        Set<String> uniqueLines = new HashSet<>();
        for (String l : lines) {
            String t = WHITESPACE.matcher(l.strip().toLowerCase(Locale.ROOT)).replaceAll(" ");
            if (t.length() >= 8) {
                nonEmptyLines++;
                uniqueLines.add(t);
            }
        }
        double dupLineRatio = nonEmptyLines >= 4
                ? Math.max(0.0, 1.0 - ((double) uniqueLines.size() / nonEmptyLines))
                : 0.0;

        double densityScore = Math.min(1.0, (double) words / Math.max(minWords * 2.0, 1.0));
        double score = Math.max(0.0, Math.min(1.0,
                0.45 * validRatio
                + 0.25 * Math.min(1.0, letterRatio / 0.55)
                + 0.20 * densityScore
                + 0.10 * (1.0 - dupLineRatio)
                - 0.60 * mojibakeRatio));

        boolean acceptable = true;
        String reason = "OK";
        if (stripped.length() < minChars || words < minWords) {
            acceptable = false;
            reason = "LOW_DENSITY";
        } else if (validRatio < 0.65) {
            acceptable = false;
            reason = "LOW_VALID_CHAR_RATIO";
        } else if (mojibakeRatio > 0.25) {
            acceptable = false;
            reason = "CORRUPTED_ENCODING";
        } else if (letterRatio < 0.28) {
            acceptable = false;
            reason = "NON_TEXT_NOISE";
        } else if (dupLineRatio > 0.85 && nonEmptyLines >= 8) {
            acceptable = false;
            reason = "EXCESSIVE_DUPLICATE_LINES";
        }

        return new QualityReport(
                round3(score),
                round3(validRatio),
                round3(mojibakeRatio),
                round3(dupLineRatio),
                stripped.length(),
                words,
                acceptable,
                reason
        );
    }

    private static boolean isAllowedSymbolOrPunct(int cp) {
        int type = Character.getType(cp);
        if (type == Character.MATH_SYMBOL || type == Character.CURRENCY_SYMBOL
                || type == Character.DASH_PUNCTUATION || type == Character.START_PUNCTUATION
                || type == Character.END_PUNCTUATION || type == Character.CONNECTOR_PUNCTUATION
                || type == Character.OTHER_PUNCTUATION || type == Character.INITIAL_QUOTE_PUNCTUATION
                || type == Character.FINAL_QUOTE_PUNCTUATION || type == Character.NON_SPACING_MARK) {
            return true;
        }
        return MATH_OR_PUNCT.matcher(new String(Character.toChars(cp))).matches();
    }

    private static double round3(double v) {
        return Math.round(v * 1000.0) / 1000.0;
    }
}
