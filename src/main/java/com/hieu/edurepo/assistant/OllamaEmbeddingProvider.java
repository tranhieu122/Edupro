package com.hieu.edurepo.assistant;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Local Ollama embedding adapter. */
@org.springframework.stereotype.Component
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(prefix = "app.assistant", name = "provider", havingValue = "ollama")
public class OllamaEmbeddingProvider implements EmbeddingProvider {
    private final AssistantProperties properties;
    private final ObjectMapper json;
    private final HttpClient client;

    public OllamaEmbeddingProvider(AssistantProperties properties, ObjectMapper json) {
        this.properties = properties;
        this.json = json;
        this.client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    }

    @Override public boolean configured() {
        return properties.isEnabled() && properties.isEmbeddingEnabled()
                && "ollama".equalsIgnoreCase(properties.getProvider())
                && "HYBRID".equalsIgnoreCase(properties.getRetrievalMode())
                && !properties.getEmbeddingModel().isBlank() && validEndpoint();
    }

    @Override public List<float[]> embedDocuments(List<Input> inputs) {
        if (inputs.isEmpty()) return List.of();
        requireConfigured();
        List<String> texts = inputs.stream().map(this::text).toList();
        JsonNode root = post(texts);
        return vectors(root, texts.size());
    }

    @Override public float[] embedQuery(String query) {
        requireConfigured();
        List<float[]> values = vectors(post(List.of(text(new Input("", query)))), 1);
        return values.getFirst();
    }

    private String text(Input input) {
        String value = input.title() == null || input.title().isBlank()
                ? input.text() : input.title().strip() + "\n" + input.text();
        if (value == null || value.isBlank()) throw new EmbeddingProviderException("EMBEDDING_INVALID_INPUT");
        if (value.length() > properties.getEmbeddingMaxInputChars())
            throw new EmbeddingProviderException("EMBEDDING_INPUT_TOO_LARGE");
        return value.strip();
    }

    private JsonNode post(List<String> inputs) {
        try {
            var payload = new LinkedHashMap<String,Object>();
            payload.put("model", properties.getEmbeddingModel());
            payload.put("input", inputs);
            String body = json.writeValueAsString(payload);
            HttpRequest request = HttpRequest.newBuilder(endpoint())
                    .timeout(Duration.ofSeconds(properties.getEmbeddingTimeoutSeconds()))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8)).build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200) {
                if (response.statusCode() == 404) throw new EmbeddingProviderException("EMBEDDING_MODEL_NOT_FOUND");
                throw new EmbeddingProviderException("EMBEDDING_PROVIDER_ERROR");
            }
            return json.readTree(response.body());
        } catch (EmbeddingProviderException e) { throw e;
        } catch (java.net.http.HttpTimeoutException e) { throw new EmbeddingProviderException("EMBEDDING_TIMEOUT");
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new EmbeddingProviderException("EMBEDDING_INTERRUPTED");
        } catch (Exception e) { throw new EmbeddingProviderException("EMBEDDING_UNAVAILABLE"); }
    }

    private List<float[]> vectors(JsonNode root, int expected) {
        JsonNode all = root.path("embeddings");
        if (!all.isArray() || all.size() != expected) throw new EmbeddingProviderException("EMBEDDING_INVALID_RESPONSE");
        List<float[]> result = new ArrayList<>(expected);
        for (JsonNode row : all) {
            if (!row.isArray() || row.size() != properties.getEmbeddingDimensions())
                throw new EmbeddingProviderException("EMBEDDING_DIMENSION_MISMATCH");
            float[] vector = new float[row.size()];
            for (int i = 0; i < vector.length; i++) {
                if (!row.get(i).isNumber()) throw new EmbeddingProviderException("EMBEDDING_INVALID_RESPONSE");
                vector[i] = (float) row.get(i).asDouble();
            }
            result.add(vector);
        }
        return List.copyOf(result);
    }

    private URI endpoint() {
        if (!validEndpoint()) throw new EmbeddingProviderException("EMBEDDING_CONFIG_INVALID");
        return URI.create(properties.getOllamaBaseUrl().replaceAll("/+$", "") + "/api/embed");
    }
    private boolean validEndpoint() {
        try {
            URI uri = URI.create(properties.getOllamaBaseUrl());
            return "http".equals(uri.getScheme()) && Set.of("localhost", "127.0.0.1", "[::1]").contains(uri.getHost())
                    && uri.getUserInfo() == null && uri.getQuery() == null && uri.getFragment() == null;
        } catch (Exception e) { return false; }
    }
    private void requireConfigured() { if (!configured()) throw new EmbeddingProviderException("EMBEDDING_NOT_CONFIGURED"); }
}
