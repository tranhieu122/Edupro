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
        int lastHttpStatus = 0;
        try {
            URI base = URI.create(rawBaseUrl);
            boolean local = Set.of("localhost", "127.0.0.1", "[::1]").contains(base.getHost());
            if ((!"https".equals(base.getScheme()) && !local)
                    || base.getUserInfo() != null || base.getQuery() != null || base.getFragment() != null) {
                throw new AssistantFailure(503, "PROVIDER_CONFIG_INVALID", "Cấu hình OpenAI Base URL không hợp lệ.");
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

            HttpRequest request = HttpRequest.newBuilder(endpoint)
                    .timeout(budget.reserve(body, Duration.ofSeconds(properties.getTimeoutSeconds())))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + activeKey)
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                    .build();

            HttpResponse<String> response = AssistantWorkflowBudget.send(httpClient(), request,
                    info -> new LimitedBodySubscriber(524288));
            lastHttpStatus = response.statusCode();
            if ((lastHttpStatus == 401 || lastHttpStatus == 403)
                    && properties.tryReloadApiKeyFromDotEnvOnAuthError(activeKey)) {
                activeKey = properties.getActiveChatApiKey();
                HttpRequest retryReq = HttpRequest.newBuilder(endpoint)
                        .timeout(budget.reserve(body, Duration.ofSeconds(properties.getTimeoutSeconds())))
                        .header("Content-Type", "application/json")
                        .header("Authorization", "Bearer " + activeKey)
                        .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                        .build();
                response = AssistantWorkflowBudget.send(httpClient(), retryReq,
                        info -> new LimitedBodySubscriber(524288));
                lastHttpStatus = response.statusCode();
            }
            long durationMs = elapsedMs(startedNanos);

            if (lastHttpStatus == 429) {
                throw rateLimitFailure(response.body());
            }
            if (lastHttpStatus != 200) {
                throw providerError(lastHttpStatus);
            }

            JsonNode root = json.readTree(response.body());
            JsonNode usage = root.path("usage");
            Integer inputTokens = usage.has("prompt_tokens") ? usage.path("prompt_tokens").asInt() : null;
            Integer outputTokens = usage.has("completion_tokens") ? usage.path("completion_tokens").asInt() : null;
            Integer totalTokens = usage.has("total_tokens") ? usage.path("total_tokens").asInt() : null;

            String content = root.path("choices").path(0).path("message").path("content").asString("");
            if (content == null || content.isBlank()) {
                throw new AssistantFailure(502, "PROVIDER_EMPTY", "OpenAI trả về phản hồi rỗng.");
            }

            monitoring.recordOpenAiRequest("rubric_review", model, lastHttpStatus, durationMs, 0, "NONE");
            return new RubricModelResult(ModelText.redact(content), model, inputTokens, outputTokens, totalTokens, lastHttpStatus, durationMs);
        } catch (AssistantFailure e) {
            long durationMs = elapsedMs(startedNanos);
            monitoring.recordOpenAiRequest("rubric_review", model, lastHttpStatus, durationMs, 0, e.code);
            log.warn("Rubric AI call failed: requestId={} model={} httpStatus={} code={} latencyMs={}",
                    AssistantMonitoringService.safeId(MDC.get("requestId")), model, lastHttpStatus, e.code, durationMs);
            throw e;
        } catch (HttpConnectTimeoutException e) {
            long durationMs = elapsedMs(startedNanos);
            monitoring.recordOpenAiRequest("rubric_review", model, lastHttpStatus, durationMs, 0, "PROVIDER_CONNECT_TIMEOUT");
            throw new AssistantFailure(504, "PROVIDER_CONNECT_TIMEOUT",
                    "Không thể kết nối đến OpenAI đúng hạn. Chưa tạo phiếu nhận xét.", e);
        } catch (HttpTimeoutException e) {
            long durationMs = elapsedMs(startedNanos);
            monitoring.recordOpenAiRequest("rubric_review", model, lastHttpStatus, durationMs, 0, "PROVIDER_TIMEOUT");
            throw new AssistantFailure(504, "PROVIDER_TIMEOUT",
                    "OpenAI phản hồi quá thời gian cho phép. Chưa tạo phiếu nhận xét.", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            long durationMs = elapsedMs(startedNanos);
            monitoring.recordOpenAiRequest("rubric_review", model, lastHttpStatus, durationMs, 0, "PROVIDER_TIMEOUT");
            throw new AssistantFailure(504, "PROVIDER_TIMEOUT",
                    "Yêu cầu phân tích OpenAI bị gián đoạn. Chưa tạo phiếu nhận xét.", e);
        } catch (ConnectException | UnknownHostException | SSLException e) {
            long durationMs = elapsedMs(startedNanos);
            monitoring.recordOpenAiRequest("rubric_review", model, lastHttpStatus, durationMs, 0, "PROVIDER_NETWORK_ERROR");
            throw new AssistantFailure(502, "PROVIDER_NETWORK_ERROR",
                    "Lỗi kết nối mạng/TLS đến OpenAI. Chưa tạo phiếu nhận xét.", e);
        } catch (Exception e) {
            long durationMs = elapsedMs(startedNanos);
            monitoring.recordOpenAiRequest("rubric_review", model, lastHttpStatus, durationMs, 0, "PROVIDER_INVALID_RESPONSE");
            throw new AssistantFailure(502, "PROVIDER_INVALID_RESPONSE",
                    "Không thể xử lý phản hồi từ OpenAI. Chưa tạo phiếu nhận xét.", e);
        } finally {
            slots.release();
        }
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
