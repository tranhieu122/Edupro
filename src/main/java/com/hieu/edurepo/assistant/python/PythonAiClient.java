package com.hieu.edurepo.assistant.python;

import com.hieu.edurepo.assistant.provider.LimitedBodySubscriber;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Single reusable HTTP client for internal Java -> Python AI Service communication.
 * Enforces connection reuse, per-task timeouts, bounded response sizes, service token auth,
 * request/correlation IDs, limited retry, and circuit breaking so Python outages never break Java.
 */
@Component
public class PythonAiClient {

    public static final class PythonAiException extends RuntimeException {
        public final String code;
        public final int status;

        public PythonAiException(String code, int status, String message) {
            super(message);
            this.code = code;
            this.status = status;
        }
    }

    private static final Logger log = LoggerFactory.getLogger(PythonAiClient.class);

    private final PythonAiProperties properties;
    private final ObjectMapper json;
    private volatile HttpClient httpClient;
    private volatile HttpClient directLocalClient;

    private final AtomicInteger consecutiveFailures = new AtomicInteger(0);
    private final AtomicLong circuitOpenUntilMs = new AtomicLong(0L);
    private final AtomicReference<String> lastError = new AtomicReference<>("NONE");
    private final AtomicLong totalCalls = new AtomicLong(0);
    private final AtomicLong failedCalls = new AtomicLong(0);

    public PythonAiClient(PythonAiProperties properties, ObjectMapper json) {
        this.properties = properties;
        this.json = json;
    }

    public boolean isEnabled() {
        return properties.isEnabled();
    }

    public boolean isCircuitOpen() {
        long openUntil = circuitOpenUntilMs.get();
        if (openUntil <= 0L) return false;
        if (System.currentTimeMillis() >= openUntil) {
            circuitOpenUntilMs.compareAndSet(openUntil, 0L);
            return false;
        }
        return true;
    }

    public boolean isAvailable() {
        return properties.isEnabled() && !isCircuitOpen();
    }

    public String lastError() { return lastError.get(); }
    public long totalCalls() { return totalCalls.get(); }
    public long failedCalls() { return failedCalls.get(); }
    public int consecutiveFailures() { return consecutiveFailures.get(); }

    public void resetCircuitBreaker() {
        consecutiveFailures.set(0);
        circuitOpenUntilMs.set(0L);
        lastError.set("NONE");
    }

    public JsonNode get(String path, int timeoutMillis, boolean requireAuth) {
        return execute("GET", path, null, timeoutMillis, requireAuth);
    }

    public JsonNode post(String path, Object payload, int timeoutMillis) {
        return execute("POST", path, payload, timeoutMillis, true);
    }

    private JsonNode execute(String method, String path, Object payload, int timeoutMillis, boolean sendAuth) {
        if (!properties.isEnabled()) {
            throw new PythonAiException("PYTHON_AI_DISABLED", 503, "Python AI service is disabled");
        }
        if (isCircuitOpen()) {
            throw new PythonAiException("PYTHON_AI_CIRCUIT_OPEN", 503, "Python AI circuit breaker is open");
        }

        String requestId = nonBlankOrUuid(MDC.get("requestId"));
        String correlationId = nonBlankOrUuid(MDC.get("correlationId"));
        URI uri = URI.create(properties.getBaseUrl() + path);
        if (com.hieu.edurepo.assistant.provider.LocalOnlyScope.active()
                && (!isLoopbackBaseUrl(uri.toString())
                    || uri.getUserInfo()!=null || uri.getQuery()!=null || uri.getFragment()!=null)) {
            throw new PythonAiException("LOCAL_ONLY_ENDPOINT_REQUIRED",403,"Collaboration requires a loopback AI service endpoint");
        }

        String bodyJson = null;
        if (payload != null) {
            try {
                bodyJson = json.writeValueAsString(payload);
            } catch (Exception ex) {
                throw new PythonAiException("PYTHON_AI_SERIALIZE_ERROR", 400, "Failed to serialize request payload");
            }
        }

        int maxAttempts = 1 + properties.getMaxRetries();
        PythonAiException lastEx = null;

        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            totalCalls.incrementAndGet();
            try {
                HttpRequest.Builder builder = HttpRequest.newBuilder(uri)
                        .timeout(Duration.ofMillis(Math.max(250, timeoutMillis)))
                        .header("Accept", "application/json")
                        .header("X-Request-Id", requestId)
                        .header("X-Correlation-Id", correlationId);

                if (sendAuth && !properties.getServiceToken().isBlank()) {
                    builder.header("X-EduRepo-Service-Token", properties.getServiceToken());
                }
                if ("POST".equals(method)) {
                    builder.header("Content-Type", "application/json")
                           .POST(HttpRequest.BodyPublishers.ofString(bodyJson != null ? bodyJson : "{}"));
                } else {
                    builder.GET();
                }

                HttpResponse<String> response = client().send(
                        builder.build(),
                        info -> new LimitedBodySubscriber(properties.getMaxResponseBytes())
                );
                int status = response.statusCode();
                if (status >= 200 && status < 300) {
                    recordSuccess();
                    return json.readTree(response.body());
                }
                if (status == 401 || status == 403) {
                    lastEx = new PythonAiException("PYTHON_AI_UNAUTHORIZED", status, "Unauthorized internal service token");
                    recordFailure(lastEx.code);
                    throw lastEx; // Never retry auth failures
                }
                if (status >= 400 && status < 500) {
                    lastEx = new PythonAiException("PYTHON_AI_BAD_REQUEST", status, "Python AI rejected request with HTTP " + status);
                    throw lastEx; // Never retry client schema errors
                }
                lastEx = new PythonAiException("PYTHON_AI_HTTP_" + status, status, "Python AI upstream error HTTP " + status);
                recordFailure(lastEx.code);
            } catch (PythonAiException ex) {
                if (ex.status >= 400 && ex.status < 500) throw ex;
                lastEx = ex;
            } catch (java.net.http.HttpTimeoutException ex) {
                lastEx = new PythonAiException("PYTHON_AI_TIMEOUT", 504, "Python AI request timed out");
                recordFailure(lastEx.code);
            } catch (Exception ex) {
                lastEx = new PythonAiException("PYTHON_AI_UNREACHABLE", 503, "Python AI service unreachable");
                recordFailure(lastEx.code);
            }
        }

        if (lastEx != null) {
            log.warn("Python AI call failed after {} attempt(s): path={} code={}", maxAttempts, path, lastEx.code);
            throw lastEx;
        }
        throw new PythonAiException("PYTHON_AI_UNAVAILABLE", 503, "Python AI unavailable");
    }

    private void recordSuccess() {
        consecutiveFailures.set(0);
        circuitOpenUntilMs.set(0L);
        lastError.set("NONE");
    }

    private void recordFailure(String code) {
        failedCalls.incrementAndGet();
        lastError.set(code);
        int failures = consecutiveFailures.incrementAndGet();
        if (failures >= properties.getCircuitBreakerFailureThreshold()) {
            circuitOpenUntilMs.set(System.currentTimeMillis() + properties.getCircuitBreakerOpenSeconds() * 1000L);
        }
    }

    private HttpClient client() {
        if(com.hieu.edurepo.assistant.provider.LocalOnlyScope.active()) {
            HttpClient local=directLocalClient;
            if(local==null) synchronized(this) {
                if(directLocalClient==null) directLocalClient=HttpClient.newBuilder()
                        .connectTimeout(Duration.ofMillis(properties.getConnectTimeoutMillis()))
                        .proxy(java.net.ProxySelector.of(null)).version(HttpClient.Version.HTTP_1_1).build();
                local=directLocalClient;
            }
            return local;
        }
        HttpClient current = httpClient;
        if (current == null) {
            synchronized (this) {
                if (httpClient == null) {
                    httpClient = HttpClient.newBuilder()
                            .connectTimeout(Duration.ofMillis(properties.getConnectTimeoutMillis()))
                            .version(HttpClient.Version.HTTP_1_1)
                            .build();
                }
                current = httpClient;
            }
        }
        return current;
    }

    private static String nonBlankOrUuid(String value) {
        return (value != null && !value.isBlank()) ? value : UUID.randomUUID().toString();
    }
    private static boolean isLoopbackBaseUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) return false;
        try {
            URI uri = URI.create(rawUrl.strip());
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (!"http".equalsIgnoreCase(scheme)) return false;
            return "127.0.0.1".equals(host) || "localhost".equalsIgnoreCase(host) || "::1".equals(host);
        } catch (Exception ex) {
            return false;
        }
    }
}
