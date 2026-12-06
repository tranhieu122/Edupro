package com.hieu.edurepo.assistant.voice;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.lang.management.ManagementFactory;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
public class VoiceAdminController {
    private final VoiceTelemetry telemetry;
    private final VoskModelManager models;
    private final WhisperLocalService whisper;
    private final VoiceWebSocketHandler handler;

    public VoiceAdminController(VoiceTelemetry telemetry, VoskModelManager models,
            WhisperLocalService whisper, VoiceWebSocketHandler handler) {
        this.telemetry = telemetry;
        this.models = models;
        this.whisper = whisper;
        this.handler = handler;
    }

    @GetMapping("/api/admin/voice/status")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Map<String, Object>> status() {
        Map<String, Object> result = new LinkedHashMap<>(telemetry.snapshot());
        result.put("modelStatus", whisper.available() ? "READY" : models.status());
        result.put("whisperStatus", whisper.status());
        result.put("voskStatus", models.status());
        result.put("modelLoadMillis", whisper.available() && whisper.loadMillis() > 0 ? whisper.loadMillis() : models.loadMillis());
        result.put("activeSessions", handler.activeCount());
        result.put("heapUsedBytes", ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed());
        java.lang.management.OperatingSystemMXBean os = ManagementFactory.getOperatingSystemMXBean();
        if (os instanceof com.sun.management.OperatingSystemMXBean extended) {
            result.put("processCpuPercent", Math.max(0, Math.round(extended.getProcessCpuLoad() * 100)));
        }
        result.put("voiceApiCostUsd", 0);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
    }
}
