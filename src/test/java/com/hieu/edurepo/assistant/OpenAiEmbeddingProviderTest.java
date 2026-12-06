package com.hieu.edurepo.assistant;

import com.hieu.edurepo.assistant.provider.OpenAiEmbeddingProvider;
import com.hieu.edurepo.assistant.retrieval.EmbeddingProvider;
import com.hieu.edurepo.assistant.retrieval.EmbeddingProviderException;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

class OpenAiEmbeddingProviderTest {
    HttpServer server;
    AssistantProperties properties;
    AtomicInteger calls;
    String requestBody;
    String authorization;

    @BeforeEach void setup() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        properties = new AssistantProperties();
        properties.setOpenAiApiKey("test-openai-embedding-key");
        properties.setOpenAiBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        properties.setEmbeddingEnabled(true);
        properties.setEmbeddingModel("text-embedding-3-small");
        properties.setEmbeddingDimensions(3);
        calls = new AtomicInteger();
    }

    @AfterEach void stop() { server.stop(0); }

    OpenAiEmbeddingProvider provider() {
        return new OpenAiEmbeddingProvider(properties, JsonMapper.builder().build());
    }

    void respond(int status, String body) {
        server.createContext("/embeddings", exchange -> {
            calls.incrementAndGet();
            requestBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            authorization = exchange.getRequestHeaders().getFirst("Authorization");
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            try (var output = exchange.getResponseBody()) { output.write(bytes); }
        });
        server.start();
    }

    @Test void embedsQueryWithConfiguredDimensionsAndNormalizesVector() {
        respond(200, """
                {"data":[{"index":0,"embedding":[0,3,4]}],
                 "model":"text-embedding-3-small","usage":{"prompt_tokens":4,"total_tokens":4}}
                """);

        float[] vector = provider().embedQuery("Spring Boot");

        assertArrayEquals(new float[]{0f, 0.6f, 0.8f}, vector, 0.0001f);
        assertEquals("Bearer test-openai-embedding-key", authorization);
        assertTrue(requestBody.contains("\"model\":\"text-embedding-3-small\""));
        assertTrue(requestBody.contains("\"dimensions\":3"));
        assertTrue(requestBody.contains("\"encoding_format\":\"float\""));
        assertFalse(requestBody.contains("test-openai-embedding-key"));
    }

    @Test void batchResponseIsRestoredToInputOrder() {
        respond(200, """
                {"data":[
                  {"index":1,"embedding":[0,1,0]},
                  {"index":0,"embedding":[1,0,0]}
                ],"usage":{"prompt_tokens":8,"total_tokens":8}}
                """);

        var vectors = provider().embedDocuments(List.of(
                new EmbeddingProvider.Input("A", "alpha"),
                new EmbeddingProvider.Input("B", "beta")));

        assertEquals(2, vectors.size());
        assertArrayEquals(new float[]{1,0,0}, vectors.get(0), 0.0001f);
        assertArrayEquals(new float[]{0,1,0}, vectors.get(1), 0.0001f);
        assertTrue(requestBody.contains("A\\nalpha"));
    }

    @Test void quotaAndRateLimitAreSafeAndNeverRetried() {
        respond(429, "{\"error\":{\"code\":\"insufficient_quota\",\"message\":\"secret raw body\"}}");

        var failure = assertThrows(EmbeddingProviderException.class,
                () -> provider().embedQuery("query"));

        assertEquals("EMBEDDING_QUOTA", failure.code);
        assertEquals(1, calls.get());
        assertFalse(failure.getMessage().contains("secret raw body"));
    }

    @Test void missingKeyDoesNotCallNetwork() {
        properties.setOpenAiApiKey("");
        assertFalse(provider().configured());
        assertEquals("EMBEDDING_NOT_CONFIGURED",
                assertThrows(EmbeddingProviderException.class, () -> provider().embedQuery("query")).code);
        assertEquals(0, calls.get());
    }
}
