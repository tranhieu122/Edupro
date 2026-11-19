package com.hieu.edurepo.assistant;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

class GoogleCloudTranslationProviderTest {

    @TempDir
    Path tempDir;

    HttpServer server;
    AssistantProperties properties;
    AtomicInteger translateCalls;
    AtomicInteger tokenCalls;
    AtomicReference<String> lastPath;
    AtomicReference<String> lastQuery;
    AtomicReference<String> lastBody;
    AtomicReference<String> lastAuthHeader;
    AtomicReference<String> lastProjectHeader;
    AtomicReference<String> lastApiKeyHeader;

    @BeforeEach
    void setup() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int port = server.getAddress().getPort();

        properties = new AssistantProperties();
        properties.setEnabled(true);
        properties.setTranslateEnabled(true);
        properties.setTranslateProjectId("edurepo-gcp-test");
        properties.setTranslateLocation("global");
        properties.setTranslateBaseUrl("http://127.0.0.1:" + port);
        properties.setTranslateTokenUrl("http://127.0.0.1:" + port + "/token");
        properties.setTranslateTimeoutSeconds(5);
        properties.setTranslateMaxChars(5000);

        translateCalls = new AtomicInteger();
        tokenCalls = new AtomicInteger();
        lastPath = new AtomicReference<>();
        lastQuery = new AtomicReference<>();
        lastBody = new AtomicReference<>();
        lastAuthHeader = new AtomicReference<>();
        lastProjectHeader = new AtomicReference<>();
        lastApiKeyHeader = new AtomicReference<>();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    GoogleCloudTranslationProvider provider() {
        return new GoogleCloudTranslationProvider(properties, JsonMapper.builder().build());
    }

    Path writeServiceAccountFile(String projectId) throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair pair = generator.generateKeyPair();
        String pem = "-----BEGIN PRIVATE KEY-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.UTF_8))
                        .encodeToString(pair.getPrivate().getEncoded())
                + "\n-----END PRIVATE KEY-----";
        String json = """
                {
                  "type": "service_account",
                  "project_id": "%s",
                  "private_key_id": "key-1",
                  "private_key": "%s",
                  "client_email": "translator@%s.iam.gserviceaccount.com",
                  "token_uri": "%s"
                }
                """.formatted(
                projectId,
                pem.replace("\r", "").replace("\n", "\\n"),
                projectId,
                properties.getTranslateTokenUrl()
        );
        Path file = tempDir.resolve("service-account.json");
        Files.writeString(file, json, StandardCharsets.UTF_8);
        return file;
    }

    void startMockServer(int translateStatus, String translateResponseBody, int tokenStatus, String tokenResponseBody) {
        server.createContext("/token", exchange -> {
            tokenCalls.incrementAndGet();
            String form = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(form.contains("grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Ajwt-bearer"));
            assertTrue(form.contains("assertion="));
            byte[] bytes = tokenResponseBody.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(tokenStatus, bytes.length);
            try (var os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });
        server.createContext("/v3/", exchange -> {
            translateCalls.incrementAndGet();
            lastPath.set(exchange.getRequestURI().getPath());
            lastQuery.set(exchange.getRequestURI().getRawQuery());
            lastBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            lastAuthHeader.set(exchange.getRequestHeaders().getFirst("Authorization"));
            lastProjectHeader.set(exchange.getRequestHeaders().getFirst("x-goog-user-project"));
            lastApiKeyHeader.set(exchange.getRequestHeaders().getFirst("x-goog-api-key"));
            byte[] bytes = translateResponseBody.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(translateStatus, bytes.length);
            try (var os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });
        server.start();
    }

    @Test
    void serviceAccountCredentialsAuthenticateAndTranslateViaV3WithoutLeakingSecretsInUrl() throws Exception {
        Path saFile = writeServiceAccountFile("sa-project-id");
        properties.setTranslateProjectId(""); // Should fall back to project_id inside GOOGLE_APPLICATION_CREDENTIALS
        properties.setTranslateCredentialsPath(saFile.toString());

        startMockServer(
                200,
                "{\"translations\":[{\"translatedText\":\"Spring Boot là framework ứng dụng độc lập.\",\"detectedLanguageCode\":\"en\"}]}",
                200,
                "{\"access_token\":\"oauth-secret-token-123\",\"expires_in\":3600,\"token_type\":\"Bearer\"}"
        );

        var provider = provider();
        assertTrue(provider.configured());

        var first = provider.translate("Spring Boot is a standalone application framework.", "en", "vi");
        assertEquals("Spring Boot là framework ứng dụng độc lập.", first.translatedText());
        assertEquals("en", first.detectedSourceLanguage());
        assertEquals("vi", first.targetLanguage());
        assertEquals("/v3/projects/sa-project-id/locations/global:translateText", lastPath.get());
        assertNull(lastQuery.get(), "Credentials must never be placed in the URL query string");
        assertEquals("Bearer oauth-secret-token-123", lastAuthHeader.get());
        assertEquals("sa-project-id", lastProjectHeader.get());
        assertTrue(lastBody.get().contains("\"mimeType\":\"text/plain\""));
        assertTrue(lastBody.get().contains("\"targetLanguageCode\":\"vi\""));
        assertTrue(lastBody.get().contains("\"sourceLanguageCode\":\"en\""));
        assertFalse(lastBody.get().contains("oauth-secret-token-123"));

        // Second translation reuses the cached OAuth2 access token without calling /token again
        provider.translate("Another sentence.", null, "vi");
        assertEquals(1, tokenCalls.get(), "OAuth2 access token must be cached until near expiry");
        assertEquals(2, translateCalls.get());
        assertFalse(lastBody.get().contains("sourceLanguageCode"),
                "When source language is unknown, sourceLanguageCode must be omitted for auto-detection");
    }

    @Test
    void unconfiguredServiceFailsFastWithoutCallingNetwork() {
        startMockServer(200, "{}", 200, "{}");
        var provider = provider();
        assertFalse(provider.configured());

        var err = assertThrows(AssistantFailure.class,
                () -> provider.translate("Hello world", "en", "vi"));
        assertEquals(503, err.status);
        assertEquals("TRANSLATION_NOT_CONFIGURED", err.code);
        assertEquals(0, translateCalls.get());
        assertEquals(0, tokenCalls.get());

        // Disabled flag also marks provider unconfigured
        properties.setTranslateAccessToken("token-xyz");
        properties.setTranslateEnabled(false);
        assertFalse(provider.configured());
        assertEquals("TRANSLATION_NOT_CONFIGURED",
                assertThrows(AssistantFailure.class, () -> provider.translate("Hello", "en", "vi")).code);
        assertEquals(0, translateCalls.get());
    }

    @Test
    void emptyAndOversizedExcerptsAreRejectedBeforeNetworkCall() {
        properties.setTranslateAccessToken("token-xyz");
        properties.setTranslateMaxChars(20);
        startMockServer(200, "{}", 200, "{}");

        var provider = provider();
        assertEquals("TRANSLATION_EMPTY",
                assertThrows(AssistantFailure.class, () -> provider.translate("   ", "en", "vi")).code);
        assertEquals("TRANSLATION_TOO_LONG",
                assertThrows(AssistantFailure.class, () -> provider.translate("This text is definitely longer than twenty chars", "en", "vi")).code);
        assertEquals(0, translateCalls.get());
    }

    @Test
    void quotaAuthTransientAndTimeoutErrorsAreClassifiedSafelyWithoutLeakingUpstreamDetails() {
        properties.setTranslateAccessToken("secret-token-never-leaked");

        // 1. Quota exceeded (429) -> not retried, safe message
        startMockServer(429, "{\"error\":{\"message\":\"Quota exceeded for project secret-token-never-leaked\"}}", 200, "{}");
        var quotaErr = assertThrows(AssistantFailure.class,
                () -> provider().translate("Hello", "en", "vi"));
        assertEquals(429, quotaErr.status);
        assertEquals("TRANSLATION_QUOTA_EXCEEDED", quotaErr.code);
        assertEquals(1, translateCalls.get());
        assertFalse(quotaErr.getMessage().contains("secret-token-never-leaked"));

        // 2. Auth error (403)
        stop();
        server = assertDoesNotThrow(() -> HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0));
        properties.setTranslateBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        translateCalls.set(0);
        startMockServer(403, "{\"error\":\"invalid credentials secret-token-never-leaked\"}", 200, "{}");
        var authErr = assertThrows(AssistantFailure.class,
                () -> provider().translate("Hello", "en", "vi"));
        assertEquals(502, authErr.status);
        assertEquals("TRANSLATION_AUTH_ERROR", authErr.code);
        assertEquals(1, translateCalls.get());
        assertFalse(authErr.getMessage().contains("secret-token-never-leaked"));

        // 3. Transient server error (503) -> retried once (2 attempts total)
        stop();
        server = assertDoesNotThrow(() -> HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0));
        properties.setTranslateBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        translateCalls.set(0);
        startMockServer(503, "{\"error\":\"upstream crash\"}", 200, "{}");
        var unavailableErr = assertThrows(AssistantFailure.class,
                () -> provider().translate("Hello", "en", "vi"));
        assertEquals(503, unavailableErr.status);
        assertEquals("TRANSLATION_UNAVAILABLE", unavailableErr.code);
        assertEquals(2, translateCalls.get());

        // 4. Timeout (504)
        stop();
        server = assertDoesNotThrow(() -> HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0));
        properties.setTranslateBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        properties.setTranslateTimeoutSeconds(1);
        server.createContext("/v3/", exchange -> {
            try {
                Thread.sleep(1600);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        server.start();
        long start = System.nanoTime();
        var timeoutErr = assertThrows(AssistantFailure.class,
                () -> provider().translate("Hello", "en", "vi"));
        assertEquals(504, timeoutErr.status);
        assertEquals("TRANSLATION_TIMEOUT", timeoutErr.code);
        assertTrue(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(4));
    }

    @Test
    void concurrencyLimitRejectsExcessParallelRequests() throws Exception {
        properties.setTranslateAccessToken("token-123");
        properties.setTranslateMaxConcurrent(1);
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        server.createContext("/v3/", exchange -> {
            entered.countDown();
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            byte[] bytes = "{\"translations\":[{\"translatedText\":\"Xin chào\"}]}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            try (var os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });
        server.start();

        var provider = provider();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = pool.submit(() -> provider.translate("Hello", "en", "vi"));
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            var busy = assertThrows(AssistantFailure.class, () -> provider.translate("World", "en", "vi"));
            assertEquals(429, busy.status);
            assertEquals("TRANSLATION_BUSY", busy.code);
            release.countDown();
            assertEquals("Xin chào", first.get(5, TimeUnit.SECONDS).translatedText());
        }
    }
}
