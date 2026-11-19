package com.hieu.edurepo.assistant;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Adapter gọi Google Cloud Translation Advanced API (v3 :translateText) bằng JDK HttpClient.
 * <p>
 * Bảo mật & kiểm soát chi phí:
 * <ul>
 *   <li>Xác thực qua {@code GOOGLE_APPLICATION_CREDENTIALS} (Service Account / Authorized User OAuth2),
 *       Bearer access token hoặc header {@code x-goog-api-key}; tuyệt đối không đặt khóa/token trên URL.</li>
 *   <li>Giới hạn thời gian chờ (timeout), giới hạn số luồng gọi đồng thời và kích thước phản hồi (256 KB).</li>
 *   <li>Không ghi nội dung tài liệu, phản hồi đầy đủ, khóa bí mật hay token ra log hoặc thông báo lỗi.</li>
 * </ul>
 */
@Component
public class GoogleCloudTranslationProvider implements TranslationProvider {

    private static final Logger log = LoggerFactory.getLogger(GoogleCloudTranslationProvider.class);
    private static final String DEFAULT_TOKEN_URL = "https://oauth2.googleapis.com/token";
    private static final String TRANSLATION_SCOPE =
            "https://www.googleapis.com/auth/cloud-translation https://www.googleapis.com/auth/cloud-platform";
    private static final int MAX_RESPONSE_BYTES = 262144;
    private static final Set<String> LOOPBACK_HOSTS = Set.of("localhost", "127.0.0.1", "[::1]");

    private record CachedOAuthToken(String credentialsPath, long lastModifiedMillis, String projectId,
                                    String accessToken, Instant expiresAt) {}

    private record ResolvedAuth(String projectId, String bearerToken, String apiKey) {}

    private final AssistantProperties properties;
    private final ObjectMapper json;
    private final AtomicInteger activeCalls = new AtomicInteger();
    private volatile HttpClient client;
    private volatile CachedOAuthToken cachedToken;

    public GoogleCloudTranslationProvider(AssistantProperties properties, ObjectMapper json) {
        this.properties = properties;
        this.json = json;
    }

    @Override
    public boolean configured() {
        if (!properties.isEnabled() || !properties.isTranslateEnabled()) {
            return false;
        }
        String accessToken = properties.getTranslateAccessToken().strip();
        String credentialsPath = properties.getTranslateCredentialsPath().strip();
        String apiKey = properties.getTranslateApiKey().strip();
        if (accessToken.isEmpty() && credentialsPath.isEmpty() && apiKey.isEmpty()) {
            return false;
        }
        String projectId = properties.getTranslateProjectId().strip();
        if (projectId.isEmpty() && credentialsPath.isEmpty()) {
            return false;
        }
        return true;
    }

    @Override
    public TranslationResult translate(String text, String sourceLanguage, String targetLanguage) {
        if (!configured()) {
            throw notConfigured();
        }
        if (text == null || text.isBlank()) {
            throw new AssistantFailure(400, "TRANSLATION_EMPTY", "Đoạn trích trống nên không thể dịch.");
        }
        int maxChars = Math.max(1, properties.getTranslateMaxChars());
        if (text.length() > maxChars) {
            throw new AssistantFailure(413, "TRANSLATION_TOO_LONG",
                    "Đoạn trích vượt quá giới hạn ký tự cho phép để dịch tự động.");
        }

        URI baseUri = validateEndpointUri(properties.getTranslateBaseUrl(), "TRANSLATION_CONFIG_INVALID",
                "Cấu hình địa chỉ Google Cloud Translation không hợp lệ.");
        String location = properties.getTranslateLocation().strip();
        if (location.isEmpty()) {
            location = "global";
        }
        if (!location.matches("[A-Za-z0-9_-]{1,64}")) {
            throw new AssistantFailure(503, "TRANSLATION_CONFIG_INVALID",
                    "Cấu hình vùng (location) của Google Cloud Translation không hợp lệ.");
        }

        String target = (targetLanguage == null || targetLanguage.isBlank())
                ? "vi"
                : targetLanguage.strip().replace('_', '-').toLowerCase(Locale.ROOT);
        String source = normalizeSourceLanguage(sourceLanguage);

        if (!tryAcquireSlot()) {
            throw new AssistantFailure(429, "TRANSLATION_BUSY",
                    "Dịch vụ dịch tự động đang bận. Bạn vẫn có thể đọc nguyên văn bên trên.");
        }

        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(Math.max(1, properties.getTranslateTimeoutSeconds()));
        try {
            ResolvedAuth auth = resolveAuth(deadline);
            String projectId = auth.projectId();
            if (projectId == null || projectId.isBlank()) {
                throw notConfigured();
            }
            if (!projectId.matches("[A-Za-z0-9.:_-]{1,100}")) {
                throw new AssistantFailure(503, "TRANSLATION_CONFIG_INVALID",
                        "Cấu hình Project ID của Google Cloud Translation không hợp lệ.");
            }

            URI endpoint = URI.create(baseUri.toString().replaceAll("/+$", "")
                    + "/v3/projects/" + projectId
                    + "/locations/" + location
                    + ":translateText");

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("contents", List.of(text));
            payload.put("mimeType", "text/plain");
            payload.put("targetLanguageCode", target);
            if (source != null) {
                payload.put("sourceLanguageCode", source);
            }
            String requestBody = json.writeValueAsString(payload);

            for (int attempt = 0; attempt < 2; attempt++) {
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) {
                    throw timeout();
                }

                HttpRequest.Builder builder = HttpRequest.newBuilder(endpoint)
                        .timeout(Duration.ofNanos(remaining))
                        .header("Content-Type", "application/json; charset=utf-8");

                if (auth.bearerToken() != null && !auth.bearerToken().isBlank()) {
                    builder.header("Authorization", "Bearer " + auth.bearerToken());
                    builder.header("x-goog-user-project", projectId);
                } else if (auth.apiKey() != null && !auth.apiKey().isBlank()) {
                    builder.header("x-goog-api-key", auth.apiKey());
                } else {
                    throw notConfigured();
                }

                HttpRequest request = builder.POST(HttpRequest.BodyPublishers.ofString(requestBody, StandardCharsets.UTF_8)).build();
                HttpResponse<String> response = client().send(request, info -> new LimitedBodySubscriber(MAX_RESPONSE_BYTES));
                int status = response.statusCode();

                if (status >= 500 && attempt == 0) {
                    if (deadline - System.nanoTime() < TimeUnit.MILLISECONDS.toNanos(500)) {
                        throw timeout();
                    }
                    Thread.sleep(250);
                    continue;
                }

                if (status != 200) {
                    log.warn("Google Cloud Translation error: status={}, sourceLang={}, targetLang={}, chars={}",
                            status, source != null ? source : "auto", target, text.length());
                    throw mapHttpError(status);
                }

                JsonNode root = json.readTree(response.body());
                JsonNode first = root.path("translations").path(0);
                String translatedText = first.path("translatedText").asString("").strip();
                if (translatedText.isEmpty()) {
                    throw new AssistantFailure(502, "TRANSLATION_INVALID_RESPONSE",
                            "Hiện chưa dịch được đoạn trích này. Bạn vẫn có thể đọc nguyên văn bên trên.");
                }
                String detected = first.path("detectedLanguageCode").asString("");
                if (detected.isBlank()) {
                    detected = source != null ? source : "und";
                }
                return new TranslationResult(translatedText, detected, target);
            }
            throw timeout();
        } catch (AssistantFailure e) {
            throw e;
        } catch (HttpTimeoutException e) {
            throw timeout();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw timeout();
        } catch (Exception e) {
            if (e.getCause() instanceof IllegalStateException && "Response too large".equals(e.getCause().getMessage())) {
                throw new AssistantFailure(502, "TRANSLATION_RESPONSE_TOO_LARGE",
                        "Phản hồi từ dịch vụ dịch vượt quá giới hạn cho phép.");
            }
            log.warn("Google Cloud Translation request failed: type={}", e.getClass().getSimpleName());
            throw new AssistantFailure(503, "TRANSLATION_UNAVAILABLE",
                    "Hiện chưa dịch được đoạn trích này. Bạn vẫn có thể đọc nguyên văn bên trên.");
        } finally {
            releaseSlot();
        }
    }

    private ResolvedAuth resolveAuth(long deadlineNanos) {
        String configuredProject = properties.getTranslateProjectId().strip();
        String directToken = properties.getTranslateAccessToken().strip();
        if (!directToken.isEmpty()) {
            return new ResolvedAuth(configuredProject, directToken, null);
        }
        String credentialsPath = properties.getTranslateCredentialsPath().strip();
        if (!credentialsPath.isEmpty()) {
            CachedOAuthToken token = obtainCredentialsToken(credentialsPath, configuredProject, deadlineNanos);
            String effectiveProject = !configuredProject.isEmpty() ? configuredProject : token.projectId();
            return new ResolvedAuth(effectiveProject, token.accessToken(), null);
        }
        String apiKey = properties.getTranslateApiKey().strip();
        if (!apiKey.isEmpty()) {
            return new ResolvedAuth(configuredProject, null, apiKey);
        }
        throw notConfigured();
    }

    private CachedOAuthToken obtainCredentialsToken(String rawPath, String configuredProject, long deadlineNanos) {
        try {
            Path path = Path.of(rawPath);
            if (!Files.isRegularFile(path) || !Files.isReadable(path)) {
                throw authError();
            }
            long lastModified = Files.getLastModifiedTime(path).toMillis();
            CachedOAuthToken current = cachedToken;
            if (current != null
                    && current.credentialsPath().equals(rawPath)
                    && current.lastModifiedMillis() == lastModified
                    && Instant.now().isBefore(current.expiresAt())) {
                return current;
            }
            synchronized (this) {
                current = cachedToken;
                if (current != null
                        && current.credentialsPath().equals(rawPath)
                        && current.lastModifiedMillis() == lastModified
                        && Instant.now().isBefore(current.expiresAt())) {
                    return current;
                }
                JsonNode node = json.readTree(Files.readString(path, StandardCharsets.UTF_8));
                String fileProject = node.path("project_id").asString("").strip();
                if (fileProject.isEmpty()) {
                    fileProject = node.path("quota_project_id").asString("").strip();
                }
                String effectiveProject = !configuredProject.isEmpty() ? configuredProject : fileProject;
                if (effectiveProject.isEmpty()) {
                    throw notConfigured();
                }

                String configuredTokenUrl = properties.getTranslateTokenUrl().strip();
                String fileTokenUrl = node.path("token_uri").asString("").strip();
                String tokenUrl;
                if (!configuredTokenUrl.isEmpty() && !DEFAULT_TOKEN_URL.equals(configuredTokenUrl)) {
                    tokenUrl = configuredTokenUrl;
                } else if (!fileTokenUrl.isEmpty()) {
                    tokenUrl = fileTokenUrl;
                } else {
                    tokenUrl = DEFAULT_TOKEN_URL;
                }
                URI tokenUri = validateEndpointUri(tokenUrl, "TRANSLATION_AUTH_ERROR",
                        "Không thể xác thực với dịch vụ dịch tự động. Bạn vẫn có thể đọc nguyên văn bên trên.");

                String type = node.path("type").asString("service_account").strip();
                String formBody;
                if ("service_account".equalsIgnoreCase(type)) {
                    String clientEmail = node.path("client_email").asString("").strip();
                    String privateKeyPem = node.path("private_key").asString("").strip();
                    if (clientEmail.isEmpty() || privateKeyPem.isEmpty()) {
                        throw authError();
                    }
                    String assertion = signServiceAccountJwt(clientEmail, privateKeyPem, tokenUri.toString());
                    formBody = "grant_type=" + URLEncoder.encode("urn:ietf:params:oauth:grant-type:jwt-bearer", StandardCharsets.UTF_8)
                            + "&assertion=" + URLEncoder.encode(assertion, StandardCharsets.UTF_8);
                } else if ("authorized_user".equalsIgnoreCase(type)) {
                    String clientId = node.path("client_id").asString("").strip();
                    String clientSecret = node.path("client_secret").asString("").strip();
                    String refreshToken = node.path("refresh_token").asString("").strip();
                    if (clientId.isEmpty() || clientSecret.isEmpty() || refreshToken.isEmpty()) {
                        throw authError();
                    }
                    formBody = "grant_type=refresh_token"
                            + "&client_id=" + URLEncoder.encode(clientId, StandardCharsets.UTF_8)
                            + "&client_secret=" + URLEncoder.encode(clientSecret, StandardCharsets.UTF_8)
                            + "&refresh_token=" + URLEncoder.encode(refreshToken, StandardCharsets.UTF_8);
                } else {
                    throw authError();
                }

                long remaining = deadlineNanos - System.nanoTime();
                if (remaining <= 0) {
                    throw timeout();
                }

                HttpRequest tokenRequest = HttpRequest.newBuilder(tokenUri)
                        .timeout(Duration.ofNanos(remaining))
                        .header("Content-Type", "application/x-www-form-urlencoded")
                        .POST(HttpRequest.BodyPublishers.ofString(formBody, StandardCharsets.UTF_8))
                        .build();

                HttpResponse<String> tokenResponse = client().send(tokenRequest,
                        info -> new LimitedBodySubscriber(65536));
                if (tokenResponse.statusCode() != 200) {
                    log.warn("Google OAuth2 token exchange failed with HTTP {}", tokenResponse.statusCode());
                    throw authError();
                }

                JsonNode tokenJson = json.readTree(tokenResponse.body());
                String accessToken = tokenJson.path("access_token").asString("").strip();
                long expiresIn = Math.max(60L, tokenJson.path("expires_in").asLong(3600L));
                if (accessToken.isEmpty()) {
                    throw authError();
                }

                CachedOAuthToken refreshed = new CachedOAuthToken(
                        rawPath,
                        lastModified,
                        effectiveProject,
                        accessToken,
                        Instant.now().plusSeconds(Math.max(30L, expiresIn - 60L))
                );
                this.cachedToken = refreshed;
                return refreshed;
            }
        } catch (AssistantFailure e) {
            throw e;
        } catch (HttpTimeoutException e) {
            throw timeout();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw timeout();
        } catch (Exception e) {
            log.warn("Failed to authenticate Google Cloud Translation credentials: type={}", e.getClass().getSimpleName());
            throw authError();
        }
    }

    private String signServiceAccountJwt(String clientEmail, String privateKeyPem, String tokenUri) throws Exception {
        String base64Key = privateKeyPem
                .replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "")
                .replaceAll("\\s+", "");
        byte[] keyBytes = Base64.getDecoder().decode(base64Key);
        PrivateKey privateKey = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(keyBytes));

        long now = Instant.now().getEpochSecond();
        String headerJson = json.writeValueAsString(Map.of("alg", "RS256", "typ", "JWT"));
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("iss", clientEmail);
        claims.put("sub", clientEmail);
        claims.put("aud", tokenUri);
        claims.put("scope", TRANSLATION_SCOPE);
        claims.put("iat", now);
        claims.put("exp", now + 3600);
        String claimsJson = json.writeValueAsString(claims);

        Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
        String signingInput = encoder.encodeToString(headerJson.getBytes(StandardCharsets.UTF_8))
                + "."
                + encoder.encodeToString(claimsJson.getBytes(StandardCharsets.UTF_8));

        Signature signature = Signature.getInstance("SHA256withRSA");
        signature.initSign(privateKey);
        signature.update(signingInput.getBytes(StandardCharsets.UTF_8));
        String encodedSignature = encoder.encodeToString(signature.sign());
        return signingInput + "." + encodedSignature;
    }

    private static String normalizeSourceLanguage(String sourceLanguage) {
        if (sourceLanguage == null) return null;
        String cleaned = sourceLanguage.strip().replace('_', '-').toLowerCase(Locale.ROOT);
        if (cleaned.isEmpty() || "und".equals(cleaned) || "auto".equals(cleaned) || "unknown".equals(cleaned)) {
            return null;
        }
        if (!cleaned.matches("[a-z]{2,3}(-[a-z0-9]{2,8})*")) {
            return null;
        }
        return cleaned;
    }

    private static URI validateEndpointUri(String rawUrl, String errorCode, String safeMessage) {
        if (rawUrl == null || rawUrl.isBlank()) {
            throw new AssistantFailure(503, errorCode, safeMessage);
        }
        try {
            URI uri = URI.create(rawUrl.strip());
            String host = uri.getHost();
            if (host == null || host.isBlank()) {
                throw new AssistantFailure(503, errorCode, safeMessage);
            }
            boolean local = LOOPBACK_HOSTS.contains(host.toLowerCase(Locale.ROOT));
            if ((!"https".equalsIgnoreCase(uri.getScheme()) && !local)
                    || uri.getUserInfo() != null
                    || uri.getQuery() != null
                    || uri.getFragment() != null) {
                throw new AssistantFailure("TRANSLATION_AUTH_ERROR".equals(errorCode) ? 502 : 503, errorCode, safeMessage);
            }
            return uri;
        } catch (AssistantFailure e) {
            throw e;
        } catch (Exception e) {
            throw new AssistantFailure("TRANSLATION_AUTH_ERROR".equals(errorCode) ? 502 : 503, errorCode, safeMessage);
        }
    }

    private boolean tryAcquireSlot() {
        int limit = Math.max(1, properties.getTranslateMaxConcurrent());
        while (true) {
            int current = activeCalls.get();
            if (current >= limit) {
                return false;
            }
            if (activeCalls.compareAndSet(current, current + 1)) {
                return true;
            }
        }
    }

    private void releaseSlot() {
        activeCalls.decrementAndGet();
    }

    private HttpClient client() {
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

    private static AssistantFailure notConfigured() {
        return new AssistantFailure(503, "TRANSLATION_NOT_CONFIGURED",
                "Hiện chưa dịch được đoạn trích này do dịch vụ dịch tự động chưa được cấu hình. Bạn vẫn có thể đọc nguyên văn bên trên.");
    }

    private static AssistantFailure authError() {
        return new AssistantFailure(502, "TRANSLATION_AUTH_ERROR",
                "Không thể xác thực với dịch vụ dịch tự động. Bạn vẫn có thể đọc nguyên văn bên trên.");
    }

    private static AssistantFailure timeout() {
        return new AssistantFailure(504, "TRANSLATION_TIMEOUT",
                "Dịch vụ dịch tự động phản hồi quá lâu. Bạn vẫn có thể đọc nguyên văn bên trên.");
    }

    private static AssistantFailure mapHttpError(int status) {
        return switch (status) {
            case 400 -> new AssistantFailure(502, "TRANSLATION_INVALID_REQUEST",
                    "Hiện chưa dịch được đoạn trích này. Bạn vẫn có thể đọc nguyên văn bên trên.");
            case 401, 403 -> authError();
            case 404 -> new AssistantFailure(502, "TRANSLATION_NOT_FOUND",
                    "Không tìm thấy cấu hình dự án dịch tự động. Bạn vẫn có thể đọc nguyên văn bên trên.");
            case 429 -> new AssistantFailure(429, "TRANSLATION_QUOTA_EXCEEDED",
                    "Dịch vụ dịch tự động tạm thời hết hạn mức. Bạn vẫn có thể đọc nguyên văn bên trên.");
            default -> new AssistantFailure(status >= 500 ? 503 : 502,
                    status >= 500 ? "TRANSLATION_UNAVAILABLE" : "TRANSLATION_ERROR",
                    "Hiện chưa dịch được đoạn trích này. Bạn vẫn có thể đọc nguyên văn bên trên.");
        };
    }

    private static final class LimitedBodySubscriber implements HttpResponse.BodySubscriber<String> {
        private final CompletableFuture<String> result = new CompletableFuture<>();
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private final int limit;
        private Flow.Subscription subscription;

        LimitedBodySubscriber(int limit) {
            this.limit = limit;
        }

        @Override
        public CompletionStage<String> getBody() {
            return result;
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            this.subscription = subscription;
            subscription.request(1);
        }

        @Override
        public void onNext(List<ByteBuffer> buffers) {
            for (var buffer : buffers) {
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

        @Override
        public void onError(Throwable failure) {
            result.completeExceptionally(failure);
        }

        @Override
        public void onComplete() {
            result.complete(bytes.toString(StandardCharsets.UTF_8));
        }
    }
}
