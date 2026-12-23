package com.hieu.edurepo.assistant.voice;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "edurepo.voice")
public class VoiceProperties {
    private boolean enabled = true;
    private String preferredProvider = "WHISPER_LOCAL";
    private boolean browserFallbackEnabled = true;
    @NotBlank private String language = "vi-VN";
    @NotBlank private String modelPath = "models/vosk/vi/vosk-model-small-vn-0.4";
    @NotBlank private String whisperBinaryPath = "tools/whisper-cpp/Release/whisper-server.exe";
    @NotBlank private String whisperCliPath = "tools/whisper-cpp/Release/whisper-cli.exe";
    @NotBlank private String whisperModelPath = "models/whisper/ggml-large-v3-turbo-q5_0.bin";
    @Min(1024) @Max(65535) private int whisperPort = 18181;
    @Min(1) @Max(32) private int whisperThreads = 6;
    @Min(1) @Max(8) private int whisperBeamSize = 1;
    @Min(0) @Max(1500) private int whisperShortAudioContext = 768;
    @Min(8000) @Max(48000) private int sampleRate = 16000;
    @Min(1) @Max(16) private int maxConcurrentSessions = 3;
    @Min(10) @Max(600) private int maxRecordingSeconds = 120;
    @Min(1024) @Max(65536) private int maxFrameBytes = 16384;
    @Min(4) @Max(512) private int maxQueuedFrames = 256;
    @Min(16000) @Max(1048576) private int maxBytesPerSecond = 65536;
    @Min(500) @Max(10000) private int silenceTimeoutMs = 2000;
    private boolean skydiveCloudSttEnabled = true;
    @NotBlank private String skydiveSttModel = "gpt-4o-mini-transcribe";
    private String skydiveSttBaseUrl = "";
    private String skydiveSttApiKey = "";
    @Min(400) @Max(5000) private int skydiveSilenceTimeoutMs = 1400;

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public String getPreferredProvider() { return preferredProvider; }
    public void setPreferredProvider(String value) { preferredProvider = value; }
    public boolean isBrowserFallbackEnabled() { return browserFallbackEnabled; }
    public void setBrowserFallbackEnabled(boolean value) { browserFallbackEnabled = value; }
    public String getLanguage() { return language; }
    public void setLanguage(String value) { language = value; }
    public String getModelPath() { return modelPath; }
    public void setModelPath(String value) { modelPath = value; }
    public String getWhisperBinaryPath() { return whisperBinaryPath; }
    public void setWhisperBinaryPath(String value) { whisperBinaryPath = value; }
    public String getWhisperCliPath() { return whisperCliPath; }
    public void setWhisperCliPath(String value) { whisperCliPath = value; }
    public String getWhisperModelPath() { return whisperModelPath; }
    public void setWhisperModelPath(String value) { whisperModelPath = value; }
    public int getWhisperPort() { return whisperPort; }
    public void setWhisperPort(int value) { whisperPort = value; }
    public int getWhisperThreads() { return whisperThreads; }
    public void setWhisperThreads(int value) { whisperThreads = value; }
    public int getWhisperBeamSize() { return whisperBeamSize; }
    public void setWhisperBeamSize(int value) { whisperBeamSize = value; }
    public int getWhisperShortAudioContext() { return whisperShortAudioContext; }
    public void setWhisperShortAudioContext(int value) { whisperShortAudioContext = value; }
    public int getSampleRate() { return sampleRate; }
    public void setSampleRate(int value) { sampleRate = value; }
    public int getMaxConcurrentSessions() { return maxConcurrentSessions; }
    public void setMaxConcurrentSessions(int value) { maxConcurrentSessions = value; }
    public int getMaxRecordingSeconds() { return maxRecordingSeconds; }
    public void setMaxRecordingSeconds(int value) { maxRecordingSeconds = value; }
    public int getMaxFrameBytes() { return maxFrameBytes; }
    public void setMaxFrameBytes(int value) { maxFrameBytes = value; }
    public int getMaxQueuedFrames() { return maxQueuedFrames; }
    public void setMaxQueuedFrames(int value) { maxQueuedFrames = value; }
    public int getMaxBytesPerSecond() { return maxBytesPerSecond; }
    public void setMaxBytesPerSecond(int value) { maxBytesPerSecond = value; }
    public int getSilenceTimeoutMs() { return silenceTimeoutMs; }
    public void setSilenceTimeoutMs(int value) { silenceTimeoutMs = value; }
    public boolean isSkydiveCloudSttEnabled() { return skydiveCloudSttEnabled; }
    public void setSkydiveCloudSttEnabled(boolean value) { skydiveCloudSttEnabled = value; }
    public String getSkydiveSttModel() { return skydiveSttModel; }
    public void setSkydiveSttModel(String value) { skydiveSttModel = value; }
    public String getSkydiveSttBaseUrl() { return skydiveSttBaseUrl; }
    public void setSkydiveSttBaseUrl(String value) { skydiveSttBaseUrl = value; }
    public String getSkydiveSttApiKey() { return skydiveSttApiKey; }
    public void setSkydiveSttApiKey(String value) { skydiveSttApiKey = value; }
    public int getSkydiveSilenceTimeoutMs() { return skydiveSilenceTimeoutMs; }
    public void setSkydiveSilenceTimeoutMs(int value) { skydiveSilenceTimeoutMs = value; }
}
