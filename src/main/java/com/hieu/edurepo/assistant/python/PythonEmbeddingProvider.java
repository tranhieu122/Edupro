package com.hieu.edurepo.assistant.python;

import com.hieu.edurepo.assistant.retrieval.EmbeddingProvider;
import com.hieu.edurepo.assistant.retrieval.EmbeddingProviderException;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Python-backed local {@link EmbeddingProvider} calling {@code POST /v1/embedding} and
 * {@code POST /v1/embedding/batch} on the internal Python AI Service.
 * Zero OpenAI API calls; falls back cleanly in {@code RoutingEmbeddingProvider} when offline.
 */
@Component("pythonEmbeddingProvider")
public class PythonEmbeddingProvider implements EmbeddingProvider {

    private final PythonAiProperties properties;
    private final PythonAiClient client;

    public PythonEmbeddingProvider(PythonAiProperties properties, PythonAiClient client) {
        this.properties = properties;
        this.client = client;
    }

    @Override
    public boolean configured() {
        return client.isAvailable();
    }

    @Override
    public boolean healthy() {
        return client.isAvailable();
    }

    @Override
    public String providerType() {
        return "PYTHON_LOCAL";
    }

    @Override
    public String modelId() {
        return properties.getEmbeddingModelId();
    }

    @Override
    public int dimensions() {
        return properties.getEmbeddingDimensions();
    }

    @Override
    public List<float[]> embedDocuments(List<Input> inputs) {
        if (inputs == null || inputs.isEmpty()) return List.of();
        if (!configured()) throw new EmbeddingProviderException("PYTHON_EMBEDDING_UNAVAILABLE");

        List<String> texts = inputs.stream()
                .map(i -> (i.title() != null && !i.title().isBlank())
                        ? i.title().strip() + "\n" + i.text().strip()
                        : i.text().strip())
                .toList();

        try {
            JsonNode resp = client.post(
                    "/v1/embedding/batch",
                    Map.of("texts", texts, "mode", "passage"),
                    properties.getEmbeddingTimeoutMillis()
            );
            JsonNode vectorsNode = resp.path("vectors");
            if (!vectorsNode.isArray() || vectorsNode.size() != inputs.size()) {
                throw new EmbeddingProviderException("EMBEDDING_INVALID_RESPONSE");
            }
            List<float[]> out = new ArrayList<>(vectorsNode.size());
            for (JsonNode vecNode : vectorsNode) {
                out.add(toFloatArray(vecNode));
            }
            return List.copyOf(out);
        } catch (EmbeddingProviderException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new EmbeddingProviderException("PYTHON_EMBEDDING_FAILED");
        }
    }

    @Override
    public float[] embedQuery(String query) {
        if (query == null || query.isBlank()) {
            throw new EmbeddingProviderException("EMBEDDING_INVALID_INPUT");
        }
        if (!configured()) throw new EmbeddingProviderException("PYTHON_EMBEDDING_UNAVAILABLE");
        try {
            JsonNode resp = client.post(
                    "/v1/embedding",
                    Map.of("text", query.strip(), "mode", "query"),
                    properties.getEmbeddingTimeoutMillis()
            );
            return toFloatArray(resp.path("vector"));
        } catch (EmbeddingProviderException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new EmbeddingProviderException("PYTHON_EMBEDDING_FAILED");
        }
    }

    private float[] toFloatArray(JsonNode node) {
        if (!node.isArray() || node.isEmpty()) {
            throw new EmbeddingProviderException("EMBEDDING_EMPTY_VECTOR");
        }
        float[] vec = new float[node.size()];
        for (int i = 0; i < node.size(); i++) {
            vec[i] = (float) node.get(i).asDouble();
        }
        if (vec.length != dimensions()) {
            throw new EmbeddingProviderException("EMBEDDING_DIMENSION_MISMATCH");
        }
        return vec;
    }
}
