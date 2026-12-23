package com.hieu.edurepo.assistant.voice;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.security.CustomUserPrincipal;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/** Authenticated, bounded bridge from Realtime PCM16 audio to a same-origin NDJSON stream. */
@RestController
public class NeuralTtsController {
    private static final Set<String> VOICES = Set.of("alloy", "ash", "ballad", "coral", "echo", "sage", "shimmer", "verse", "marin", "cedar");
    private final AssistantProperties assistant;
    private final VoiceProperties voice;
    private final ObjectMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final Set<Long> active = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<Long, Window> usage = new ConcurrentHashMap<>();
    private record Window(long startMillis, int count) {}

    public NeuralTtsController(AssistantProperties assistant, VoiceProperties voice, ObjectMapper json) {
        this.assistant = assistant;
        this.voice = voice;
        this.json = json;
    }

    @GetMapping("/api/assistant/voice/neural/status")
    public ResponseEntity<Map<String, Object>> status(@AuthenticationPrincipal CustomUserPrincipal principal) {
        if (principal == null) return ResponseEntity.status(401).build();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(Map.of("available", available(), "provider", "OPENAI_REALTIME", "model", "gpt-realtime-2.1-mini"));
    }

    private boolean available() {
        return voice.isEnabled() && assistant.getOpenAiApiKey() != null && !assistant.getOpenAiApiKey().isBlank();
    }

    public record SpeechRequest(String text, String voice) {}

    @PostMapping(value = "/api/assistant/voice/neural/stream", produces = "application/x-ndjson")
    public ResponseEntity<StreamingResponseBody> stream(@AuthenticationPrincipal CustomUserPrincipal principal,
            @RequestBody SpeechRequest request) {
        if (principal == null) return ResponseEntity.status(401).build();
        if (!available()) return ResponseEntity.notFound().build();
        if (request == null || request.text() == null || request.text().isBlank()
                || request.text().length() > 2400 || !VOICES.contains(request.voice())) {
            return ResponseEntity.badRequest().build();
        }
        long userId = principal.getId();
        if (!active.add(userId)) return ResponseEntity.status(429).build();
        long now = System.currentTimeMillis();
        Window window = usage.compute(userId, (id, old) -> old == null || now - old.startMillis() >= 60_000
                ? new Window(now, 1) : new Window(old.startMillis(), old.count() + 1));
        if (window.count() > 30) { active.remove(userId); return ResponseEntity.status(429).build(); }
        if (usage.size() > 1000) usage.entrySet().removeIf(entry -> now - entry.getValue().startMillis() >= 60_000);
        String key = assistant.getOpenAiApiKey();
        StreamingResponseBody body = output -> {
            WebSocket socket = null;
            try {
                ArrayBlockingQueue<String> events = new ArrayBlockingQueue<>(64);
                WebSocket.Listener listener = new WebSocket.Listener() {
                    private final StringBuilder pending = new StringBuilder();
                    @Override public java.util.concurrent.CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
                        if (pending.length() + data.length() > 256 * 1024) { ws.abort(); return null; }
                        pending.append(data);
                        if (last) { if (!events.offer(pending.toString())) ws.abort(); pending.setLength(0); }
                        ws.request(1);
                        return null;
                    }
                    @Override public void onError(WebSocket ws, Throwable error) { events.offer("{\"type\":\"error\"}"); }
                    @Override public java.util.concurrent.CompletionStage<?> onClose(WebSocket ws, int status, String reason) {
                        events.offer("{\"type\":\"closed\"}"); return null;
                    }
                };
                socket = http.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(5))
                        .header("Authorization", "Bearer " + key)
                        .buildAsync(URI.create("wss://api.openai.com/v1/realtime?model=gpt-realtime-2.1-mini"), listener)
                        .get(7, TimeUnit.SECONDS);
                socket.request(1);
                var outputAudio = Map.of("format", Map.of("type", "audio/pcm", "rate", 24000), "voice", request.voice());
                var session = Map.of("type", "realtime", "instructions",
                        "Read the provided Vietnamese text exactly. Do not add, omit, summarize, or answer it.",
                        "audio", Map.of("output", outputAudio));
                socket.sendText(json.writeValueAsString(Map.of("type", "session.update", "session", session)), true).join();
                var input = Map.of("type", "input_text", "text", request.text());
                var item = Map.of("type", "message", "role", "user", "content", java.util.List.of(input));
                socket.sendText(json.writeValueAsString(Map.of("type", "conversation.item.create", "item", item)), true).join();
                socket.sendText(json.writeValueAsString(Map.of("type", "response.create", "response", Map.of("output_modalities", java.util.List.of("audio")))), true).join();
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(45);
                long bytes = 0;
                while (System.nanoTime() < deadline) {
                    String raw = events.poll(8, TimeUnit.SECONDS);
                    if (raw == null) break;
                    var event = json.readTree(raw);
                    String type = event.path("type").asText();
                    if ("response.output_audio.delta".equals(type)) {
                        String delta = event.path("delta").asText();
                        bytes += delta.length() * 3L / 4L;
                        if (bytes > 12L * 1024 * 1024) break;
                        output.write((json.writeValueAsString(Map.of("type", "audio", "pcm", delta)) + "\n").getBytes(StandardCharsets.UTF_8));
                        output.flush();
                    } else if ("response.done".equals(type)) {
                        boolean completed = "completed".equals(event.path("response").path("status").asText());
                        output.write(("{\"type\":\"" + (completed && bytes > 0 ? "done" : "error") + "\"}\n").getBytes(StandardCharsets.UTF_8));
                        output.flush();
                        return;
                    } else if ("error".equals(type) || "closed".equals(type)) break;
                }
                output.write("{\"type\":\"error\"}\n".getBytes(StandardCharsets.UTF_8));
                output.flush();
            } catch (Exception ignored) {
                try { output.write("{\"type\":\"error\"}\n".getBytes(StandardCharsets.UTF_8)); output.flush(); }
                catch (Exception ignoredAgain) { /* client disconnected */ }
            } finally {
                if (socket != null) socket.abort();
                active.remove(userId);
            }
        };
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header("X-Accel-Buffering", "no")
                .contentType(MediaType.parseMediaType("application/x-ndjson"))
                .body(body);
    }
}
