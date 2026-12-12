package com.hieu.edurepo.assistant.training;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.dto.AssistantData.ProviderAnswer;
import com.hieu.edurepo.assistant.model.AiProcessingMode;
import com.hieu.edurepo.assistant.model.QuestionDifficulty;
import com.hieu.edurepo.assistant.provider.*;
import com.hieu.edurepo.assistant.retrieval.LocalDocumentIntelligenceService;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Regression &amp; security tests for Ollama Multi-Model Provider, Hybrid AI Routing (LOCAL / HYBRID),
 * Nomic Embedding namespace isolation, and Admin AI Training Center safety controls.
 */
class LocalAiTrainingAndOllamaRoutingTest {

    private HttpServer mockOllama;
    private final ObjectMapper mapper = JsonMapper.builder().build();

    @AfterEach
    void tearDown() {
        if (mockOllama != null) {
            mockOllama.stop(0);
            mockOllama = null;
        }
    }

    private String startMockOllama(AtomicReference<String> capturedModel) throws Exception {
        mockOllama = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockOllama.createContext("/api/tags", ex -> {
            byte[] body = """
                    {"models":[
                      {"name":"edurepo-ai:v1"},
                      {"name":"qwen3.5:4b"},
                      {"name":"nomic-embed-text:latest"}
                    ]}
                    """.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, body.length);
            try (var os = ex.getResponseBody()) { os.write(body); }
        });
        mockOllama.createContext("/api/chat", ex -> {
            String reqBody = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            var reqJson = mapper.readTree(reqBody);
            String model = reqJson.path("model").asString("");
            boolean stream = reqJson.path("stream").asBoolean(false);
            if (capturedModel != null) capturedModel.set(model);

            byte[] respBytes;
            if (stream) {
                String ndjson = "{\"message\":{\"content\":\"Quy trình kiểm duyệt \"},\"done\":false}\n"
                        + "{\"message\":{\"content\":\"gồm DRAFT đến PUBLISHED.\"},\"done\":true}\n";
                respBytes = ndjson.getBytes(StandardCharsets.UTF_8);
            } else {
                respBytes = ("{\"message\":{\"content\":\"Phản hồi từ " + model + "\"},\"done\":true}")
                        .getBytes(StandardCharsets.UTF_8);
            }
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, respBytes.length);
            try (var os = ex.getResponseBody()) { os.write(respBytes); }
        });
        mockOllama.createContext("/api/embed", ex -> {
            StringBuilder vec = new StringBuilder("[");
            for (int i = 0; i < 768; i++) {
                if (i > 0) vec.append(',');
                vec.append("0.01");
            }
            vec.append(']');
            byte[] body = ("{\"embeddings\":[" + vec + "]}").getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, body.length);
            try (var os = ex.getResponseBody()) { os.write(body); }
        });
        mockOllama.start();
        return "http://127.0.0.1:" + mockOllama.getAddress().getPort();
    }

    @Test
    void ollamaEnforcesLoopbackOnlyAndMultiModelSelectionAndStreaming() throws Exception {
        assertTrue(OllamaChatProvider.isLoopbackBaseUrl("http://127.0.0.1:11434"));
        assertTrue(OllamaChatProvider.isLoopbackBaseUrl("http://localhost:11434"));
        assertFalse(OllamaChatProvider.isLoopbackBaseUrl("http://0.0.0.0:11434"));
        assertFalse(OllamaChatProvider.isLoopbackBaseUrl("https://public.example.com:11434"));
        assertFalse(OllamaChatProvider.isLoopbackBaseUrl("http://192.168.1.50:11434"));

        AtomicReference<String> lastModel = new AtomicReference<>();
        String baseUrl = startMockOllama(lastModel);

        AssistantProperties props = new AssistantProperties();
        props.setOllamaEnabled(true);
        props.setOllamaBaseUrl(baseUrl);
        props.setOllamaEduRepoModel("edurepo-ai:v1");
        props.setOllamaGeneralModel("qwen3.5:4b");

        OllamaChatProvider ollama = new OllamaChatProvider(props, mapper);
        assertTrue(ollama.isHealthy());
        assertEquals("edurepo-ai:v1", ollama.selectModel(QuestionDifficulty.SIMPLE, true).orElseThrow());
        assertEquals("qwen3.5:4b", ollama.selectModel(QuestionDifficulty.COMPLEX, false).orElseThrow());

        ProviderAnswer sync = ollama.generate("Quy trình kiểm duyệt?", "", "", QuestionDifficulty.SIMPLE);
        assertEquals("ANSWER", sync.status());
        assertEquals("edurepo-ai:v1", lastModel.get());
        assertTrue(sync.answer().contains("edurepo-ai:v1"));

        List<String> deltas = new ArrayList<>();
        ProviderAnswer streamed = ollama.generateStreaming("Quy trình kiểm duyệt?", "", "",
                QuestionDifficulty.SIMPLE, deltas::add, () -> false);
        assertEquals(2, deltas.size());
        assertTrue(streamed.answer().contains("DRAFT đến PUBLISHED"));
    }

    @Test
    void localOnlyModeNeverCallsOpenAiAndHybridRoutesSimpleToOllama() throws Exception {
        AtomicReference<String> lastModel = new AtomicReference<>();
        String baseUrl = startMockOllama(lastModel);

        AssistantProperties props = new AssistantProperties();
        props.setOpenAiApiKey("sk-test-key");
        props.setOllamaEnabled(true);
        props.setOllamaBaseUrl(baseUrl);
        props.setProcessingMode("LOCAL");

        OpenAiChatProvider openAi = mock(OpenAiChatProvider.class);
        AiRouterService router = mock(AiRouterService.class);
        when(router.decide(anyString(), any())).thenReturn(new AiRouterService.Decision("openai", QuestionDifficulty.SIMPLE, "test"));

        AiProcessingPolicyService policy = new AiProcessingPolicyService(props);
        OllamaChatProvider ollama = new OllamaChatProvider(props, mapper);
        DelegatingChatProvider delegating = new DelegatingChatProvider(
                props, openAi, router, policy, new LocalExtractiveAnswerEngine(new LocalDocumentIntelligenceService()));
        delegating.setOllamaProvider(ollama);

        // 1. LOCAL mode MUST NEVER call OpenAI
        ProviderAnswer localAns = delegating.generate("Quy trình đăng tải tài liệu?", "", "[S1] Nội dung");
        assertTrue(localAns.provider().startsWith("ollama:"));
        verifyNoInteractions(openAi);

        // 2. HYBRID mode routes SIMPLE to Ollama (0 OpenAI calls) and COMPLEX to OpenAI
        policy.updateMode(AiProcessingMode.HYBRID, "admin");
        ProviderAnswer hybridSimple = delegating.generate("Quy trình đăng tải?", "", "[S1] Nội dung");
        assertTrue(hybridSimple.provider().startsWith("ollama:"));
        verifyNoInteractions(openAi);

        when(router.decide(eq("Phân tích kiến trúc phân tán phức tạp"), any()))
                .thenReturn(new AiRouterService.Decision("openai", QuestionDifficulty.COMPLEX, "complex"));
        when(openAi.generate(anyString(), anyString(), anyString()))
                .thenReturn(new ProviderAnswer("Câu trả lời từ OpenAI [1]", "ANSWER"));
        ProviderAnswer hybridComplex = delegating.generate("Phân tích kiến trúc phân tán phức tạp", "", "[S1] Nội dung");
        assertTrue(hybridComplex.answer().contains("OpenAI"));
        verify(openAi, times(1)).generate(anyString(), anyString(), anyString());
    }

    @Test
    void nomicEmbeddingUsesIsolatedNamespaceAndNeverMixesWithOpenAi() throws Exception {
        String baseUrl = startMockOllama(null);
        AssistantProperties props = new AssistantProperties();
        props.setOllamaEnabled(true);
        props.setOllamaBaseUrl(baseUrl);
        props.setOllamaEmbeddingModel("nomic-embed-text:latest");
        props.setEmbeddingProviderMode("OLLAMA");

        OllamaChatProvider ollamaChat = new OllamaChatProvider(props, mapper);
        OllamaEmbeddingProvider ollamaEmbed = new OllamaEmbeddingProvider(props, ollamaChat, mapper);
        LocalEmbeddingProvider javaLocal = mock(LocalEmbeddingProvider.class);
        OpenAiEmbeddingProvider openAiEmbed = mock(OpenAiEmbeddingProvider.class);
        RoutingEmbeddingProvider router = new RoutingEmbeddingProvider(javaLocal, openAiEmbed, props, new AiProcessingPolicyService(props));
        router.setOllamaProvider(ollamaEmbed);

        assertEquals("OLLAMA", router.providerType());
        assertEquals("ollama:nomic-embed-text:latest", router.modelId());
        assertEquals(768, router.dimensions());
        assertEquals(768, router.embedQuery("Spring Boot").length);
        verifyNoInteractions(openAiEmbed);
    }

    @Test
    void trainingCenterBlocksArbitraryShellCommandsPiiAndSupportsContinuousLearningAndRollback(@TempDir Path tempDir) throws Exception {
        Files.createDirectories(tempDir.resolve("reports"));
        Files.createDirectories(tempDir.resolve("datasets/processed"));
        Files.createDirectories(tempDir.resolve("datasets/raw"));

        AssistantProperties props = new AssistantProperties();
        props.setLocalTrainerDir(tempDir.toString());
        props.setOllamaEnabled(true);
        props.setOllamaEduRepoModel("edurepo-ai:v1");
        props.setOllamaGeneralModel("qwen3.5:4b");

        OllamaChatProvider ollama = new OllamaChatProvider(props, mapper);
        AiProcessingPolicyService policy = new AiProcessingPolicyService(props);
        LocalTrainingCenterService svc = new LocalTrainingCenterService(props, ollama, policy, mapper);

        // Arbitrary shell command / unknown action MUST be rejected
        assertThrows(IllegalArgumentException.class, () -> svc.startJob(
                new LocalTrainingCenterService.TrainingJobRequest("cmd /c dir", "v1", null, 2, 512, 8, 0.0002, false), "admin"));

        // PII / secret sample MUST be blocked from review queue
        assertThrows(IllegalArgumentException.class, () -> svc.enqueueReviewSample(
                new LocalTrainingCenterService.DatasetSampleInput("edurepo_workflow", "Key của tôi là sk-1234567890abcdef12345", "Trả lời"), "admin"));

        // Valid sample enters PENDING queue, Admin approves, appends to verified raw file
        Map<String, Object> queued = svc.enqueueReviewSample(
                new LocalTrainingCenterService.DatasetSampleInput("edurepo_workflow", "Làm sao xem tài liệu đã tải?", "Vào mục Đã tải xuống trong Thư viện của tôi."), "admin");
        assertEquals("PENDING", queued.get("status"));

        Map<String, Object> approved = svc.reviewQueueSample(String.valueOf(queued.get("id")), "APPROVED", "admin");
        assertEquals("APPROVED", approved.get("status"));
        assertTrue(Files.readString(tempDir.resolve("datasets/raw/edurepo_raw.jsonl")).contains("Đã tải xuống"));

        // Model activation & rollback
        svc.activateModel("edurepo-ai:v2", "admin");
        assertEquals("edurepo-ai:v2", ollama.getActiveEduRepoModel());
        svc.rollbackModel("admin");
        assertEquals("edurepo-ai:v1", ollama.getActiveEduRepoModel());
    }
}
