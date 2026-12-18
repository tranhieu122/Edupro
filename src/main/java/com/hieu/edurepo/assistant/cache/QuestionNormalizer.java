package com.hieu.edurepo.assistant.cache;

import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Normalizes user questions for Exact Match hashing and extracts strict semantic constraints
 * (versions, durations, numbers, negation/question frame, programming languages, topic)
 * without altering factual meaning.
 */
@Component
public class QuestionNormalizer {

    private static final Pattern MULTI_SPACE = Pattern.compile("\\s+");
    private static final Pattern TRAILING_PUNCT = Pattern.compile("[?!.,;:…]+$");
    private static final Pattern LEADING_PUNCT = Pattern.compile("^[?!.,;:…]+");
    private static final Pattern SAFE_PUNCT = Pattern.compile("[\"'`“”‘’()\\[\\]{}]");
    private static final Pattern VERSION_PATTERN = Pattern.compile(
            "(?i)\\b(spring\\s*boot|spring|java|jdk|python|node(?:js)?|react|angular|vue|mysql|postgres(?:ql)?|docker|kubernetes|k8s|gpt|dotnet|\\.net|c#|c\\+\\+|typescript|javascript|php|laravel|go|golang|rust)\\s*v?(\\d+(?:\\.\\d+)*)\\b");
    private static final Pattern STANDALONE_VERSION_PATTERN = Pattern.compile("(?i)\\bv(\\d+(?:\\.\\d+)+)\\b");
    private static final Pattern DURATION_PATTERN = Pattern.compile(
            "(?i)\\b(\\d+)\\s*(ngày|ngay|tuần|tuan|tháng|thang|năm|nam|giờ|gio|phút|phut|day|days|week|weeks|month|months|year|years|hour|hours)\\b");
    private static final Pattern NUMBER_PATTERN = Pattern.compile("\\b\\d+(?:[.,]\\d+)?\\b");
    private static final Pattern VIETNAMESE_DIACRITICS = Pattern.compile("[àáạảãâầấậẩẫăằắặẳẵèéẹẻẽêềếệểễìíịỉĩòóọỏõôồốộổỗơờớợởỡùúụủũưừứựửữỳýỵỷỹđ]");

    private static final Map<String, String> LANGUAGE_ALIASES = Map.ofEntries(
            Map.entry("java", "java"),
            Map.entry("spring boot", "spring_boot"),
            Map.entry("springboot", "spring_boot"),
            Map.entry("spring mvc", "spring_mvc"),
            Map.entry("springmvc", "spring_mvc"),
            Map.entry("spring security", "spring_security"),
            Map.entry("springsecurity", "spring_security"),
            Map.entry("spring framework", "spring_framework"),
            Map.entry("spring data", "spring_data"),
            Map.entry("hibernate", "hibernate"),
            Map.entry("jpa", "jpa"),
            Map.entry("servlet", "servlet"),
            Map.entry("tomcat", "tomcat"),
            Map.entry("quarkus", "quarkus"),
            Map.entry("micronaut", "micronaut"),
            Map.entry("jwt", "jwt"),
            Map.entry("oauth2", "oauth2"),
            Map.entry("oauth", "oauth"),
            Map.entry("graphql", "graphql"),
            Map.entry("grpc", "grpc"),
            Map.entry("redis", "redis"),
            Map.entry("kafka", "kafka"),
            Map.entry("elasticsearch", "elasticsearch"),
            Map.entry("mongodb", "mongodb"),
            Map.entry("oracle", "oracle"),
            Map.entry("python", "python"),
            Map.entry("fastapi", "fastapi"),
            Map.entry("django", "django"),
            Map.entry("flask", "flask"),
            Map.entry("javascript", "javascript"),
            Map.entry("typescript", "typescript"),
            Map.entry("nextjs", "nextjs"),
            Map.entry("nestjs", "nestjs"),
            Map.entry("c++", "cpp"),
            Map.entry("c#", "csharp"),
            Map.entry("golang", "go"),
            Map.entry("rust", "rust"),
            Map.entry("php", "php"),
            Map.entry("laravel", "laravel"),
            Map.entry("sql", "sql"),
            Map.entry("mysql", "mysql"),
            Map.entry("postgresql", "postgresql"),
            Map.entry("docker", "docker"),
            Map.entry("kubernetes", "kubernetes"),
            Map.entry("k8s", "kubernetes"),
            Map.entry("react", "react"),
            Map.entry("angular", "angular"),
            Map.entry("vue", "vue"),
            Map.entry("linux", "linux"),
            Map.entry("git", "git")
    );

    public record SemanticConstraints(
            Set<String> techVersions,
            Set<String> durations,
            Set<String> numbers,
            String questionFrame,
            boolean hasNegation,
            Set<String> technologies,
            String language,
            String topic,
            String skillLevel
    ) {
        public SemanticConstraints(
                Set<String> techVersions,
                Set<String> durations,
                Set<String> numbers,
                String questionFrame,
                boolean hasNegation,
                Set<String> technologies,
                String language,
                String topic
        ) {
            this(techVersions, durations, numbers, questionFrame, hasNegation, technologies, language, topic, "ANY");
        }
    }

    public String normalize(String raw) {
        if (raw == null) return "";
        String s = Normalizer.normalize(raw, Normalizer.Form.NFC)
                .replace('\u00A0', ' ')
                .trim()
                .toLowerCase(Locale.ROOT);
        s = SAFE_PUNCT.matcher(s).replaceAll(" ");
        s = MULTI_SPACE.matcher(s).replaceAll(" ").trim();
        s = LEADING_PUNCT.matcher(s).replaceAll("").trim();
        s = TRAILING_PUNCT.matcher(s).replaceAll("").trim();
        s = MULTI_SPACE.matcher(s).replaceAll(" ").trim();
        return s;
    }

    public String stripDiacritics(String text) {
        if (text == null || text.isEmpty()) return "";
        String nfd = Normalizer.normalize(text.toLowerCase(Locale.ROOT), Normalizer.Form.NFD);
        String stripped = nfd.replaceAll("\\p{InCombiningDiacriticalMarks}+", "")
                .replace('đ', 'd');
        return MULTI_SPACE.matcher(stripped).replaceAll(" ").trim();
    }

    public String detectLanguage(String normalized) {
        if (normalized == null || normalized.isBlank()) return "vi";
        if (VIETNAMESE_DIACRITICS.matcher(normalized).find()) return "vi";
        String folded = stripDiacritics(normalized);
        if (folded.matches(".*\\b(la gi|nhu the nao|huong dan|lo trinh|hoc|tai sao|khong|co the|toi muon|gioi thieu|sach|khoa hoc|tai lieu)\\b.*")) {
            return "vi";
        }
        return "en";
    }

    public SemanticConstraints extractConstraints(String rawQuestion) {
        String norm = normalize(rawQuestion);
        String folded = stripDiacritics(norm);

        Set<String> techVersions = new TreeSet<>();
        Matcher vm = VERSION_PATTERN.matcher(folded);
        while (vm.find()) {
            String tech = vm.group(1).replaceAll("\\s+", "_").toLowerCase(Locale.ROOT);
            techVersions.add(tech + ":" + vm.group(2));
        }
        Matcher svm = STANDALONE_VERSION_PATTERN.matcher(folded);
        while (svm.find()) {
            techVersions.add("v:" + svm.group(1));
        }

        Set<String> durations = new TreeSet<>();
        Matcher dm = DURATION_PATTERN.matcher(folded);
        while (dm.find()) {
            String unit = normalizeDurationUnit(dm.group(2));
            durations.add(dm.group(1) + "_" + unit);
        }

        Set<String> numbers = new TreeSet<>();
        Matcher nm = NUMBER_PATTERN.matcher(folded);
        while (nm.find()) {
            numbers.add(nm.group());
        }

        boolean hasNegation = detectNegation(folded);
        String frame = detectQuestionFrame(folded, hasNegation);
        Set<String> technologies = detectTechnologies(folded);
        String language = detectLanguage(norm);
        String topic = detectTopic(folded, technologies);
        String skillLevel = detectSkillLevel(folded);

        return new SemanticConstraints(
                Collections.unmodifiableSet(techVersions),
                Collections.unmodifiableSet(durations),
                Collections.unmodifiableSet(numbers),
                frame,
                hasNegation,
                Collections.unmodifiableSet(technologies),
                language,
                topic,
                skillLevel
        );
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

    public String buildQuestionHash(String normalizedQuestion) {
        return sha256(normalizedQuestion);
    }

    public String buildCompositeCacheKey(
            String questionHash,
            String accessScope,
            String intent,
            String language,
            String knowledgeVersion,
            String promptVersion,
            String modelVersion
    ) {
        return buildCompositeCacheKey(
                questionHash, accessScope, intent, language,
                knowledgeVersion, promptVersion, modelVersion, ""
        );
    }

    public String buildCompositeCacheKey(
            String questionHash,
            String accessScope,
            String intent,
            String language,
            String knowledgeVersion,
            String promptVersion,
            String modelVersion,
            String embeddingVersion
    ) {
        String joined = String.join("|",
                safe(questionHash),
                safe(accessScope),
                safe(intent),
                safe(language),
                safe(knowledgeVersion),
                safe(promptVersion),
                safe(modelVersion),
                safe(embeddingVersion));
        return sha256(joined);
    }

    private String normalizeDurationUnit(String rawUnit) {
        return switch (rawUnit.toLowerCase(Locale.ROOT)) {
            case "ngay", "ngày", "day", "days" -> "day";
            case "tuan", "tuần", "week", "weeks" -> "week";
            case "thang", "tháng", "month", "months" -> "month";
            case "nam", "năm", "year", "years" -> "year";
            case "gio", "giờ", "hour", "hours" -> "hour";
            default -> "min";
        };
    }

    private boolean detectNegation(String folded) {
        // Distinguish real negation ("khong ho tro", "tai sao khong", "does not", "cannot")
        // from Vietnamese yes/no suffix "... khong" ("co ho tro ... khong")
        if (folded.matches(".*\\b(khong ho tro|khong nen|khong the|khong dung|khong phai|khong co|khong cho phep|tai sao khong|vi sao khong|cannot|can't|does not|doesn't|do not|don't|never|without|avoid)\\b.*")) {
            return true;
        }
        return false;
    }

    private String detectQuestionFrame(String folded, boolean hasNegation) {
        if (folded.matches(".*\\b(tai sao|vi sao|ly do|nguyen nhan|why)\\b.*")) {
            return hasNegation ? "WHY_NOT" : "WHY";
        }
        if (folded.matches(".*\\b(so sanh|khac nhau|khac biet|vs|versus|compare|difference between)\\b.*")) {
            return "COMPARE";
        }
        if (folded.matches(".*\\b(co ho tro|co the|co nen|co phai|does .* support|can .*|is it possible)\\b.*")
                && folded.matches(".*\\b(khong|chua|hay khong)\\b\\s*$")) {
            return "YES_NO";
        }
        if (folded.matches(".*\\b(lo trinh|hoc .* nhu the nao|nen hoc|bat dau hoc|tro thanh|roadmap|learning path|how to learn|become a)\\b.*")) {
            return "ROADMAP";
        }
        if (folded.matches(".*\\b(la gi|giai thich|khai niem|dinh nghia|what is|explain|define)\\b.*")) {
            return "DEFINITION";
        }
        if (folded.matches(".*\\b(gioi thieu|de xuat|goi y|recommend|best books|best courses|tai lieu|sach|khoa hoc)\\b.*")) {
            return "RECOMMEND";
        }
        if (folded.matches(".*\\b(loi|fix|debug|error|exception|khac phuc|sua loi)\\b.*")) {
            return "TROUBLESHOOT";
        }
        return "GENERAL";
    }

    private Set<String> detectTechnologies(String folded) {
        Set<String> found = new TreeSet<>();
        for (var entry : LANGUAGE_ALIASES.entrySet()) {
            String key = entry.getKey();
            if (key.contains("+") || key.contains("#")) {
                if (folded.contains(key)) found.add(entry.getValue());
            } else if (Pattern.compile("(?i)(?:^|[^a-z0-9_])" + Pattern.quote(key) + "(?:$|[^a-z0-9_])").matcher(folded).find()) {
                found.add(entry.getValue());
            }
        }
        return found;
    }

    private String detectSkillLevel(String folded) {
        if (folded.matches(".*\\b(nguoi moi|moi bat dau|chua biet gi|tu con so 0|co ban|beginner|newbie|fresher|basic)\\b.*")) {
            return "BEGINNER";
        }
        if (folded.matches(".*\\b(nang cao|chuyen sau|senior|production|advanced|kien truc|microservices|toi uu hieu nang)\\b.*")) {
            return "ADVANCED";
        }
        if (folded.matches(".*\\b(trung cap|intermediate|middle)\\b.*")) {
            return "INTERMEDIATE";
        }
        return "ANY";
    }

    private String detectTopic(String folded, Set<String> technologies) {
        if (technologies.contains("spring_boot")) return "Spring Boot";
        if (technologies.contains("java")) return "Java";
        if (technologies.contains("python")) return "Python";
        if (technologies.contains("mysql") || technologies.contains("postgresql") || technologies.contains("sql")) return "Cơ sở dữ liệu";
        if (technologies.contains("docker") || technologies.contains("kubernetes")) return "DevOps";
        if (technologies.contains("react") || technologies.contains("angular") || technologies.contains("vue")
                || technologies.contains("javascript") || technologies.contains("typescript")) return "Frontend / Web";
        if (folded.matches(".*\\b(ai|machine learning|deep learning|tri tue nhan tao|rag|llm)\\b.*")) return "AI & Machine Learning";
        if (folded.matches(".*\\b(mang may tinh|network|http|tcp|bao mat|security)\\b.*")) return "Mạng & Bảo mật";
        if (folded.matches(".*\\b(cau truc du lieu|giai thuat|thuat toan|algorithm|dsa)\\b.*")) return "Cấu trúc dữ liệu & Giải thuật";
        return "Kiến thức chung";
    }

    private String safe(String v) {
        return v == null ? "" : v.trim();
    }
}
