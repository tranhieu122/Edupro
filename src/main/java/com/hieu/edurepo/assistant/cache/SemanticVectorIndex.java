package com.hieu.edurepo.assistant.cache;

import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory partitioned vector index for L3 Semantic Cache.
 * Partitioned by (accessScope, language, knowledgeVersion, promptVersion, modelVersion)
 * so semantic search never loads all embeddings from MySQL on every request and never crosses RBAC scopes.
 */
@Component
public class SemanticVectorIndex {

    public record IndexedVector(
            Long cacheId,
            String cacheKey,
            String accessScope,
            String language,
            String intent,
            String knowledgeVersion,
            String promptVersion,
            String modelVersion,
            String embeddingVersion,
            LocalDateTime expiresAt,
            float[] vector,
            QuestionNormalizer.SemanticConstraints constraints
    ) {
        public IndexedVector(
                Long cacheId,
                String cacheKey,
                String accessScope,
                String language,
                String knowledgeVersion,
                String promptVersion,
                String modelVersion,
                LocalDateTime expiresAt,
                float[] vector,
                QuestionNormalizer.SemanticConstraints constraints
        ) {
            this(cacheId, cacheKey, accessScope, language, "GLOBAL_CHAT",
                    knowledgeVersion, promptVersion, modelVersion, "",
                    expiresAt, vector, constraints);
        }
    }

    public record SearchCandidate(Long cacheId, String cacheKey, double similarity) {}

    private final ConcurrentHashMap<String, ConcurrentHashMap<Long, IndexedVector>> partitions = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, String> idToPartition = new ConcurrentHashMap<>();
    private final AiCacheProperties properties;
    private final LocalEmbeddingService embeddingService;
    private final SemanticConstraintValidator constraintValidator;

    public SemanticVectorIndex(
            AiCacheProperties properties,
            LocalEmbeddingService embeddingService,
            SemanticConstraintValidator constraintValidator
    ) {
        this.properties = properties;
        this.embeddingService = embeddingService;
        this.constraintValidator = constraintValidator;
    }

    public String partitionKey(String accessScope, String language, String knowledgeVersion, String promptVersion, String modelVersion) {
        return partitionKey(accessScope, language, "GLOBAL_CHAT", knowledgeVersion, promptVersion, modelVersion, "");
    }

    public String partitionKey(
            String accessScope,
            String language,
            String intent,
            String knowledgeVersion,
            String promptVersion,
            String modelVersion,
            String embeddingVersion
    ) {
        return String.join("|",
                safe(accessScope), safe(language), safe(intent),
                safe(knowledgeVersion), safe(promptVersion), safe(modelVersion), safe(embeddingVersion));
    }

    public void upsert(IndexedVector entry) {
        if (entry == null || entry.cacheId() == null || entry.vector() == null) return;
        String pKey = partitionKey(entry.accessScope(), entry.language(), entry.intent(),
                entry.knowledgeVersion(), entry.promptVersion(), entry.modelVersion(), entry.embeddingVersion());

        // If cacheId moved partitions, clean old one
        String prevPartition = idToPartition.put(entry.cacheId(), pKey);
        if (prevPartition != null && !prevPartition.equals(pKey)) {
            var oldMap = partitions.get(prevPartition);
            if (oldMap != null) oldMap.remove(entry.cacheId());
        }

        ConcurrentHashMap<Long, IndexedVector> bucket = partitions.computeIfAbsent(pKey, k -> new ConcurrentHashMap<>());
        // Enforce bounded capacity per partition to prevent unbounded RAM growth
        int maxEntries = properties.getMaxSemanticIndexEntries();
        if (bucket.size() >= maxEntries && !bucket.containsKey(entry.cacheId())) {
            Iterator<Long> it = bucket.keySet().iterator();
            if (it.hasNext()) {
                Long evictId = it.next();
                bucket.remove(evictId);
                idToPartition.remove(evictId);
            }
        }
        bucket.put(entry.cacheId(), entry);
    }

    public void remove(Long cacheId) {
        if (cacheId == null) return;
        String pKey = idToPartition.remove(cacheId);
        if (pKey != null) {
            var bucket = partitions.get(pKey);
            if (bucket != null) bucket.remove(cacheId);
        }
    }

    public void removeAll(Collection<Long> cacheIds) {
        if (cacheIds == null) return;
        for (Long id : cacheIds) {
            remove(id);
        }
    }

    public void clear() {
        partitions.clear();
        idToPartition.clear();
    }

    public int size() {
        return idToPartition.size();
    }

    public Optional<SearchCandidate> findBestMatch(
            String partitionKey,
            float[] queryVector,
            QuestionNormalizer.SemanticConstraints incomingConstraints,
            double minSimilarity,
            LocalDateTime now
    ) {
        if (queryVector == null || queryVector.length == 0) return Optional.empty();
        var bucket = partitions.get(partitionKey);
        if (bucket == null || bucket.isEmpty()) return Optional.empty();

        SearchCandidate best = null;
        for (IndexedVector candidate : bucket.values()) {
            if (candidate.expiresAt() != null && !candidate.expiresAt().isAfter(now)) {
                continue;
            }
            // Strict semantic constraint check before accepting similarity score
            var check = constraintValidator.validate(incomingConstraints, candidate.constraints());
            if (!check.compatible()) {
                continue;
            }
            double sim = embeddingService.cosineSimilarity(queryVector, candidate.vector());
            if (sim >= minSimilarity && (best == null || sim > best.similarity())) {
                best = new SearchCandidate(candidate.cacheId(), candidate.cacheKey(), sim);
            }
        }
        return Optional.ofNullable(best);
    }

    private String safe(String v) {
        return v == null ? "" : v.trim();
    }
}
