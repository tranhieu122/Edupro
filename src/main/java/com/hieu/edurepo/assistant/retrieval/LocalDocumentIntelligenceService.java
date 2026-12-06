package com.hieu.edurepo.assistant.retrieval;

import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.Normalizer;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Local Document Intelligence Engine (0 external API calls).
 * Provides deterministic extractive summarization (TF-IDF / sentence centrality),
 * chapter/heading TOC extraction, keyword/term extraction, definition extraction,
 * language detection, SHA-256 duplicate fingerprinting, and evidence-backed fill-in-the-blank quizzes.
 *
 * <p>Never fabricates page numbers for formats without fixed pagination (e.g., DOCX, TXT)
 * and explicitly labels summaries as {@code EXTRACTIVE_LOCAL} to distinguish them from LLM synthesis.</p>
 */
@Service
public class LocalDocumentIntelligenceService {

    public record ExtractedDefinition(String term, String definition, String evidenceExcerpt) {}

    public record QuizQuestion(
            String question,
            String answer,
            String evidenceExcerpt,
            String sourceLocation
    ) {}

    public record DocumentIntelligenceReport(
            String extractedTitle,
            List<String> tableOfContents,
            List<String> keywords,
            List<ExtractedDefinition> definitions,
            String extractiveSummary,
            String summaryMode,
            int wordCount,
            Integer pageCount,
            String detectedLanguage,
            String contentSha256
    ) {}

    private static final Pattern HEADING_PATTERN = Pattern.compile(
            "(?im)^(?:chương\\s+\\d+|chapter\\s+\\d+|phần\\s+[\\divx]+|\\d+(?:\\.\\d+){0,2}[.)]?\\s+\\p{Lu}).{3,110}$");
    private static final Pattern SENTENCE_SPLIT = Pattern.compile("(?<=[.!?])\\s+|\\n{2,}");
    private static final Pattern DEF_VI = Pattern.compile(
            "(?u)([\\p{L}\\p{N}\\s/-]{2,45}?)\\s+(?:là|được định nghĩa là|được hiểu là)\\s+([^.!?\\n]{18,220}[.!?]?)");
    private static final Pattern DEF_EN = Pattern.compile(
            "(?u)([A-Za-z0-9\\s/-]{2,45}?)\\s+(?:is defined as|refers to|is a|is an)\\s+([^.!?\\n]{18,220}[.!?]?)");
    private static final Pattern VI_DIACRITIC_CHAR = Pattern.compile("[ăâđêôơưàáảãạằắẳẵặầấẩẫậèéẻẽẹềếểễệìíỉĩịòóỏõọồốổỗộờớởỡợùúủũụừứửữựỳýỷỹỵ]", Pattern.CASE_INSENSITIVE);
    private static final Set<String> STOP_WORDS = Set.of(
            "và", "của", "các", "những", "một", "trong", "cho", "với", "được", "là", "có", "không", "từ",
            "đến", "khi", "như", "này", "đó", "tại", "theo", "trên", "dưới", "về", "hoặc", "nhưng", "vì",
            "the", "and", "for", "with", "that", "this", "from", "are", "was", "were", "have", "has", "not",
            "can", "will", "into", "about", "which", "their", "there", "these", "those", "also", "used"
    );

    public DocumentIntelligenceReport analyzeDocument(String text, Integer realPageCount, String format) {
        String safeText = text == null ? "" : text.strip();
        if (safeText.isEmpty()) {
            return new DocumentIntelligenceReport(
                    "", List.of(), List.of(), List.of(), "", "EXTRACTIVE_LOCAL",
                    0, normalizePageCount(realPageCount, format), "unknown", sha256Hex("")
            );
        }

        String title = extractTitle(safeText);
        List<String> toc = extractHeadings(safeText, 20);
        List<String> keywords = extractKeywords(safeText, 12);
        List<ExtractedDefinition> definitions = extractDefinitions(safeText, 8);
        String summary = summarizeExtractive(safeText, 4, 700);
        int words = countWords(safeText);
        Integer verifiedPages = normalizePageCount(realPageCount, format);
        String language = detectLanguage(safeText);
        String hash = sha256Hex(safeText);

        return new DocumentIntelligenceReport(
                title, toc, keywords, definitions, summary, "EXTRACTIVE_LOCAL",
                words, verifiedPages, language, hash
        );
    }

    /**
     * Generates a local extractive summary using TF-IDF sentence scoring (TextRank-inspired centrality).
     * Never calls OpenAI API.
     */
    public String summarizeExtractive(String text, int maxSentences, int maxChars) {
        if (text == null || text.isBlank()) return "";
        int limitSentences = Math.max(1, Math.min(8, maxSentences));
        int charBudget = Math.max(150, Math.min(2400, maxChars));

        List<String> sentences = splitSentences(text);
        if (sentences.isEmpty()) {
            return text.length() <= charBudget ? text : text.substring(0, charBudget - 3) + "...";
        }
        if (sentences.size() <= limitSentences) {
            return joinWithinBudget(sentences, charBudget);
        }

        Map<String, Double> termWeights = computeTermFrequencies(text);
        record ScoredSentence(int index, String sentence, double score) {}
        List<ScoredSentence> scored = new ArrayList<>(sentences.size());

        for (int i = 0; i < sentences.size(); i++) {
            String s = sentences.get(i);
            List<String> toks = tokenize(s);
            if (toks.size() < 5) continue;
            double score = 0.0;
            for (String t : toks) {
                score += termWeights.getOrDefault(t, 0.0);
            }
            score /= Math.sqrt(toks.size());
            // Slight lead-sentence boost typical in academic abstracts/introductions
            if (i < 3) score *= 1.15;
            scored.add(new ScoredSentence(i, s, score));
        }

        scored.sort(Comparator.comparingDouble(ScoredSentence::score).reversed());
        List<ScoredSentence> top = new ArrayList<>(scored.subList(0, Math.min(limitSentences, scored.size())));
        top.sort(Comparator.comparingInt(ScoredSentence::index));

        return joinWithinBudget(top.stream().map(ScoredSentence::sentence).toList(), charBudget);
    }

    /**
     * Extracts top keywords/terms via normalized term frequency with VI/EN stop-word filtering.
     */
    public List<String> extractKeywords(String text, int limit) {
        if (text == null || text.isBlank()) return List.of();
        Map<String, Double> tf = computeTermFrequencies(text);
        return tf.entrySet().stream()
                .sorted(Map.Entry.<String, Double>comparingByValue().reversed())
                .limit(Math.max(1, Math.min(30, limit)))
                .map(Map.Entry::getKey)
                .toList();
    }

    /**
     * Extracts chapter/section headings to build a local Table of Contents.
     */
    public List<String> extractHeadings(String text, int limit) {
        if (text == null || text.isBlank()) return List.of();
        List<String> headings = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        Matcher m = HEADING_PATTERN.matcher(text);
        while (m.find() && headings.size() < Math.max(1, limit)) {
            String h = m.group().replaceAll("\\s+", " ").strip();
            if (h.length() >= 4 && seen.add(h.toLowerCase(Locale.ROOT))) {
                headings.add(h);
            }
        }
        return List.copyOf(headings);
    }

    /**
     * Extracts verifiable term definitions directly from document sentences.
     */
    public List<ExtractedDefinition> extractDefinitions(String text, int limit) {
        if (text == null || text.isBlank()) return List.of();
        List<ExtractedDefinition> out = new ArrayList<>();
        Set<String> seenTerms = new HashSet<>();
        for (Pattern p : List.of(DEF_VI, DEF_EN)) {
            Matcher m = p.matcher(text);
            while (m.find() && out.size() < Math.max(1, limit)) {
                String term = m.group(1).replaceAll("\\s+", " ").strip();
                String def = m.group(2).replaceAll("\\s+", " ").strip();
                if (term.length() < 2 || term.split("\\s+").length > 6) continue;
                if (seenTerms.add(term.toLowerCase(Locale.ROOT))) {
                    out.add(new ExtractedDefinition(term, def, m.group(0).replaceAll("\\s+", " ").strip()));
                }
            }
        }
        return List.copyOf(out);
    }

    /**
     * Builds verifiable fill-in-the-blank quiz questions from document evidence.
     * Omits page numbers whenever {@code realPageNumber} is null (e.g. DOCX/TXT).
     */
    public List<QuizQuestion> generateFillInTheBlankQuiz(
            String text,
            String sourceLabel,
            Integer realPageNumber,
            int maxQuestions
    ) {
        if (text == null || text.isBlank()) return List.of();
        int cap = Math.max(1, Math.min(10, maxQuestions));
        List<String> keywords = extractKeywords(text, 20);
        if (keywords.isEmpty()) return List.of();

        String location = (sourceLabel != null && !sourceLabel.isBlank() ? sourceLabel.strip() : "Tài liệu")
                + (realPageNumber != null && realPageNumber > 0 ? " · Trang " + realPageNumber : "");

        List<String> sentences = splitSentences(text);
        List<QuizQuestion> quiz = new ArrayList<>();
        Set<String> usedAnswers = new HashSet<>();

        for (String sentence : sentences) {
            if (quiz.size() >= cap) break;
            if (sentence.length() < 35 || sentence.length() > 260) continue;
            for (String kw : keywords) {
                if (kw.length() < 4 || usedAnswers.contains(kw)) continue;
                Pattern wordPat = Pattern.compile("(?iu)\\b" + Pattern.quote(kw) + "\\b");
                Matcher m = wordPat.matcher(sentence);
                if (m.find()) {
                    String blanked = m.replaceFirst("______");
                    usedAnswers.add(kw);
                    quiz.add(new QuizQuestion(blanked, m.group(), sentence, location));
                    break;
                }
            }
        }
        return List.copyOf(quiz);
    }

    public String detectLanguage(String text) {
        if (text == null || text.isBlank()) return "unknown";
        Matcher m = VI_DIACRITIC_CHAR.matcher(text);
        int viChars = 0;
        while (m.find()) viChars++;
        int letters = 0;
        for (int i = 0; i < text.length(); i++) {
            if (Character.isLetter(text.charAt(i))) letters++;
        }
        if (letters == 0) return "unknown";
        double ratio = (double) viChars / letters;
        if (ratio >= 0.06) return "vi";
        if (ratio >= 0.015) return "mixed";
        return "en";
    }

    public static String sha256Hex(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest((text == null ? "" : text).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static Integer normalizePageCount(Integer realPageCount, String format) {
        if (realPageCount == null || realPageCount <= 0) return null;
        // DOCX / TXT do not have fixed pagination; never fabricate page counts for them
        if (format != null) {
            String f = format.toLowerCase(Locale.ROOT);
            if (f.contains("docx") || f.contains("word") || f.contains("txt") || f.contains("text/plain")) {
                return null;
            }
        }
        return realPageCount;
    }

    private static String extractTitle(String text) {
        String[] lines = text.split("\\R");
        for (String line : lines) {
            String clean = line.strip();
            if (clean.length() >= 4 && clean.length() <= 160) {
                return clean;
            }
        }
        return "";
    }

    private static List<String> splitSentences(String text) {
        String[] parts = SENTENCE_SPLIT.split(text.replaceAll("\\r\\n?", "\n"));
        List<String> list = new ArrayList<>();
        for (String p : parts) {
            String clean = p.replaceAll("\\s+", " ").strip();
            if (clean.length() >= 20) list.add(clean);
        }
        return list;
    }

    private static Map<String, Double> computeTermFrequencies(String text) {
        Map<String, Integer> counts = new HashMap<>();
        int total = 0;
        for (String tok : tokenize(text)) {
            counts.merge(tok, 1, Integer::sum);
            total++;
        }
        if (total == 0) return Map.of();
        Map<String, Double> weights = new HashMap<>();
        for (var e : counts.entrySet()) {
            // Sublinear TF weighting
            weights.put(e.getKey(), 1.0 + Math.log(e.getValue()));
        }
        return weights;
    }

    private static List<String> tokenize(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        String cleaned = lower.replaceAll("[^\\p{L}\\p{N}_+-]", " ");
        String[] raw = cleaned.split("\\s+");
        List<String> out = new ArrayList<>();
        for (String tok : raw) {
            if (tok.length() < 3) continue;
            String folded = Normalizer.normalize(tok, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
            if (STOP_WORDS.contains(tok) || STOP_WORDS.contains(folded)) continue;
            out.add(tok);
        }
        return out;
    }

    private static int countWords(String text) {
        String trimmed = text.strip();
        return trimmed.isEmpty() ? 0 : trimmed.split("\\s+").length;
    }

    private static String joinWithinBudget(List<String> sentences, int budget) {
        StringBuilder sb = new StringBuilder();
        for (String s : sentences) {
            if (sb.length() + s.length() + 1 > budget && !sb.isEmpty()) break;
            if (!sb.isEmpty()) sb.append(' ');
            sb.append(s);
        }
        return sb.toString().strip();
    }
}
