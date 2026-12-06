package com.hieu.edurepo.moderation;

import org.springframework.stereotype.Service;

import java.util.*;
import java.util.regex.Pattern;

/**
 * 4-Layer Hybrid Profanity, Abuse & XSS/Ad Filter:
 *  Layer 1: Dynamic Blacklist Keywords (whole-word boundaries) + Academic Whitelist
 *  Layer 2: Pre-compiled ReDoS-safe Regex (obfuscation, XSS/HTML injection, spam ads)
 *  Layer 3: Bounded Fuzzy Matching (Levenshtein + Jaro-Winkler, skips short tokens < 5 chars)
 *  Layer 4: Context-Aware Academic & Legitimate Negative-Review Guard + pluggable SemanticModerationHook
 */
@Service
public class ProfanityFilterService {

    /** Extension hook for future local NLP / AI Moderation models. */
    public interface SemanticModerationHook {
        Optional<Integer> evaluateRiskDelta(String originalText, String contentType);
    }

    public record FilterResult(
            boolean flagged,
            int riskScore,
            String violationType,
            String reasonCode,
            String explanation
    ) {
        public static FilterResult clean() {
            return new FilterResult(false, 0, "NONE", "CLEAN", "Nội dung hợp lệ");
        }
    }

    private static final Pattern XSS_OR_HTML_INJECTION = Pattern.compile(
            "(?i)(<script\\b|<iframe\\b|<object\\b|<embed\\b|<svg\\b[^>]*on\\w+=|javascript:|onerror\\s*=|onload\\s*=|document\\.cookie)");

    private static final Pattern PROMO_SPAM_LINKS = Pattern.compile(
            "(?i)(https?://(?:t\\.me|zalo\\.me|bit\\.ly|tinyurl\\.com|shopee\\.vn)/\\S+|\\b(?:nha cai|ca do|tai xiu|no hu|vay von sieu toc|kiem tien tai nha|inbox zalo)\\b)");

    /** ReDoS-safe linear regex catching symbol-masked / leetspeak / interleaved profanity (e.g., f@ck, f*ck, d!t me, v.c.l, đ.m, n.g.u). */
    private static final Pattern OBFUSCATED_PROFANITY = Pattern.compile(
            "(?i)(?:^|[^a-z0-9])("
            + "f[@*!#$%u0oa]ck|sh[!1*@i]t|b[!1*@i]tch|a[$5s]sh[o0]le"
            + "|d[!1*@]t\\s*m[e3]|d[*@]m[a@]"
            + "|v[\\s._*-]+c[\\s._*-]+l|v[\\s._*-]+k[\\s._*-]+l|d[\\s._*-]+c[\\s._*-]+m|c[\\s._*-]+l[\\s._*-]+m|d[\\s._*-]+m[\\s._*-]+m"
            + "|d[._*-]+m|v[._*-]+l|d[._*-]+u|d[._*-]+i[._*-]+t|d[._*-]+e[._*-]+o|l[._*-]+o[._*-]+n|c[._*-]+a[._*-]+c|n[._*-]+g[._*-]+u"
            + "|l[*@!0]n|c[*@!]c|d[*@!]t"
            + ")(?:$|[^a-z0-9])");

    /** Accented Vietnamese direct insult check (preserves diacritics so "ngủ/ngũ/ngụ/người/nguồn" are NEVER touched). */
    private static final Pattern ACCENTED_VIETNAMESE_INSULT = Pattern.compile(
            "(?iu)(?:^|[^\\p{L}\\p{N}])("
            + "ngu+"
            + "|(?:khóa|câm|im|ngậm|đóng)\\s+(?:mõm|mồm)"
            + "|(?:đồ|thằng|con|lũ|bọn|cho|như)\\s+chó+"
            + "|đần(?:\\s+độn)?|thiểu\\s+năng|súc\\s+vật|mất\\s+dạy|vô\\s+học|khốn\\s+nạn|rác\\s+rưởi|rẻ\\s+rách"
            + ")(?:$|[^\\p{L}\\p{N}])");

    /** Collapses any 2+ repeated letters (e.g., "nguu" -> "ngu", "dmm" -> "dm") for insult regex matching. */
    private static final Pattern COLLAPSE_REPEATED_LETTERS = Pattern.compile("([a-z])\\1+");

    /** ReDoS-safe Layer 2d pattern catching Vietnamese & English personal insults, harassment, and threats. */
    private static final Pattern INSULT_HARASSMENT_PATTERN = Pattern.compile(
            "(?i)(?:^|\\b)(?:"
            + "(?:sao\\s+)?(?:may|mi|bot|ai|chatbot|con\\s+ai|thang\\s+bot|tac\\s+gia|nguoi\\s+viet|nguoi\\s+dang(?:\\s+tai)?|admin|do|thang|con)\\s+"
            + "(?:tra\\s+loi\\s+|viet\\s+|lam\\s+|tai\\s+lieu\\s+nay\\s+)?(?:ngu|dan|dan\\s+don|oc\\s+cho|oc\\s+lon|oc\\s+bo|suc\\s+vat|cho\\s+de|vo\\s+dung|phe\\s+vat|phe|rac\\s+ruoi|rac|dien|khung|ngao|dot|kem\\s+coi|mat\\s+day|vo\\s+hoc|vo\\s+van\\s+hoa|bo\\s+lao|khon\\s+nan|lua\\s+dao|nhu\\s+cut|nhu\\s+rac|nhu\\s+lon|nhu\\s+cac)"
            + "|tra\\s+loi\\s+(?:ngu|nhu\\s+cut|nhu\\s+rac|nhu\\s+lon|nhu\\s+cac|nhu\\s+cho)"
            + "|cho\\s+cho\\s+(?:viet|doc|lam|xem|an|nghe)"
            + "|(?:ngu\\s+vay|ngu\\s+the|ngu\\s+vai|ngu\\s+qua|ngu\\s+lam|ngu\\s+nhu|ngu\\s+vl|ngu\\s+vcl|ngu\\s+ngoc|ngu\\s+si|ngu\\s+dot|ngu\\s+xuan|ngu\\s+xuon|dan\\s+don|thieu\\s+nang|nao\\s+phang|re\\s+rach|do\\s+ngu|thang\\s+ngu|con\\s+ngu|bot\\s+ngu|ai\\s+ngu|oc\\s+cho|oc\\s+lon|oc\\s+bo|suc\\s+vat|cho\\s+de|phe\\s+vat|vo\\s+dung\\s+vai|mat\\s+day|vo\\s+hoc|vo\\s+van\\s+hoa|bo\\s+lao|khon\\s+nan|ban\\s+thiu|rac\\s+ruoi|cut\\s+di|bien\\s+di|di\\s+chet|chet\\s+quach|chet\\s+di|chet\\s+me|tu\\s+tu\\s+di)"
            + "|(?:stupid|idiot|dumb|moron|retard|useless|trash|garbage|pathetic|scumbag)\\s+(?:bot|ai|chatbot|assistant|author|doc|file|person|app|system)"
            + "|(?:you\\s+are|u\\s+r|ur|youre)\\s+(?:so\\s+|such\\s+a\\s+)?(?:stupid|dumb|idiot|moron|useless|trash|garbage|pathetic)"
            + "|(?:shut\\s+up|go\\s+die|kill\\s+yourself|fuck\\s+off)"
            + ")(?:\\b|$)");

    private static final Pattern CONSTRUCTIVE_NEGATIVE_FEEDBACK = Pattern.compile(
            "(?i)\\b(khong dep|qua kem|kem chat luong|giao hang cham|dau chan|khong hai long|doi tra|hoan tien|kho hieu|mo nhat|thieu vi du|tai lieu cu|file loi|khong ro rang|can bo sung)\\b");

    private final ModerationPolicyService policyService;

    public ProfanityFilterService(ModerationPolicyService policyService) {
        this.policyService = policyService;
    }

    public FilterResult inspect(TextNormalizationService.NormalizedView view, String contentType) {
        if (view == null || view.original() == null || view.original().isBlank()) {
            return FilterResult.clean();
        }

        // Layer 2a: Immediate XSS / HTML Injection check on raw & clean text
        if (XSS_OR_HTML_INJECTION.matcher(view.original()).find()
                || XSS_OR_HTML_INJECTION.matcher(view.unicodeClean()).find()) {
            return new FilterResult(true, 95, "XSS_INJECTION", "XSS_DETECTED",
                    "Phát hiện mã HTML/Script không an toàn.");
        }

        // Mask whitelisted academic phrases so medical/biology/cybersecurity terms are NEVER false-blocked
        String maskedDeobf = maskWhitelist(view.deobfuscated());
        String maskedCollapsed = maskWhitelist(view.collapsedSpacing());

        int maxSeverityRisk = 0;
        String topViolationType = "NONE";
        String topReasonCode = "CLEAN";
        String topExplanation = "Nội dung hợp lệ";
        int hitCount = 0;

        // Layer 1: Dynamic Blacklist Whole-Word Matching
        List<ModerationKeywordEntity> keywords = policyService.getActiveKeywords();
        for (ModerationKeywordEntity kw : keywords) {
            if (!kw.isActive() || kw.getNormalizedTerm() == null || kw.getNormalizedTerm().isBlank()) continue;
            String term = kw.getNormalizedTerm();
            boolean matched;
            if (kw.isRegex()) {
                matched = safeRegexMatch(term, maskedDeobf);
            } else {
                matched = containsWholePhrase(maskedDeobf, term) || containsWholePhrase(maskedCollapsed, term);
                if (!matched && term.contains(" ")) {
                    String compactTerm = term.replace(" ", "");
                    if (compactTerm.length() >= 4) {
                        matched = containsWholePhrase(maskedCollapsed, compactTerm);
                    }
                }
            }
            if (matched) {
                hitCount++;
                int risk = severityToRisk(kw.getSeverity());
                if (risk > maxSeverityRisk) {
                    maxSeverityRisk = risk;
                    topViolationType = kw.getCategory();
                    topReasonCode = "KEYWORD_" + kw.getCategory();
                    topExplanation = "Phát hiện ngôn từ thuộc nhóm " + kw.getCategory();
                }
            }
        }

        // Layer 2b: Symbol-masked / leetspeak profanity regex
        if (OBFUSCATED_PROFANITY.matcher(view.foldedNoDiacritics()).find()) {
            hitCount++;
            if (85 > maxSeverityRisk) {
                maxSeverityRisk = 85;
                topViolationType = "PROFANITY";
                topReasonCode = "OBFUSCATED_PROFANITY";
                topExplanation = "Phát hiện từ ngữ thô tục được viết lách bằng ký tự đặc biệt.";
            }
        }

        // Layer 2c: Spam / Ad Links Regex
        if (PROMO_SPAM_LINKS.matcher(maskedDeobf).find()) {
            hitCount++;
            if (70 > maxSeverityRisk) {
                maxSeverityRisk = 70;
                topViolationType = "SPAM_AD";
                topReasonCode = "PROMO_AD_LINK";
                topExplanation = "Phát hiện đường dẫn hoặc nội dung quảng cáo không phù hợp.";
            }
        }

        // Layer 2c-accented: Diacritic-preserving Vietnamese insult check (catches standalone "ngu"/"nguu", "khóa mõm", "cho chó", etc.)
        if (ACCENTED_VIETNAMESE_INSULT.matcher(view.unicodeClean()).find()) {
            hitCount++;
            if (85 > maxSeverityRisk) {
                maxSeverityRisk = 85;
                topViolationType = "INSULT_ABUSE";
                topReasonCode = "VIETNAMESE_INSULT";
                topExplanation = "Phát hiện ngôn từ xúc phạm, công kích cá nhân.";
            }
        }

        // Layer 2d: Personal Insult, Harassment & Threat Regex (on deobfuscated, collapsed-spacing & repeated-letter views)
        String collapsedRepeats = COLLAPSE_REPEATED_LETTERS.matcher(maskedDeobf).replaceAll("$1");
        if (INSULT_HARASSMENT_PATTERN.matcher(maskedDeobf).find()
                || INSULT_HARASSMENT_PATTERN.matcher(maskedCollapsed).find()
                || INSULT_HARASSMENT_PATTERN.matcher(collapsedRepeats).find()) {
            hitCount++;
            if (75 > maxSeverityRisk) {
                maxSeverityRisk = 75;
                topViolationType = "INSULT_ABUSE";
                topReasonCode = "INSULT_HARASSMENT";
                topExplanation = "Phát hiện ngôn từ xúc phạm, công kích hoặc thiếu tôn trọng.";
            }
        }

        // Layer 3: Bounded Fuzzy Matching (ONLY for tokens >= 5 chars against single-word keywords >= 5 chars)
        if (maxSeverityRisk < 60) {
            String[] tokens = maskedDeobf.split("[^a-z0-9]+");
            for (String token : tokens) {
                if (token.length() < 5) continue; // Guard against Vietnamese short-word false positives
                for (ModerationKeywordEntity kw : keywords) {
                    if (!kw.isActive() || kw.isRegex()) continue;
                    String target = kw.getNormalizedTerm();
                    if (target.contains(" ") || target.length() < 5) continue;
                    if (Math.abs(token.length() - target.length()) > 2) continue;
                    int dist = levenshtein(token, target);
                    int maxAllowedDist = target.length() >= 8 ? 2 : 1;
                    if (dist <= maxAllowedDist && jaroWinkler(token, target) >= 0.86d) {
                        hitCount++;
                        int fuzzyRisk = Math.min(75, severityToRisk(kw.getSeverity()) - 5);
                        if (fuzzyRisk > maxSeverityRisk) {
                            maxSeverityRisk = fuzzyRisk;
                            topViolationType = kw.getCategory();
                            topReasonCode = "FUZZY_" + kw.getCategory();
                            topExplanation = "Phát hiện từ ngữ cố tình viết lệch chuẩn thuộc nhóm " + kw.getCategory();
                        }
                    }
                }
            }
        }

        // Layer 4: Context-aware check — legitimate negative reviews without profanity stay 100% ALLOW
        if (maxSeverityRisk == 0 && CONSTRUCTIVE_NEGATIVE_FEEDBACK.matcher(view.foldedNoDiacritics()).find()) {
            return FilterResult.clean();
        }

        if (maxSeverityRisk == 0) {
            return FilterResult.clean();
        }

        // Bounded multi-signal boost (never exceeds 100, capped at +15)
        int finalRisk = Math.min(100, maxSeverityRisk + Math.min(15, Math.max(0, hitCount - 1) * 5));
        return new FilterResult(true, finalRisk, topViolationType, topReasonCode, topExplanation);
    }

    public boolean matchesInsultHarassment(TextNormalizationService.NormalizedView view) {
        if (view == null || view.original() == null || view.original().isBlank()) return false;
        String maskedDeobf = maskWhitelist(view.deobfuscated());
        String maskedCollapsed = maskWhitelist(view.collapsedSpacing());
        return INSULT_HARASSMENT_PATTERN.matcher(maskedDeobf).find()
                || INSULT_HARASSMENT_PATTERN.matcher(maskedCollapsed).find();
    }

    private String maskWhitelist(String text) {
        if (text == null || text.isEmpty()) return "";
        String working = text;
        for (String safeTerm : policyService.getActiveWhitelistTerms()) {
            if (safeTerm.length() >= 3 && working.contains(safeTerm)) {
                working = working.replace(safeTerm, " ");
            }
        }
        return working;
    }

    private boolean containsWholePhrase(String text, String phrase) {
        if (text == null || text.isEmpty() || phrase == null || phrase.isEmpty()) return false;
        // Boundary-checked match prevents substring false positives on valid Vietnamese words
        Pattern p = Pattern.compile("(?:^|[^a-z0-9])" + Pattern.quote(phrase) + "(?:$|[^a-z0-9])");
        return p.matcher(text).find();
    }

    private boolean safeRegexMatch(String regex, String text) {
        try {
            if (regex.length() > 100) return false; // Guard against overly complex ReDoS patterns
            return Pattern.compile(regex, Pattern.CASE_INSENSITIVE).matcher(text).find();
        } catch (Exception e) {
            return false;
        }
    }

    private int severityToRisk(String severity) {
        return switch (severity == null ? "HIGH" : severity.toUpperCase(Locale.ROOT)) {
            case "CRITICAL" -> 90;
            case "HIGH" -> 70;
            case "MEDIUM" -> 45;
            default -> 25;
        };
    }

    static int levenshtein(String a, String b) {
        int[] prev = new int[b.length() + 1];
        int[] curr = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            curr[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                curr[j] = Math.min(Math.min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] tmp = prev; prev = curr; curr = tmp;
        }
        return prev[b.length()];
    }

    static double jaroWinkler(String s1, String s2) {
        if (s1.equals(s2)) return 1.0d;
        int len1 = s1.length(), len2 = s2.length();
        int matchDist = Math.max(0, Math.max(len1, len2) / 2 - 1);
        boolean[] m1 = new boolean[len1];
        boolean[] m2 = new boolean[len2];
        int matches = 0;
        for (int i = 0; i < len1; i++) {
            int start = Math.max(0, i - matchDist);
            int end = Math.min(i + matchDist + 1, len2);
            for (int j = start; j < end; j++) {
                if (m2[j] || s1.charAt(i) != s2.charAt(j)) continue;
                m1[i] = true; m2[j] = true; matches++; break;
            }
        }
        if (matches == 0) return 0.0d;
        int t = 0, k = 0;
        for (int i = 0; i < len1; i++) {
            if (!m1[i]) continue;
            while (!m2[k]) k++;
            if (s1.charAt(i) != s2.charAt(k)) t++;
            k++;
        }
        double m = matches;
        double jaro = (m / len1 + m / len2 + (m - t / 2.0d) / m) / 3.0d;
        int prefix = 0;
        for (int i = 0; i < Math.min(4, Math.min(len1, len2)); i++) {
            if (s1.charAt(i) == s2.charAt(i)) prefix++; else break;
        }
        return jaro + prefix * 0.1d * (1.0d - jaro);
    }
}
