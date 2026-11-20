package com.hieu.edurepo.assistant;

import java.net.ConnectException;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Dịch đoạn trích bằng LibreTranslate tự lưu trữ trên máy. Adapter chỉ cho phép
 * địa chỉ loopback để nội dung tài liệu không bị gửi tới một dịch vụ bên ngoài.
 */
@Component
public class LibreTranslateTranslationProvider implements TranslationProvider {
    private static final Logger log = LoggerFactory.getLogger(LibreTranslateTranslationProvider.class);
    private static final Set<String> LOOPBACK_HOSTS = Set.of("localhost", "127.0.0.1", "[::1]", "::1");
    private static final int MAX_RESPONSE_BYTES = 262144;

    private final AssistantProperties properties;
    private final ObjectMapper json;
    private final Semaphore slots;
    private volatile HttpClient client;

    public LibreTranslateTranslationProvider(AssistantProperties properties, ObjectMapper json) {
        this.properties = properties;
        this.json = json;
        this.slots = new Semaphore(Math.max(1, properties.getTranslateMaxConcurrent()));
    }

    @Override
    public boolean configured() {
        if (!properties.isEnabled() || !properties.isTranslateEnabled()) return false;
        try {
            localBaseUri();
            return true;
        } catch (AssistantFailure ignored) {
            return false;
        }
    }

    @Override
    public TranslationResult translate(String text, String sourceLanguage, String targetLanguage) {
        if (!configured()) throw notConfigured();
        if (text == null || text.isBlank()) {
            throw new AssistantFailure(400, "TRANSLATION_EMPTY", "Đoạn trích trống nên không thể dịch.");
        }
        if (text.length() > Math.max(1, properties.getTranslateMaxChars())) {
            throw new AssistantFailure(413, "TRANSLATION_TOO_LONG", "Đoạn trích vượt quá giới hạn ký tự cho phép để dịch tự động.");
        }
        acquireSlot();

        String source = languageCode(sourceLanguage, "auto");
        String target = languageCode(targetLanguage, "vi");
        try {
            URI endpoint = URI.create(localBaseUri().toString().replaceAll("/+$", "") + "/translate");
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("q", text.strip());
            payload.put("source", source);
            payload.put("target", target);
            payload.put("format", "text");
            payload.put("alternatives", 0);

            HttpRequest request = HttpRequest.newBuilder(endpoint)
                    .timeout(Duration.ofSeconds(Math.max(1, properties.getTranslateTimeoutSeconds())))
                    .header("Content-Type", "application/json; charset=utf-8")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(payload), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = client().send(request, info -> new LimitedBodySubscriber(MAX_RESPONSE_BYTES));
            if (response.statusCode() != 200) {
                log.warn("Local translation failed: status={} source={} target={} chars={}",
                        response.statusCode(), source, target, text.length());
                throw httpFailure(response.statusCode());
            }

            JsonNode body = json.readTree(response.body());
            String translated = body.path("translatedText").asString("").strip();
            if (translated.isEmpty()) {
                throw new AssistantFailure(502, "TRANSLATION_INVALID_RESPONSE",
                        "Bộ dịch cục bộ không trả về bản dịch hợp lệ.");
            }
            String detected = body.path("detectedLanguage").path("language").asString("").strip();
            if (detected.isEmpty()) detected = "auto".equals(source) ? "und" : source;
            return new TranslationResult(translated, detected, target);
        } catch (AssistantFailure e) {
            throw e;
        } catch (HttpTimeoutException e) {
            throw new AssistantFailure(504, "TRANSLATION_TIMEOUT", "Bộ dịch cục bộ phản hồi quá lâu.", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssistantFailure(504, "TRANSLATION_TIMEOUT", "Bộ dịch cục bộ phản hồi quá lâu.", e);
        } catch (ConnectException | UnknownHostException | SSLException e) {
            throw unavailable(e);
        } catch (Exception e) {
            if (e.getCause() instanceof IllegalStateException && "Response too large".equals(e.getCause().getMessage())) {
                throw new AssistantFailure(502, "TRANSLATION_RESPONSE_TOO_LARGE", "Phản hồi dịch vượt quá giới hạn cho phép.");
            }
            log.warn("Local translation request failed: type={}", e.getClass().getSimpleName());
            throw unavailable(e);
        } finally {
            slots.release();
        }
    }

    private URI localBaseUri() {
        try {
            URI uri = URI.create(properties.getTranslateBaseUrl().strip());
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            if (!("http".equals(uri.getScheme()) || "https".equals(uri.getScheme()))
                    || !LOOPBACK_HOSTS.contains(host) || uri.getUserInfo() != null
                    || uri.getQuery() != null || uri.getFragment() != null) {
                throw notConfigured();
            }
            return uri;
        } catch (IllegalArgumentException e) {
            throw notConfigured();
        }
    }

    private static String languageCode(String value, String fallback) {
        if (value == null || value.isBlank() || "und".equalsIgnoreCase(value) || "auto".equalsIgnoreCase(value)) return fallback;
        String normalized = value.strip().replace('_', '-').toLowerCase(Locale.ROOT);
        int separator = normalized.indexOf('-');
        return separator > 0 ? normalized.substring(0, separator) : normalized;
    }

    private HttpClient client() {
        HttpClient current = client;
        if (current != null) return current;
        synchronized (this) {
            if (client == null) {
                client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3))
                        .followRedirects(HttpClient.Redirect.NEVER).build();
            }
            return client;
        }
    }

    private void acquireSlot() {
        try {
            int waitSeconds = Math.max(1, Math.min(10, properties.getTranslateTimeoutSeconds()));
            if (!slots.tryAcquire(waitSeconds, TimeUnit.SECONDS)) {
                throw new AssistantFailure(429, "TRANSLATION_BUSY",
                        "Bộ dịch cục bộ đang xử lý các đoạn trích khác. Vui lòng thử lại sau.");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssistantFailure(504, "TRANSLATION_TIMEOUT", "Bộ dịch cục bộ phản hồi quá lâu.", e);
        }
    }

    private static AssistantFailure httpFailure(int status) {
        if (status == 429) return new AssistantFailure(429, "TRANSLATION_BUSY", "Bộ dịch cục bộ đang bận. Vui lòng thử lại sau.");
        if (status == 400) return new AssistantFailure(422, "TRANSLATION_UNSUPPORTED", "Bộ dịch cục bộ chưa hỗ trợ cặp ngôn ngữ này.");
        return new AssistantFailure(502, "TRANSLATION_UNAVAILABLE", "Bộ dịch cục bộ hiện chưa sẵn sàng.");
    }

    private static AssistantFailure notConfigured() {
        return new AssistantFailure(503, "TRANSLATION_NOT_CONFIGURED", "Bộ dịch miễn phí trên máy chưa được cấu hình.");
    }

    private static AssistantFailure unavailable(Throwable cause) {
        return new AssistantFailure(503, "TRANSLATION_UNAVAILABLE",
                "Bộ dịch miễn phí trên máy chưa chạy. Hãy khởi động LibreTranslate.", cause);
    }

    private static final class LimitedBodySubscriber implements HttpResponse.BodySubscriber<String> {
        private final CompletableFuture<String> result = new CompletableFuture<>();
        private final java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        private final int limit;
        private Flow.Subscription subscription;

        LimitedBodySubscriber(int limit) { this.limit = limit; }
        public CompletionStage<String> getBody() { return result; }
        public void onSubscribe(Flow.Subscription value) { subscription = value; value.request(1); }
        public void onNext(List<ByteBuffer> buffers) {
            for (ByteBuffer buffer : buffers) {
                if (bytes.size() + buffer.remaining() > limit) {
                    subscription.cancel();
                    result.completeExceptionally(new IllegalStateException("Response too large"));
                    return;
                }
                byte[] chunk = new byte[buffer.remaining()];
                buffer.get(chunk);
                bytes.writeBytes(chunk);
            }
            subscription.request(1);
        }
        public void onError(Throwable failure) { result.completeExceptionally(failure); }
        public void onComplete() { result.complete(bytes.toString(StandardCharsets.UTF_8)); }
    }
}
