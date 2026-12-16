package com.hieu.edurepo.assistant.python;

import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.util.*;

/**
 * Python-backed Reranking Provider ({@code POST /v1/rerank}).
 * Only receives chunks already authorized by Java; returns empty Optional on outage
 * so Java seamlessly falls back to its existing deterministic hybrid ranking.
 */
@Component
public class PythonRerankingProvider {

    public record Candidate(String chunkId, String section, String text, double baseScore) {}
    public record RankedChunk(String chunkId, double score, double lexicalScore, double semanticScore, int rank) {}

    private final PythonAiProperties properties;
    private final PythonAiClient client;

    public PythonRerankingProvider(PythonAiProperties properties, PythonAiClient client) {
        this.properties = properties;
        this.client = client;
    }

    public boolean available() {
        return client.isAvailable();
    }

    public Optional<List<RankedChunk>> rerank(String question, List<Candidate> candidates, int topK) {
        if (!client.isAvailable() || question == null || question.isBlank() || candidates == null || candidates.isEmpty()) {
            return Optional.empty();
        }
        int safeTopK = Math.clamp(topK, 1, 10);
        List<Map<String, Object>> payloadCandidates = candidates.stream()
                .limit(40)
                .map(c -> Map.<String, Object>of(
                        "chunk_id", c.chunkId(),
                        "section", c.section() != null ? c.section() : "",
                        "text", c.text() != null ? c.text() : "",
                        "base_score", c.baseScore()
                ))
                .toList();

        try {
            JsonNode resp = client.post(
                    "/v1/rerank",
                    Map.of("question", question.strip(), "candidates", payloadCandidates, "top_k", safeTopK),
                    properties.getRerankTimeoutMillis()
            );
            JsonNode itemsNode = resp.path("items");
            if (!itemsNode.isArray()) return Optional.empty();
            List<RankedChunk> ranked = new ArrayList<>(itemsNode.size());
            for (JsonNode item : itemsNode) {
                ranked.add(new RankedChunk(
                        item.path("chunk_id").asString(),
                        item.path("score").asDouble(0.0),
                        item.path("lexical_score").asDouble(0.0),
                        item.path("semantic_score").asDouble(0.0),
                        item.path("rank").asInt(ranked.size() + 1)
                ));
            }
            return Optional.of(List.copyOf(ranked));
        } catch (Exception ex) {
            return Optional.empty();
        }
    }
}
