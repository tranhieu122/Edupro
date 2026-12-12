package com.hieu.edurepo.assistant.provider;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.retrieval.EmbeddingProvider;
import com.hieu.edurepo.assistant.retrieval.EmbeddingProviderException;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;

/**
 * Local Ollama Embedding Provider ({@code nomic-embed-text:latest}, 768 dimensions).
 *
 * <p>Strictly uses an explicit model namespace ({@code ollama:nomic-embed-text:latest}) so
 * {@code DocumentRetrievalService} NEVER mixes Nomic vectors with OpenAI or Python vectors.</p>
 */
@Component("ollamaEmbeddingProvider")
public class OllamaEmbeddingProvider implements EmbeddingProvider {

    private static final int NOMIC_DIMENSIONS = 768;

    private final AssistantProperties properties;
    private final OllamaChatProvider ollamaChat;
    private final ObjectMapper json;
    private final HttpClient http;

    public OllamaEmbeddingProvider(AssistantProperties properties, OllamaChatProvider ollamaChat, ObjectMapper json) {
        this.properties = properties;
        this.ollamaChat = ollamaChat;
        this.json = json;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .proxy(java.net.ProxySelector.of(null))
                .build();
    }

    @Override
    public boolean configured() {
        return ollamaChat.isEnabled()
                && properties.getOllamaEmbeddingModel() != null
                && !properties.getOllamaEmbeddingModel().isBlank();
    }

    @Override
    public String providerType() {
        return "OLLAMA";
    }

    @Override
    public String modelId() {
        return "ollama:" + properties.getOllamaEmbeddingModel();
    }

    @Override
    public int dimensions() {
        return NOMIC_DIMENSIONS;
    }

    @Override
    public boolean healthy() {
        return configured() && ollamaChat.listInstalledModels(false).contains(properties.getOllamaEmbeddingModel());
    }

    @Override
    public List<float[]> embedDocuments(List<Input> inputs) {
        if (!configured() || inputs == null || inputs.isEmpty()) {
            return List.of();
        }
        List<String> texts = inputs.stream().map(i -> i.text() == null ? "" : i.text()).toList();
        return embedBatch(texts);
    }

    @Override
    public float[] embedQuery(String query) {
        List<float[]> res = embedBatch(List.of(query == null ? "" : query));
        if (res.isEmpty()) {
            throw new EmbeddingProviderException("OLLAMA_EMBED_EMPTY");
        }
        return res.getFirst();
    }

    private List<float[]> embedBatch(List<String> texts) {
        try {
            String baseUrl = properties.getOllamaBaseUrl().replaceAll("/+$", "");
            String payload = json.writeValueAsString(Map.of(
                    "model", properties.getOllamaEmbeddingModel(),
                    "input", texts
            ));
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + "/api/embed"))
                    .timeout(Duration.ofSeconds(Math.min(30, properties.getOllamaTimeoutSeconds())))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() != 200) {
                throw new EmbeddingProviderException("OLLAMA_EMBED_HTTP_" + resp.statusCode(), resp.statusCode());
            }
            JsonNode embeddingsNode = json.readTree(resp.body()).path("embeddings");
            if (!embeddingsNode.isArray() || embeddingsNode.size() != texts.size()) {
                throw new EmbeddingProviderException("OLLAMA_EMBED_INVALID_SHAPE");
            }
            List<float[]> out = new ArrayList<>(embeddingsNode.size());
            for (JsonNode vecNode : embeddingsNode) {
                float[] vec = new float[vecNode.size()];
                for (int i = 0; i < vecNode.size(); i++) {
                    vec[i] = (float) vecNode.get(i).asDouble(0.0);
                }
                out.add(vec);
            }
            return out;
        } catch (EmbeddingProviderException e) {
            throw e;
        } catch (Exception ex) {
            throw new EmbeddingProviderException("OLLAMA_EMBED_UNAVAILABLE", 503);
        }
    }
}
