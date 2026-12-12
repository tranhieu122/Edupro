package com.hieu.edurepo.assistant.orchestration;

import org.springframework.stereotype.Service;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Deterministic, low-latency Multi-Intent Classification Engine (Phase 8.2).
 * Detects primary + secondary intents, complexity score, language, and whether RAG is genuinely needed.
 */
@Service
public class MultiIntentClassifier {

    public record ClassificationResult(
            EnhancedIntent primaryIntent,
            List<EnhancedIntent> secondaryIntents,
            double confidence,
            boolean requiresRag,
            boolean requiresMentor,
            boolean mayUseWebResearch,
            String detectedLanguage,
            int complexityScore
    ) {
        public List<EnhancedIntent> allIntents() {
            List<EnhancedIntent> all = new ArrayList<>();
            all.add(primaryIntent);
            all.addAll(secondaryIntents);
            return List.copyOf(all);
        }
    }

    private static final Pattern CASUAL_PATTERN = Pattern.compile(
            "^(xin chao|chao|hello|hi|hey|cam on|thank you|thanks|tam biet|bye|ban la ai|ban ten gi|ban lam duoc gi|ok|oke|duoc roi)[!.?\\s]*$");
    private static final Pattern CONTINUE_LEARNING = Pattern.compile(
            "(tiep tuc bai|hoc tiep|buoc tiep theo|phan tiep theo|hom qua minh dang hoc|continue learning|next lesson|resume roadmap)");
    private static final Pattern ROADMAP_PATTERN = Pattern.compile(
            "(lo trinh|roadmap|ke hoach hoc|hoc trong \\d+ (ngay|tuan|thang)|study plan|tu con so 0|bat dau tu dau)");
    private static final Pattern EXAM_PREP = Pattern.compile(
            "(on thi|de thi|cau hoi on tap|trac nghiem|thi giua ky|thi cuoi ky|kiem tra kien thuc|quiz|mock exam|de cuong on)");
    private static final Pattern HOMEWORK_PRACTICE = Pattern.compile(
            "(bai tap|thuc hanh|giai bai|de bai|exercise|practice problem|lab \\d|assignment|huong dan lam bai)");
    private static final Pattern CODE_ANALYSIS = Pattern.compile(
            "(phan tich code|phan tich ma nguon|review code|debug|sua loi code|loi bien dich|exception|stacktrace|nullpointer|```|public class|def |function |select .* from )");
    private static final Pattern TECH_COMPARISON = Pattern.compile(
            "(so sanh|khac nhau|khac biet|nen chon|hay la| vs | versus |uu nhuoc diem|compare |pros and cons)");
    private static final Pattern CAREER_PATTERN = Pattern.compile(
            "(nganh nghe|nghe nghiep|viec lam|co hoi nghe|muc luong|backend developer|frontend developer|data engineer|ai engineer|devops|cybersecurity|dinh huong nghe|career)");
    private static final Pattern LEARN_PROGRAMMING = Pattern.compile(
            "(hoc (java|python|php|javascript|typescript|c\\+\\+|c#|go|rust|sql|spring boot|laravel|react|node)|lap trinh (java|python|php|web|backend|frontend|di dong))");
    private static final Pattern LEARN_SUBJECT = Pattern.compile(
            "(hoc mon|mon hoc|giai tich|xac suat thong ke|cau truc du lieu|giai thuat|co so du lieu|mang may tinh|he dieu hanh|kien truc may tinh|tri tue nhan tao|hoc may|kinh te vi mo)");
    private static final Pattern DOCUMENT_EXPLAIN = Pattern.compile(
            "(giai thich tai lieu|tom tat tai lieu|tai lieu nay noi gi|chuong \\d|muc \\d|trang \\d|giai thich doan|explain this document|summarize this)");
    private static final Pattern DOCUMENT_SEARCH = Pattern.compile(
            "(tim tai lieu|co tai lieu nao|tai lieu ve|de xuat tai lieu|goi y tai lieu|de xuat hoc lieu|goi y hoc lieu|tai lieu hoc|giao trinh|bai giang|slide|ebook|pdf ve|danh sach tai lieu|search document|recommend (books?|documents?))");
    private static final Pattern SCIENTIFIC_RESEARCH = Pattern.compile(
            "(nghien cuu khoa hoc|luan van|luan an|bai bao khoa hoc|paper|ieee|springer|acm|doi|phuong phap nghien cuu|literature review|benchmark|thuc nghiem)");
    private static final Pattern VIETNAMESE_DIACRITICS = Pattern.compile("[àáảãạăằắẳẵặâầấẩẫậđèéẻẽẹêềếểễệìíỉĩịòóỏõọôồốổỗộơờớởỡợùúủũụưừứửữựỳýỷỹỵ]", Pattern.CASE_INSENSITIVE);

    public ClassificationResult classify(String rawQuestion, boolean documentScoped) {
        String text = rawQuestion == null ? "" : rawQuestion.trim();
        String lang = detectLanguage(text);
        if (text.isEmpty()) {
            return new ClassificationResult(EnhancedIntent.CASUAL_CHAT, List.of(), 0.50, false, false, false, lang, 1);
        }

        String norm = fold(text);
        if (!documentScoped && CASUAL_PATTERN.matcher(norm).matches()) {
            return new ClassificationResult(EnhancedIntent.CASUAL_CHAT, List.of(), 0.96, false, false, false, lang, 1);
        }

        LinkedHashMap<EnhancedIntent, Integer> scores = new LinkedHashMap<>();
        if (documentScoped) {
            addScore(scores, EnhancedIntent.DOCUMENT_EXPLAIN, 45);
        }
        if (CONTINUE_LEARNING.matcher(norm).find()) addScore(scores, EnhancedIntent.CONTINUE_LEARNING, 90);
        if (ROADMAP_PATTERN.matcher(norm).find()) addScore(scores, EnhancedIntent.ROADMAP_BUILD, 92);
        if (EXAM_PREP.matcher(norm).find()) addScore(scores, EnhancedIntent.EXAM_PREP, 86);
        if (HOMEWORK_PRACTICE.matcher(norm).find()) addScore(scores, EnhancedIntent.HOMEWORK_PRACTICE, 82);
        if (CODE_ANALYSIS.matcher(norm).find() || text.contains("```")) addScore(scores, EnhancedIntent.CODE_ANALYSIS, 90);
        if (TECH_COMPARISON.matcher(norm).find()) addScore(scores, EnhancedIntent.TECH_COMPARISON, 85);
        if (CAREER_PATTERN.matcher(norm).find()) addScore(scores, EnhancedIntent.CAREER_EXPLORATION, 80);
        if (LEARN_PROGRAMMING.matcher(norm).find()) addScore(scores, EnhancedIntent.LEARN_PROGRAMMING, 84);
        if (LEARN_SUBJECT.matcher(norm).find()) addScore(scores, EnhancedIntent.LEARN_SUBJECT, 78);
        if (DOCUMENT_EXPLAIN.matcher(norm).find()) addScore(scores, EnhancedIntent.DOCUMENT_EXPLAIN, 88);
        if (DOCUMENT_SEARCH.matcher(norm).find()) addScore(scores, EnhancedIntent.DOCUMENT_SEARCH, 87);
        if (SCIENTIFIC_RESEARCH.matcher(norm).find()) addScore(scores, EnhancedIntent.SCIENTIFIC_RESEARCH, 84);

        if (scores.isEmpty()) {
            scores.put(documentScoped ? EnhancedIntent.DOCUMENT_EXPLAIN : EnhancedIntent.KNOWLEDGE_QUERY, 70);
        }

        List<Map.Entry<EnhancedIntent, Integer>> ranked = scores.entrySet().stream()
                .sorted(Map.Entry.<EnhancedIntent, Integer>comparingByValue().reversed())
                .toList();

        EnhancedIntent primary = ranked.getFirst().getKey();
        int topScore = ranked.getFirst().getValue();
        List<EnhancedIntent> secondary = ranked.stream()
                .skip(1)
                .filter(e -> e.getValue() >= 65)
                .limit(3)
                .map(Map.Entry::getKey)
                .toList();

        boolean requiresRag = documentScoped
                || primary.defaultRag()
                || secondary.stream().anyMatch(EnhancedIntent::defaultRag);
        if (primary == EnhancedIntent.CASUAL_CHAT && secondary.isEmpty()) {
            requiresRag = false;
        }
        boolean requiresMentor = primary.mentorRelevant() || secondary.stream().anyMatch(EnhancedIntent::mentorRelevant);
        boolean mayUseWeb = primary.mayNeedWeb() || secondary.stream().anyMatch(EnhancedIntent::mayNeedWeb);

        int complexity = estimateComplexity(text, primary, secondary);
        double confidence = Math.min(0.98, Math.max(0.55, topScore / 100.0));

        return new ClassificationResult(primary, secondary, confidence, requiresRag, requiresMentor, mayUseWeb, lang, complexity);
    }

    private void addScore(Map<EnhancedIntent, Integer> scores, EnhancedIntent intent, int delta) {
        scores.merge(intent, delta, Integer::sum);
    }

    private int estimateComplexity(String text, EnhancedIntent primary, List<EnhancedIntent> secondary) {
        int score = 2;
        if (text.length() > 140) score += 2;
        if (text.length() > 320) score += 2;
        if (!secondary.isEmpty()) score += Math.min(2, secondary.size());
        if (primary == EnhancedIntent.SCIENTIFIC_RESEARCH
                || primary == EnhancedIntent.ROADMAP_BUILD
                || primary == EnhancedIntent.CODE_ANALYSIS
                || primary == EnhancedIntent.TECH_COMPARISON) {
            score += 2;
        }
        if (primary == EnhancedIntent.CASUAL_CHAT) {
            return 1;
        }
        return Math.min(10, score);
    }

    private String detectLanguage(String text) {
        if (text.isEmpty()) return "vi";
        if (VIETNAMESE_DIACRITICS.matcher(text).find()) return "vi";
        String lower = text.toLowerCase(Locale.ROOT);
        if (lower.matches(".*\\b(what|how|why|explain|compare|roadmap|please|document|summary)\\b.*")) {
            return "en";
        }
        return "vi";
    }

    private String fold(String text) {
        String nfd = Normalizer.normalize(text.toLowerCase(Locale.ROOT), Normalizer.Form.NFD);
        return nfd.replaceAll("\\p{InCombiningDiacriticalMarks}+", "")
                .replace('đ', 'd')
                .replaceAll("\\s+", " ")
                .trim();
    }
}
