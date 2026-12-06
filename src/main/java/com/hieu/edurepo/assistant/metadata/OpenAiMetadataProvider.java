package com.hieu.edurepo.assistant.metadata;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.assistant.retrieval.AssistantMonitoringService;
import com.hieu.edurepo.assistant.security.ModelText;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import javax.net.ssl.SSLException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.ConnectException;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * Gọi OpenAI Chat Completions API với Structured Outputs (JSON Schema) để sinh metadata học liệu.
 * Có fallback sang {@code json_object} nếu endpoint không hỗ trợ {@code json_schema},
 * hỗ trợ retry có giới hạn cho lỗi tạm thời, không ghi API key hay toàn văn PDF vào log.
 */
@Component
public class OpenAiMetadataProvider implements AiMetadataProvider {

    private static final Logger log = LoggerFactory.getLogger(OpenAiMetadataProvider.class);

    private final AssistantProperties assistantProperties;
    private final AiMetadataProperties metadataProperties;
    private final ObjectMapper json;
    private final AssistantMonitoringService monitoring;
    private final Semaphore slots;
    private volatile HttpClient client;

    public OpenAiMetadataProvider(AssistantProperties assistantProperties,
                                  AiMetadataProperties metadataProperties,
                                  ObjectMapper json,
                                  @Autowired(required = false) AssistantMonitoringService monitoring) {
        this.assistantProperties = assistantProperties;
        this.metadataProperties = metadataProperties;
        this.json = json;
        this.monitoring = monitoring != null ? monitoring : AssistantMonitoringService.noop();
        this.slots = new Semaphore(Math.max(1, metadataProperties.getMaxConcurrentJobs()));
    }

    @Override
    public ProviderResult generateMetadata(String systemPrompt, String userPayloadJson) {
        String activeKey = assistantProperties.getActiveChatApiKey();
        String model = assistantProperties.getActiveChatModel();
        String rawBaseUrl = assistantProperties.getActiveChatBaseUrl();
        if (!assistantProperties.isEnabled() || !metadataProperties.isEnabled()
                || activeKey == null || activeKey.isBlank() || model == null || model.isBlank()) {
            throw new AssistantFailure(503, "PROVIDER_NOT_CONFIGURED",
                    "Chưa cấu hình OpenAI API. Bạn vẫn có thể nhập thông tin học liệu thủ công.");
        }
        if (!slots.tryAcquire()) {
            throw new AssistantFailure(429, "PROVIDER_BUSY",
                    "Hệ thống AI đang bận xử lý các tài liệu khác. Vui lòng thử lại sau ít giây.");
        }

        long startedNanos = System.nanoTime();
        int lastHttpStatus = 0;
        boolean useStrictSchema = true;
        int maxAttempts = 1 + metadataProperties.getMaxRetries();
        try {
            URI base = URI.create(rawBaseUrl);
            boolean local = Set.of("localhost", "127.0.0.1", "[::1]").contains(base.getHost());
            if ((!"https".equals(base.getScheme()) && !local)
                    || base.getUserInfo() != null || base.getQuery() != null || base.getFragment() != null) {
                throw new AssistantFailure(503, "PROVIDER_CONFIG_INVALID",
                        "Cấu hình AI Base URL không hợp lệ.");
            }
            URI endpoint = URI.create(rawBaseUrl.replaceAll("/+$", "") + "/chat/completions");

            for (int attempt = 1; attempt <= maxAttempts; attempt++) {
                if (Thread.currentThread().isInterrupted()) {
                    throw new AssistantFailure(499, "ANALYSIS_CANCELLED", "Phân tích đã bị hủy.");
                }
                try {
                    String body = buildRequestBody(model, systemPrompt, userPayloadJson, useStrictSchema);
                    HttpRequest request = HttpRequest.newBuilder(endpoint)
                            .timeout(Duration.ofSeconds(metadataProperties.getTimeoutSeconds()))
                            .header("Content-Type", "application/json")
                            .header("Authorization", "Bearer " + activeKey)
                            .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                            .build();

                    HttpResponse<InputStream> rawResponse = httpClient().send(request, HttpResponse.BodyHandlers.ofInputStream());
                    lastHttpStatus = rawResponse.statusCode();
                    String responseBody = readBoundedUtf8(rawResponse.body(), 524_288);

                    if ((lastHttpStatus == 401 || lastHttpStatus == 403)
                            && assistantProperties.tryReloadApiKeyFromDotEnvOnAuthError(activeKey)) {
                        activeKey = assistantProperties.getActiveChatApiKey();
                        HttpRequest retryReq = HttpRequest.newBuilder(endpoint)
                                .timeout(Duration.ofSeconds(metadataProperties.getTimeoutSeconds()))
                                .header("Content-Type", "application/json")
                                .header("Authorization", "Bearer " + activeKey)
                                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                                .build();
                        rawResponse = httpClient().send(retryReq, HttpResponse.BodyHandlers.ofInputStream());
                        lastHttpStatus = rawResponse.statusCode();
                        responseBody = readBoundedUtf8(rawResponse.body(), 524_288);
                    }

                    // Nếu model/endpoint không hỗ trợ response_format json_schema -> fallback json_object 1 lần
                    if (lastHttpStatus == 400 && useStrictSchema && isSchemaUnsupportedError(responseBody)) {
                        useStrictSchema = false;
                        String fallbackBody = buildRequestBody(model, systemPrompt, userPayloadJson, false);
                        HttpRequest fallbackReq = HttpRequest.newBuilder(endpoint)
                                .timeout(Duration.ofSeconds(metadataProperties.getTimeoutSeconds()))
                                .header("Content-Type", "application/json")
                                .header("Authorization", "Bearer " + activeKey)
                                .POST(HttpRequest.BodyPublishers.ofString(fallbackBody, StandardCharsets.UTF_8))
                                .build();
                        rawResponse = httpClient().send(fallbackReq, HttpResponse.BodyHandlers.ofInputStream());
                        lastHttpStatus = rawResponse.statusCode();
                        responseBody = readBoundedUtf8(rawResponse.body(), 524_288);
                    }

                    long latencyMs = elapsedMs(startedNanos);
                    if (lastHttpStatus == 429) {
                        AssistantFailure failure = rateLimitFailure(responseBody);
                        if ("PROVIDER_QUOTA".equals(failure.code) || attempt >= maxAttempts) {
                            throw failure;
                        }
                        backoff(attempt);
                        continue;
                    }
                    if (lastHttpStatus >= 500) {
                        if (attempt >= maxAttempts) {
                            throw new AssistantFailure(502, "PROVIDER_SERVER_ERROR",
                                    "Dịch vụ AI tạm thời gặp lỗi (HTTP " + lastHttpStatus + "). Bạn vẫn có thể nhập thủ công.");
                        }
                        backoff(attempt);
                        continue;
                    }
                    if (lastHttpStatus != 200) {
                        throw providerError(lastHttpStatus);
                    }

                    JsonNode root = json.readTree(responseBody);
                    JsonNode usage = root.path("usage");
                    Integer inputTokens = usage.has("prompt_tokens") ? usage.path("prompt_tokens").asInt() : null;
                    Integer outputTokens = usage.has("completion_tokens") ? usage.path("completion_tokens").asInt() : null;
                    Integer totalTokens = usage.has("total_tokens") ? usage.path("total_tokens").asInt() : null;
                    String content = root.path("choices").path(0).path("message").path("content").asString("");
                    if (content == null || content.isBlank()) {
                        throw new AssistantFailure(502, "PROVIDER_EMPTY",
                                "OpenAI trả về phản hồi rỗng. Bạn vẫn có thể nhập thông tin thủ công.");
                    }

                    double costUsd = estimateCostUsd(inputTokens, outputTokens);
                    monitoring.recordOpenAiRequest("metadata_autofill", model, lastHttpStatus, latencyMs, attempt - 1, "NONE");
                    return new ProviderResult(ModelText.redact(content), model, inputTokens, outputTokens,
                            totalTokens, latencyMs, costUsd);
                } catch (HttpTimeoutException e) {
                    if (attempt >= maxAttempts) {
                        long latencyMs = elapsedMs(startedNanos);
                        monitoring.recordOpenAiRequest("metadata_autofill", model, lastHttpStatus, latencyMs, attempt - 1, "PROVIDER_TIMEOUT");
                        throw new AssistantFailure(504, "PROVIDER_TIMEOUT",
                                "OpenAI phản hồi quá thời gian cho phép. Bạn vẫn có thể nhập thông tin thủ công.", e);
                    }
                    backoff(attempt);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new AssistantFailure(499, "ANALYSIS_CANCELLED", "Phân tích đã bị hủy.", e);
                } catch (ConnectException | UnknownHostException | SSLException e) {
                    if (attempt >= maxAttempts) {
                        long latencyMs = elapsedMs(startedNanos);
                        monitoring.recordOpenAiRequest("metadata_autofill", model, lastHttpStatus, latencyMs, attempt - 1, "PROVIDER_NETWORK_ERROR");
                        throw new AssistantFailure(502, "PROVIDER_NETWORK_ERROR",
                                "Không thể kết nối đến OpenAI. Bạn vẫn có thể nhập thông tin thủ công.", e);
                    }
                    backoff(attempt);
                }
            }
            throw new AssistantFailure(502, "PROVIDER_ERROR",
                    "Không thể nhận phản hồi hợp lệ từ OpenAI. Bạn vẫn có thể nhập thông tin thủ công.");
        } catch (AssistantFailure e) {
            long latencyMs = elapsedMs(startedNanos);
            monitoring.recordOpenAiRequest("metadata_autofill", model, lastHttpStatus, latencyMs, 0, e.code);
            log.warn("Metadata AI call failed: requestId={} model={} httpStatus={} code={} latencyMs={}",
                    AssistantMonitoringService.safeId(MDC.get("requestId")), model, lastHttpStatus, e.code, latencyMs);
            throw e;
        } catch (Exception e) {
            long latencyMs = elapsedMs(startedNanos);
            monitoring.recordOpenAiRequest("metadata_autofill", model, lastHttpStatus, latencyMs, 0, "PROVIDER_INVALID_RESPONSE");
            throw new AssistantFailure(502, "PROVIDER_INVALID_RESPONSE",
                    "Không thể xử lý phản hồi từ OpenAI. Bạn vẫn có thể nhập thông tin thủ công.", e);
        } finally {
            slots.release();
        }
    }

    private String buildRequestBody(String model, String systemPrompt, String userPayloadJson, boolean strictSchema) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", model);
        payload.put("messages", List.of(
                Map.of("role", "system", "content", systemPrompt),
                Map.of("role", "user", "content", ModelText.redact(userPayloadJson))
        ));
        if (model.toLowerCase(Locale.ROOT).startsWith("gpt-5")) {
            payload.put("reasoning_effort", "low");
            payload.put("max_completion_tokens", metadataProperties.getMaxOutputTokens());
        } else {
            payload.put("temperature", 0.1);
            payload.put("max_tokens", metadataProperties.getMaxOutputTokens());
        }
        payload.put("response_format", strictSchema ? buildJsonSchemaResponseFormat() : Map.of("type", "json_object"));
        return json.writeValueAsString(payload);
    }

    static Map<String, Object> buildJsonSchemaResponseFormat() {
        Map<String, Object> nullableString = Map.of("type", List.of("string", "null"));
        Map<String, Object> nullableInt = Map.of("type", List.of("integer", "null"));

        Map<String, Object> evidenceEntry = new LinkedHashMap<>();
        evidenceEntry.put("type", List.of("object", "null"));
        evidenceEntry.put("additionalProperties", false);
        evidenceEntry.put("properties", Map.of(
                "pageNumber", nullableInt,
                "chunkIndex", nullableInt,
                "sectionTitle", nullableString,
                "quote", nullableString
        ));
        evidenceEntry.put("required", List.of("pageNumber", "chunkIndex", "sectionTitle", "quote"));

        Map<String, Object> fieldEvidenceObj = new LinkedHashMap<>();
        fieldEvidenceObj.put("type", "object");
        fieldEvidenceObj.put("additionalProperties", false);
        fieldEvidenceObj.put("properties", Map.of(
                "title", evidenceEntry,
                "authors", evidenceEntry,
                "licenseType", evidenceEntry
        ));
        fieldEvidenceObj.put("required", List.of("title", "authors", "licenseType"));

        Map<String, Object> props = new LinkedHashMap<>();
        props.put("title", nullableString);
        props.put("authors", nullableString);
        props.put("description", nullableString);
        props.put("academicSummary", nullableString);
        props.put("keywords", nullableString);
        props.put("categoryId", nullableInt);
        props.put("materialType", nullableString);
        props.put("licenseType", nullableString);
        props.put("academicLevel", nullableString);
        props.put("language", nullableString);
        props.put("facultyId", nullableInt);
        props.put("departmentId", nullableInt);
        props.put("warnings", Map.of("type", "array", "items", Map.of("type", "string")));
        props.put("fieldEvidence", fieldEvidenceObj);

        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("additionalProperties", false);
        schema.put("properties", props);
        schema.put("required", List.of(
                "title", "authors", "description", "academicSummary", "keywords",
                "categoryId", "materialType", "licenseType", "academicLevel",
                "language", "facultyId", "departmentId", "warnings", "fieldEvidence"
        ));

        return Map.of(
                "type", "json_schema",
                "json_schema", Map.of(
                        "name", "edurepo_document_metadata",
                        "strict", true,
                        "schema", schema
                )
        );
    }

    private double estimateCostUsd(Integer inputTokens, Integer outputTokens) {
        double inCost = (inputTokens == null ? 0 : inputTokens) / 1_000_000.0 * metadataProperties.getInputPricePerMillionUsd();
        double outCost = (outputTokens == null ? 0 : outputTokens) / 1_000_000.0 * metadataProperties.getOutputPricePerMillionUsd();
        return Math.round((inCost + outCost) * 1_000_000.0) / 1_000_000.0;
    }

    private static boolean isSchemaUnsupportedError(String body) {
        if (body == null) return false;
        String lower = body.toLowerCase(Locale.ROOT);
        return lower.contains("json_schema") || lower.contains("response_format");
    }

    private void backoff(int attempt) {
        try {
            Thread.sleep((long) metadataProperties.getRetryBackoffMillis() * attempt);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssistantFailure(499, "ANALYSIS_CANCELLED", "Phân tích đã bị hủy.", e);
        }
    }

    private AssistantFailure rateLimitFailure(String responseBody) {
        try {
            String code = json.readTree(responseBody).path("error").path("code").asString("");
            if ("insufficient_quota".equalsIgnoreCase(code)) {
                return new AssistantFailure(429, "PROVIDER_QUOTA",
                        "Tài khoản OpenAI đã hết hạn mức (quota). Bạn vẫn có thể nhập thông tin thủ công.");
            }
        } catch (Exception ignored) {
        }
        return new AssistantFailure(429, "PROVIDER_RATE_LIMIT",
                "OpenAI đang giới hạn tốc độ yêu cầu. Vui lòng thử lại sau hoặc nhập thủ công.");
    }

    private static AssistantFailure providerError(int status) {
        return switch (status) {
            case 401, 403 -> new AssistantFailure(502, "PROVIDER_AUTH",
                    "OpenAI từ chối xác thực (HTTP " + status + "). Bạn vẫn có thể nhập thông tin thủ công.");
            case 404 -> new AssistantFailure(502, "PROVIDER_NOT_FOUND",
                    "Không tìm thấy model OpenAI đã cấu hình (HTTP 404).");
            default -> new AssistantFailure(502, "PROVIDER_ERROR",
                    "OpenAI phản hồi lỗi HTTP " + status + ". Bạn vẫn có thể nhập thông tin thủ công.");
        };
    }

    private static long elapsedMs(long startedNanos) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos);
    }

    private static String readBoundedUtf8(InputStream in, int maxBytes) throws IOException {
        if (in == null) return "";
        try (in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(8192, maxBytes));
            byte[] buf = new byte[4096];
            int total = 0;
            int read;
            while ((read = in.read(buf)) != -1) {
                if (total + read > maxBytes) {
                    throw new IOException("Response body exceeds limit of " + maxBytes + " bytes");
                }
                out.write(buf, 0, read);
                total += read;
            }
            return out.toString(StandardCharsets.UTF_8);
        }
    }

    private HttpClient httpClient() {
        HttpClient current = client;
        if (current != null) return current;
        synchronized (this) {
            if (client == null) {
                client = HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(10))
                        .followRedirects(HttpClient.Redirect.NEVER)
                        .build();
            }
            return client;
        }
    }
}
