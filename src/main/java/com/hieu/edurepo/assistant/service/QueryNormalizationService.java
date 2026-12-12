package com.hieu.edurepo.assistant.service;

import org.springframework.stereotype.Service;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Local Query Understanding & Normalization Service (Advanced RAG 5.0).
 * <ul>
 *   <li>Always preserves {@code originalQuery} untouched alongside {@code normalizedQuery}.</li>
 *   <li>Extracts & protects technical identifiers ({@code @RestController}, {@code SecurityFilterChain},
 *       {@code JpaRepository}, {@code C++}, {@code C#}, {@code .NET}, code snippets, dotted names).</li>
 *   <li>Expands safe Vietnamese & English tech abbreviations and light spelling mistakes locally
 *       with zero LLM calls and without altering variable names or exact quoted searches.</li>
 * </ul>
 */
@Service
public class QueryNormalizationService {

    public record NormalizedQuery(
            String originalQuery,
            String normalizedQuery,
            String foldedQuery,
            String detectedLanguage,
            Set<String> technicalIdentifiers,
            Set<String> exactQuotedPhrases,
            List<String> expandedConcepts,
            boolean hasTechnicalIdentifiers,
            boolean multiObjective
    ) {}

    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");
    private static final Pattern QUOTED = Pattern.compile("[\"“]([^\"”]{2,120})[\"”]");
    private static final Pattern CODE_SPAN = Pattern.compile("`([^`]{1,120})`");
    private static final Pattern ANNOTATION = Pattern.compile("@[A-Za-z_][A-Za-z0-9_]*");
    private static final Pattern CAMEL_CASE_ID = Pattern.compile("\\b(?:[A-Z][a-z0-9]+){2,}[A-Za-z0-9]*\\b|\\b[a-z]+[A-Z][A-Za-z0-9]+\\b");
    private static final Pattern METHOD_CALL = Pattern.compile("\\b[A-Za-z_][A-Za-z0-9_]*\\(\\)");
    private static final Pattern SPECIAL_TECH = Pattern.compile("(?i)(?:^|(?<=\\s))(?:c\\+\\+|c#|\\.net|node\\.js|next\\.js|vue\\.js|spring\\s*boot\\s*\\d+(?:\\.\\d+)?|oauth\\s*2(?:\\.0)?)(?=$|[\\s,.;:?!)/])");
    private static final Pattern VIETNAMESE_CHARS = Pattern.compile("[àáảãạăằắẳẵặâầấẩẫậđèéẻẽẹêềếểễệìíỉĩịòóỏõọôồốổỗộơờớởỡợùúủũụưừứửữựỳýỷỹỵ]", Pattern.CASE_INSENSITIVE);
    private static final Pattern ENGLISH_CUE = Pattern.compile("(?i)\\b(what|how|why|explain|compare|difference|between|which|where|when|works|does|implement|architecture|tutorial)\\b");
    private static final Pattern MULTI_OBJECTIVE_CUE = Pattern.compile(
            "(?iu)(?:,|;|\bvà\b|\bva\b|\band\b|\bđồng thời\b|\bngoài ra\b).{4,}(?:giải thích|giai thich|so sánh|so sanh|ví dụ|vi du|đề xuất|de xuat|gợi ý|goi y|vai trò|vai tro|cách hoạt động|cach hoat dong|ưu nhược|uu nhuoc|compare|explain|example|recommend)");

    private static final List<Map.Entry<Pattern, String>> SAFE_NORMALIZATIONS = List.of(
            Map.entry(Pattern.compile("(?i)\\bspringboot\\b"), "Spring Boot"),
            Map.entry(Pattern.compile("(?i)\\bsprign\\s*boot\\b"), "Spring Boot"),
            Map.entry(Pattern.compile("(?i)\\bspringmvc\\b"), "Spring MVC"),
            Map.entry(Pattern.compile("(?i)\\bspringsecurity\\b"), "Spring Security"),
            Map.entry(Pattern.compile("(?i)\\bspring\\s+security\\s+jwt\\b"), "Spring Security JWT"),
            Map.entry(Pattern.compile("(?i)\\bjavasript\\b|\\bjavascirpt\\b"), "JavaScript"),
            Map.entry(Pattern.compile("(?i)\\btypesript\\b"), "TypeScript"),
            Map.entry(Pattern.compile("(?i)\\bpyhton\\b|\\bpytohn\\b"), "Python"),
            Map.entry(Pattern.compile("(?i)\\bdatabse\\b|\\bdatbase\\b"), "database"),
            Map.entry(Pattern.compile("(?i)\\bkubernets\\b|\\bkuberntes\\b"), "Kubernetes"),
            Map.entry(Pattern.compile("(?i)\\bhybernate\\b"), "Hibernate"),
            Map.entry(Pattern.compile("(?i)\\bpostgressql\\b|\\bpostgre\\b"), "PostgreSQL"),
            Map.entry(Pattern.compile("(?i)\\brestapi\\b"), "REST API"),
            Map.entry(Pattern.compile("(?i)\\bctdl\\s*&\\s*gt\\b|\\bctdlgt\\b"), "cấu trúc dữ liệu và giải thuật"),
            Map.entry(Pattern.compile("(?i)\\bctdl\\b"), "cấu trúc dữ liệu"),
            Map.entry(Pattern.compile("(?i)\\bcsdl\\b"), "cơ sở dữ liệu"),
            Map.entry(Pattern.compile("(?i)\\bhdh\\b"), "hệ điều hành"),
            Map.entry(Pattern.compile("(?i)\\bmmt\\b"), "mạng máy tính"),
            Map.entry(Pattern.compile("(?i)\\bttnt\\b"), "trí tuệ nhân tạo"),
            Map.entry(Pattern.compile("(?i)\\bcntt\\b"), "công nghệ thông tin"),
            Map.entry(Pattern.compile("(?i)\\bk8s\\b"), "Kubernetes")
    );

    public NormalizedQuery normalize(String rawQuery) {
        if (rawQuery == null || rawQuery.isBlank()) {
            return new NormalizedQuery("", "", "", "vi", Set.of(), Set.of(), List.of(), false, false);
        }
        String original = Normalizer.normalize(rawQuery, Normalizer.Form.NFC).replace('\u00A0', ' ').strip();

        // 1. Extract quoted phrases and code spans BEFORE any rewrite so exact terms are never lost
        Set<String> quoted = new LinkedHashSet<>();
        Matcher qm = QUOTED.matcher(original);
        while (qm.find()) {
            String phrase = qm.group(1).strip();
            if (!phrase.isEmpty()) quoted.add(phrase);
        }

        Set<String> identifiers = new LinkedHashSet<>();
        Matcher csm = CODE_SPAN.matcher(original);
        while (csm.find()) {
            String id = csm.group(1).strip();
            if (!id.isEmpty()) identifiers.add(id);
        }
        Matcher am = ANNOTATION.matcher(original);
        while (am.find()) identifiers.add(am.group());
        Matcher cm = CAMEL_CASE_ID.matcher(original);
        while (cm.find()) {
            String cand = cm.group();
            // Avoid plain Vietnamese/English title-case sentences; keep real code identifiers
            if (!isCommonNonIdentifier(cand)) identifiers.add(cand);
        }
        Matcher mm = METHOD_CALL.matcher(original);
        while (mm.find()) identifiers.add(mm.group());
        Matcher sm = SPECIAL_TECH.matcher(original);
        while (sm.find()) identifiers.add(sm.group().strip());

        // 2. Apply safe, local expansions OUTSIDE backtick code spans and quotes
        String normalized = normalizeOutsideProtectedSpans(original);
        List<String> expandedConcepts = new ArrayList<>();
        String origFolded = fold(original);
        String normFolded = fold(normalized);
        if (!origFolded.equals(normFolded)) {
            expandedConcepts.add(normalized);
        }
        if (origFolded.matches(".*\\bdi\\b.*") && origFolded.matches(".*\\b(spring|java|bean|ioc|autowired|controller|service)\\b.*")) {
            expandedConcepts.add("Dependency Injection");
        }
        if (origFolded.matches(".*\\bioc\\b.*") && origFolded.matches(".*\\b(spring|java|bean|di|container)\\b.*")) {
            expandedConcepts.add("Inversion of Control");
        }

        String lang = detectLanguage(original);
        boolean multiObjective = MULTI_OBJECTIVE_CUE.matcher(normalized).find();

        return new NormalizedQuery(
                original,
                normalized,
                normFolded,
                lang,
                Collections.unmodifiableSet(identifiers),
                Collections.unmodifiableSet(quoted),
                List.copyOf(expandedConcepts),
                !identifiers.isEmpty(),
                multiObjective
        );
    }

    private String normalizeOutsideProtectedSpans(String input) {
        // Protect backtick code spans and double-quoted literals verbatim
        List<String> protectedTokens = new ArrayList<>();
        StringBuilder masked = new StringBuilder();
        Pattern protectedPattern = Pattern.compile("`[^`]+`|\"[^\"]+\"");
        Matcher m = protectedPattern.matcher(input);
        int last = 0;
        while (m.find()) {
            masked.append(input, last, m.start());
            String placeholder = "__PROTECTED_SPAN_" + protectedTokens.size() + "__";
            protectedTokens.add(m.group());
            masked.append(placeholder);
            last = m.end();
        }
        masked.append(input, last, input.length());

        String working = WHITESPACE.matcher(masked.toString()).replaceAll(" ").strip();
        for (var rule : SAFE_NORMALIZATIONS) {
            working = rule.getKey().matcher(working).replaceAll(Matcher.quoteReplacement(rule.getValue()));
        }
        working = WHITESPACE.matcher(working).replaceAll(" ").strip();

        for (int i = 0; i < protectedTokens.size(); i++) {
            working = working.replace("__PROTECTED_SPAN_" + i + "__", protectedTokens.get(i));
        }
        return working;
    }

    public static String fold(String value) {
        if (value == null || value.isBlank()) return "";
        String nfd = Normalizer.normalize(value.toLowerCase(Locale.ROOT), Normalizer.Form.NFD);
        return WHITESPACE.matcher(MARKS.matcher(nfd).replaceAll("").replace('đ', 'd')).replaceAll(" ").strip();
    }

    private static String detectLanguage(String text) {
        boolean hasVi = VIETNAMESE_CHARS.matcher(text).find();
        boolean hasEn = ENGLISH_CUE.matcher(text).find();
        if (hasVi && hasEn) return "mixed";
        if (hasVi) return "vi";
        String folded = fold(text);
        if (folded.matches(".*\\b(la gi|nhu the nao|the nao|vai tro|tai sao|vi sao|so sanh|giai thich|co so du lieu|cau truc du lieu|tai lieu)\\b.*")) {
            return hasEn ? "mixed" : "vi";
        }
        return hasEn ? "en" : "vi";
    }

    private static boolean isCommonNonIdentifier(String token) {
        return Set.of("SpringBoot", "JavaScript", "TypeScript", "MySQL", "PostgreSQL", "MongoDB", "EduRepo").contains(token)
                ? false
                : token.length() < 4;
    }
}
