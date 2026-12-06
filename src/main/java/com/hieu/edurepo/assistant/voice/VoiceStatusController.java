package com.hieu.edurepo.assistant.voice;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
public class VoiceStatusController {
    private final VoiceProperties properties;
    private final VoskModelManager models;
    private final WhisperLocalService whisper;
    private final VoiceWebSocketHandler handler;
    private final VoiceTelemetry telemetry;
    private final java.util.concurrent.ConcurrentHashMap<Long, Long> fallbackReportAt = new java.util.concurrent.ConcurrentHashMap<>();

    public VoiceStatusController(VoiceProperties properties, VoskModelManager models,
            WhisperLocalService whisper, VoiceWebSocketHandler handler, VoiceTelemetry telemetry) {
        this.properties = properties;
        this.models = models;
        this.whisper = whisper;
        this.handler = handler;
        this.telemetry = telemetry;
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
        body.put("provider", sttProvider);
        body.put("whisperStatus", whisperStatus);
        body.put("whisperReady", whisperReady);
        body.put("voskStatus", voskStatus);
        body.put("voskReady", voskReady);
        body.put("browserFallbackEnabled", properties.isBrowserFallbackEnabled());
        body.put("language", properties.getLanguage());
        body.put("sampleRate", properties.getSampleRate());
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
}
