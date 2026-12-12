package com.hieu.edurepo.assistant.retrieval;

import com.hieu.edurepo.assistant.service.QueryNormalizationService;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.regex.Pattern;

/**
 * Deterministic Multi-Signal Java Local Reranker (Priority #5).
 * Runs 100% locally on CPU (< 2 ms per 20 candidates, 0 LLM/API calls) when no Python cross-encoder
 * is attached, fusing base Hybrid/RRF rank with term coverage, phrase/bigram proximity,
 * Vietnamese diacritic/section alignment, and content density signals.
 */
@Component
public class LocalCrossFeatureReranker {

    public record Candidate(String id, String section, String content, double baseScore) {}
    public record Reranked(String id, double score, double termCoverage, double bigramProximity) {}

    private static final Pattern WHITESPACE = Pattern.compile("\\s+");
    private static final Pattern DOT_LEADER = Pattern.compile("(?:\\.\\s*){8,}");

    public List<Reranked> rerank(String query, List<Candidate> candidates) {
        if (candidates == null || candidates.isEmpty()) return List.of();
        String safeQuery = query == null ? "" : query.strip();
        String foldedQuery = QueryNormalizationService.fold(safeQuery);
        String lowerQuery = safeQuery.toLowerCase(Locale.ROOT);

        Set<String> queryTerms = DocumentChunker.topicTerms(safeQuery);
        Set<String> bilingualTerms = DocumentChunker.expandBilingualTopicTerms(safeQuery);
        List<String> bigrams = extractBigrams(foldedQuery);

        double maxBase = candidates.stream().mapToDouble(Candidate::baseScore).max().orElse(1.0);
        if (maxBase <= 1e-9) maxBase = 1.0;

        List<Reranked> scored = new ArrayList<>(candidates.size());
        for (Candidate c : candidates) {
            if (c == null || c.id() == null) continue;
            String sec = c.section() == null ? "" : c.section();
            String body = c.content() == null ? "" : c.content();
            String combined = sec + "\n" + body;
            String foldedCombined = QueryNormalizationService.fold(combined);
            String lowerCombined = combined.toLowerCase(Locale.ROOT);

            double normBase = Math.max(0.0, Math.min(1.0, c.baseScore() / maxBase));

            // 1. Term coverage (exact + bilingual)
            double termCov = 0.0;
            if (!queryTerms.isEmpty()) {
                long hits = queryTerms.stream().filter(foldedCombined::contains).count();
                termCov = (double) hits / queryTerms.size();
            }
            double biCov = 0.0;
            if (!bilingualTerms.isEmpty()) {
                long biHits = bilingualTerms.stream().filter(t -> t.length() >= 3 && foldedCombined.contains(t)).count();
                biCov = Math.min(1.0, (double) biHits / Math.max(1, queryTerms.size()));
            }
            double effectiveCov = Math.max(termCov, 0.85 * biCov);

            // 2. Contiguous bigram / phrase proximity
            double bigramScore = 0.0;
            if (!bigrams.isEmpty()) {
                long bgHits = bigrams.stream().filter(foldedCombined::contains).count();
                bigramScore = (double) bgHits / bigrams.size();
            } else if (!foldedQuery.isBlank() && foldedCombined.contains(foldedQuery)) {
                bigramScore = 1.0;
            }

            // 3. Vietnamese diacritic exactness & section/heading match
            double diacriticSectionBonus = 0.0;
            if (!queryTerms.isEmpty()) {
                String[] rawWords = WHITESPACE.split(lowerQuery);
                int exactRawHits = 0, rawEligible = 0;
                for (String w : rawWords) {
                    if (w.length() >= 3) {
                        rawEligible++;
                        if (lowerCombined.contains(w)) exactRawHits++;
                    }
                }
                if (rawEligible > 0) {
                    diacriticSectionBonus += 0.65 * ((double) exactRawHits / rawEligible);
                }
            }
            if (!sec.isBlank()) {
                String foldedSec = QueryNormalizationService.fold(sec);
                long secHits = queryTerms.stream().filter(foldedSec::contains).count();
                if (secHits > 0) {
                    diacriticSectionBonus += 0.35 * Math.min(1.0, (double) secHits / Math.max(1, queryTerms.size()));
                }
            }
            diacriticSectionBonus = Math.min(1.0, diacriticSectionBonus);

            // 4. Information density (penalize TOC dot leaders or ultra-short fragments)
            double density = 1.0;
            if (body.length() < 60) density = 0.35;
            else if (body.length() < 140) density = 0.70;
            if (DOT_LEADER.matcher(body).find()) density *= 0.40;

            double finalScore = (0.55 * normBase)
                    + (0.20 * effectiveCov)
                    + (0.12 * bigramScore)
                    + (0.08 * diacriticSectionBonus)
                    + (0.05 * density);

            scored.add(new Reranked(c.id(), Math.round(finalScore * 10000.0) / 10000.0,
                    Math.round(effectiveCov * 1000.0) / 1000.0,
                    Math.round(bigramScore * 1000.0) / 1000.0));
        }

        scored.sort(Comparator.comparingDouble(Reranked::score).reversed().thenComparing(Reranked::id));
        return List.copyOf(scored);
    }

    private static List<String> extractBigrams(String foldedQuery) {
        if (foldedQuery == null || foldedQuery.isBlank()) return List.of();
        String[] tokens = WHITESPACE.split(foldedQuery.strip());
        List<String> bigrams = new ArrayList<>();
        for (int i = 0; i + 1 < tokens.length; i++) {
            if (tokens[i].length() >= 2 && tokens[i + 1].length() >= 2) {
                bigrams.add(tokens[i] + " " + tokens[i + 1]);
            }
        }
        return bigrams;
    }
}
