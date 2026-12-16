package com.hieu.edurepo.assistant.python;

import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.util.*;

/**
 * Python-backed Document Summarization & Recommendation Scoring adapter
 * ({@code POST /v1/document/summarize}, {@code POST /v1/recommendation/score}).
 * Falls back cleanly via {@link Optional#empty()} when Python is disabled or unreachable.
 */
@Component
public class PythonDocumentProvider {

    public record ExtractiveSummary(String summary, String summaryMode, List<String> keywords, String language) {}

    private final PythonAiProperties properties;
    private final PythonAiClient client;

    public PythonDocumentProvider(PythonAiProperties properties, PythonAiClient client) {
        this.properties = properties;
        this.client = client;
    }

    public Optional<ExtractiveSummary> summarizeExtractive(String text, int maxSentences, int maxChars) {
        if (!client.isAvailable() || text == null || text.isBlank()) {
            return Optional.empty();
        }
        try {
            JsonNode resp = client.post(
                    "/v1/document/summarize",
                    Map.of(
                            "text", text.strip(),
                            "max_sentences", Math.clamp(maxSentences, 1, 10),
                            "max_chars", Math.clamp(maxChars, 120, 3000)
                    ),
                    properties.getDocumentTimeoutMillis()
            );
            List<String> kws = new ArrayList<>();
            if (resp.path("keywords").isArray()) {
                for (JsonNode n : resp.path("keywords")) kws.add(n.asString());
            }
            return Optional.of(new ExtractiveSummary(
                    resp.path("summary").asString(""),
                    resp.path("summary_mode").asString("EXTRACTIVE_LOCAL"),
                    List.copyOf(kws),
                    resp.path("language").asString("unknown")
            ));
        } catch (Exception ex) {
            return Optional.empty();
        }
    }
}
