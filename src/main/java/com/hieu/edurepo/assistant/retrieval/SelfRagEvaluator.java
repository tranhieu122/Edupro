package com.hieu.edurepo.assistant.retrieval;

import com.hieu.edurepo.assistant.dto.AssistantData;
import com.hieu.edurepo.assistant.service.QueryNormalizationService;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Local Self-RAG Reflection Evaluator (Component #7).
 * Computes deterministic, zero-LLM Self-RAG reflection metrics &amp; 5 standardized verdicts:
 * {@code SUPPORTED}, {@code PARTIALLY_SUPPORTED}, {@code INSUFFICIENT_CONTEXT},
 * {@code CONTRADICTORY}, and {@code UNSUPPORTED}.
 *
 * <p>Uses per-chunk maximum relevance + compound bigram/phrase overlap for {@code ISREL}
 * (preventing unrelated Vietnamese single-syllable union matches on out-of-domain / trap queries),
 * sentence-level whole-token grounding for {@code ISSUP}, and sentence-scoped topic polarity
 * comparison (excluding idioms like "không thể thiếu") for {@code CONTRADICTORY}.</p>
 */
@Service
public class SelfRagEvaluator {

    public enum ReflectionVerdict {
        SUPPORTED,
        PARTIALLY_SUPPORTED,
        INSUFFICIENT_CONTEXT,
        CONTRADICTORY,
        UNSUPPORTED
    }

    public record ReflectionReport(
            double isRelScore,
            double isSupScore,
            double isUseScore,
            ReflectionVerdict verdict,
            int totalSentences,
            int supportedSentences,
            int citationMarkersFound,
            boolean contradictionDetected,
            boolean shouldTriggerCorrectiveRetrieval,
            String rationale
    ) {}

    private static final Pattern SENTENCE_SPLIT = Pattern.compile("(?<=[.!?\\n])\\s+");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");
    private static final Pattern CITATION_MARKER = Pattern.compile("\\[S(\\d+)]");
    private static final Pattern POSITIVE_POLARITY = Pattern.compile(
            "(?i)\\b(ho tro|cho phep|mac dinh la|supports?|allows?|enables?|default is)\\b");
    private static final Pattern NEGATIVE_POLARITY = Pattern.compile(
            "(?i)\\b(khong ho tro|khong cho phep|bi cam|bi loai bo|does not support|doesn't support|not supported|forbidden|deprecated)\\b");
    private static final Set<String> GENERIC_QUERY_SYLLABLES = Set.of(
            "cong", "thuc", "cach", "huong", "dan", "trinh", "bay", "noi", "dung", "chinh", "tai", "lieu",
            "trang", "nao", "giai", "thich", "khai", "niem", "chi", "tiet", "hon", "phan", "cau", "truoc",
            "hay", "trich", "so", "sanh", "tong", "hop", "kien", "nhu", "the", "bao", "nhieu", "nam",
            "ngay", "thang", "moi", "nhat", "cho", "nguoi", "theo", "trong", "cua", "voi", "ve", "la", "gi");

    public ReflectionReport evaluate(
            String query,
            List<AssistantData.Chunk> retrievedChunks,
            String candidateAnswer
    ) {
        if (retrievedChunks == null || retrievedChunks.isEmpty()) {
            return new ReflectionReport(0.0, 0.0, 0.0, ReflectionVerdict.INSUFFICIENT_CONTEXT,
                    0, 0, 0, false, true, "NO_RETRIEVED_CHUNKS");
        }

        String safeQuery = query == null ? "" : query.strip();
        String foldedQuery = QueryNormalizationService.fold(safeQuery);
        Set<String> queryTerms = DocumentChunker.topicTerms(safeQuery);
        List<String> salientTerms = queryTerms.stream()
                .filter(t -> t.length() >= 3 && !GENERIC_QUERY_SYLLABLES.contains(t))
                .toList();
        if (salientTerms.isEmpty()) {
            salientTerms = queryTerms.stream().filter(t -> t.length() >= 3).toList();
        }
        List<String> queryBigrams = extractSalientBigrams(foldedQuery);

        // 1. ISREL: Compound bigram alignment (handles multi-chunk valid queries cleanly)
        // combined with per-chunk max salient term coverage (prevents unrelated Vietnamese
        // single-syllable union matches on out-of-domain / hallucination-trap queries).
        StringBuilder corpusBuf = new StringBuilder();
        double maxChunkTermCov = 0.0;
        Set<String> matchedBigramsAcrossChunks = new HashSet<>();
        for (var c : retrievedChunks) {
            String chunkText = ((c.section() == null ? "" : c.section() + " ")
                    + (c.content() == null ? "" : c.content())).strip();
            corpusBuf.append(chunkText).append('\n');
            Set<String> cTerms = DocumentChunker.terms(chunkText);
            String cFolded = QueryNormalizationService.fold(chunkText);

            double termCov = salientTerms.isEmpty() ? 1.0
                    : (double) salientTerms.stream().filter(cTerms::contains).count() / salientTerms.size();
            if (termCov > maxChunkTermCov) {
                maxChunkTermCov = termCov;
            }
            for (String bg : queryBigrams) {
                if (cFolded.contains(bg)) {
                    matchedBigramsAcrossChunks.add(bg);
                }
            }
        }
        Set<String> corpusTerms = DocumentChunker.terms(corpusBuf.toString());
        double unionTermCov = salientTerms.isEmpty() ? 1.0
                : (double) salientTerms.stream().filter(corpusTerms::contains).count() / salientTerms.size();
        double bigramCov = queryBigrams.isEmpty() ? maxChunkTermCov
                : (double) matchedBigramsAcrossChunks.size() / queryBigrams.size();
        double isRel = queryBigrams.isEmpty()
                ? (0.65 * maxChunkTermCov + 0.35 * unionTermCov)
                : (0.45 * bigramCov + 0.35 * maxChunkTermCov + 0.20 * unionTermCov);

        // Cross-source contradiction check (strictly sentence-scoped on shared core topic terms)
        boolean contradiction = detectContradiction(retrievedChunks, salientTerms);

        String safeAnswer = candidateAnswer == null ? "" : candidateAnswer.strip();
        if (safeAnswer.isEmpty()) {
            ReflectionVerdict v = contradiction
                    ? ReflectionVerdict.CONTRADICTORY
                    : (isRel < 0.32 ? ReflectionVerdict.INSUFFICIENT_CONTEXT : ReflectionVerdict.PARTIALLY_SUPPORTED);
            return new ReflectionReport(round3(isRel), 0.0, 0.0, v, 0, 0, 0, contradiction,
                    isRel < 0.45, contradiction ? "CROSS_SOURCE_CONTRADICTION" : "EMPTY_ANSWER");
        }

        // 2. ISSUP: sentence-level whole-token factual grounding in retrieved chunks
        int citationsFound = 0;
        Matcher cm = CITATION_MARKER.matcher(safeAnswer);
        while (cm.find()) {
            int num = Integer.parseInt(cm.group(1));
            if (num >= 1 && num <= retrievedChunks.size()) {
                citationsFound++;
            }
        }

        String[] rawSentences = SENTENCE_SPLIT.split(safeAnswer);
        int substantive = 0;
        int supported = 0;
        for (String s : rawSentences) {
            String trimmed = s.strip();
            if (trimmed.length() < 20) continue;
            Set<String> sTerms = DocumentChunker.topicTerms(trimmed);
            long eligible = sTerms.stream().filter(t -> t.length() >= 3).count();
            if (eligible == 0) continue;
            substantive++;
            long overlap = sTerms.stream()
                    .filter(t -> t.length() >= 3 && corpusTerms.contains(t))
                    .count();
            double ratio = (double) overlap / eligible;
            if (ratio >= 0.38) {
                supported++;
            }
        }
        double isSup = substantive == 0 ? (isRel >= 0.32 ? 0.8 : 0.0) : (double) supported / substantive;

        // 3. ISUSE: query coverage in answer + valid citation presence + substantive length
        Set<String> answerTerms = DocumentChunker.terms(safeAnswer);
        double answerQueryCov = salientTerms.isEmpty() ? 1.0
                : (double) salientTerms.stream().filter(answerTerms::contains).count() / salientTerms.size();
        double citationBonus = citationsFound > 0 ? 1.0 : 0.45;
        double lengthFactor = safeAnswer.length() >= 80 ? 1.0 : (safeAnswer.length() / 80.0);
        double isUse = Math.min(1.0, (0.50 * answerQueryCov) + (0.30 * citationBonus) + (0.20 * lengthFactor));

        ReflectionVerdict verdict;
        boolean triggerCorrective = false;
        String rationale;
        if (contradiction) {
            verdict = ReflectionVerdict.CONTRADICTORY;
            triggerCorrective = false;
            rationale = "CROSS_SOURCE_POLARITY_CONFLICT";
        } else if (isRel < 0.28) {
            verdict = ReflectionVerdict.INSUFFICIENT_CONTEXT;
            triggerCorrective = true;
            rationale = "LOW_ISREL_INSUFFICIENT_CONTEXT";
        } else if (isSup < 0.35) {
            verdict = ReflectionVerdict.UNSUPPORTED;
            triggerCorrective = true;
            rationale = "UNSUPPORTED_CLAIMS_DETECTED";
        } else if (isSup >= 0.65 && isRel >= 0.40 && isUse >= 0.50) {
            verdict = ReflectionVerdict.SUPPORTED;
            rationale = "GROUNDED_HIGH_CONFIDENCE";
        } else {
            verdict = ReflectionVerdict.PARTIALLY_SUPPORTED;
            triggerCorrective = isRel < 0.40;
            rationale = "PARTIAL_GROUNDING";
        }

        return new ReflectionReport(
                round3(isRel),
                round3(isSup),
                round3(isUse),
                verdict,
                substantive,
                supported,
                citationsFound,
                contradiction,
                triggerCorrective,
                rationale
        );
    }

    private static List<String> extractSalientBigrams(String foldedQuery) {
        if (foldedQuery == null || foldedQuery.isBlank()) return List.of();
        String[] rawTokens = WHITESPACE.split(foldedQuery.replaceAll("[^a-z0-9\\s]", " ").strip());
        List<String> bigrams = new ArrayList<>();
        for (int i = 0; i + 1 < rawTokens.length; i++) {
            String a = rawTokens[i];
            String b = rawTokens[i + 1];
            if (a.length() >= 2 && b.length() >= 2
                    && !GENERIC_QUERY_SYLLABLES.contains(a)
                    && !GENERIC_QUERY_SYLLABLES.contains(b)
                    && !Set.of("va", "and", "or", "the", "of", "in", "to", "for", "with", "about").contains(a)
                    && !Set.of("va", "and", "or", "the", "of", "in", "to", "for", "with", "about").contains(b)) {
                bigrams.add(a + " " + b);
            }
        }
        return bigrams;
    }

    private static boolean detectContradiction(List<AssistantData.Chunk> chunks, List<String> salientTerms) {
        if (chunks.size() < 2 || salientTerms.isEmpty()) return false;
        int minTopicHits = Math.min(2, salientTerms.size());
        String posSource = null;
        String negSource = null;
        for (var c : chunks) {
            if (c.content() == null || c.content().isBlank()) continue;
            String srcKey = c.indexId() != null ? c.indexId() : c.id();
            for (String sentence : SENTENCE_SPLIT.split(c.content())) {
                String folded = QueryNormalizationService.fold(sentence);
                long hits = salientTerms.stream().filter(folded::contains).count();
                if (hits < minTopicHits) continue;
                boolean hasNeg = NEGATIVE_POLARITY.matcher(folded).find();
                boolean hasPos = !hasNeg && POSITIVE_POLARITY.matcher(folded).find();
                if (hasNeg) negSource = srcKey;
                else if (hasPos) posSource = srcKey;
            }
        }
        return posSource != null && negSource != null && !posSource.equals(negSource);
    }

    private static double round3(double v) {
        return Math.round(v * 1000.0) / 1000.0;
    }
}
