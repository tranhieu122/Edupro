package com.hieu.edurepo.assistant.provider;

import com.hieu.edurepo.assistant.security.ModelText;

import com.hieu.edurepo.assistant.retrieval.AssistantMonitoringService;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import javax.net.ssl.SSLException;
import java.net.ConnectException;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * Adapter gọi OpenAI Chat Completions API đúng 1 lần duy nhất cho nhận xét rubric sơ bộ.
 * - Không truyền tools, không lặp agent, không tự gọi lại khi thiếu bằng chứng.
 * - Không ghi API key hay toàn văn chunk vào log.
 */
@Component
public class OpenAiRubricAiProvider implements RubricAiProvider {

    private static final Logger log = LoggerFactory.getLogger(OpenAiRubricAiProvider.class);

    private final AssistantProperties properties;
    private final ObjectMapper json;
    private final AssistantMonitoringService monitoring;
    private final Semaphore slots;
    private volatile HttpClient client;

    public OpenAiRubricAiProvider(AssistantProperties properties,
                                  ObjectMapper json,
                                  @org.springframework.beans.factory.annotation.Autowired(required = false)
                                  AssistantMonitoringService monitoring) {
        this.properties = properties;
        this.json = json;
        this.monitoring = monitoring != null ? monitoring : AssistantMonitoringService.noop();
        this.slots = new Semaphore(Math.max(1, properties.getMaxConcurrent()));
    }

    @Override
    public RubricModelResult evaluate(String systemPrompt, String userPayloadJson) {
        boolean usingGemini = properties.useGeminiForChat();
        String activeKey = properties.getActiveChatApiKey();
        String model = properties.getActiveChatModel();
        String rawBaseUrl = properties.getActiveChatBaseUrl();
        if (!properties.isEnabled() || activeKey == null || activeKey.isBlank() || model == null || model.isBlank()) {
            throw new AssistantFailure(503, "PROVIDER_NOT_CONFIGURED",
                    "Chưa cấu hình AI provider. Quản trị viên cần thiết lập GEMINI_API_KEY hoặc OPENAI_API_KEY.");
        }
        if (!slots.tryAcquire()) {
            throw new AssistantFailure(429, "PROVIDER_BUSY", "Hệ thống AI đang bận. Vui lòng thử lại sau.");
        }

        long startedNanos = System.nanoTime();
        try {
            if (!usingGemini) {
                return evaluateWithCredentials(systemPrompt, userPayloadJson, activeKey, model, rawBaseUrl, startedNanos, 0);
            }

            Set<String> triedKeys = new HashSet<>();
            String currentKey = activeKey;
            AssistantFailure lastFailure = null;
            int totalRetries = 0;

            while (currentKey != null && !currentKey.isBlank() && triedKeys.add(currentKey)) {
                try {
                    return evaluateWithCredentials(systemPrompt, userPayloadJson, currentKey, model, rawBaseUrl, startedNanos, totalRetries);
                } catch (AssistantFailure ex) {
                    lastFailure = ex;
                    if (!isFallbackWorthy(ex.code)) {
                        throw ex;
                    }
                    properties.markGeminiKeyFailed(currentKey, cooldownMs(ex.code));
                    String nextKey = nextUntriedGeminiKey(triedKeys);
                    if (nextKey != null) {
                        totalRetries++;
                        log.warn("Rubric Gemini key failed ({}); rotating to backup Gemini key.", ex.code);
                        currentKey = nextKey;
                        continue;
                    }
                    break;
                }
            }

            if (lastFailure != null && isFallbackWorthy(lastFailure.code) && properties.canFallbackFromGeminiToOpenAi()) {
                totalRetries++;
                log.warn("All Gemini keys failed for rubric_review ({}); falling back to OpenAI ({}).",
                        lastFailure.code, properties.getOpenAiModel());
                return evaluateWithCredentials(
                        systemPrompt, userPayloadJson,
                        properties.getOpenAiApiKey(), properties.getOpenAiModel(), properties.getOpenAiBaseUrl(),
                        startedNanos, totalRetries);
            }
            if (lastFailure != null) {
                throw lastFailure;
            }
            throw new AssistantFailure(503, "PROVIDER_UNAVAILABLE", "Không thể kết nối AI provider.");
        } finally {
            slots.release();
        }
    }

    private RubricModelResult evaluateWithCredentials(String systemPrompt, String userPayloadJson,
                                                      String activeKey, String model, String rawBaseUrl,
                                                      long startedNanos, int priorRetries) {
        int lastHttpStatus = 0;
        int retries = priorRetries;
        try {
            URI base = URI.create(rawBaseUrl);
            boolean local = Set.of("localhost", "127.0.0.1", "[::1]").contains(base.getHost());
            if ((!"https".equals(base.getScheme()) && !local)
                    || base.getUserInfo() != null || base.getQuery() != null || base.getFragment() != null) {
                throw new AssistantFailure(503, "PROVIDER_CONFIG_INVALID", "Cấu hình AI Base URL không hợp lệ.");
            }

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("model", model);
            payload.put("messages", List.of(
                    Map.of("role", "system", "content", systemPrompt),
                    Map.of("role", "user", "content", ModelText.redact(userPayloadJson))
            ));
            if (model.toLowerCase(Locale.ROOT).startsWith("gpt-5")) {
                payload.put("reasoning_effort", "low");
                payload.put("max_completion_tokens", Math.min(2400, properties.getMaxOutputTokens()));
            } else {
                payload.put("temperature", 0.1);
                payload.put("max_tokens", Math.min(2400, properties.getMaxOutputTokens()));
            }
            payload.put("response_format", Map.of("type", "json_object"));

            URI endpoint = URI.create(rawBaseUrl.replaceAll("/+$", "") + "/chat/completions");
            String body = json.writeValueAsString(payload);
            var budget = AssistantWorkflowBudget.currentOrNew(properties);

            int maxAttempts = Math.max(1, Math.min(properties.getMaxProviderAttempts(), 3));
            HttpResponse<String> response = null;
            String currentKey = activeKey;

            for (int attempt = 1; attempt <= maxAttempts; attempt++) {
                HttpRequest request = HttpRequest.newBuilder(endpoint)
                        .timeout(budget.reserve(body, Duration.ofSeconds(properties.getTimeoutSeconds())))
                        .header("Content-Type", "application/json")
                        .header("Authorization", "Bearer " + currentKey)
                        .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                        .build();

                response = AssistantWorkflowBudget.send(httpClient(), request,
                        info -> new LimitedBodySubscriber(524288));
                lastHttpStatus = response.statusCode();

                if ((lastHttpStatus == 401 || lastHttpStatus == 403)
                        && properties.tryReloadApiKeyFromDotEnvOnAuthError(currentKey)) {
                    currentKey = properties.getActiveChatApiKey();
                    retries++;
                    continue;
                }
                if (isTransientStatus(lastHttpStatus) && attempt < maxAttempts) {
                    retries++;
                    long backoffMs = Math.max(300L, properties.getRetryBackoffMillis()) * attempt;
                    log.warn("Rubric AI transient HTTP {} on model={}; retrying attempt {}/{} after {}ms.",
                            lastHttpStatus, model, attempt + 1, maxAttempts, backoffMs);
                    Thread.sleep(Math.min(backoffMs, 1500L));
                    continue;
                }
                break;
            }

            long durationMs = elapsedMs(startedNanos);

            if (lastHttpStatus == 429) {
                throw rateLimitFailure(response != null ? response.body() : "");
            }
            if (lastHttpStatus != 200 || response == null) {
                throw providerError(lastHttpStatus);
            }

            JsonNode root = json.readTree(response.body());
            JsonNode usage = root.path("usage");
            Integer inputTokens = usage.has("prompt_tokens") ? usage.path("prompt_tokens").asInt() : null;
            Integer outputTokens = usage.has("completion_tokens") ? usage.path("completion_tokens").asInt() : null;
            Integer totalTokens = usage.has("total_tokens") ? usage.path("total_tokens").asInt() : null;

            String content = root.path("choices").path(0).path("message").path("content").asString("");
            if (content == null || content.isBlank()) {
                throw new AssistantFailure(502, "PROVIDER_EMPTY", "AI trả về phản hồi rỗng.");
            }
            content = stripJsonFence(content);

            monitoring.recordOpenAiRequest("rubric_review", model, lastHttpStatus, durationMs, retries, "NONE");
            return new RubricModelResult(ModelText.redact(content), model, inputTokens, outputTokens, totalTokens, lastHttpStatus, durationMs);
        } catch (AssistantFailure e) {
            long durationMs = elapsedMs(startedNanos);
            monitoring.recordOpenAiRequest("rubric_review", model, lastHttpStatus, durationMs, retries, e.code);
            log.warn("Rubric AI call failed: requestId={} model={} httpStatus={} code={} retries={} latencyMs={}",
                    AssistantMonitoringService.safeId(MDC.get("requestId")), model, lastHttpStatus, e.code, retries, durationMs);
            throw e;
        } catch (HttpConnectTimeoutException e) {
            long durationMs = elapsedMs(startedNanos);
            monitoring.recordOpenAiRequest("rubric_review", model, lastHttpStatus, durationMs, retries, "PROVIDER_CONNECT_TIMEOUT");
            throw new AssistantFailure(504, "PROVIDER_CONNECT_TIMEOUT",
                    "Không thể kết nối đến AI đúng hạn. Chưa tạo phiếu nhận xét.", e);
        } catch (HttpTimeoutException e) {
            long durationMs = elapsedMs(startedNanos);
            monitoring.recordOpenAiRequest("rubric_review", model, lastHttpStatus, durationMs, retries, "PROVIDER_TIMEOUT");
            throw new AssistantFailure(504, "PROVIDER_TIMEOUT",
                    "AI phản hồi quá thời gian cho phép. Chưa tạo phiếu nhận xét.", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            long durationMs = elapsedMs(startedNanos);
            monitoring.recordOpenAiRequest("rubric_review", model, lastHttpStatus, durationMs, retries, "PROVIDER_TIMEOUT");
            throw new AssistantFailure(504, "PROVIDER_TIMEOUT",
                    "Yêu cầu phân tích AI bị gián đoạn. Chưa tạo phiếu nhận xét.", e);
        } catch (ConnectException | UnknownHostException | SSLException e) {
            long durationMs = elapsedMs(startedNanos);
            monitoring.recordOpenAiRequest("rubric_review", model, lastHttpStatus, durationMs, retries, "PROVIDER_NETWORK_ERROR");
            throw new AssistantFailure(502, "PROVIDER_NETWORK_ERROR",
                    "Lỗi kết nối mạng/TLS đến AI. Chưa tạo phiếu nhận xét.", e);
        } catch (Exception e) {
            long durationMs = elapsedMs(startedNanos);
            monitoring.recordOpenAiRequest("rubric_review", model, lastHttpStatus, durationMs, retries, "PROVIDER_INVALID_RESPONSE");
            throw new AssistantFailure(502, "PROVIDER_INVALID_RESPONSE",
                    "Không thể xử lý phản hồi từ AI. Chưa tạo phiếu nhận xét.", e);
        }
    }

    private String nextUntriedGeminiKey(Set<String> triedKeys) {
        List<String> pool = properties.getGeminiKeyPool();
        for (int i = 0; i < pool.size(); i++) {
            String candidate = properties.nextAvailableGeminiKey(null);
            if (candidate != null && !triedKeys.contains(candidate)) {
                return candidate;
            }
        }
        for (String key : pool) {
            if (!triedKeys.contains(key)) {
                return key;
            }
        }
        return null;
    }

    private static boolean isTransientStatus(int status) {
        return status == 429 || status == 500 || status == 502 || status == 503 || status == 504;
    }

    private static boolean isFallbackWorthy(String code) {
        if (code == null) return false;
        return Set.of("PROVIDER_RATE_LIMIT", "PROVIDER_QUOTA", "PROVIDER_SERVER_ERROR",
                "PROVIDER_AUTH", "PROVIDER_NOT_FOUND", "PROVIDER_TIMEOUT",
                "PROVIDER_CONNECT_TIMEOUT", "PROVIDER_NETWORK_ERROR").contains(code);
    }

    private static long cooldownMs(String code) {
        if ("PROVIDER_AUTH".equals(code)) return 300_000L;
        if ("PROVIDER_QUOTA".equals(code) || "PROVIDER_RATE_LIMIT".equals(code)) return 60_000L;
        return 20_000L;
    }

    private static String stripJsonFence(String content) {
        String trimmed = content.strip();
        if (trimmed.startsWith("```")) {
            trimmed = trimmed.replaceFirst("^```[a-zA-Z0-9_-]*\\s*", "").replaceFirst("\\s*```$", "").strip();
        }
        return trimmed;
    }

    private AssistantFailure rateLimitFailure(String responseBody) {
        try {
            String code = json.readTree(responseBody).path("error").path("code").asString("");
            if ("insufficient_quota".equalsIgnoreCase(code)) {
                return new AssistantFailure(429, "PROVIDER_QUOTA",
                        "Tài khoản OpenAI đã hết hạn mức (quota). Chưa tạo phiếu nhận xét.");
            }
        } catch (Exception ignored) {
        }
        return new AssistantFailure(429, "PROVIDER_RATE_LIMIT",
                "OpenAI đang giới hạn tốc độ yêu cầu. Vui lòng thử lại sau.");
    }

    private static AssistantFailure providerError(int status) {
        return switch (status) {
            case 401, 403 -> new AssistantFailure(502, "PROVIDER_AUTH",
                    "OpenAI từ chối xác thực hoặc quyền truy cập (HTTP " + status + "). Chưa tạo phiếu nhận xét.");
            case 404 -> new AssistantFailure(502, "PROVIDER_NOT_FOUND",
                    "OpenAI không tìm thấy model hoặc endpoint (HTTP 404). Chưa tạo phiếu nhận xét.");
            default -> new AssistantFailure(502, status >= 500 ? "PROVIDER_SERVER_ERROR" : "PROVIDER_ERROR",
                    "OpenAI phản hồi lỗi HTTP " + status + ". Chưa tạo phiếu nhận xét.");
        };
    }

    private static long elapsedMs(long startedNanos) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos);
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
