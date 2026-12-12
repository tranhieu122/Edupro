package com.hieu.edurepo.assistant.retrieval;

import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.assistant.service.QueryNormalizationService;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import static com.hieu.edurepo.assistant.dto.AssistantData.*;

/**
 * Shared guardrail & Self-RAG-inspired deterministic local Answer Verification Engine (Advanced RAG 5.0).
 * <p>Note: This performs deterministic local verification (citation bounds, provenance, numeric/version
 * cross-checks, entity &amp; sub-query coverage, and lexical grounding) with zero extra OpenAI calls.
 * It does not claim full trained Self-RAG entailment.</p>
 */
@Service
public class GroundedAnswerValidator {
    private static final Pattern DUPLICATE_ADJACENT_CITATION = Pattern.compile("(\\[\\d+])(?:\\s*\\1)+");
    private static final Pattern SENTENCE_WITH_CITATION = Pattern.compile("([^.!?\\n]+)\\[(\\d+)]");
    private static final Pattern SIGNIFICANT_NUMBER = Pattern.compile("\\b\\d{2,}(?:[.,]\\d+)?%?|\\bv?\\d+\\.\\d+(?:\\.\\d+)?\\b");

    public record VerificationReport(
            CitationValidationService.Validated validated,
            boolean passed,
            boolean citationValid,
            double citationPrecision,
            double citationCoverage,
            double lexicalGroundedness,
            boolean numericConsistent,
            double subQueryCoverage,
            List<String> warnings
    ) {}

    private final CitationValidationService citations;

    public GroundedAnswerValidator(CitationValidationService citations) {
        this.citations = citations;
    }

    public CitationValidationService.Validated validate(ProviderAnswer answer, List<Chunk> evidence) {
        if (answer == null || !"ANSWER".equals(answer.status()))
            throw new AssistantFailure(502, "UNGROUNDED_ANSWER", "Câu trả lời chưa có trạng thái hợp lệ.");
        CitationValidationService.Validated base = citations.validate(answer.answer(), evidence);
        String deduped = collapseAdjacentDuplicateCitations(base.answer());
        return new CitationValidationService.Validated(deduped, base.sourceNumbers());
    }

    /**
     * Performs deterministic post-generation verification over an already-generated grounded answer
     * with zero extra LLM calls. Throws {@link AssistantFailure} if citation contract fails.
     */
    public VerificationReport verify(
            String question,
            ProviderAnswer answer,
            List<Chunk> evidence,
            List<String> subQueries
    ) {
        CitationValidationService.Validated validated = validate(answer, evidence);
        List<String> warnings = new ArrayList<>();

        // 1. Citation precision & coverage
        Set<Integer> usedNums = new LinkedHashSet<>(validated.sourceNumbers());
        double citationPrecision = 1.0; // validate() already rejected any out-of-range/invalid citation
        double citationCoverage = evidence == null || evidence.isEmpty() ? 0.0
                : Math.min(1.0, (double) usedNums.size() / evidence.size());

        // Build evidence pool from actually cited chunks
        StringBuilder citedText = new StringBuilder();
        Map<Integer, String> chunkByNum = new HashMap<>();
        for (Integer n : usedNums) {
            if (n >= 1 && n <= evidence.size()) {
                Chunk c = evidence.get(n - 1);
                String body = (c.section() == null ? "" : c.section() + " ") + (c.content() == null ? "" : c.content());
                chunkByNum.put(n, body);
                citedText.append(body).append('\n');
            }
        }
        String citedRawLower = citedText.toString().toLowerCase(Locale.ROOT);
        Set<String> citedTerms = DocumentChunker.terms(citedText.toString());

        // 2. Lexical groundedness (fraction of significant answer terms supported in cited chunks or question)
        Set<String> answerTerms = DocumentChunker.topicTerms(validated.answer());
        Set<String> questionTerms = DocumentChunker.topicTerms(question == null ? "" : question);
        double lexicalGroundedness = 1.0;
        if (!answerTerms.isEmpty()) {
            long supported = answerTerms.stream()
                    .filter(t -> citedTerms.contains(t) || questionTerms.contains(t))
                    .count();
            lexicalGroundedness = Math.round(((double) supported / answerTerms.size()) * 10000.0) / 10000.0;
            if (lexicalGroundedness < 0.20 && answerTerms.size() >= 12) {
                warnings.add("LOW_LEXICAL_GROUNDING:" + lexicalGroundedness);
            }
        }

        // 3. Numeric / version consistency check on explicitly cited sentences
        boolean numericConsistent = true;
        Matcher sentMatcher = SENTENCE_WITH_CITATION.matcher(validated.answer());
        while (sentMatcher.find()) {
            String clause = sentMatcher.group(1);
            int num = Integer.parseInt(sentMatcher.group(2));
            String sourceText = chunkByNum.getOrDefault(num, citedRawLower);
            String sourceLower = sourceText.toLowerCase(Locale.ROOT);
            Matcher nm = SIGNIFICANT_NUMBER.matcher(clause);
            while (nm.find()) {
                String token = nm.group().toLowerCase(Locale.ROOT);
                // Ignore list numbering or tokens already present in the user's question
                if (question != null && question.toLowerCase(Locale.ROOT).contains(token)) continue;
                if (!sourceLower.contains(token) && !citedRawLower.contains(token)) {
                    numericConsistent = false;
                    warnings.add("UNVERIFIED_NUMBER:" + token + "@S" + num);
                }
            }
        }

        // 4. Multi-subquery / multi-intent coverage check
        double subQueryCoverage = 1.0;
        if (subQueries != null && subQueries.size() > 1) {
            String answerFolded = QueryNormalizationService.fold(validated.answer());
            Set<String> allAnswerTerms = DocumentChunker.terms(validated.answer());
            int covered = 0;
            for (String sq : subQueries) {
                Set<String> sqTerms = DocumentChunker.topicTerms(sq);
                if (sqTerms.isEmpty()) {
                    covered++;
                    continue;
                }
                long hits = sqTerms.stream().filter(t -> allAnswerTerms.contains(t) || answerFolded.contains(t)).count();
                if ((double) hits / sqTerms.size() >= 0.35) {
                    covered++;
                } else {
                    warnings.add("UNCOVERED_SUBQUERY:" + sq);
                }
            }
            subQueryCoverage = Math.round(((double) covered / subQueries.size()) * 10000.0) / 10000.0;
        }

        boolean passed = numericConsistent && warnings.stream().noneMatch(w -> w.startsWith("LOW_LEXICAL_GROUNDING"));
        return new VerificationReport(
                validated, passed, true, citationPrecision, citationCoverage,
                lexicalGroundedness, numericConsistent, subQueryCoverage, List.copyOf(warnings)
        );
    }

    private static String collapseAdjacentDuplicateCitations(String text) {
        if (text == null || text.isEmpty()) return "";
        String prev;
        String cur = text;
        do {
            prev = cur;
            cur = DUPLICATE_ADJACENT_CITATION.matcher(cur).replaceAll("$1");
        } while (!cur.equals(prev));
        return cur;
    }
}
