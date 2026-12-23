package com.hieu.edurepo.assistant.voice;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.Map;

@RestController
public class VoiceStatusController {
    private static final long MAX_HTTP_AUDIO_BYTES = 4L * 1024 * 1024;
    private final VoiceProperties properties;
    private final VoskModelManager models;
    private final WhisperLocalService whisper;
    private final VoiceWebSocketHandler handler;
    private final VoiceTelemetry telemetry;
    private final VoiceTranscriptPostProcessor postProcessor;
    private final OpenAiSttService openAiStt;
    private final java.util.concurrent.ConcurrentHashMap<Long, Long> fallbackReportAt = new java.util.concurrent.ConcurrentHashMap<>();

    public VoiceStatusController(VoiceProperties properties, VoskModelManager models,
            WhisperLocalService whisper, VoiceWebSocketHandler handler, VoiceTelemetry telemetry) {
        this(properties, models, whisper, handler, telemetry, new VoiceTranscriptPostProcessor(), null);
    }

    public VoiceStatusController(VoiceProperties properties, VoskModelManager models,
            WhisperLocalService whisper, VoiceWebSocketHandler handler, VoiceTelemetry telemetry,
            VoiceTranscriptPostProcessor postProcessor) {
        this(properties, models, whisper, handler, telemetry, postProcessor, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public VoiceStatusController(VoiceProperties properties, VoskModelManager models,
            WhisperLocalService whisper, VoiceWebSocketHandler handler, VoiceTelemetry telemetry,
            VoiceTranscriptPostProcessor postProcessor,
            @org.springframework.beans.factory.annotation.Autowired(required = false) OpenAiSttService openAiStt) {
        this.properties = properties;
        this.models = models;
        this.whisper = whisper;
        this.handler = handler;
        this.telemetry = telemetry;
        this.postProcessor = postProcessor != null ? postProcessor : new VoiceTranscriptPostProcessor();
        this.openAiStt = openAiStt;
    }

    @GetMapping("/api/assistant/voice/status")
    public ResponseEntity<Map<String, Object>> status() {
        boolean enabled = properties.isEnabled();
        boolean whisperReady = enabled && whisper.available();
        String whisperStatus = whisper.status();
        boolean voskReady = enabled && models.available();
        String voskStatus = models.status();
        String preferred = properties.getPreferredProvider();
        String sttProvider;
        if (!enabled) {
            sttProvider = "DISABLED";
        } else if ("WHISPER_LOCAL".equalsIgnoreCase(preferred) && whisperReady) {
            sttProvider = "WHISPER_LOCAL";
        } else if (voskReady) {
            sttProvider = "VOSK_LOCAL";
        } else if (whisperReady) {
            sttProvider = "WHISPER_LOCAL";
        } else if (properties.isBrowserFallbackEnabled()) {
            sttProvider = "BROWSER_NATIVE";
        } else {
            sttProvider = "DISABLED";
        }
        java.util.List<String> missingConfig = new java.util.ArrayList<>();
        if (!enabled) {
            missingConfig.add("VOICE_DISABLED");
        } else {
            if ("WHISPER_LOCAL".equalsIgnoreCase(preferred) && !whisperReady) {
                missingConfig.add("WHISPER_" + whisperStatus);
            } else if ("VOSK_LOCAL".equalsIgnoreCase(preferred) && !voskReady) {
                missingConfig.add("VOSK_" + voskStatus);
            }
        }
        Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("enabled", enabled);
        body.put("backendVersion", "3.0");
        body.put("provider", sttProvider);
        body.put("whisperStatus", whisperStatus);
        body.put("whisperReady", whisperReady);
        body.put("whisperWarm", whisperReady && whisper.isServerWarm());
        body.put("voskStatus", voskStatus);
        body.put("voskReady", voskReady);
        body.put("serverVadEnabled", true);
        body.put("httpTranscribeAvailable", enabled && whisperReady);
        body.put("browserFallbackEnabled", properties.isBrowserFallbackEnabled());
        body.put("language", properties.getLanguage());
        body.put("sampleRate", properties.getSampleRate());
        boolean skydiveCloudSttReady = enabled && openAiStt != null && openAiStt.available();
        body.put("skydiveCloudSttReady", skydiveCloudSttReady);
        body.put("skydiveSilenceTimeoutMs", properties.getSkydiveSilenceTimeoutMs());
        body.put("maxRecordingSeconds", properties.getMaxRecordingSeconds());
        body.put("silenceTimeoutMs", properties.getSilenceTimeoutMs());
        body.put("activeSessions", handler.activeCount());
        body.put("stt", Map.of(
                "available", !"DISABLED".equals(sttProvider),
                "provider", sttProvider,
                "whisperReady", whisperReady,
                "whisperStatus", whisperStatus,
                "voskReady", voskReady,
                "voskStatus", voskStatus,
                "browserFallbackEnabled", properties.isBrowserFallbackEnabled(),
                "language", properties.getLanguage(),
                "sampleRate", properties.getSampleRate()));
        body.put("tts", Map.of(
                "available", enabled,
                "provider", enabled ? "BROWSER_SPEECH_SYNTHESIS" : "DISABLED",
                "language", properties.getLanguage()));
        body.put("missingConfig", missingConfig);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }

    @PostMapping("/api/assistant/voice/fallback")
    public ResponseEntity<Void> fallback(@org.springframework.security.core.annotation.AuthenticationPrincipal
            com.hieu.edurepo.security.CustomUserPrincipal principal) {
        if (principal == null || !properties.isEnabled() || !properties.isBrowserFallbackEnabled())
            return ResponseEntity.notFound().build();
        long now = System.currentTimeMillis();
        fallbackReportAt.compute(principal.getId(), (id, previous) -> {
            if (previous == null || now - previous > 1_000) telemetry.fallback();
            return now;
        });
        return ResponseEntity.noContent().build();
    }

    /**
     * Stateless Vietnamese + CS/IT transcript post-processing endpoint for browser STT clients.
     * Never persists or logs transcripts.
     */
    @PostMapping("/api/assistant/voice/normalize")
    public ResponseEntity<Map<String, Object>> normalizeTranscript(
            @org.springframework.security.core.annotation.AuthenticationPrincipal
            com.hieu.edurepo.security.CustomUserPrincipal principal,
            @RequestBody(required = false) Map<String, Object> body) {
        if (principal == null) return ResponseEntity.status(401).build();
        if (!properties.isEnabled()) return ResponseEntity.status(503).build();
        String raw = body != null && body.get("text") instanceof String s ? s : "";
        if (raw.length() > 2000) raw = raw.substring(0, 2000);
        String normalized = postProcessor.normalize(raw);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(Map.of("text", normalized, "changed", !raw.trim().equals(normalized)));
    }

    /**
     * HTTP fallback transcription endpoint (PCM16 mono raw bytes or WAV) when WebSocket is blocked.
     * Strictly authenticated, size-bounded (4 MB max), zero audio/transcript persistence.
     */
    @PostMapping("/api/assistant/voice/transcribe")
    public ResponseEntity<Map<String, Object>> transcribeHttpFallback(
            @org.springframework.security.core.annotation.AuthenticationPrincipal
            com.hieu.edurepo.security.CustomUserPrincipal principal,
            @RequestParam("audio") MultipartFile audio,
            @RequestParam(value = "language", required = false) String language) {
        if (principal == null) return ResponseEntity.status(401).build();
        if (!properties.isEnabled() || !whisper.available()) {
            return ResponseEntity.status(503).body(Map.of("error", "VOICE_STT_UNAVAILABLE"));
        }
        if (audio == null || audio.isEmpty() || audio.getSize() > MAX_HTTP_AUDIO_BYTES) {
            return ResponseEntity.badRequest().body(Map.of("error", "INVALID_AUDIO_SIZE"));
        }
        long started = System.nanoTime();
        telemetry.start("WHISPER_LOCAL");
        try {
            byte[] bytes = audio.getBytes();
            byte[] pcm16 = stripWavHeaderIfPresent(bytes);
            String lang = (language == null || language.isBlank()) ? properties.getLanguage() : language;
            String text = whisper.transcribePcm16(pcm16, properties.getSampleRate(), lang);
            long elapsedMs = Math.max(1L, (System.nanoTime() - started) / 1_000_000L);
            telemetry.complete(elapsedMs, pcm16.length / (properties.getSampleRate() * 2.0));
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                    .body(Map.of("text", text, "provider", "WHISPER_LOCAL", "latencyMs", elapsedMs));
        } catch (Exception ex) {
            telemetry.fail("HTTP_TRANSCRIBE_FAILED");
            return ResponseEntity.status(500).body(Map.of("error", "RECOGNITION_FAILED"));
        }
    }

    static byte[] stripWavHeaderIfPresent(byte[] data) {
        if (data != null && data.length > 44
                && data[0] == 'R' && data[1] == 'I' && data[2] == 'F' && data[3] == 'F'
                && data[8] == 'W' && data[9] == 'A' && data[10] == 'V' && data[11] == 'E') {
            return java.util.Arrays.copyOfRange(data, 44, data.length);
        }
        return data == null ? new byte[0] : data;
    }
}
