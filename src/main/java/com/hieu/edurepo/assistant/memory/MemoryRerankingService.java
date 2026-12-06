package com.hieu.edurepo.assistant.memory;

import com.hieu.edurepo.assistant.cache.LocalEmbeddingService;
import com.hieu.edurepo.assistant.cache.QuestionNormalizer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;

/**
 * AI Memory 3.0 Sections 5 & 6 — Adaptive Hybrid Memory Retrieval & 8-Step Local Reranking Pipeline.
 *
 * Normalized weighted fusion (configurable via AiMemoryProperties):
 *   45% Semantic relevance + 25% Keyword/BM25 relevance + 15% Context/Entity relevance
 *   + 10% Memory quality/feedback + 5% Recency decay
 *
 * Pipeline stages:
 *   1. Candidate pool (up to retrievalCandidates = 20)
 *   2. Strict ownership & access-scope authorization check (NEVER bypassed by relevance score)
 *   3. Expiration, invalidation & negative-feedback quality floor filtering
 *   4. Deduplication by normalized content fingerprint
 *   5. 5-signal normalized scoring with graceful fallback if embeddings fail
 *   6. Hard query compatibility checks (tech version, negation, disjoint tech)
 *   7. Rank top rerankingCandidates (10) -> select at most finalMemories (5)
 *   8. Enforce strict memoryTokenBudget (<= 2,500 tokens, isolated from Document RAG chunk budgets)
 */
@Service
public class MemoryRerankingService {

    private static final Logger log = LoggerFactory.getLogger(MemoryRerankingService.class);

    public enum MemorySourceKind {
        EPISODIC_QA,
        CONSOLIDATED_SUMMARY,
        SEMANTIC_KNOWLEDGE
    }

    public record MemoryCandidate(
            Long id,
            MemorySourceKind kind,
            Long ownerUserId,
            String accessScope,
            String sessionId,
            String topic,
            String titleOrQuestion,
            String content,
            String embeddingVector,
            double qualityScore,
            boolean verified,
            boolean invalidated,
            LocalDateTime createdAt,
            LocalDateTime expiresAt
    ) {}

    public record ScoredMemory(
            MemoryCandidate candidate,
            double finalScore,
            double semanticScore,
            double keywordScore,
            double contextScore,
            double qualityScore,
            double recencyScore,
            int estimatedTokens
    ) {}

    public record RerankOutcome(
            List<ScoredMemory> selected,
            int totalCandidatesEvaluated,
            int totalTokensUsed,
            boolean embeddingDegraded,
            String executionMode
    ) {}

    private final AiMemoryProperties properties;
    private final QuestionNormalizer normalizer;
    private final LocalEmbeddingService embeddingService;
    private final HybridMemoryRetrievalEngine hybridEngine;

    public MemoryRerankingService(
            AiMemoryProperties properties,
            QuestionNormalizer normalizer,
            LocalEmbeddingService embeddingService,
            HybridMemoryRetrievalEngine hybridEngine
    ) {
        this.properties = properties;
        this.normalizer = normalizer;
        this.embeddingService = embeddingService;
        this.hybridEngine = hybridEngine;
    }

    public RerankOutcome retrieveAndRerank(
            long requestOwnerId,
            String currentSessionId,
            String query,
            List<MemoryCandidate> rawCandidates,
            boolean preserveHistoricalOrder
    ) {
        if (query == null || query.isBlank() || rawCandidates == null || rawCandidates.isEmpty()) {
            return new RerankOutcome(List.of(), 0, 0, false, "NONE");
        }

        LocalDateTime now = LocalDateTime.now();
        QuestionNormalizer.SemanticConstraints qConstraints = normalizer.extractConstraints(query);
        Set<String> qEntities = hybridEngine.extractEntities(query);
        List<String> qTokens = tokenize(query);

        // Step 2 & 3: Strict authorization + expiration + invalidation filtering BEFORE scoring
        List<MemoryCandidate> authorized = new ArrayList<>();
        for (MemoryCandidate c : rawCandidates) {
            if (!isAuthorized(c, requestOwnerId)) continue;
            if (c.invalidated()) continue;
            if (c.expiresAt() != null && !c.expiresAt().isAfter(now)) continue;
            if (c.qualityScore() < 0.25d) continue;
            authorized.add(c);
        }
        if (authorized.isEmpty()) {
            return new RerankOutcome(List.of(), 0, 0, false, "NONE");
        }

        // Step 4: Deduplicate near-identical memory entries (keep highest-quality / newest)
        Map<String, MemoryCandidate> deduped = new LinkedHashMap<>();
        for (MemoryCandidate c : authorized) {
            String fp = normalizer.buildQuestionHash(
                    normalizer.normalize((c.titleOrQuestion() == null ? "" : c.titleOrQuestion()) + " "
                            + (c.content() == null ? "" : c.content().substring(0, Math.min(180, c.content().length())))));
            deduped.merge(fp, c, (a, b) -> b.qualityScore() > a.qualityScore() ? b : a);
        }

        List<MemoryCandidate> pool = deduped.values().stream()
                .limit(properties.getRetrievalCandidates())
                .toList();

        // Try embedding query with graceful degradation
        float[] queryVec = null;
        boolean embeddingDegraded = false;
        try {
            queryVec = embeddingService.embed(query);
        } catch (Exception ex) {
            embeddingDegraded = true;
            log.warn("Memory 3.0 embedding degraded to KEYWORD_FALLBACK: {}", ex.getMessage());
        }

        // Precompute BM25 document frequencies across candidate pool
        Map<String, Integer> df = new HashMap<>();
        Map<Integer, List<String>> tokenMap = new HashMap<>();
        double totalLen = 0.0d;
        for (int i = 0; i < pool.size(); i++) {
            MemoryCandidate c = pool.get(i);
            List<String> toks = tokenize(safe(c.titleOrQuestion()) + " " + safe(c.content()) + " " + safe(c.topic()));
            tokenMap.put(i, toks);
            totalLen += toks.size();
            for (String u : new HashSet<>(toks)) {
                df.merge(u, 1, Integer::sum);
            }
        }
        double avgdl = Math.max(1.0d, totalLen / pool.size());

        // Compute raw BM25 scores to normalize cleanly to [0, 1]
        double[] rawBm25 = new double[pool.size()];
        double maxBm25 = 0.0d;
        for (int i = 0; i < pool.size(); i++) {
            rawBm25[i] = computeBm25(qTokens, tokenMap.get(i), df, pool.size(), avgdl);
            if (rawBm25[i] > maxBm25) maxBm25 = rawBm25[i];
        }

        // Effective weights (if embedding degraded, re-normalize remaining weights so score stays in [0, 1])
        double wSem = embeddingDegraded ? 0.0d : properties.getSemanticWeight();
        double wKey = properties.getKeywordWeight();
        double wCtx = properties.getContextWeight();
        double wQual = properties.getQualityWeight();
        double wRec = preserveHistoricalOrder ? 0.0d : properties.getRecencyWeight();
        double wSum = Math.max(0.0001d, wSem + wKey + wCtx + wQual + wRec);

        List<ScoredMemory> scored = new ArrayList<>();
        for (int i = 0; i < pool.size(); i++) {
            MemoryCandidate c = pool.get(i);

            // Step 6: Hard compatibility guardrails
            QuestionNormalizer.SemanticConstraints cConstraints = normalizer.extractConstraints(safe(c.titleOrQuestion()));
            if (!qConstraints.techVersions().isEmpty()
                    && !cConstraints.techVersions().isEmpty()
                    && !Objects.equals(qConstraints.techVersions(), cConstraints.techVersions())) {
                continue;
            }
            if (!qConstraints.technologies().isEmpty() && !cConstraints.technologies().isEmpty()) {
                boolean overlap = qConstraints.technologies().stream().anyMatch(cConstraints.technologies()::contains);
                if (!overlap) continue;
            }

            // 1. Semantic relevance [0, 1]
            double sem = 0.0d;
            if (!embeddingDegraded && queryVec != null) {
                float[] memVec = c.embeddingVector() != null ? embeddingService.decodeVector(c.embeddingVector()) : null;
                if (memVec == null) {
                    try {
                        memVec = embeddingService.embed(safe(c.titleOrQuestion()) + " " + safe(c.topic()));
                    } catch (Exception ignored) {
                    }
                }
                if (memVec != null) {
                    sem = clamp01(embeddingService.cosineSimilarity(queryVec, memVec));
                }
            }

            // 2. Keyword/BM25 relevance [0, 1]
            double kw = maxBm25 > 0.0d ? clamp01(rawBm25[i] / maxBm25) : 0.0d;

            // 3. Context/Entity relevance [0, 1]
            double ctx = computeContextScore(qConstraints, qEntities, currentSessionId, c);

            // Require at least one genuine relevance signal
            if (sem < 0.30d && kw < 0.12d && ctx < 0.25d) {
                continue;
            }

            // 4. Memory quality [0, 1]
            double qual = clamp01(c.qualityScore() + (c.verified() ? 0.10d : 0.0d));

            // 5. Recency [0, 1]
            double rec = 0.5d;
            if (c.createdAt() != null) {
                long ageDays = Math.max(0L, Duration.between(c.createdAt(), now).toDays());
                rec = clamp01(1.0d / (1.0d + (ageDays / 30.0d)));
            }

            double finalScore = (wSem * sem + wKey * kw + wCtx * ctx + wQual * qual + wRec * rec) / wSum;
            int tokens = estimateTokens(safe(c.titleOrQuestion()) + "\n" + safe(c.content()));
            scored.add(new ScoredMemory(c, finalScore, sem, kw, ctx, qual, rec, tokens));
        }

        // Step 7: Sort -> take rerankingCandidates (10) -> finalMemories (max 5) within memoryTokenBudget (<= 2500)
        scored.sort(Comparator.comparingDouble(ScoredMemory::finalScore).reversed());
        List<ScoredMemory> topReranked = scored.stream()
                .limit(properties.getRerankingCandidates())
                .toList();

        List<ScoredMemory> selected = new ArrayList<>();
        int usedTokens = 0;
        int tokenBudget = properties.getMemoryTokenBudget();
        int maxFinal = properties.getFinalMemories();

        for (ScoredMemory sm : topReranked) {
            if (selected.size() >= maxFinal) break;
            if (usedTokens + sm.estimatedTokens() > tokenBudget) {
                // If first memory alone exceeds budget, include a safely truncated version instead of dropping everything
                if (selected.isEmpty() && tokenBudget >= 100) {
                    int maxChars = Math.max(200, (int) (tokenBudget * 3.2d));
                    String clipped = sm.candidate().content() != null && sm.candidate().content().length() > maxChars
                            ? sm.candidate().content().substring(0, maxChars) + "…"
                            : sm.candidate().content();
                    MemoryCandidate clippedCandidate = new MemoryCandidate(
                            sm.candidate().id(), sm.candidate().kind(), sm.candidate().ownerUserId(),
                            sm.candidate().accessScope(), sm.candidate().sessionId(), sm.candidate().topic(),
                            sm.candidate().titleOrQuestion(), clipped, sm.candidate().embeddingVector(),
                            sm.candidate().qualityScore(), sm.candidate().verified(), sm.candidate().invalidated(),
                            sm.candidate().createdAt(), sm.candidate().expiresAt());
                    int clippedTokens = Math.min(tokenBudget, estimateTokens(clipped));
                    selected.add(new ScoredMemory(clippedCandidate, sm.finalScore(), sm.semanticScore(),
                            sm.keywordScore(), sm.contextScore(), sm.qualityScore(), sm.recencyScore(), clippedTokens));
                    usedTokens += clippedTokens;
                }
                continue;
            }
            selected.add(sm);
            usedTokens += sm.estimatedTokens();
        }

        String mode = selected.isEmpty() ? "NONE" : (embeddingDegraded ? "KEYWORD_FALLBACK" : "HYBRID_MEMORY_3_0");
        return new RerankOutcome(selected, pool.size(), usedTokens, embeddingDegraded, mode);
    }

    private boolean isAuthorized(MemoryCandidate c, long requestOwnerId) {
        if (c == null) return false;
        if (SemanticKnowledgeEntity.SCOPE_PUBLIC_SHARED.equalsIgnoreCase(c.accessScope())) {
            return c.verified();
        }
        return requestOwnerId > 0 && c.ownerUserId() != null && c.ownerUserId().longValue() == requestOwnerId;
    }

    private double computeContextScore(
            QuestionNormalizer.SemanticConstraints qConstraints,
            Set<String> qEntities,
            String currentSessionId,
            MemoryCandidate c
    ) {
        double score = 0.0d;
        String text = normalizer.stripDiacritics(safe(c.titleOrQuestion()) + " " + safe(c.content()) + " " + safe(c.topic()));
        if (!qEntities.isEmpty()) {
            long matched = qEntities.stream().filter(text::contains).count();
            score += 0.65d * ((double) matched / qEntities.size());
        }
        if (qConstraints.topic() != null && c.topic() != null
                && qConstraints.topic().equalsIgnoreCase(c.topic())) {
            score += 0.25d;
        }
        if (currentSessionId != null && !currentSessionId.isBlank() && currentSessionId.equals(c.sessionId())) {
            score += 0.10d;
        }
        return clamp01(score);
    }

    private double computeBm25(List<String> queryTokens, List<String> docTokens, Map<String, Integer> df, int nDocs, double avgdl) {
        if (queryTokens.isEmpty() || docTokens == null || docTokens.isEmpty()) return 0.0d;
        Map<String, Integer> tfMap = new HashMap<>();
        for (String t : docTokens) tfMap.merge(t, 1, Integer::sum);
        double k1 = 1.5d;
        double b = 0.75d;
        double dl = docTokens.size();
        double score = 0.0d;
        for (String qt : new HashSet<>(queryTokens)) {
            int tf = tfMap.getOrDefault(qt, 0);
            if (tf == 0) continue;
            int docFreq = df.getOrDefault(qt, 0);
            double idf = Math.log(1.0d + (nDocs - docFreq + 0.5d) / (docFreq + 0.5d));
            double tfNorm = (tf * (k1 + 1.0d)) / (tf + k1 * (1.0d - b + b * (dl / avgdl)));
            score += idf * tfNorm;
        }
        return score;
    }

    private List<String> tokenize(String text) {
        String folded = normalizer.stripDiacritics(normalizer.normalize(text));
        List<String> tokens = new ArrayList<>();
        for (String t : folded.split("[^a-z0-9+#]+")) {
            if (t.length() >= 2) tokens.add(t);
        }
        return tokens;
    }

    public static int estimateTokens(String text) {
        if (text == null || text.isBlank()) return 0;
        return Math.max(1, (int) Math.ceil(text.length() / 3.5d));
    }

    private static double clamp01(double v) {
        if (!Double.isFinite(v)) return 0.0d;
        return Math.max(0.0d, Math.min(1.0d, v));
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }
}
