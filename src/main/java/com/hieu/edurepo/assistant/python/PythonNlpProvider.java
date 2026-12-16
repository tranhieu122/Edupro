package com.hieu.edurepo.assistant.python;

import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.util.*;

/**
 * Python-backed Vietnamese/English NLP Analyzer ({@code POST /v1/nlp/analyze}).
 * Falls back cleanly via {@link Optional#empty()} when Python is disabled or unreachable.
 */
@Component
public class PythonNlpProvider {

    public record NlpAnalysis(
            String normalizedText,
            String foldedText,
            String language,
            int wordCount,
            List<String> keywords,
            List<String> preservedTechTerms,
            List<String> topics
    ) {}

    private final PythonAiProperties properties;
    private final PythonAiClient client;

    public PythonNlpProvider(PythonAiProperties properties, PythonAiClient client) {
        this.properties = properties;
        this.client = client;
    }

    public Optional<NlpAnalysis> analyze(String text, int maxKeywords) {
        if (!client.isAvailable() || text == null || text.isBlank()) {
            return Optional.empty();
        }
        try {
            JsonNode resp = client.post(
                    "/v1/nlp/analyze",
                    Map.of("text", text.strip(), "max_keywords", Math.clamp(maxKeywords, 1, 30)),
                    properties.getNlpTimeoutMillis()
            );
            return Optional.of(new NlpAnalysis(
                    resp.path("normalized_text").asString(""),
                    resp.path("folded_text").asString(""),
                    resp.path("language").asString("unknown"),
                    resp.path("word_count").asInt(0),
                    readStringList(resp.path("keywords")),
                    readStringList(resp.path("preserved_tech_terms")),
                    readStringList(resp.path("topics"))
            ));
        } catch (Exception ex) {
            return Optional.empty();
        }
    }

    private static List<String> readStringList(JsonNode node) {
        if (!node.isArray()) return List.of();
        List<String> list = new ArrayList<>(node.size());
        for (JsonNode n : node) list.add(n.asString());
        return List.copyOf(list);
    }
}
