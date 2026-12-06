package com.hieu.edurepo.assistant.voice;

import com.hieu.edurepo.repository.UserRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class VoiceStatusAndWebSocketTest {

    @Test
    void voiceStatusReportsWhisperLocalWhenReadyWithoutSecrets() {
        VoiceProperties props = new VoiceProperties();
        props.setEnabled(true);
        props.setPreferredProvider("WHISPER_LOCAL");
        props.setBrowserFallbackEnabled(true);
        props.setLanguage("vi-VN");

        VoskModelManager models = mock(VoskModelManager.class);
        when(models.available()).thenReturn(true);
        when(models.status()).thenReturn("READY");

        WhisperLocalService whisper = mock(WhisperLocalService.class);
        when(whisper.available()).thenReturn(true);
        when(whisper.status()).thenReturn("READY");

        VoiceWebSocketHandler handler = mock(VoiceWebSocketHandler.class);
        when(handler.activeCount()).thenReturn(1);

        VoiceTelemetry telemetry = new VoiceTelemetry(new SimpleMeterRegistry(), Clock.systemUTC(), "Asia/Ho_Chi_Minh");
        VoiceStatusController controller = new VoiceStatusController(props, models, whisper, handler, telemetry);

        ResponseEntity<Map<String, Object>> response = controller.status();
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        Map<String, Object> body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body).containsEntry("enabled", true);
        assertThat(body).containsEntry("provider", "WHISPER_LOCAL");
        assertThat(body).containsEntry("whisperStatus", "READY");
        assertThat(body).containsKey("stt");
        assertThat(body).containsKey("tts");
        assertThat((List<?>) body.get("missingConfig")).isEmpty();
        assertThat(body.toString()).doesNotContain("apiKey", "secret", "password", "C:\\");
    }

    @Test
    void voiceStatusFallsBackToBrowserNativeWhenModelsMissing() {
        VoiceProperties props = new VoiceProperties();
        props.setEnabled(true);
        props.setPreferredProvider("WHISPER_LOCAL");
        props.setBrowserFallbackEnabled(true);

        VoskModelManager models = mock(VoskModelManager.class);
        when(models.available()).thenReturn(false);
        when(models.status()).thenReturn("MODEL_MISSING");

        WhisperLocalService whisper = mock(WhisperLocalService.class);
        when(whisper.available()).thenReturn(false);
        when(whisper.status()).thenReturn("MODEL_MISSING");

        VoiceWebSocketHandler handler = mock(VoiceWebSocketHandler.class);
        VoiceTelemetry telemetry = new VoiceTelemetry(new SimpleMeterRegistry(), Clock.systemUTC(), "Asia/Ho_Chi_Minh");
        VoiceStatusController controller = new VoiceStatusController(props, models, whisper, handler, telemetry);

        Map<String, Object> body = controller.status().getBody();
        assertThat(body).isNotNull();
        assertThat(body).containsEntry("provider", "BROWSER_NATIVE");
        assertThat(body.get("missingConfig").toString()).contains("WHISPER_MODEL_MISSING");
    }

    @Test
    void whisperLocalServiceDetectsDownloadedBinaryAndTurboModelAndWrapsWav() {
        VoiceProperties props = new VoiceProperties();
        WhisperLocalService service = new WhisperLocalService(props, new ObjectMapper());
        assertThat(service.available()).isTrue();
        assertThat(service.status()).isEqualTo("READY");

        byte[] wav = WhisperLocalService.wrapPcm16AsWav(new byte[3200], 16000);
        assertThat(wav.length).isEqualTo(44 + 3200);
        assertThat(new String(wav, 0, 4)).isEqualTo("RIFF");
        assertThat(new String(wav, 8, 4)).isEqualTo("WAVE");
        assertThat(WhisperLocalService.cleanWhisperTranscript("  Xin chào [BLANK_AUDIO] Java  "))
                .isEqualTo("Xin chào Java");
    }

    @Test
    void voskModelManagerLoadsLocalVietnameseModelSuccessfully() {
        VoiceProperties props = new VoiceProperties();
        VoskModelManager manager = new VoskModelManager(props);
        try {
            assertThat(manager.modelFilesPresent()).isTrue();
            assertThat(manager.available()).isTrue();
            assertThat(manager.status()).isEqualTo("READY");
        } finally {
            manager.close();
        }
    }

    @Test
    void websocketReplacesStaleIdleSessionForSameUserOnReconnect() throws Exception {
        VoiceProperties props = new VoiceProperties();
        VoskModelManager models = mock(VoskModelManager.class);
        WhisperLocalService whisper = mock(WhisperLocalService.class);
        UserRepository users = mock(UserRepository.class);
        SimpleMeterRegistry metrics = new SimpleMeterRegistry();
        VoiceTelemetry telemetry = new VoiceTelemetry(metrics, Clock.systemUTC(), "Asia/Ho_Chi_Minh");
        VoiceWebSocketHandler handler = new VoiceWebSocketHandler(props, models, whisper, new ObjectMapper(), users, metrics, telemetry);

        WebSocketSession oldSocket = mockSocket("ws-1", 99L);
        WebSocketSession newSocket = mockSocket("ws-2", 99L);
        List<String> newMessages = new ArrayList<>();
        doAnswer(inv -> {
            newMessages.add(((TextMessage) inv.getArgument(0)).getPayload());
            return null;
        }).when(newSocket).sendMessage(any(TextMessage.class));

        handler.afterConnectionEstablished(oldSocket);
        handler.afterConnectionEstablished(newSocket);

        verify(oldSocket).close(CloseStatus.NORMAL);
        assertThat(newMessages).anyMatch(msg -> msg.contains("SESSION_READY"));
    }

    private static WebSocketSession mockSocket(String id, Long userId) {
        WebSocketSession socket = mock(WebSocketSession.class);
        Map<String, Object> attrs = new HashMap<>();
        attrs.put("voiceUserId", userId);
        attrs.put("voiceHttpSession", mock(HttpSession.class));
        when(socket.getId()).thenReturn(id);
        when(socket.getAttributes()).thenReturn(attrs);
        when(socket.isOpen()).thenReturn(true);
        return socket;
    }
}
