package com.hieu.edurepo.assistant.retrieval;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;

import static com.hieu.edurepo.assistant.dto.AssistantData.Chunk;

/**
 * Local Hybrid Retrieval post-processing utilities:
 * <ul>
 *   <li>Reciprocal Rank Fusion (RRF, k = 60) combining lexical/BM25 and semantic rankings.</li>
 *   <li>Near-duplicate chunk deduplication (normalized fingerprint + token Jaccard similarity).</li>
 *   <li>Per-document diversity capping to avoid one document monopolizing global Q&amp;A context.</li>
 * </ul>
 */
public final class HybridRetrievalFusion {

    public static final int DEFAULT_RRF_K = 60;
    public static final double DEFAULT_DEDUP_JACCARD_THRESHOLD = 0.85;
    private static final Pattern DIACRITICS = Pattern.compile("\\p{M}+");
    private static final Pattern NON_ALNUM = Pattern.compile("[^a-z0-9\\s]");

    private HybridRetrievalFusion() {}

    public record FusedCandidate(Chunk chunk, double rrfScore, int lexicalRank, int semanticRank) {}

    /**
     * Combines a lexical ranked list and a semantic ranked list using Reciprocal Rank Fusion (RRF).
     * Ranks are 1-based; missing items in one list contribute 0 from that modality.
     */
    public static List<FusedCandidate> reciprocalRankFusion(
            List<Chunk> lexicalRanked,
            List<Chunk> semanticRanked,
            int k
    ) {
        int safeK = Math.max(1, k);
        Map<String, Chunk> byId = new LinkedHashMap<>();
        Map<String, Integer> lexRank = new HashMap<>();
        Map<String, Integer> semRank = new HashMap<>();

        if (lexicalRanked != null) {
            for (int i = 0; i < lexicalRanked.size(); i++) {
                Chunk c = lexicalRanked.get(i);
                if (c == null || c.id() == null) continue;
                byId.putIfAbsent(c.id(), c);
                lexRank.putIfAbsent(c.id(), i + 1);
            }
        }
        if (semanticRanked != null) {
            for (int i = 0; i < semanticRanked.size(); i++) {
                Chunk c = semanticRanked.get(i);
                if (c == null || c.id() == null) continue;
                byId.putIfAbsent(c.id(), c);
                semRank.putIfAbsent(c.id(), i + 1);
            }
        }

        List<FusedCandidate> fused = new ArrayList<>(byId.size());
        for (var entry : byId.entrySet()) {
            String id = entry.getKey();
            int lr = lexRank.getOrDefault(id, -1);
            int sr = semRank.getOrDefault(id, -1);
            double score = (lr > 0 ? 1.0 / (safeK + lr) : 0.0)
                    + (sr > 0 ? 1.0 / (safeK + sr) : 0.0);
            fused.add(new FusedCandidate(entry.getValue(), score, lr, sr));
        }

        fused.sort(Comparator.comparingDouble(FusedCandidate::rrfScore).reversed());
        return fused;
    }

    /**
     * Removes exact and near-duplicate chunks while preserving the highest-ranked representative.
     */
    public static List<Chunk> deduplicate(List<Chunk> ranked, double jaccardThreshold) {
        if (ranked == null || ranked.size() <= 1) {
            return ranked == null ? List.of() : List.copyOf(ranked);
        }
        double threshold = Math.max(0.5, Math.min(1.0, jaccardThreshold));
        List<Chunk> kept = new ArrayList<>(ranked.size());
        List<Set<String>> keptTokenSets = new ArrayList<>(ranked.size());
        Set<String> seenFingerprints = new HashSet<>();

        for (Chunk chunk : ranked) {
            if (chunk == null || chunk.content() == null) continue;
            String norm = normalize(chunk.content());
            if (!seenFingerprints.add(norm)) continue;

            Set<String> tokens = tokenize(norm);
            boolean duplicate = false;
            if (tokens.size() >= 6) {
                for (Set<String> prev : keptTokenSets) {
                    if (jaccard(tokens, prev) >= threshold) {
                        duplicate = true;
                        break;
                    }
                }
            }
            if (!duplicate) {
                kept.add(chunk);
                keptTokenSets.add(tokens);
            }
        }
        return kept;
    }

    /**
     * Applies per-document diversity capping and enforces a strict maximum chunk count
     * (never padding when fewer relevant chunks exist).
     */
    public static List<Chunk> selectDiverse(List<Chunk> ranked, int maxChunks, int maxPerDocument) {
        if (ranked == null || ranked.isEmpty() || maxChunks <= 0) return List.of();
        int cap = Math.min(maxChunks, 10);
        int perDocCap = Math.max(1, maxPerDocument);

        List<Chunk> selected = new ArrayList<>(Math.min(cap, ranked.size()));
        Map<String, Integer> docCounts = new HashMap<>();

        for (Chunk chunk : ranked) {
            if (selected.size() >= cap) break;
            if (chunk == null) continue;
            String docKey = chunk.indexId() != null ? chunk.indexId() : chunk.id();
            int count = docCounts.getOrDefault(docKey, 0);
            if (count >= perDocCap) continue;
            selected.add(chunk);
            docCounts.put(docKey, count + 1);
        }
        return selected;
    }

    private static String normalize(String text) {
        String folded = DIACRITICS.matcher(
                Normalizer.normalize(text.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
        ).replaceAll("").replace('đ', 'd');
        return NON_ALNUM.matcher(folded).replaceAll(" ").replaceAll("\\s+", " ").strip();
    }

    private static Set<String> tokenize(String normalized) {
        if (normalized.isEmpty()) return Set.of();
        return new HashSet<>(Arrays.asList(normalized.split(" ")));
    }

    private static double jaccard(Set<String> a, Set<String> b) {
        if (a.isEmpty() || b.isEmpty()) return 0.0;
        int inter = 0;
        Set<String> small = a.size() <= b.size() ? a : b;
        Set<String> large = a.size() <= b.size() ? b : a;
        for (String t : small) {
            if (large.contains(t)) inter++;
        }
        int union = a.size() + b.size() - inter;
        return union == 0 ? 0.0 : (double) inter / union;
    }
}
