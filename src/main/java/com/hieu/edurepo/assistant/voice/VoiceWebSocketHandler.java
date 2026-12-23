package com.hieu.edurepo.assistant.voice;

import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.repository.UserRepository;
import com.hieu.edurepo.security.CustomUserPrincipal;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import jakarta.servlet.http.HttpSession;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.AbstractWebSocketHandler;
import org.vosk.Recognizer;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Binary PCM16 mono stream; no audio or transcript is persisted or logged. */
@Component
public class VoiceWebSocketHandler extends AbstractWebSocketHandler {
    private static final byte[] STOP = new byte[0];
    private static final byte[] CANCEL = new byte[1];
    private final VoiceProperties properties;
    private final VoskModelManager models;
    private final WhisperLocalService whisper;
    private final ObjectMapper json;
    private final UserRepository users;
    private final MeterRegistry metrics;
    private final VoiceTelemetry telemetry;
    private final VoiceTranscriptPostProcessor postProcessor;
    private final OpenAiSttService openAiStt;
    private final Semaphore slots;
    private final ExecutorService workers;
    private final ConcurrentHashMap<Long, VoiceSession> sessionsByUser = new ConcurrentHashMap<>();
    private final AtomicInteger active = new AtomicInteger();

    public VoiceWebSocketHandler(VoiceProperties properties, VoskModelManager models,
            WhisperLocalService whisper, ObjectMapper json, UserRepository users,
            MeterRegistry metrics, VoiceTelemetry telemetry) {
        this(properties, models, whisper, json, users, metrics, telemetry, new VoiceTranscriptPostProcessor(), null);
    }

    public VoiceWebSocketHandler(VoiceProperties properties, VoskModelManager models,
            WhisperLocalService whisper, ObjectMapper json, UserRepository users,
            MeterRegistry metrics, VoiceTelemetry telemetry,
            VoiceTranscriptPostProcessor postProcessor) {
        this(properties, models, whisper, json, users, metrics, telemetry, postProcessor, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public VoiceWebSocketHandler(VoiceProperties properties, VoskModelManager models,
            WhisperLocalService whisper, ObjectMapper json, UserRepository users,
            MeterRegistry metrics, VoiceTelemetry telemetry,
            VoiceTranscriptPostProcessor postProcessor,
            @org.springframework.beans.factory.annotation.Autowired(required = false) OpenAiSttService openAiStt) {
        this.properties = properties;
        this.models = models;
        this.whisper = whisper;
        this.json = json;
        this.users = users;
        this.metrics = metrics;
        this.telemetry = telemetry;
        this.postProcessor = postProcessor != null ? postProcessor : new VoiceTranscriptPostProcessor();
        this.openAiStt = openAiStt;
        this.slots = new Semaphore(properties.getMaxConcurrentSessions());
        this.workers = Executors.newFixedThreadPool(properties.getMaxConcurrentSessions(), task -> {
            Thread thread = new Thread(task, "edurepo-voice-recognition");
            thread.setDaemon(true);
            return thread;
        });
        metrics.gauge("edurepo.voice.active.sessions", active);
    }

    public int activeCount() { return active.get(); }

    @Override
    public void afterConnectionEstablished(WebSocketSession socket) throws Exception {
        Object id = socket.getAttributes().get("voiceUserId");
        Object http = socket.getAttributes().get("voiceHttpSession");
        if (!(id instanceof Long userId) || !(http instanceof HttpSession httpSession)
                || !properties.isEnabled()) {
            socket.close(CloseStatus.POLICY_VIOLATION);
            return;
        }
        VoiceSession context = new VoiceSession(socket, httpSession, userId);
        VoiceSession existing = sessionsByUser.putIfAbsent(userId, context);
        if (existing != null) {
            if (!existing.recording.get() || !existing.socket.isOpen()) {
                sessionsByUser.replace(userId, existing, context);
                try {
                    if (existing.socket.isOpen()) existing.socket.close(CloseStatus.NORMAL);
                } catch (IOException ignored) { }
            } else {
                send(context, "ERROR", null, Map.of("code", "USER_BUSY"));
                socket.close(CloseStatus.POLICY_VIOLATION);
                metrics.counter("edurepo.voice.rejected", "reason", "user_busy").increment();
                telemetry.reject();
                return;
            }
        }
        send(context, "SESSION_READY", null, Map.of("sampleRate", properties.getSampleRate()));
    }

    @Override
    protected void handleTextMessage(WebSocketSession socket, TextMessage message) throws Exception {
        VoiceSession context = context(socket);
        if (context == null || message.getPayloadLength() > 2048) {
            socket.close(CloseStatus.POLICY_VIOLATION);
            return;
        }
        JsonNode command;
        try { command = json.readTree(message.getPayload()); }
        catch (Exception exception) { sendError(context, "INVALID_COMMAND"); return; }
        String type = command.path("type").asString("");
        if ("PING".equals(type)) {
            send(context, "PONG", null, Map.of("ts", System.currentTimeMillis()));
            return;
        }
        String recognitionId = command.path("recognitionId").asString("");
        if (!validId(recognitionId)) { sendError(context, "INVALID_RECOGNITION_ID"); return; }
        switch (type) {
            case "START" -> start(context, recognitionId,
                    command.path("provider").asString(""),
                    command.path("language").asString(properties.getLanguage()));
            case "STOP" -> finish(context, recognitionId, false);
            case "CANCEL" -> finish(context, recognitionId, true);
            default -> sendError(context, "INVALID_COMMAND");
        }
    }

    @Override
    protected void handleBinaryMessage(WebSocketSession socket, BinaryMessage message) throws Exception {
        VoiceSession context = context(socket);
        if (context == null || !context.recording.get()) return;
        int length = message.getPayloadLength();
        if (length < 2 || length > properties.getMaxFrameBytes() || (length & 1) != 0) {
            reject(context, "INVALID_PCM_FRAME");
            return;
        }
        long now = System.nanoTime();
        synchronized (context) {
            if (now - context.rateWindowStart > TimeUnit.SECONDS.toNanos(1)) {
                context.rateWindowStart = now;
                context.rateBytes = 0;
            }
            context.rateBytes += length;
            if (context.rateBytes > properties.getMaxBytesPerSecond()) {
                reject(context, "AUDIO_RATE_LIMIT");
                return;
            }
        }
        ByteBuffer payload = message.getPayload();
        byte[] pcm = new byte[length];
        payload.get(pcm);
        if (!context.frames.offer(pcm)) reject(context, "AUDIO_BACKPRESSURE");
        else context.lastFrameNanos = now;
    }

    private void start(VoiceSession context, String id, String requestedProvider, String language) throws IOException {
        if (!validSession(context)) { reject(context, "SESSION_EXPIRED"); return; }
        if (!context.recording.compareAndSet(false, true)) { sendError(context, "ALREADY_RECORDING"); return; }
        if (!slots.tryAcquire()) {
            context.recording.set(false);
            sendError(context, "VOICE_BUSY");
            metrics.counter("edurepo.voice.rejected", "reason", "capacity").increment();
            telemetry.reject();
            return;
        }
        String chosenProvider = resolveServerProvider(requestedProvider);
        context.recognitionId = id;
        context.provider = chosenProvider;
        context.language = (language == null || language.isBlank()) ? properties.getLanguage() : language;
        context.stopRequested.set(false);
        context.startedNanos = System.nanoTime();
        context.lastFrameNanos = context.startedNanos;
        telemetry.start(chosenProvider);
        active.incrementAndGet();
        try {
            if ("OPENAI_STT".equals(chosenProvider)) {
                workers.execute(() -> recognizeBuffered(context, "OPENAI_STT"));
            } else if ("WHISPER_LOCAL".equals(chosenProvider)) {
                workers.execute(() -> recognizeBuffered(context, "WHISPER_LOCAL"));
            } else {
                workers.execute(() -> recognize(context));
            }
        } catch (RuntimeException exception) {
            release(context);
            sendError(context, "VOICE_BUSY");
        }
    }

    String resolveServerProvider(String requestedProvider) {
        // Cloud OpenAI STT is strictly opt-in for Skydive inline voice requests.
        if ("OPENAI_STT".equalsIgnoreCase(requestedProvider) && openAiStt != null && openAiStt.available()) {
            return "OPENAI_STT";
        }
        if ("VOSK_LOCAL".equalsIgnoreCase(requestedProvider)) {
            return "VOSK_LOCAL";
        }
        if ("WHISPER_LOCAL".equalsIgnoreCase(requestedProvider) && whisper.available()) {
            return "WHISPER_LOCAL";
        }
        if ("WHISPER_LOCAL".equalsIgnoreCase(properties.getPreferredProvider()) && whisper.available()) {
            return "WHISPER_LOCAL";
        }
        return "VOSK_LOCAL";
    }

    private void recognizeBuffered(VoiceSession context, String primaryProvider) {
        String id = context.recognitionId;
        boolean useOpenAi = "OPENAI_STT".equals(primaryProvider);
        int maxAudioBytes = properties.getMaxRecordingSeconds() * properties.getSampleRate() * 2;
        java.io.ByteArrayOutputStream pcmBuffer = new java.io.ByteArrayOutputStream(Math.min(maxAudioBytes, 160_000));
        long silenceMs = useOpenAi ? properties.getSkydiveSilenceTimeoutMs() : properties.getSilenceTimeoutMs();
        VoiceAudioProcessor.AdaptiveVad vad = new VoiceAudioProcessor.AdaptiveVad(silenceMs);
        long processedBytes = 0;
        boolean autoEndpointed = false;
        try {
            if (useOpenAi) {
                if (openAiStt == null || !openAiStt.available()) {
                    if (!whisper.available()) {
                        sendError(context, "WHISPER_UNAVAILABLE");
                        return;
                    }
                    useOpenAi = false;
                    primaryProvider = "WHISPER_LOCAL";
                }
            } else if (!whisper.available()) {
                sendError(context, "WHISPER_UNAVAILABLE");
                return;
            }
            send(context, "RECOGNITION_STARTED", id, Map.of("provider", primaryProvider, "vadEnabled", true));
            boolean shouldTranscribe = false;
            while (context.recording.get()) {
                if (!validSession(context)) {
                    sendError(context, "SESSION_EXPIRED");
                    context.socket.close(CloseStatus.POLICY_VIOLATION);
                    break;
                }
                long age = System.nanoTime() - context.startedNanos;
                if (age > TimeUnit.SECONDS.toNanos(properties.getMaxRecordingSeconds())) {
                    shouldTranscribe = pcmBuffer.size() > 0;
                    break;
                }
                byte[] frame = context.frames.poll(1, TimeUnit.SECONDS);
                if (frame == null) {
                    if (context.stopRequested.get()) {
                        shouldTranscribe = true;
                        break;
                    }
                    if (System.nanoTime() - context.lastFrameNanos > TimeUnit.SECONDS.toNanos(20)) {
                        sendError(context, "AUDIO_IDLE_TIMEOUT");
                        break;
                    }
                    continue;
                }
                if (frame == CANCEL) {
                    send(context, "RECOGNITION_CANCELLED", id, Map.of());
                    break;
                }
                if (frame == STOP) {
                    shouldTranscribe = true;
                    break;
                }
                int remaining = maxAudioBytes - pcmBuffer.size();
                if (remaining > 0) {
                    int toWrite = Math.min(frame.length, remaining);
                    pcmBuffer.write(frame, 0, toWrite);
                    processedBytes += toWrite;
                }
                if (vad.acceptFrame(frame, properties.getSampleRate())) {
                    autoEndpointed = true;
                    shouldTranscribe = true;
                    telemetry.autoEndpoint();
                    break;
                }
                if (context.stopRequested.get() && context.frames.isEmpty()) {
                    shouldTranscribe = true;
                    break;
                }
            }
            if (shouldTranscribe) {
                byte[] rawAudio = pcmBuffer.toByteArray();
                String usedProvider = primaryProvider;
                String text = "";
                boolean reliable = false;
                if (useOpenAi) {
                    try {
                        var transcription = openAiStt.transcribeDetailed(rawAudio, properties.getSampleRate(), context.language);
                        text = transcription.text();
                        reliable = transcription.reliable();
                    } catch (Exception cloudErr) {
                        telemetry.failover();
                        if (whisper.available() && rawAudio.length >= 320) {
                            usedProvider = "WHISPER_LOCAL";
                            try {
                                var transcription = whisper.transcribeDetailed(rawAudio, properties.getSampleRate(), context.language);
                                text = transcription.text();
                                reliable = transcription.reliable();
                            } catch (Exception whisperErr) {
                                if (models.available()) {
                                    usedProvider = "VOSK_LOCAL";
                                    text = transcribeBufferWithVosk(rawAudio);
                                } else {
                                    throw whisperErr;
                                }
                            }
                        } else if (models.available() && rawAudio.length >= 320) {
                            usedProvider = "VOSK_LOCAL";
                            text = transcribeBufferWithVosk(rawAudio);
                        } else {
                            throw cloudErr;
                        }
                    }
                } else {
                    try {
                        var transcription = whisper.transcribeDetailed(rawAudio, properties.getSampleRate(), context.language);
                        text = transcription.text();
                        reliable = transcription.reliable();
                    } catch (Exception whisperErr) {
                        if (models.available() && rawAudio.length >= 320) {
                            telemetry.failover();
                            usedProvider = "VOSK_LOCAL";
                            text = transcribeBufferWithVosk(rawAudio);
                        } else {
                            throw whisperErr;
                        }
                    }
                }
                String normalized = postProcessor.normalize(text);
                send(context, "FINAL_TRANSCRIPT", id, Map.of(
                        "text", normalized,
                        "provider", usedProvider,
                        "requiresReview", !reliable,
                        "autoEndpointed", autoEndpointed));
                send(context, "RECOGNITION_STOPPED", id, Map.of("autoEndpointed", autoEndpointed));
                metrics.counter("edurepo.voice.recognitions", "result", "completed").increment();
                telemetry.complete(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - context.startedNanos),
                        processedBytes / (properties.getSampleRate() * 2.0));
            }
        } catch (Exception error) {
            sendError(context, "RECOGNITION_FAILED");
            metrics.counter("edurepo.voice.recognitions", "result", "failed").increment();
        } finally {
            metrics.counter("edurepo.voice.audio.seconds").increment(
                    processedBytes / (properties.getSampleRate() * 2.0));
            release(context);
        }
    }

    private String transcribeBufferWithVosk(byte[] pcm16) throws IOException {
        StringBuilder out = new StringBuilder();
        try (Recognizer recognizer = models.newRecognizer()) {
            byte[] boosted = VoiceAudioProcessor.normalizePcm16Gain(pcm16);
            int chunk = 4096;
            for (int off = 0; off < boosted.length; off += chunk) {
                int len = Math.min(chunk, boosted.length - off);
                byte[] slice = java.util.Arrays.copyOfRange(boosted, off, off + len);
                if (recognizer.acceptWaveForm(slice, slice.length)) {
                    append(out, text(recognizer.getResult(), "text"));
                }
            }
            append(out, text(recognizer.getFinalResult(), "text"));
        }
        return out.toString().trim();
    }

    private void recognize(VoiceSession context) {
        String id = context.recognitionId;
        StringBuilder transcript = new StringBuilder();
        String lastPartialSent = "";
        VoiceAudioProcessor.AdaptiveVad vad = new VoiceAudioProcessor.AdaptiveVad(properties.getSilenceTimeoutMs());
        long processedBytes = 0;
        long lastPartial = 0;
        try (Recognizer recognizer = models.newRecognizer()) {
            send(context, "RECOGNITION_STARTED", id, Map.of("provider", "VOSK_LOCAL", "vadEnabled", true));
            while (context.recording.get()) {
                if (!validSession(context)) {
                    sendError(context, "SESSION_EXPIRED");
                    context.socket.close(CloseStatus.POLICY_VIOLATION);
                    break;
                }
                long age = System.nanoTime() - context.startedNanos;
                if (age > TimeUnit.SECONDS.toNanos(properties.getMaxRecordingSeconds())) {
                    sendError(context, "RECORDING_TIMEOUT");
                    break;
                }
                byte[] frame = context.frames.poll(1, TimeUnit.SECONDS);
                if (frame == null) {
                    if (context.stopRequested.get()) {
                        append(transcript, text(recognizer.getFinalResult(), "text"));
                        send(context, "FINAL_TRANSCRIPT", id, Map.of("text", postProcessor.normalize(transcript.toString().trim())));
                        send(context, "RECOGNITION_STOPPED", id, Map.of());
                        metrics.counter("edurepo.voice.recognitions", "result", "completed").increment();
                        telemetry.complete(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - context.startedNanos),
                                processedBytes / (properties.getSampleRate() * 2.0));
                        break;
                    }
                    if (System.nanoTime() - context.lastFrameNanos > TimeUnit.SECONDS.toNanos(20)) {
                        sendError(context, "AUDIO_IDLE_TIMEOUT");
                        break;
                    }
                    continue;
                }
                if (frame == CANCEL) {
                    send(context, "RECOGNITION_CANCELLED", id, Map.of());
                    break;
                }
                if (frame == STOP) {
                    append(transcript, text(recognizer.getFinalResult(), "text"));
                    send(context, "FINAL_TRANSCRIPT", id, Map.of("text", postProcessor.normalize(transcript.toString().trim())));
                    send(context, "RECOGNITION_STOPPED", id, Map.of());
                    metrics.counter("edurepo.voice.recognitions", "result", "completed").increment();
                    telemetry.complete(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - context.startedNanos),
                            processedBytes / (properties.getSampleRate() * 2.0));
                    break;
                }
                processedBytes += frame.length;
                if (recognizer.acceptWaveForm(frame, frame.length)) {
                    append(transcript, text(recognizer.getResult(), "text"));
                    String current = transcript.toString().trim();
                    if (!current.isEmpty() && !current.equals(lastPartialSent)) {
                        send(context, "PARTIAL_TRANSCRIPT", id, Map.of("text", current));
                        lastPartialSent = current;
                    }
                } else if (System.nanoTime() - lastPartial > TimeUnit.MILLISECONDS.toNanos(120)) {
                    String partial = text(recognizer.getPartialResult(), "partial");
                    String joined = (transcript + " " + partial).trim();
                    if (!joined.isEmpty() && !joined.equals(lastPartialSent)) {
                        send(context, "PARTIAL_TRANSCRIPT", id, Map.of("text", joined));
                        lastPartialSent = joined;
                    }
                    lastPartial = System.nanoTime();
                }
                boolean vadEnd = vad.acceptFrame(frame, properties.getSampleRate());
                if (vadEnd) {
                    telemetry.autoEndpoint();
                }
                if (vadEnd || (context.stopRequested.get() && context.frames.isEmpty())) {
                    append(transcript, text(recognizer.getFinalResult(), "text"));
                    send(context, "FINAL_TRANSCRIPT", id, Map.of(
                            "text", postProcessor.normalize(transcript.toString().trim()),
                            "autoEndpointed", vadEnd));
                    send(context, "RECOGNITION_STOPPED", id, Map.of("autoEndpointed", vadEnd));
                    metrics.counter("edurepo.voice.recognitions", "result", "completed").increment();
                    telemetry.complete(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - context.startedNanos),
                            processedBytes / (properties.getSampleRate() * 2.0));
                    break;
                }
            }
        } catch (LinkageError error) {
            sendError(context, "NATIVE_UNAVAILABLE");
            metrics.counter("edurepo.voice.recognitions", "result", "native_error").increment();
        } catch (Exception error) {
            sendError(context, "RECOGNITION_FAILED");
            metrics.counter("edurepo.voice.recognitions", "result", "failed").increment();
        } finally {
            metrics.counter("edurepo.voice.audio.seconds").increment(
                    processedBytes / (properties.getSampleRate() * 2.0));
            release(context);
        }
    }

    private void finish(VoiceSession context, String id, boolean cancel) throws IOException {
        if (!context.recording.get() || !Objects.equals(context.recognitionId, id)) return;
        if (cancel) {
            context.stopRequested.set(false);
            context.frames.clear();
            context.frames.offer(CANCEL);
        } else {
            context.stopRequested.set(true);
            context.frames.offer(STOP);
        }
    }

    private void reject(VoiceSession context, String code) throws IOException {
        sendError(context, code);
        context.frames.clear();
        context.frames.offer(CANCEL);
        context.socket.close(CloseStatus.POLICY_VIOLATION);
    }

    private boolean validSession(VoiceSession context) {
        long now = System.nanoTime();
        if (context.lastAuthCheckNanos != 0 && now - context.lastAuthCheckNanos < TimeUnit.SECONDS.toNanos(10)) {
            return context.lastAuthValid;
        }
        context.lastAuthCheckNanos = now;
        try {
            Object value = context.httpSession.getAttribute(
                    HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY);
            if (!(value instanceof SecurityContext security)
                    || !(security.getAuthentication().getPrincipal() instanceof CustomUserPrincipal principal)
                    || !Objects.equals(principal.getId(), context.userId)) return false;
            User account = users.findById(context.userId).orElse(null);
            context.lastAuthValid = account != null && account.isEnabled() && account.getDeletedAt() == null
                    && Objects.equals(account.getPassword(), principal.getPassword())
                    && Objects.equals(account.getEmail(), principal.getUsername())
                    && account.getRoles().stream().map(role -> "ROLE_" + role.getName().name())
                    .collect(java.util.stream.Collectors.toSet()).equals(principal.getAuthorities().stream()
                            .map(authority -> authority.getAuthority())
                            .collect(java.util.stream.Collectors.toSet()));
            return context.lastAuthValid;
        } catch (RuntimeException exception) { context.lastAuthValid = false; return false; }
    }

    private void release(VoiceSession context) {
        context.frames.clear();
        if (context.recording.getAndSet(false)) {
            active.decrementAndGet();
            slots.release();
        }
        context.recognitionId = null;
    }

    private VoiceSession context(WebSocketSession socket) {
        Long userId = (Long) socket.getAttributes().get("voiceUserId");
        VoiceSession context = sessionsByUser.get(userId);
        return context != null && context.socket == socket ? context : null;
    }

    private static boolean validId(String value) {
        try { UUID.fromString(value); return value.length() == 36; }
        catch (IllegalArgumentException exception) { return false; }
    }

    private void sendError(VoiceSession context, String code) {
        telemetry.fail(code);
        send(context, "ERROR", context.recognitionId, Map.of("code", code));
    }

    private void send(VoiceSession context, String type, String id, Map<String, ?> data) {
        if (!context.socket.isOpen()) return;
        try {
            Map<String, Object> payload = new java.util.LinkedHashMap<>();
            payload.put("type", type);
            payload.put("sessionId", context.socket.getId());
            payload.put("recognitionId", id);
            payload.putAll(data);
            synchronized (context.socket) {
                if (context.socket.isOpen())
                    context.socket.sendMessage(new TextMessage(json.writeValueAsString(payload)));
            }
        } catch (Exception ignored) {
            // A failed socket is closed by the transport handler; never log transcript data.
        }
    }

    private String text(String result, String field) {
        try { return json.readTree(result).path(field).asString(""); }
        catch (Exception exception) { return ""; }
    }

    private static void append(StringBuilder target, String value) {
        if (value == null || value.isBlank()) return;
        if (!target.isEmpty()) target.append(' ');
        target.append(value.trim());
    }

    @Override
    public void afterConnectionClosed(WebSocketSession socket, CloseStatus status) {
        VoiceSession context = context(socket);
        if (context == null) return;
        context.frames.clear();
        context.frames.offer(CANCEL);
        if (context.recording.get()) telemetry.disconnect();
        sessionsByUser.remove(context.userId, context);
    }

    @Override
    public void handleTransportError(WebSocketSession socket, Throwable exception) throws Exception {
        socket.close(CloseStatus.SERVER_ERROR);
    }

    @PreDestroy
    public void shutdown() {
        sessionsByUser.values().forEach(context -> {
            try { context.socket.close(CloseStatus.GOING_AWAY); }
            catch (IOException ignored) { }
        });
        workers.shutdownNow();
    }

    private final class VoiceSession {
        private final WebSocketSession socket;
        private final HttpSession httpSession;
        private final Long userId;
        private final ArrayBlockingQueue<byte[]> frames = new ArrayBlockingQueue<>(properties.getMaxQueuedFrames());
        private final AtomicBoolean recording = new AtomicBoolean();
        private final AtomicBoolean stopRequested = new AtomicBoolean();
        private volatile String recognitionId;
        private volatile String provider;
        private volatile String language;
        private volatile long startedNanos;
        private volatile long lastFrameNanos;
        private long rateWindowStart = System.nanoTime();
        private long rateBytes;
        private volatile long lastAuthCheckNanos;
        private volatile boolean lastAuthValid;

        private VoiceSession(WebSocketSession socket, HttpSession httpSession, Long userId) {
            this.socket = socket;
            this.httpSession = httpSession;
            this.userId = userId;
        }
    }
}
