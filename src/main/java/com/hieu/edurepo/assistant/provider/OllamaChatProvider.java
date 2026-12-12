package com.hieu.edurepo.assistant.provider;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.dto.AssistantData.ProviderAnswer;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.assistant.model.QuestionDifficulty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Local Ollama Multi-Model Chat Provider for EduRepo ({@code edurepo-ai:v1} &amp; {@code qwen3.5:4b}).
 *
 * <p>Security &amp; Operational Invariants:
 * <ul>
 *   <li>Strictly restricted to loopback hosts ({@code 127.0.0.1} / {@code localhost}); never exposes Ollama publicly.</li>
 *   <li>Zero external API calls and zero cost.</li>
 *   <li>Bounded response size, explicit timeouts, and streaming cancellation propagation.</li>
 * </ul>
 */
@Component
public class OllamaChatProvider {

    private static final Logger log = LoggerFactory.getLogger(OllamaChatProvider.class);
    private static final int MAX_RESPONSE_BYTES = 512 * 1024;
    private static final String SYSTEM_PROMPT =
            "Bạn là trợ lý AI học thuật của hệ thống EduRepo. "
            + "Trả lời chính xác bằng tiếng Việt về các học liệu đã công bố (PUBLISHED) trên EduRepo, "
            + "chỉ dựa vào tri thức kho tài liệu và ngữ cảnh cung cấp, giữ đúng ký hiệu trích dẫn [1], [2] nếu có, "
            + "tuyệt đối không bịa tên tài liệu hoặc URL, không tự phê duyệt hay công bố tài liệu.";

    private final AssistantProperties properties;
    private final ObjectMapper json;
    private final HttpClient http;
    private final AtomicReference<String> activeEduRepoModelOverride = new AtomicReference<>(null);
    private volatile long lastTagsCheckMs = 0L;
    private volatile List<String> cachedInstalledModels = List.of();
    private final java.util.concurrent.Semaphore inferenceSlot = new java.util.concurrent.Semaphore(1, true);

    /** Phase 09 uses exactly the configured local model; no cloud or general-model fallback. */
    public ProviderAnswer generateSharedLocal(String question, String context, BooleanSupplier cancelled) {
        if (!isEnabled()) throw new AssistantFailure(503, "OLLAMA_DISABLED", "Ollama chưa được bật.");
        String model = getActiveEduRepoModel();
        if (model == null || model.isBlank()) throw new AssistantFailure(503, "OLLAMA_UNAVAILABLE", "Chưa cấu hình model local.");
        return chatWithModel(model, question, "", context, true, ignored -> {}, cancelled);
    }

    public OllamaChatProvider(AssistantProperties properties, ObjectMapper json) {
        this.properties = properties;
        this.json = json;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .proxy(java.net.ProxySelector.of(null))
                .build();
    }

    public boolean isEnabled() {
        return properties.isOllamaEnabled() && isLoopbackBaseUrl(properties.getOllamaBaseUrl());
    }

    public String getActiveEduRepoModel() {
        String ov = activeEduRepoModelOverride.get();
        return (ov != null && !ov.isBlank()) ? ov : properties.getOllamaEduRepoModel();
    }

    /** Runtime model version activation/rollback used by Admin AI Training Center. */
    public void setActiveEduRepoModel(String modelTag) {
        if (modelTag == null || modelTag.isBlank()) {
            activeEduRepoModelOverride.set(null);
            return;
        }
        String safe = modelTag.strip();
        if (!safe.matches("[A-Za-z0-9._:/-]{2,80}")) {
            throw new IllegalArgumentException("Invalid Ollama model tag: " + safe);
        }
        activeEduRepoModelOverride.set(safe);
        properties.setOllamaEduRepoModel(safe);
    }

    /** Checks loopback safety to ensure Ollama endpoint never leaks or points outside localhost. */
    public static boolean isLoopbackBaseUrl(String rawUrl) {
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

    public List<String> listInstalledModels(boolean forceRefresh) {
        if (!isEnabled()) return List.of();
        long now = System.currentTimeMillis();
        if (!forceRefresh && (now - lastTagsCheckMs) < 15_000L) {
            return cachedInstalledModels;
        }
        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl() + "/api/tags"))
                    .timeout(Duration.ofSeconds(3))
                    .GET()
                    .build();
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() == 200) {
                JsonNode root = json.readTree(resp.body());
                List<String> names = new ArrayList<>();
                for (JsonNode m : root.path("models")) {
                    String name = m.path("name").asString("");
                    if (!name.isBlank()) names.add(name);
                }
                cachedInstalledModels = List.copyOf(names);
                lastTagsCheckMs = now;
                return cachedInstalledModels;
            }
        } catch (Exception ex) {
            log.debug("Ollama /api/tags unreachable: {}", ex.getMessage());
        }
        cachedInstalledModels = List.of();
        lastTagsCheckMs = now;
        return List.of();
    }

    public boolean isHealthy() {
        return !listInstalledModels(false).isEmpty();
    }

    /**
     * Selects the optimal local Ollama model for the task:
     * - Simple queries / intent / query rewriting / workflow -> {@code edurepo-ai:v1} (EduRepo fine-tuned).
     * - Deep RAG / Medium-Complex local synthesis -> {@code qwen3.5:4b} (Local General AI), falling back to {@code edurepo-ai:v1}.
     */
    public Optional<String> selectModel(QuestionDifficulty difficulty, boolean preferSpecializedEduRepo) {
        List<String> installed = listInstalledModels(false);
        if (installed.isEmpty()) return Optional.empty();

        String eduRepo = getActiveEduRepoModel();
        String general = properties.getOllamaGeneralModel();

        List<String> preference = (preferSpecializedEduRepo || difficulty == QuestionDifficulty.SIMPLE)
                ? List.of(eduRepo, general)
                : List.of(general, eduRepo);

        for (String candidate : preference) {
            if (candidate != null && !candidate.isBlank() && installed.contains(candidate)) {
                return Optional.of(candidate);
            }
        }
        // Fallback to any installed non-embedding model
        return installed.stream()
                .filter(m -> !m.toLowerCase(Locale.ROOT).contains("embed"))
                .findFirst();
    }

    public String rewriteQuery(String question) {
        if (!isEnabled() || question == null || question.isBlank()) {
            return question == null ? "" : question.strip();
        }
        Optional<String> modelOpt = selectModel(QuestionDifficulty.SIMPLE, true);
        if (modelOpt.isEmpty()) {
            return question.strip();
        }
        String prompt = "Viết lại ngắn gọn câu hỏi sau thành truy vấn tìm kiếm học liệu rõ nghĩa (chỉ trả về 1 dòng truy vấn, không giải thích):\n"
                + question.strip();
        try {
            ProviderAnswer ans = chatWithModel(modelOpt.get(), prompt, "", "", false, null, () -> false);
            String cleaned = ans.answer() == null ? "" : ans.answer().replaceAll("[\\r\\n]+", " ").strip();
            return cleaned.isBlank() ? question.strip() : cleaned;
        } catch (Exception ex) {
            log.debug("Ollama rewriteQuery skipped: {}", ex.getMessage());
            return question.strip();
        }
    }

    public ProviderAnswer generate(String question, String history, String context, QuestionDifficulty difficulty) {
        return generateStreaming(question, history, context, difficulty, null, () -> false);
    }

    /**
     * Generates a direct local completion using a caller-supplied system prompt (e.g. AI Tutor lesson teaching).
     * Respects loopback-only policy and single-slot GPU concurrency on RTX 2050 4 GB VRAM.
     */
    public String generateWithSystemPrompt(String systemPrompt, String userPrompt, int maxPredictTokens) {
        if (!isEnabled()) {
            throw new AssistantFailure(503, "OLLAMA_DISABLED", "Ollama local provider chưa được bật.");
        }
        String model = selectModel(QuestionDifficulty.SIMPLE, true)
                .orElseThrow(() -> new AssistantFailure(503, "OLLAMA_UNAVAILABLE", "Không tìm thấy model Ollama đang sẵn sàng."));
        boolean acquired = false;
        try {
            long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(properties.getOllamaTimeoutSeconds());
            while (!(acquired = inferenceSlot.tryAcquire(100, java.util.concurrent.TimeUnit.MILLISECONDS))) {
                if (System.nanoTime() >= deadline) {
                    throw new AssistantFailure(429, "LOCAL_INFERENCE_BUSY", "Model cục bộ đang bận.");
                }
            }
            List<Map<String, String>> messages = List.of(
                    Map.of("role", "system", "content", systemPrompt == null ? SYSTEM_PROMPT : systemPrompt),
                    Map.of("role", "user", "content", truncate(userPrompt == null ? "" : userPrompt.strip(), 7000))
            );
            int predictCap = Math.max(256, Math.min(1200, maxPredictTokens));
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("model", model);
            payload.put("stream", false);
            if (model.toLowerCase(Locale.ROOT).contains("qwen3")) {
                payload.put("think", false);
            }
            payload.put("messages", messages);
            payload.put("options", Map.of(
                    "temperature", 0.3,
                    "num_ctx", 4096,
                    "repeat_penalty", 1.15,
                    "num_predict", predictCap
            ));
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl() + "/api/chat"))
                    .timeout(Duration.ofSeconds(properties.getOllamaTimeoutSeconds()))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(payload), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<byte[]> resp = http.send(req, HttpResponse.BodyHandlers.ofByteArray());
            if (resp.statusCode() != 200) {
                throw new AssistantFailure(502, "OLLAMA_HTTP_" + resp.statusCode(),
                        "Ollama trả mã lỗi HTTP " + resp.statusCode());
            }
            byte[] bytes = resp.body();
            if (bytes.length > MAX_RESPONSE_BYTES) {
                throw new AssistantFailure(502, "OLLAMA_RESPONSE_TOO_LARGE", "Phản hồi Ollama vượt giới hạn an toàn.");
            }
            JsonNode root = json.readTree(new String(bytes, StandardCharsets.UTF_8));
            String text = root.path("message").path("content").asString("").strip();
            if (text.isBlank()) {
                throw new AssistantFailure(502, "OLLAMA_EMPTY", "Ollama trả nội dung rỗng.");
            }
            return text;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssistantFailure(499, "CANCELLED", "Đã dừng tạo câu trả lời.");
        } catch (AssistantFailure af) {
            throw af;
        } catch (Exception ex) {
            throw new AssistantFailure(503, "OLLAMA_UNAVAILABLE", "Không kết nối được dịch vụ Ollama cục bộ.", ex);
        } finally {
            if (acquired) inferenceSlot.release();
        }
    }

    public ProviderAnswer generateStreaming(String question, String history, String context,
                                            QuestionDifficulty difficulty,
                                            Consumer<String> deltaConsumer,
                                            BooleanSupplier cancelled) {
        if (!isEnabled()) {
            throw new AssistantFailure(503, "OLLAMA_DISABLED", "Ollama local provider chưa được bật.");
        }
        boolean preferSpecialized = difficulty != QuestionDifficulty.COMPLEX || context == null || context.isBlank();
        String model = selectModel(difficulty, preferSpecialized)
                .orElseThrow(() -> new AssistantFailure(503, "OLLAMA_UNAVAILABLE", "Không tìm thấy model Ollama đang sẵn sàng."));
        boolean stream = deltaConsumer != null;
        return chatWithModel(model, question, history, context, stream, deltaConsumer, cancelled);
    }

    private ProviderAnswer chatWithModel(String model, String question, String history, String context,
                                         boolean stream, Consumer<String> deltaConsumer, BooleanSupplier cancelled) {
        boolean acquired = false;
        try {
            long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(properties.getOllamaTimeoutSeconds());
            while (!(acquired = inferenceSlot.tryAcquire(100, java.util.concurrent.TimeUnit.MILLISECONDS))) {
                if ((cancelled != null && cancelled.getAsBoolean()) || System.nanoTime() >= deadline)
                    throw new AssistantFailure(429, "LOCAL_INFERENCE_BUSY", "Model cục bộ đang bận.");
            }
            if (cancelled != null && cancelled.getAsBoolean()) throw new AssistantFailure(499, "CANCELLED", "Đã dừng tạo câu trả lời.");
            return chatWithModelUnlocked(model, question, history, context, stream, deltaConsumer, cancelled);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssistantFailure(499, "CANCELLED", "Đã dừng tạo câu trả lời.");
        } finally { if (acquired) inferenceSlot.release(); }
    }

    private ProviderAnswer chatWithModelUnlocked(String model, String question, String history, String context,
                                         boolean stream, Consumer<String> deltaConsumer, BooleanSupplier cancelled) {
        List<Map<String, String>> messages = new ArrayList<>();
        messages.add(Map.of("role", "system", "content", SYSTEM_PROMPT));
        if (history != null && !history.isBlank()) {
            messages.add(Map.of("role", "user", "content", "Lịch sử hội thoại gần nhất:\n" + truncate(history, 1200)));
        }
        StringBuilder userContent = new StringBuilder();
        if (context != null && !context.isBlank()) {
            userContent.append("Ngữ cảnh tài liệu đã truy xuất:\n").append(truncate(context, 9000)).append("\n\n");
        }
        userContent.append("Câu hỏi: ").append(question == null ? "" : question.strip());
        messages.add(Map.of("role", "user", "content", userContent.toString()));

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", model);
        payload.put("stream", stream);
        if (model.toLowerCase(Locale.ROOT).contains("qwen3")) {
            payload.put("think", false);
        }
        payload.put("messages", messages);
        payload.put("options", Map.of(
                "temperature", 0.2,
                "num_ctx", 4096,
                "repeat_penalty", 1.15,
                "num_predict", 768
        ));

        try {
            String body = json.writeValueAsString(payload);
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl() + "/api/chat"))
                    .timeout(Duration.ofSeconds(properties.getOllamaTimeoutSeconds()))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                    .build();

            if (!stream) {
                HttpResponse<byte[]> resp = http.send(req, HttpResponse.BodyHandlers.ofByteArray());
                if (resp.statusCode() != 200) {
                    throw new AssistantFailure(502, "OLLAMA_HTTP_" + resp.statusCode(),
                            "Ollama trả mã lỗi HTTP " + resp.statusCode());
                }
                byte[] bytes = resp.body();
                if (bytes.length > MAX_RESPONSE_BYTES) {
                    throw new AssistantFailure(502, "OLLAMA_RESPONSE_TOO_LARGE", "Phản hồi Ollama vượt giới hạn an toàn.");
                }
                JsonNode root = json.readTree(new String(bytes, StandardCharsets.UTF_8));
                String text = root.path("message").path("content").asString("").strip();
                if (text.isBlank()) {
                    throw new AssistantFailure(502, "OLLAMA_EMPTY", "Ollama trả nội dung rỗng.");
                }
                return new ProviderAnswer(text, "ANSWER", "ollama:" + model, "LOCAL",
                        "ollama_local:" + model, context != null && !context.isBlank(), 0.80);
            }

            HttpResponse<InputStream> resp = http.send(req, HttpResponse.BodyHandlers.ofInputStream());
            if (resp.statusCode() != 200) {
                throw new AssistantFailure(502, "OLLAMA_HTTP_" + resp.statusCode(),
                        "Ollama streaming trả mã lỗi HTTP " + resp.statusCode());
            }
            StringBuilder full = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(resp.body(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if ((cancelled != null && cancelled.getAsBoolean()) || Thread.currentThread().isInterrupted()) {
                        throw new AssistantFailure(499, "CANCELLED", "Yêu cầu đã được dừng.");
                    }
                    if (line.isBlank()) continue;
                    JsonNode node = json.readTree(line);
                    String chunk = node.path("message").path("content").asString("");
                    if (!chunk.isEmpty()) {
                        full.append(chunk);
                        if (deltaConsumer != null) deltaConsumer.accept(chunk);
                    }
                    if (node.path("done").asBoolean(false)) break;
                    if (full.length() > MAX_RESPONSE_BYTES) break;
                }
            }
            String text = full.toString().strip();
            if (text.isBlank()) {
                throw new AssistantFailure(502, "OLLAMA_EMPTY", "Ollama streaming trả nội dung rỗng.");
            }
            return new ProviderAnswer(text, "ANSWER", "ollama:" + model, "LOCAL",
                    "ollama_stream:" + model, context != null && !context.isBlank(), 0.80);
        } catch (AssistantFailure af) {
            throw af;
        } catch (Exception ex) {
            throw new AssistantFailure(503, "OLLAMA_UNAVAILABLE", "Không kết nối được dịch vụ Ollama cục bộ.", ex);
        }
    }

    private String baseUrl() {
        String raw = properties.getOllamaBaseUrl();
        return raw.endsWith("/") ? raw.substring(0, raw.length() - 1) : raw;
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }
}
