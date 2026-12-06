package com.hieu.edurepo.assistant.provider;

import com.hieu.edurepo.assistant.retrieval.AssistantMonitoringService;
import com.hieu.edurepo.assistant.retrieval.EmbeddingProvider;
import com.hieu.edurepo.assistant.retrieval.EmbeddingProviderException;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.Semaphore;
import javax.net.ssl.SSLException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** OpenAI embeddings adapter. It never logs the key, input text, or vectors. */
@Component
public class OpenAiEmbeddingProvider implements EmbeddingProvider {
    private static final Logger log = LoggerFactory.getLogger(OpenAiEmbeddingProvider.class);
    private static final int MAX_RESPONSE_BYTES = 8 * 1024 * 1024;
    private final AssistantProperties properties;
    private final ObjectMapper json;
    private final AssistantMonitoringService monitoring;
    private final Semaphore slots;
    private volatile HttpClient client;

    public OpenAiEmbeddingProvider(AssistantProperties properties, ObjectMapper json) {
        this(properties, json, AssistantMonitoringService.noop());
    }

    @org.springframework.beans.factory.annotation.Autowired
    public OpenAiEmbeddingProvider(AssistantProperties properties, ObjectMapper json,
                                   @org.springframework.beans.factory.annotation.Autowired(required = false) AssistantMonitoringService monitoring) {
        this.properties = properties;
        this.json = json;
        this.monitoring = monitoring != null ? monitoring : AssistantMonitoringService.noop();
        this.slots = new Semaphore(Math.max(1, properties.getEmbeddingMaxConcurrent()));
    }

    @Override public boolean configured() {
        return properties.isEnabled() && properties.isEmbeddingEnabled()
                && "HYBRID".equalsIgnoreCase(properties.getRetrievalMode())
                && !properties.getOpenAiApiKey().isBlank() && validConfiguration();
    }

    @Override public String providerType() { return "OPENAI"; }
    @Override public String modelId() { return properties.getEmbeddingModel(); }
    @Override public int dimensions() { return properties.getEmbeddingDimensions(); }

    @Override public List<float[]> embedDocuments(List<Input> inputs) {
        if (inputs.isEmpty()) return List.of();
        requireConfigured();
        var result = new ArrayList<float[]>(inputs.size());
        int batchSize = Math.max(1, Math.min(64, properties.getEmbeddingBatchSize()));
        for (int start = 0; start < inputs.size(); start += batchSize) {
            List<Input> batch = inputs.subList(start, Math.min(inputs.size(), start + batchSize));
            List<String> texts = batch.stream().map(this::documentText).toList();
            result.addAll(post(texts, properties.getEmbeddingTimeoutSeconds()));
        }
        if (result.size() != inputs.size()) throw new EmbeddingProviderException("EMBEDDING_INVALID_RESPONSE");
        return List.copyOf(result);
    }

    @Override public float[] embedQuery(String query) {
        requireConfigured();
        String text = requireText(query);
        int timeout = Math.min(5, properties.getEmbeddingTimeoutSeconds());
        List<float[]> vectors = post(List.of(text), timeout);
        if (vectors.size() != 1) throw new EmbeddingProviderException("EMBEDDING_INVALID_RESPONSE");
        return vectors.getFirst();
    }

    private String documentText(Input input) {
        String text = requireText(input.text());
        if (input.title() == null || input.title().isBlank()) return text;
        return requireText(input.title().strip() + "\n" + text);
    }

    private String requireText(String value) {
        if (value == null || value.isBlank()) throw new EmbeddingProviderException("EMBEDDING_INVALID_INPUT");
        String text = value.strip();
        if (text.length() > properties.getEmbeddingMaxInputChars())
            throw new EmbeddingProviderException("EMBEDDING_INPUT_TOO_LARGE");
        return text;
    }

    private List<float[]> post(List<String> inputs, int timeoutSeconds) {
        if (!slots.tryAcquire()) throw new EmbeddingProviderException("EMBEDDING_BUSY");
        long started = System.nanoTime();
        int lastHttpStatus = 0;
        try {
            var payload = new LinkedHashMap<String,Object>();
            payload.put("model", properties.getEmbeddingModel());
            payload.put("input", inputs.stream().map(com.hieu.edurepo.assistant.security.ModelText::redact).toList());
            payload.put("encoding_format", "float");
            if (properties.getEmbeddingModel().startsWith("text-embedding-3"))
                payload.put("dimensions", properties.getEmbeddingDimensions());

            URI endpoint = URI.create(properties.getOpenAiBaseUrl().replaceAll("/+$", "") + "/embeddings");
            String body = json.writeValueAsString(payload);
            String usedKey = properties.getOpenAiApiKey();
            var request = HttpRequest.newBuilder(endpoint)
                    .timeout(AssistantWorkflowBudget.reserveIfActive(body, Duration.ofSeconds(timeoutSeconds)))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + usedKey)
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
            var response = AssistantWorkflowBudget.send(client(), request,
                    info -> new LimitedBodySubscriber(MAX_RESPONSE_BYTES));
            lastHttpStatus = response.statusCode();
            if ((lastHttpStatus == 401 || lastHttpStatus == 403)
                    && properties.tryReloadApiKeyFromDotEnvOnAuthError(usedKey)) {
                var retryReq = HttpRequest.newBuilder(endpoint)
                        .timeout(AssistantWorkflowBudget.reserveIfActive(body, Duration.ofSeconds(timeoutSeconds)))
                        .header("Content-Type", "application/json")
                        .header("Authorization", "Bearer " + properties.getOpenAiApiKey())
                        .POST(HttpRequest.BodyPublishers.ofString(body))
                        .build();
                response = AssistantWorkflowBudget.send(client(), retryReq,
                        info -> new LimitedBodySubscriber(MAX_RESPONSE_BYTES));
                lastHttpStatus = response.statusCode();
            }
            byte[] bytes = response.body().getBytes(StandardCharsets.UTF_8);
            if (lastHttpStatus != 200) throw providerError(lastHttpStatus, bytes);

            JsonNode root = json.readTree(bytes);
            JsonNode data = root.path("data");
            if (!data.isArray() || data.size() != inputs.size())
                throw new EmbeddingProviderException("EMBEDDING_INVALID_RESPONSE", lastHttpStatus);
            float[][] ordered = new float[inputs.size()][];
            for (JsonNode item : data) {
                int index = item.path("index").asInt(-1);
                if (index < 0 || index >= ordered.length || ordered[index] != null)
                    throw new EmbeddingProviderException("EMBEDDING_INVALID_RESPONSE", lastHttpStatus);
                ordered[index] = vector(item.path("embedding"), lastHttpStatus);
            }
            if (Arrays.stream(ordered).anyMatch(Objects::isNull))
                throw new EmbeddingProviderException("EMBEDDING_INVALID_RESPONSE", lastHttpStatus);
            JsonNode usage = root.path("usage");
            long durationMs = elapsedMs(started);
            monitoring.recordOpenAiRequest("embedding", properties.getEmbeddingModel(), lastHttpStatus, durationMs, 0, "NONE");
            if (usage.has("prompt_tokens"))
                monitoring.recordTokenUsage("embedding", usage.path("prompt_tokens").asInt(), 0);
            log.info("Assistant embedding completed: requestId={} provider=openai operation=embedding model={} dimensions={} inputs={} promptTokens={} totalTokens={} httpStatus={} latencyMs={} retryCount=0",
                    AssistantMonitoringService.safeId(MDC.get("requestId")), properties.getEmbeddingModel(),
                    properties.getEmbeddingDimensions(), inputs.size(),
                    usage.has("prompt_tokens") ? usage.path("prompt_tokens").asInt() : null,
                    usage.has("total_tokens") ? usage.path("total_tokens").asInt() : null,
                    lastHttpStatus, durationMs);
            return List.of(ordered);
        } catch (AssistantFailure e) {
            throw e;
        } catch (EmbeddingProviderException e) {
            int httpStatus = e.httpStatus > 0 ? e.httpStatus : lastHttpStatus;
            long durationMs = elapsedMs(started);
            monitoring.recordOpenAiRequest("embedding", properties.getEmbeddingModel(), httpStatus, durationMs, 0, e.code);
            log.warn("Assistant embedding failed: requestId={} provider=openai operation=embedding model={} httpStatus={} retryCount=0 code={} latencyMs={}",
                    AssistantMonitoringService.safeId(MDC.get("requestId")), properties.getEmbeddingModel(),
                    httpStatus, e.code, durationMs);
            throw e;
        } catch (HttpConnectTimeoutException e) {
            throw failure("EMBEDDING_CONNECT_TIMEOUT", lastHttpStatus, started);
        } catch (HttpTimeoutException e) {
            throw failure("EMBEDDING_TIMEOUT", lastHttpStatus, started);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw failure("EMBEDDING_INTERRUPTED", lastHttpStatus, started);
        } catch (ConnectException | UnknownHostException | SSLException e) {
            throw failure("EMBEDDING_NETWORK_ERROR", lastHttpStatus, started);
        } catch (Exception e) {
            if ("Response too large".equals(e.getMessage())
                    || e.getCause() != null && "Response too large".equals(e.getCause().getMessage()))
                throw failure("EMBEDDING_RESPONSE_TOO_LARGE", lastHttpStatus, started);
            throw failure("EMBEDDING_UNAVAILABLE", lastHttpStatus, started);
        } finally {
            slots.release();
        }
    }

    private EmbeddingProviderException providerError(int status, byte[] body) {
        if (status == 429) {
            try {
                String code = json.readTree(body).path("error").path("code").asString("");
                if ("insufficient_quota".equalsIgnoreCase(code))
                    return new EmbeddingProviderException("EMBEDDING_QUOTA", status);
            } catch (Exception ignored) { }
            return new EmbeddingProviderException("EMBEDDING_RATE_LIMIT", status);
        }
        return new EmbeddingProviderException(switch (status) {
            case 401, 403 -> "EMBEDDING_AUTH";
            case 404 -> "EMBEDDING_MODEL_NOT_FOUND";
            case 400, 413, 422 -> "EMBEDDING_REQUEST_REJECTED";
            default -> status >= 500 ? "EMBEDDING_PROVIDER_ERROR" : "EMBEDDING_ERROR";
        }, status);
    }

    private EmbeddingProviderException failure(String code, int httpStatus, long started) {
        long durationMs = elapsedMs(started);
        monitoring.recordOpenAiRequest("embedding", properties.getEmbeddingModel(), httpStatus, durationMs, 0, code);
        log.warn("Assistant embedding failed: requestId={} provider=openai operation=embedding model={} httpStatus={} retryCount=0 code={} latencyMs={}",
                AssistantMonitoringService.safeId(MDC.get("requestId")), properties.getEmbeddingModel(), httpStatus, code, durationMs);
        return new EmbeddingProviderException(code, httpStatus);
    }

    private float[] vector(JsonNode values, int httpStatus) {
        int expected = properties.getEmbeddingDimensions();
        if (!values.isArray() || values.isEmpty())
            throw new EmbeddingProviderException("EMBEDDING_INVALID_RESPONSE", httpStatus);
        if (values.size() != expected)
            throw new EmbeddingProviderException("EMBEDDING_DIMENSION_MISMATCH", httpStatus);
        float[] vector = new float[expected];
        double norm = 0;
        for (int i = 0; i < expected; i++) {
            JsonNode elem = values.get(i);
            if (elem == null || !elem.isNumber())
                throw new EmbeddingProviderException("EMBEDDING_INVALID_RESPONSE", httpStatus);
            vector[i] = (float) elem.asDouble();
            if (!Float.isFinite(vector[i]))
                throw new EmbeddingProviderException("EMBEDDING_INVALID_RESPONSE", httpStatus);
            norm += (double) vector[i] * vector[i];
        }
        if (norm == 0 || !Double.isFinite(norm)) throw new EmbeddingProviderException("EMBEDDING_INVALID_RESPONSE", httpStatus);
        float divisor = (float) Math.sqrt(norm);
        for (int i = 0; i < vector.length; i++) vector[i] /= divisor;
        return vector;
    }

    private boolean validConfiguration() {
        try {
            URI base = URI.create(properties.getOpenAiBaseUrl());
            boolean local = Set.of("localhost", "127.0.0.1", "[::1]").contains(base.getHost());
            return ("https".equals(base.getScheme()) || local) && base.getUserInfo() == null
                    && base.getQuery() == null && base.getFragment() == null
                    && properties.getEmbeddingModel().matches("[A-Za-z0-9._-]{1,100}")
                    && properties.getEmbeddingDimensions() >= 1 && properties.getEmbeddingDimensions() <= 3072;
        } catch (Exception e) {
            return false;
        }
    }

    private HttpClient client() {
        HttpClient current = client;
        if (current != null) return current;
        synchronized (this) {
            if (client == null) client = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(Math.min(10, properties.getEmbeddingTimeoutSeconds())))
                    .followRedirects(HttpClient.Redirect.NEVER).build();
            return client;
        }
    }

    private void requireConfigured() {
        if (!configured()) throw new EmbeddingProviderException("EMBEDDING_NOT_CONFIGURED");
    }

    private static long elapsedMs(long started) {
        return java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
    }
}
