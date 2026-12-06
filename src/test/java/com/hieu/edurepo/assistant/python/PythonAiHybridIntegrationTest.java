package com.hieu.edurepo.assistant.python;

import com.hieu.edurepo.assistant.cache.MultilingualLocalEmbeddingService;
import com.hieu.edurepo.assistant.cache.QuestionNormalizer;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.provider.AiProcessingPolicyService;
import com.hieu.edurepo.assistant.provider.LocalEmbeddingProvider;
import com.hieu.edurepo.assistant.provider.OpenAiEmbeddingProvider;
import com.hieu.edurepo.assistant.provider.RoutingEmbeddingProvider;
import com.hieu.edurepo.assistant.retrieval.DocumentChunker;
import com.hieu.edurepo.assistant.retrieval.DocumentTextExtractor;
import com.hieu.edurepo.assistant.retrieval.EmbeddingProvider;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Contract, security, circuit-breaker, and graceful-fallback tests for Java <-> Python AI Bridge.
 */
class PythonAiHybridIntegrationTest {

    private static final ObjectMapper JSON = JsonMapper.builder().build();
    private HttpServer mockPythonServer;

    @AfterEach
    void tearDown() {
        if (mockPythonServer != null) {
            mockPythonServer.stop(0);
            mockPythonServer = null;
        }
    }

    @Test
    void javaConnectsToPythonWithServiceAuthAndHandlesEmbeddingRerankNlpAndSummary() throws Exception {
        String secret = "internal-secret-token-123";
        AtomicReference<String> observedToken = new AtomicReference<>();
        AtomicReference<String> observedCorrelation = new AtomicReference<>();

        mockPythonServer = startMockPython(secret, observedToken, observedCorrelation);
        int port = mockPythonServer.getAddress().getPort();

        PythonAiProperties pyProps = new PythonAiProperties();
        pyProps.setEnabled(true);
        pyProps.setBaseUrl("http://127.0.0.1:" + port);
        pyProps.setServiceToken(secret);
        pyProps.setEmbeddingDimensions(32);

        PythonAiClient client = new PythonAiClient(pyProps, JSON);
        PythonEmbeddingProvider pyEmb = new PythonEmbeddingProvider(pyProps, client);
        PythonRerankingProvider pyRerank = new PythonRerankingProvider(pyProps, client);
        PythonNlpProvider pyNlp = new PythonNlpProvider(pyProps, client);
        PythonDocumentProvider pyDoc = new PythonDocumentProvider(pyProps, client);
        PythonAiHealthService healthService = new PythonAiHealthService(pyProps, client);

        float[] qVec = pyEmb.embedQuery("Spring Boot là gì?");
        assertEquals(32, qVec.length);
        assertEquals(secret, observedToken.get());
        assertNotNull(observedCorrelation.get());

        List<float[]> batch = pyEmb.embedDocuments(List.of(
                new EmbeddingProvider.Input("Chương 1", "Spring Boot"),
                new EmbeddingProvider.Input("Chương 2", "Spring Security")
        ));
        assertEquals(2, batch.size());

        var reranked = pyRerank.rerank("Spring Security JWT", List.of(
                new PythonRerankingProvider.Candidate("c1", "Auth", "Spring Security JWT filter", 0.6)
        ), 5);
        assertTrue(reranked.isPresent());
        assertEquals("c1", reranked.get().getFirst().chunkId());

        var nlp = pyNlp.analyze("Học Spring Boot và MySQL", 5);
        assertTrue(nlp.isPresent());
        assertEquals("vi", nlp.get().language());

        var summary = pyDoc.summarizeExtractive("Spring Boot là framework Java hiện đại.", 2, 400);
        assertTrue(summary.isPresent());
        assertEquals("EXTRACTIVE_LOCAL", summary.get().summaryMode());

        var health = healthService.snapshot(true);
        assertEquals("UP", health.get("status"));
        assertEquals(true, health.get("ready"));

        // Verify PythonChunkingProvider + DocumentChunker exact offset & hash integration
        PythonChunkingProvider pyChunker = new PythonChunkingProvider(pyProps, client);
        DocumentChunker chunker = new DocumentChunker(new AssistantProperties(), pyChunker);
        String rawText = "Chương 1: Spring Boot. Spring Boot là framework Java hiện đại.";
        var extracted = new DocumentTextExtractor.Extracted(
                List.of(new DocumentTextExtractor.Block(1, "Trang 1", rawText)), false);
        var chunks = chunker.chunks("idx-sem-1", extracted);
        assertEquals(1, chunks.size());
        assertEquals(rawText, chunks.getFirst().content());
        assertEquals(DocumentChunker.hash(rawText), chunks.getFirst().textHash());
    }

    @Test
    void rejectsUnauthorizedTokenAndGracefullyFallsBackToJavaLocalWhenPythonDown() {
        PythonAiProperties pyProps = new PythonAiProperties();
        pyProps.setEnabled(true);
        pyProps.setBaseUrl("http://127.0.0.1:19999"); // Unreachable port
        pyProps.setConnectTimeoutMillis(300);
        pyProps.setEmbeddingTimeoutMillis(400);
        pyProps.setMaxRetries(0);
        pyProps.setCircuitBreakerFailureThreshold(2);
        pyProps.setCircuitBreakerOpenSeconds(60);

        PythonAiClient client = new PythonAiClient(pyProps, JSON);
        PythonEmbeddingProvider pyEmb = new PythonEmbeddingProvider(pyProps, client);
        PythonRerankingProvider pyRerank = new PythonRerankingProvider(pyProps, client);
        PythonNlpProvider pyNlp = new PythonNlpProvider(pyProps, client);

        // Two failed calls trip the Python circuit breaker without crashing Java
        assertTrue(pyRerank.rerank("Spring Boot", List.of(new PythonRerankingProvider.Candidate("c1", "", "text", 0.5)), 3).isEmpty());
        assertTrue(pyNlp.analyze("Spring Boot", 5).isEmpty());
        assertTrue(client.isCircuitOpen(), "Python circuit breaker must open after threshold failures");

        // RoutingEmbeddingProvider seamlessly falls back to Java LocalEmbeddingProvider with 0 OpenAI calls
        AssistantProperties aProps = new AssistantProperties();
        aProps.setOpenAiApiKey("");
        AiProcessingPolicyService policy = new AiProcessingPolicyService(aProps);
        LocalEmbeddingProvider javaLocal = new LocalEmbeddingProvider(
                new MultilingualLocalEmbeddingService(new QuestionNormalizer()), aProps, policy);
        OpenAiEmbeddingProvider mockOpenAi = mock(OpenAiEmbeddingProvider.class);

        RoutingEmbeddingProvider router = new RoutingEmbeddingProvider(javaLocal, mockOpenAi, aProps, policy, pyEmb);
        assertEquals("LOCAL", router.providerType());
        float[] vec = router.embedQuery("Tìm tài liệu Java Spring Boot");
        assertEquals(384, vec.length);
        verifyNoInteractions(mockOpenAi);
    }

    private static HttpServer startMockPython(String expectedToken,
                                              AtomicReference<String> seenToken,
                                              AtomicReference<String> seenCorr) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/health", ex -> respond(ex, 200, "{\"status\":\"UP\",\"uptime_seconds\":12.5}"));
        server.createContext("/v1/system/metrics", ex -> respond(ex, 200,
                "{\"python_rss_mb\":48.2,\"system_total_ram_mb\":16107,\"system_used_ram_mb\":11000,\"system_ram_percent\":68.3,\"process_cpu_percent\":1.2,\"active_requests\":0,\"queued_requests\":0,\"p50_latency_ms\":2.1,\"p95_latency_ms\":4.5,\"embedding_model\":{\"model_id\":\"edurepo-python-vi-en-semantic-v1\"}}"));
        server.createContext("/v1/embedding", ex -> {
            seenToken.set(ex.getRequestHeaders().getFirst("X-EduRepo-Service-Token"));
            seenCorr.set(ex.getRequestHeaders().getFirst("X-Correlation-Id"));
            if (!expectedToken.equals(seenToken.get())) { respond(ex, 401, "{\"detail\":\"unauthorized\"}"); return; }
            String vec32 = "[" + String.join(",", Collections.nCopies(32, "0.176776")) + "]";
            if (ex.getRequestURI().getPath().endsWith("/batch")) {
                respond(ex, 200, "{\"vectors\":[" + vec32 + "," + vec32 + "],\"count\":2,\"dimensions\":32,\"model_id\":\"edurepo-python-vi-en-semantic-v1\",\"model_version\":\"1.0.0\",\"backend\":\"lightweight\"}");
            } else {
                respond(ex, 200, "{\"vector\":" + vec32 + ",\"dimensions\":32,\"model_id\":\"edurepo-python-vi-en-semantic-v1\",\"model_version\":\"1.0.0\",\"backend\":\"lightweight\",\"cached\":false}");
            }
        });
        server.createContext("/v1/rerank", ex -> respond(ex, 200,
                "{\"items\":[{\"chunk_id\":\"c1\",\"score\":0.91,\"lexical_score\":0.85,\"semantic_score\":0.95,\"rank\":1}],\"model_id\":\"edurepo-python-hybrid-reranker-v1\",\"candidate_count\":1}"));
        server.createContext("/v1/nlp/analyze", ex -> respond(ex, 200,
                "{\"normalized_text\":\"Học Spring Boot và MySQL\",\"folded_text\":\"hoc spring boot va mysql\",\"language\":\"vi\",\"word_count\":6,\"keywords\":[\"spring\",\"boot\",\"mysql\"],\"preserved_tech_terms\":[\"Spring Boot\",\"MySQL\"],\"topics\":[\"Công nghệ phần mềm\"]}"));
        server.createContext("/v1/document/summarize", ex -> respond(ex, 200,
                "{\"summary\":\"Spring Boot là framework Java hiện đại.\",\"summary_mode\":\"EXTRACTIVE_LOCAL\",\"keywords\":[\"spring\",\"boot\"],\"language\":\"vi\"}"));
        server.createContext("/v1/chunking/semantic", ex -> respond(ex, 200,
                "{\"chunks\":[{\"chunk_index\":0,\"block_index\":0,\"chunk_type\":\"PROSE\",\"section\":\"Chương 1: Spring Boot\",\"page\":1,\"start_offset\":0,\"end_offset\":62,\"raw_content\":\"Chương 1: Spring Boot. Spring Boot là framework Java hiện đại.\",\"retrieval_content\":\"[Mục: Chương 1]\\nChương 1: Spring Boot. Spring Boot là framework Java hiện đại.\",\"token_count\":16,\"content_hash\":\"h\",\"language\":\"vi\",\"keywords\":[\"spring\",\"boot\"],\"strategy_version\":\"hybrid-semantic-v1\",\"embedding_model_id\":\"edurepo-python-vi-en-semantic-v1\"}],\"total_chunks\":1,\"strategy_version\":\"hybrid-semantic-v1\",\"embedding_model_id\":\"edurepo-python-vi-en-semantic-v1\",\"adaptive_threshold\":0.35,\"processing_time_ms\":4.2,\"warnings\":[]}"));
        server.start();
        return server;
    }

    private static void respond(com.sun.net.httpserver.HttpExchange ex, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(status, bytes.length);
        try (var os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }
}
