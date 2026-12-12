package com.hieu.edurepo.assistant.retrieval;

import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;

/**
 * Retrieval Quality Control & Reciprocal Rank Fusion Engine (Phase 11.1 & 11.4).
 * Applies RRF fusion, relevance threshold, deduplication, per-document diversity filtering,
 * freshness weighting, and strict token-budget enforcement so full documents are never stuffed into prompts.
 */
@Service
public class RetrievalQualityController {

    public record CandidateChunk(
            String chunkId,
            long documentId,
            String textHash,
            String content,
            double keywordScore,
            double semanticScore,
            double credibilityScore,
            LocalDateTime documentUpdatedAt
    ) {}

    public record CuratedChunk(
            CandidateChunk chunk,
            double finalScore,
            int estimatedTokens
    ) {}

    public record QualityControlPolicy(
            double minRelevanceScore,
            int maxChunks,
            int maxChunksPerDocument,
            int maxTokenBudget,
            double rrfK
    ) {
        public static QualityControlPolicy defaults() {
            return new QualityControlPolicy(0.25, 5, 2, 3200, 60.0);
        }
    }

    public List<CuratedChunk> curate(List<CandidateChunk> candidates, QualityControlPolicy policy) {
        if (candidates == null || candidates.isEmpty()) return List.of();
        QualityControlPolicy p = policy != null ? policy : QualityControlPolicy.defaults();

        // Rank lists for RRF
        List<CandidateChunk> byKeyword = candidates.stream()
                .sorted(Comparator.comparingDouble(CandidateChunk::keywordScore).reversed())
                .toList();
        List<CandidateChunk> bySemantic = candidates.stream()
                .sorted(Comparator.comparingDouble(CandidateChunk::semanticScore).reversed())
                .toList();

        Map<String, Integer> kwRank = new HashMap<>();
        for (int i = 0; i < byKeyword.size(); i++) kwRank.put(byKeyword.get(i).chunkId(), i + 1);
        Map<String, Integer> semRank = new HashMap<>();
        for (int i = 0; i < bySemantic.size(); i++) semRank.put(bySemantic.get(i).chunkId(), i + 1);

        LocalDateTime now = LocalDateTime.now();
        List<CuratedChunk> scored = new ArrayList<>();
        for (CandidateChunk c : candidates) {
            double rawRelevance = Math.max(c.semanticScore(), c.keywordScore());
            if (rawRelevance < p.minRelevanceScore()) {
                continue;
            }
            double rrf = (0.30 / (p.rrfK() + kwRank.getOrDefault(c.chunkId(), 100)))
                    + (0.70 / (p.rrfK() + semRank.getOrDefault(c.chunkId(), 100)));
            double normalizedRrf = rrf * p.rrfK(); // ~[0..1]
            double hybrid = (0.70 * c.semanticScore()) + (0.30 * c.keywordScore());
            double freshness = freshnessBoost(c.documentUpdatedAt(), now);
            double credibility = Math.max(0.5, Math.min(1.0, c.credibilityScore() <= 0 ? 0.85 : c.credibilityScore()));

            double finalScore = (0.65 * hybrid) + (0.20 * normalizedRrf) + (0.10 * credibility) + (0.05 * freshness);
            int tokens = estimateTokens(c.content());
            scored.add(new CuratedChunk(c, finalScore, tokens));
        }

        scored.sort(Comparator.comparingDouble(CuratedChunk::finalScore).reversed());

        // Deduplication + per-document diversity cap + token budget control
        Set<String> seenHashes = new HashSet<>();
        Set<String> seenPrefixes = new HashSet<>();
        Map<Long, Integer> perDocCount = new HashMap<>();
        List<CuratedChunk> selected = new ArrayList<>();
        int usedTokens = 0;

        for (CuratedChunk item : scored) {
            if (selected.size() >= p.maxChunks()) break;
            CandidateChunk c = item.chunk();

            String hash = c.textHash() != null && !c.textHash().isBlank() ? c.textHash() : c.chunkId();
            if (seenHashes.contains(hash)) continue;

            String prefix = normalizedPrefix(c.content());
            if (!prefix.isEmpty() && seenPrefixes.contains(prefix)) continue;

            int docUses = perDocCount.getOrDefault(c.documentId(), 0);
            if (docUses >= p.maxChunksPerDocument()) continue;

            if (item.estimatedTokens() > p.maxTokenBudget() - usedTokens) {
                continue;
            }

            seenHashes.add(hash);
            if (!prefix.isEmpty()) seenPrefixes.add(prefix);
            perDocCount.put(c.documentId(), docUses + 1);
            usedTokens += item.estimatedTokens();
            selected.add(item);
        }

        return selected;
    }

    public int estimateTokens(String text) {
        if (text == null || text.isBlank()) return 0;
        return Math.max(1, (int) Math.ceil(text.length() / 3.8));
    }

    private double freshnessBoost(LocalDateTime updatedAt, LocalDateTime now) {
        if (updatedAt == null) return 0.50;
        long days = Math.max(0, Duration.between(updatedAt, now).toDays());
        return 1.0 / (1.0 + (days / 180.0));
    }

    private String normalizedPrefix(String content) {
        if (content == null) return "";
        String norm = content.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        return norm.length() > 96 ? norm.substring(0, 96) : norm;
    }
}
