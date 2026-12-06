package com.hieu.edurepo.assistant.voice;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Assumptions;
import org.vosk.Recognizer;

import static org.assertj.core.api.Assertions.assertThat;

class VoskModelManagerTest {
    @Test
    void missingModelDoesNotCrashApplication() {
        VoiceProperties properties = new VoiceProperties();
        properties.setModelPath("models/vosk/nonexistent-model");
        VoskModelManager manager = new VoskModelManager(properties);
        assertThat(manager.available()).isFalse();
        assertThat(manager.status()).isEqualTo("MODEL_MISSING");
        manager.close();
    }

    @Test
    void installedVietnameseModelLoadsAndProcessesPcmOffline() throws Exception {
        VoiceProperties properties = new VoiceProperties();
        VoskModelManager manager = new VoskModelManager(properties);
        Assumptions.assumeTrue(manager.modelFilesPresent(), "Optional local model is not installed");
        try {
            assertThat(manager.available()).isTrue();
            assertThat(manager.status()).isEqualTo("READY");
            try (Recognizer recognizer = manager.newRecognizer()) {
                byte[] silence = new byte[3200];
                recognizer.acceptWaveForm(silence, silence.length);
                assertThat(recognizer.getFinalResult()).contains("text");
            }
        } finally { manager.close(); }
    }
}
