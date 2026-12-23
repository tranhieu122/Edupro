package com.hieu.edurepo.assistant.voice;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;

/**
 * Fast cloud Speech-to-Text dedicated exclusively to EduRepo Skydive voice commands.
 * Defaults to OpenAI gpt-4o-mini-transcribe via /v1/audio/transcriptions (also compatible with
 * OpenAI-style endpoints such as Groq via SKYDIVE_STT_BASE_URL). Never persists or logs audio/transcripts.
 */
@Service
public class OpenAiSttService {
    private static final String DEFAULT_BASE_URL = "https://api.openai.com/v1";
    // Keep the STT hint as a short brand-noun glossary (zero imperative commands) so gpt-4o-mini-transcribe
    // spells YouTube/EduRepo/Skydive accurately without echoing full command sentences on silence.
    private static final String SKYDIVE_VIETNAMESE_PROMPT = "EduRepo, Skydive, YouTube, Google, Coursera, GitHub.";
    private static final double MIN_SPEECH_RMS = 0.012;
    private static final int MIN_SPEECH_BYTES = 3200; // 100ms at 16kHz mono PCM16

    record Reply(int status, String body) {}

    interface Transport {
        Reply postMultipart(URI endpoint, String apiKey, String contentType, byte[] body) throws IOException, InterruptedException;
    }

    private final VoiceProperties voiceProperties;
    private final AssistantProperties assistantProperties;
    private final ObjectMapper json;
    private final VoiceTranscriptPostProcessor postProcessor;
    private final Transport transport;
    private volatile int consecutiveFailures;
    private volatile long circuitOpenUntilNanos;

    @Autowired
    public OpenAiSttService(VoiceProperties voiceProperties, AssistantProperties assistantProperties,
            ObjectMapper json, VoiceTranscriptPostProcessor postProcessor) {
        this(voiceProperties, assistantProperties, json, postProcessor, defaultTransport());
    }

    OpenAiSttService(VoiceProperties voiceProperties, AssistantProperties assistantProperties,
            ObjectMapper json, VoiceTranscriptPostProcessor postProcessor, Transport transport) {
        this.voiceProperties = voiceProperties;
        this.assistantProperties = assistantProperties;
        this.json = json;
        this.postProcessor = postProcessor != null ? postProcessor : new VoiceTranscriptPostProcessor();
        this.transport = transport != null ? transport : defaultTransport();
    }

    private static Transport defaultTransport() {
        HttpClient http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(4))
                .build();
        return (endpoint, apiKey, contentType, body) -> {
            HttpRequest req = HttpRequest.newBuilder(endpoint)
                    .timeout(Duration.ofSeconds(15))
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Content-Type", contentType)
                    .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                    .build();
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            return new Reply(resp.statusCode(), resp.body());
        };
    }

    public boolean available() {
        return voiceProperties.isEnabled()
                && voiceProperties.isSkydiveCloudSttEnabled()
                && !resolveApiKey().isBlank()
                && !isCircuitOpen();
    }

    public boolean configured() {
        return voiceProperties.isEnabled()
                && voiceProperties.isSkydiveCloudSttEnabled()
                && !resolveApiKey().isBlank();
    }

    public String model() {
        String configured = voiceProperties.getSkydiveSttModel();
        return (configured == null || configured.isBlank()) ? "gpt-4o-mini-transcribe" : configured.trim();
    }

    public boolean isCircuitOpen() {
        return circuitOpenUntilNanos > 0L && System.nanoTime() < circuitOpenUntilNanos;
    }

    private void recordSuccess() {
        consecutiveFailures = 0;
        circuitOpenUntilNanos = 0L;
    }

    private void recordFailure() {
        if (++consecutiveFailures >= 3) {
            circuitOpenUntilNanos = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        }
    }

    String resolveApiKey() {
        String dedicated = voiceProperties.getSkydiveSttApiKey();
        if (dedicated != null && !dedicated.isBlank()) return dedicated.trim();
        String shared = assistantProperties != null ? assistantProperties.getOpenAiApiKey() : "";
        return shared == null ? "" : shared.trim();
    }

    URI resolveEndpoint() {
        String base = voiceProperties.getSkydiveSttBaseUrl();
        if (base == null || base.isBlank()) {
            base = assistantProperties != null ? assistantProperties.getOpenAiBaseUrl() : DEFAULT_BASE_URL;
        }
        if (base == null || base.isBlank()) base = DEFAULT_BASE_URL;
        return URI.create(base.trim().replaceAll("/+$", "") + "/audio/transcriptions");
    }

    public WhisperLocalService.Transcription transcribeDetailed(byte[] pcm16Mono, int sampleRate, String languageTag)
            throws IOException {
        if (!available()) {
            throw new IllegalStateException("OPENAI_STT_UNAVAILABLE");
        }
        if (pcm16Mono == null || pcm16Mono.length < MIN_SPEECH_BYTES) {
            return new WhisperLocalService.Transcription("", false);
        }
        byte[] trimmed = WhisperLocalService.trimSilence(pcm16Mono, sampleRate);
        if (trimmed.length < MIN_SPEECH_BYTES || VoiceAudioProcessor.computeRms(trimmed) < MIN_SPEECH_RMS) {
            return new WhisperLocalService.Transcription("", false);
        }
        // Preserve full audio on clips <= 15s so soft opening syllables ("Mở YouTube...") are never clipped.
        byte[] speechPcm = pcm16Mono.length <= sampleRate * 2 * 15 ? pcm16Mono : trimmed;
        byte[] normalizedPcm = VoiceAudioProcessor.normalizePcm16Gain(speechPcm);
        byte[] wav = WhisperLocalService.wrapPcm16AsWav(normalizedPcm, sampleRate);
        String lang = WhisperLocalService.normalizeLang(languageTag);

        String boundary = "----EduRepoSkydiveStt" + UUID.randomUUID().toString().replace("-", "");
        ByteArrayOutputStream body = new ByteArrayOutputStream(wav.length + 1024);
        writeField(body, boundary, "model", model());
        if (!"auto".equals(lang)) {
            writeField(body, boundary, "language", lang);
        }
        writeField(body, boundary, "prompt", SKYDIVE_VIETNAMESE_PROMPT);
        writeField(body, boundary, "response_format", "json");
        writeFile(body, boundary, "file", "skydive-audio.wav", "audio/wav", wav);
        body.write(("--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));

        try {
            Reply reply = transport.postMultipart(
                    resolveEndpoint(),
                    resolveApiKey(),
                    "multipart/form-data; boundary=" + boundary,
                    body.toByteArray());
            if (reply.status() != 200) {
                throw new IOException("OpenAI STT returned HTTP " + reply.status());
            }
            JsonNode root = json.readTree(reply.body());
            String rawText = WhisperLocalService.cleanWhisperTranscript(root.path("text").asString(""));
            String cleaned = stripPromptHallucination(rawText);
            String normalized = cleaned.isBlank() ? "" : postProcessor.normalize(cleaned);
            recordSuccess();
            return new WhisperLocalService.Transcription(normalized, !normalized.isBlank());
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new IOException("OpenAI STT interrupted", ie);
        } catch (IOException ioe) {
            recordFailure();
            throw ioe;
        } catch (Exception ex) {
            recordFailure();
            throw new IOException("OpenAI STT failed", ex);
        }
    }

    static String stripPromptHallucination(String text) {
        if (text == null || text.isBlank()) return "";
        String trimmed = text.trim();
        if (trimmed.matches("(?iu)^(?:(?:edurepo|skydive|youtube|google|coursera|github)(?:[, .]+|$)){1,6}[.!?]*$")
                && trimmed.matches("(?iu).*\\b(?:edurepo|skydive)\\b.*")) {
            return "";
        }
        if (WhisperLocalService.looksLikePromptEcho(trimmed)) {
            return "";
        }
        return trimmed;
    }

    private static void writeField(ByteArrayOutputStream out, String boundary, String name, String value) throws IOException {
        String part = "--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"" + name + "\"\r\n\r\n"
                + value + "\r\n";
        out.write(part.getBytes(StandardCharsets.UTF_8));
    }

    private static void writeFile(ByteArrayOutputStream out, String boundary, String name, String filename,
            String contentType, byte[] data) throws IOException {
        String header = "--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"" + name + "\"; filename=\"" + filename + "\"\r\n"
                + "Content-Type: " + contentType + "\r\n\r\n";
        out.write(header.getBytes(StandardCharsets.UTF_8));
        out.write(data);
        out.write("\r\n".getBytes(StandardCharsets.UTF_8));
    }
}
