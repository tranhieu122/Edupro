package com.hieu.edurepo.assistant.memory;

import com.hieu.edurepo.assistant.cache.LocalEmbeddingService;
import com.hieu.edurepo.assistant.cache.QuestionNormalizer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Layer 3 HRAM – Hybrid Memory Retrieval Engine using Reciprocal Rank Fusion (RRF):
 *   RRF(d) = Σ [ weight_i / (k + rank_i(d)) ]
 *
 * Fuses 4 independent channels without naively adding unnormalized BM25 & cosine scores:
 *   1. BM25 Keyword Search (over Vietnamese-normalized question + answer preview)
 *   2. Named Entity Matching (Spring Academy, Spring Security, JUnit 5, book/course titles, tech stack)
 *   3. Semantic Vector Similarity (Local Embedding with graceful degradation to KEYWORD_FALLBACK)
 *   4. Temporal & Context Compatibility Reranking (preserves historical date requests without recency bias)
 */
@Service
public class HybridMemoryRetrievalEngine {

    private static final Logger log = LoggerFactory.getLogger(HybridMemoryRetrievalEngine.class);

    /** Known multi-word tech/course/book/platform entities + capitalized proper-noun phrases. */
    private static final Pattern KNOWN_ENTITIES = Pattern.compile(
            "(?i)\\b(spring\\s+academy|spring\\s+boot|spring\\s+security|spring\\s+data\\s+jpa|spring\\s+mvc|spring\\s+webflux|spring\\s+cloud|junit\\s*5|junit|oracle\\s+java|effective\\s+java|fluent\\s+python|clean\\s+code|baeldung|coursera|udemy|mysql|postgresql|docker\\s+compose|docker|kubernetes|hibernate|react|angular|vue|python|java|javascript|typescript|convolutional\\s+networks?|deep\\s+learning|machine\\s+learning|dijkstra|redis|kafka)\\b");

    private static final Pattern PROPER_ENTITY = Pattern.compile("\\b([A-Z][a-zA-Z0-9+#]{2,}(?:\\s+[A-Z][a-zA-Z0-9+#]{2,}){0,2})\\b");

    private static final Set<String> STOP_TOKENS = Set.of(
            "ve", "la", "gi", "cua", "toi", "ban", "da", "cho", "va", "co", "khong", "nhung", "cac",
            "mot", "phan", "bai", "cau", "hoi", "the", "nao", "trong", "tu", "den", "hay", "giup",
            "hom", "truoc", "qua", "nay", "tuan", "thang", "ngay", "nho", "tim", "lai", "xem",
            "gioi", "thieu", "tao", "tra", "loi", "khoa", "hoc", "cuon", "sach", "tai", "lieu"
    );

    public record RankedMemory(
            AiMemoryIndexEntity entity,
            double rrfScore,
            double bm25Score,
            double entityScore,
            double semanticScore,
            Set<String> matchedEntities,
            String executionSource
    ) {}

    public record RetrievalBundle(
            List<RankedMemory> results,
            String executionSource,
            boolean embeddingDegraded
    ) {}

    private final QuestionNormalizer normalizer;
    private final LocalEmbeddingService embeddingService;
    private final double rrfK;
    private final double bm25Weight;
    private final double entityWeight;
    private final double semanticWeight;

    public HybridMemoryRetrievalEngine(
            QuestionNormalizer normalizer,
            LocalEmbeddingService embeddingService,
            @Value("${edurepo.hram.rrf-k:60.0}") double rrfK,
            @Value("${edurepo.hram.weight-bm25:1.0}") double bm25Weight,
            @Value("${edurepo.hram.weight-entity:1.35}") double entityWeight,
            @Value("${edurepo.hram.weight-semantic:1.15}") double semanticWeight
    ) {
        this.normalizer = normalizer;
        this.embeddingService = embeddingService;
        this.rrfK = Math.max(1.0d, rrfK);
        this.bm25Weight = bm25Weight;
        this.entityWeight = entityWeight;
        this.semanticWeight = semanticWeight;
    }

    public Set<String> extractEntities(String text) {
        if (text == null || text.isBlank()) return Set.of();
        Set<String> entities = new LinkedHashSet<>();
        Matcher km = KNOWN_ENTITIES.matcher(text);
        while (km.find()) {
            entities.add(normalizer.stripDiacritics(km.group(1)).replaceAll("\\s+", " ").trim());
        }
        Matcher pm = PROPER_ENTITY.matcher(text);
        while (pm.find()) {
            String candidate = pm.group(1).trim();
            String folded = normalizer.stripDiacritics(candidate);
            if (folded.length() >= 4 && !STOP_TOKENS.contains(folded) && !folded.startsWith("ban ") && !folded.startsWith("hom ")) {
                entities.add(folded);
            }
        }
        return entities;
    }

    public RetrievalBundle retrieve(
            String queryFocus,
            List<AiMemoryIndexEntity> candidates,
            TemporalExpressionParser.TimeFilter timeFilter,
            boolean isPureTimeQuery
    ) {
        if (candidates == null || candidates.isEmpty()) {
            return new RetrievalBundle(List.of(), "NONE", false);
        }

        if (isPureTimeQuery) {
            List<RankedMemory> chronological = candidates.stream()
                    .map(c -> new RankedMemory(c, 1.0d, 1.0d, 0.0d, 0.0d, Set.of(), "CONVERSATION_MEMORY_RAG"))
                    .toList();
            return new RetrievalBundle(chronological, "CONVERSATION_MEMORY_RAG", false);
        }

        QuestionNormalizer.SemanticConstraints queryConstraints = normalizer.extractConstraints(queryFocus);
        Set<String> queryEntities = extractEntities(queryFocus);
        List<String> queryTokens = tokenize(queryFocus);

        // Pre-compute corpus document frequency for genuine BM25
        Map<Long, List<String>> docTokens = new HashMap<>();
        Map<String, Integer> df = new HashMap<>();
        double totalDocLen = 0.0d;
        for (AiMemoryIndexEntity mem : candidates) {
            String combined = safe(mem.getOriginalQuestion()) + " " + safe(mem.getAnswerPreview()) + " " + safe(mem.getTopic());
            List<String> toks = tokenize(combined);
            docTokens.put(mem.getId(), toks);
            totalDocLen += toks.size();
            for (String uniqueTok : new HashSet<>(toks)) {
                df.merge(uniqueTok, 1, Integer::sum);
            }
        }
        double avgdl = Math.max(1.0d, totalDocLen / candidates.size());
        int nDocs = candidates.size();

        // Channel 3: Try embedding vector (gracefully degrades to KEYWORD_FALLBACK on failure)
        float[] queryVec = null;
        boolean embeddingDegraded = false;
        try {
            queryVec = embeddingService.embed(queryFocus);
        } catch (Exception ex) {
            embeddingDegraded = true;
            log.warn("HRAM embedding degraded to KEYWORD_FALLBACK: {}", ex.getMessage());
        }

        // Compute raw per-channel scores (filtered by hard version/tech constraints)
        Map<Long, Double> bm25Scores = new HashMap<>();
        Map<Long, Double> entityScores = new HashMap<>();
        Map<Long, Set<String>> matchedEntityMap = new HashMap<>();
        Map<Long, Double> semanticScores = new HashMap<>();
        List<AiMemoryIndexEntity> eligible = new ArrayList<>();

        for (AiMemoryIndexEntity mem : candidates) {
            QuestionNormalizer.SemanticConstraints memConstraints = normalizer.extractConstraints(mem.getOriginalQuestion());
            // Hard constraint: if user explicitly specifies a tech version (e.g. Spring Boot 3), reject Spring Boot 2
            if (!queryConstraints.techVersions().isEmpty()
                    && !Objects.equals(queryConstraints.techVersions(), memConstraints.techVersions())) {
                continue;
            }
            // Hard constraint: if user specifies a specific technology and memory has completely disjoint tech
            String memFull = safe(mem.getOriginalQuestion()) + " " + safe(mem.getAnswerPreview());
            Set<String> memEntities = extractEntities(memFull);
            Set<String> matchedEnts = new LinkedHashSet<>();
            for (String qe : queryEntities) {
                if (memEntities.contains(qe) || normalizer.stripDiacritics(memFull).contains(qe)) {
                    matchedEnts.add(qe);
                }
            }
            if (!queryConstraints.technologies().isEmpty() && matchedEnts.isEmpty()) {
                boolean anyTechOverlap = queryConstraints.technologies().stream()
                        .anyMatch(t -> memConstraints.technologies().contains(t)
                                || normalizer.stripDiacritics(memFull).contains(t.replace("_", " ")));
                if (!anyTechOverlap) continue;
            }

            eligible.add(mem);

            double bm25 = computeBm25(queryTokens, docTokens.getOrDefault(mem.getId(), List.of()), df, nDocs, avgdl);
            bm25Scores.put(mem.getId(), bm25);

            double entScore = queryEntities.isEmpty() ? 0.0d : ((double) matchedEnts.size() / queryEntities.size());
            entityScores.put(mem.getId(), entScore);
            matchedEntityMap.put(mem.getId(), matchedEnts);

            double semScore = 0.0d;
            if (queryVec != null && mem.getEmbeddingVector() != null) {
                float[] memVec = embeddingService.decodeVector(mem.getEmbeddingVector());
                if (memVec != null) {
                    semScore = Math.max(0.0d, embeddingService.cosineSimilarity(queryVec, memVec));
                }
            }
            semanticScores.put(mem.getId(), semScore);
        }

        if (eligible.isEmpty()) {
            return new RetrievalBundle(List.of(), embeddingDegraded ? "KEYWORD_FALLBACK" : "NONE", embeddingDegraded);
        }

        // Convert each channel to 1-based rank maps for Reciprocal Rank Fusion (RRF)
        Map<Long, Integer> bm25Ranks = buildRankMap(eligible, bm25Scores, 0.05d);
        Map<Long, Integer> entityRanks = buildRankMap(eligible, entityScores, 0.01d);
        Map<Long, Integer> semanticRanks = embeddingDegraded ? Map.of() : buildRankMap(eligible, semanticScores, 0.25d);

        LocalDateTime now = LocalDateTime.now();
        boolean explicitHistoricalTime = timeFilter != null && (timeFilter.hasDateBounds()
                || timeFilter.order() == TemporalExpressionParser.OrderPreference.EARLIEST);

        String execSource = embeddingDegraded ? "KEYWORD_FALLBACK" : "HYBRID_MEMORY_RAG";
        List<RankedMemory> fused = new ArrayList<>();

        for (AiMemoryIndexEntity mem : eligible) {
            Long id = mem.getId();
            double bm25 = bm25Scores.getOrDefault(id, 0.0d);
            double ent = entityScores.getOrDefault(id, 0.0d);
            double sem = semanticScores.getOrDefault(id, 0.0d);

            // Require at least one real evidence signal (never return unrelated noise)
            if (bm25 < 0.05d && ent <= 0.0d && sem < 0.45d) {
                continue;
            }

            double rrf = 0.0d;
            if (bm25Ranks.containsKey(id)) rrf += bm25Weight / (rrfK + bm25Ranks.get(id));
            if (entityRanks.containsKey(id)) rrf += entityWeight / (rrfK + entityRanks.get(id));
            if (semanticRanks.containsKey(id)) rrf += semanticWeight / (rrfK + semanticRanks.get(id));

            // Exact normalized question match gets top boost
            if (normalizer.normalize(queryFocus).equals(mem.getNormalizedQuestion())) {
                rrf += 0.05d;
            }

            // Soft temporal relevance bonus ONLY when user did NOT ask for a specific older date
            if (!explicitHistoricalTime && mem.getSourceCreatedAt() != null) {
                long ageDays = Math.max(0L, Duration.between(mem.getSourceCreatedAt(), now).toDays());
                double recencyBoost = 0.002d / (1.0d + (ageDays / 30.0d));
                rrf += recencyBoost;
            }

            fused.add(new RankedMemory(mem, rrf, bm25, ent, sem,
                    matchedEntityMap.getOrDefault(id, Set.of()), execSource));
        }

        if (timeFilter != null && timeFilter.order() == TemporalExpressionParser.OrderPreference.EARLIEST) {
            fused.sort(Comparator.comparing(r -> r.entity().getSourceCreatedAt()));
        } else if (timeFilter != null && timeFilter.order() == TemporalExpressionParser.OrderPreference.LATEST) {
            fused.sort(Comparator.comparing((RankedMemory r) -> r.entity().getSourceCreatedAt()).reversed());
        } else {
            fused.sort(Comparator.comparingDouble(RankedMemory::rrfScore).reversed());
        }

        return new RetrievalBundle(fused, fused.isEmpty() ? "NONE" : execSource, embeddingDegraded);
    }

    private double computeBm25(List<String> queryTokens, List<String> docTokens, Map<String, Integer> df, int nDocs, double avgdl) {
        if (queryTokens.isEmpty() || docTokens.isEmpty()) return 0.0d;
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

    private Map<Long, Integer> buildRankMap(List<AiMemoryIndexEntity> items, Map<Long, Double> scores, double minThreshold) {
        List<AiMemoryIndexEntity> filtered = items.stream()
                .filter(e -> scores.getOrDefault(e.getId(), 0.0d) >= minThreshold)
                .sorted(Comparator.comparingDouble((AiMemoryIndexEntity e) -> scores.getOrDefault(e.getId(), 0.0d)).reversed())
                .toList();
        Map<Long, Integer> ranks = new HashMap<>();
        for (int i = 0; i < filtered.size(); i++) {
            ranks.put(filtered.get(i).getId(), i + 1);
        }
        return ranks;
    }

    private List<String> tokenize(String text) {
        String folded = normalizer.stripDiacritics(normalizer.normalize(text));
        List<String> tokens = new ArrayList<>();
        for (String t : folded.split("[^a-z0-9+#]+")) {
            if (t.length() >= 2 && !STOP_TOKENS.contains(t)) {
                tokens.add(t);
            }
        }
        return tokens;
    }

    private String safe(String s) {
        return s == null ? "" : s;
    }
}
