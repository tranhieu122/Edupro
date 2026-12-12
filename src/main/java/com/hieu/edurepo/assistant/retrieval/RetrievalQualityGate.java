package com.hieu.edurepo.assistant.retrieval;

import com.hieu.edurepo.assistant.service.QueryNormalizationService;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.regex.Pattern;

import static com.hieu.edurepo.assistant.dto.AssistantData.Chunk;

/**
 * Corrective RAG – Pre-Generation Retrieval Quality Gate (Advanced RAG 5.0).
 * Evaluates retrieved evidence deterministically BEFORE calling OpenAI:
 * classifies evidence as SUFFICIENT_EVIDENCE, PARTIAL_EVIDENCE, WEAK_EVIDENCE,
 * NO_EVIDENCE, or CONFLICTING_EVIDENCE, and detects uncovered sub-queries for bounded
 * local corrective retrieval (max 1–2 local passes, 0 extra OpenAI calls).
 */
@Service
public class RetrievalQualityGate {

    public enum EvidenceStatus {
        SUFFICIENT_EVIDENCE,
        PARTIAL_EVIDENCE,
        WEAK_EVIDENCE,
        NO_EVIDENCE,
        CONFLICTING_EVIDENCE
    }

    public record Assessment(
            EvidenceStatus status,
            int candidateCount,
            double topScore,
            double keywordCoverage,
            double entityCoverage,
            double subQueryCoverage,
            int distinctDocuments,
            boolean conflictingSignals,
            List<String> missingSubQueries,
            boolean shouldTriggerCorrective,
            String reason
    ) {}

    private static final Set<String> SUBQUERY_META_WORDS = Set.of(
            "hoat", "dong", "nhu", "cach", "lam", "sao", "giup", "vai", "tro", "diem", "khac", "nhau", "giua", "so", "sanh",
            "how", "does", "work", "works", "role", "difference", "between", "compare");

    private static final Pattern POSITIVE_CLAIM = Pattern.compile(
            "(?i)\\b(ho tro|co the|cho phep|mac dinh la|supports?|allows?|enables?|default is)\\b");
    private static final Pattern NEGATIVE_CLAIM = Pattern.compile(
            "(?i)\\b(khong ho tro|khong cho phep|khong the|does not support|doesn't support|cannot|not supported|deprecated|removed)\\b");

    public Assessment assess(
            QueryNormalizationService.NormalizedQuery normalized,
            List<String> subQueries,
            List<Chunk> chunks,
            double topScore
    ) {
        if (chunks == null || chunks.isEmpty()) {
            return new Assessment(
                    EvidenceStatus.NO_EVIDENCE, 0, 0.0, 0.0, 0.0, 0.0, 0,
                    false, subQueries == null ? List.of() : subQueries, true, "EMPTY_CANDIDATES"
            );
        }

        String combined = chunks.stream()
                .map(c -> (c.section() == null ? "" : c.section() + " ") + (c.content() == null ? "" : c.content()))
                .collect(StringBuilder::new,
                        (builder, text) -> builder.append('\n').append(text), StringBuilder::append)
                .toString();
        String combinedFolded = QueryNormalizationService.fold(combined);
        Set<String> combinedTerms = DocumentChunker.terms(combined);

        // 1. Keyword coverage against expanded bilingual query terms
        Set<String> baseTerms = DocumentChunker.topicTerms(normalized != null ? normalized.normalizedQuery() : "");
        double kwCov = computeCoverage(baseTerms, combinedTerms, combinedFolded);

        // 2. Technical entity / identifier coverage
        Set<String> ids = normalized != null ? normalized.technicalIdentifiers() : Set.of();
        double entCov = 1.0;
        if (!ids.isEmpty()) {
            long matchedIds = ids.stream()
                    .filter(id -> combined.toLowerCase(Locale.ROOT).contains(id.toLowerCase(Locale.ROOT))
                            || combinedTerms.contains(id.toLowerCase(Locale.ROOT)))
                    .count();
            entCov = (double) matchedIds / ids.size();
        }

        // 3. Sub-query coverage (for multi-step / comparison queries)
        List<String> activeSubQueries = (subQueries != null && !subQueries.isEmpty())
                ? subQueries : List.of(normalized != null ? normalized.normalizedQuery() : "");
        List<String> missingSubQueries = new ArrayList<>();
        int coveredSubs = 0;
        for (String sq : activeSubQueries) {
            Set<String> sqTerms = new LinkedHashSet<>(DocumentChunker.topicTerms(sq));
            sqTerms.removeAll(SUBQUERY_META_WORDS);
            if (sqTerms.isEmpty()) sqTerms.addAll(DocumentChunker.topicTerms(sq));
            double sqCov = computeCoverage(sqTerms, combinedTerms, combinedFolded);
            if (sqCov >= 0.45 || sqTerms.isEmpty()) {
                coveredSubs++;
            } else {
                missingSubQueries.add(sq);
            }
        }
        double subQueryCov = activeSubQueries.isEmpty() ? 1.0 : (double) coveredSubs / activeSubQueries.size();

        int distinctDocs = (int) chunks.stream()
                .map(Chunk::indexId)
                .filter(Objects::nonNull)
                .distinct()
                .count();

        // 4. Contradiction detection across distinct chunks/documents discussing the same topic terms
        boolean conflicting = detectConflictingEvidence(chunks, baseTerms);

        if (conflicting) {
            return new Assessment(
                    EvidenceStatus.CONFLICTING_EVIDENCE, chunks.size(), topScore, kwCov, entCov, subQueryCov,
                    distinctDocs, true, List.copyOf(missingSubQueries), false, "CROSS_SOURCE_POLARITY_CONFLICT"
            );
        }

        if (topScore < 0.22 || (kwCov < 0.25 && entCov < 0.50 && topScore < 0.45)) {
            return new Assessment(
                    EvidenceStatus.WEAK_EVIDENCE, chunks.size(), topScore, kwCov, entCov, subQueryCov,
                    distinctDocs, false, List.copyOf(missingSubQueries), true, "LOW_RELEVANCE_AND_COVERAGE"
            );
        }

        if (!missingSubQueries.isEmpty() && activeSubQueries.size() > 1) {
            return new Assessment(
                    EvidenceStatus.PARTIAL_EVIDENCE, chunks.size(), topScore, kwCov, entCov, subQueryCov,
                    distinctDocs, false, List.copyOf(missingSubQueries), true, "MISSING_SUBQUERY_EVIDENCE"
            );
        }

        if (entCov < 0.50 && !ids.isEmpty()) {
            return new Assessment(
                    EvidenceStatus.PARTIAL_EVIDENCE, chunks.size(), topScore, kwCov, entCov, subQueryCov,
                    distinctDocs, false, List.copyOf(missingSubQueries), true, "MISSING_TECH_ENTITY_MATCH"
            );
        }

        return new Assessment(
                EvidenceStatus.SUFFICIENT_EVIDENCE, chunks.size(), topScore, kwCov, entCov, subQueryCov,
                distinctDocs, false, List.of(), false, "SUFFICIENT"
        );
    }

    private static double computeCoverage(Set<String> targetTerms, Set<String> combinedTerms, String combinedFolded) {
        if (targetTerms == null || targetTerms.isEmpty()) return 1.0;
        long matched = 0;
        for (String term : targetTerms) {
            if (combinedTerms.contains(term) || combinedFolded.contains(term)) {
                matched++;
            }
        }
        return (double) matched / targetTerms.size();
    }

    /**
     * Conservative conflict detector: flags CONFLICTING_EVIDENCE only when at least two distinct
     * documents share the query's core topic terms AND one asserts positive support while the
     * other asserts negative/unsupported polarity.
     */
    private static boolean detectConflictingEvidence(List<Chunk> chunks, Set<String> topicTerms) {
        if (chunks.size() < 2 || topicTerms.isEmpty()) return false;
        Set<String> positiveDocs = new HashSet<>();
        Set<String> negativeDocs = new HashSet<>();
        for (Chunk c : chunks) {
            if (c == null || c.content() == null) continue;
            String text = c.content();
            String folded = QueryNormalizationService.fold(text);
            long topicHits = topicTerms.stream().filter(folded::contains).count();
            if (topicHits < Math.min(2, topicTerms.size())) continue;
            String docKey = c.indexId() != null ? c.indexId() : c.id();
            boolean neg = NEGATIVE_CLAIM.matcher(folded).find();
            boolean pos = POSITIVE_CLAIM.matcher(folded).find() && !neg;
            if (pos) positiveDocs.add(docKey);
            if (neg) negativeDocs.add(docKey);
        }
        if (positiveDocs.isEmpty() || negativeDocs.isEmpty()) return false;
        // Must come from at least two distinct sources/documents
        Set<String> union = new HashSet<>(positiveDocs);
        union.addAll(negativeDocs);
        return union.size() >= 2;
    }
}
