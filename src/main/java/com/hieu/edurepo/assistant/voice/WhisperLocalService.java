package com.hieu.edurepo.assistant.voice;

import jakarta.annotation.PreDestroy;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

/**
 * Local offline STT powered by whisper.cpp (ggml-large-v3-turbo-q5_0).
 * Keeps whisper-server warm on loopback 127.0.0.1 with zero API cost and no audio/transcript persistence.
 */
@Service
public class WhisperLocalService {
    private static final String LOOPBACK = "127.0.0.1";
    private static final String VIETNAMESE_ACADEMIC_PROMPT =
            "Mở YouTube và tìm khóa học về AI Engineer. Tìm video học máy bằng tiếng Anh. Mở trang chủ. Tìm video trên YouTube. "
            + "Mở Google, Coursera, Udemy, GitHub. Tìm kiếm trên mạng. "
            + "EduRepo, EduRepo AI, Chatbot học liệu, trợ lý học liệu, giáo trình, lộ trình học, roadmap.sh, "
            + "Java, Spring Boot, Backend, Frontend, Fullstack, Python, SQL, MySQL, PostgreSQL, REST API, "
            + "AI, AI Engineer, Machine Learning, RAG, Docker, Git, Redis, JWT, JUnit, OOP, cấu trúc dữ liệu, giải thuật, bảo mật.";
    private final VoiceProperties properties;
    private final ObjectMapper json;
    private final HttpClient http;
    private final VoiceTranscriptPostProcessor postProcessor;
    private Process serverProcess;
    private volatile boolean serverReady;
    public record Transcription(String text, boolean reliable) {}
    private long serverStartMillis;
    private volatile int consecutiveFailures;
    private volatile long circuitOpenUntilNanos;

    public WhisperLocalService(VoiceProperties properties, ObjectMapper json) {
        this(properties, json, new VoiceTranscriptPostProcessor());
    }

    @org.springframework.beans.factory.annotation.Autowired
    public WhisperLocalService(VoiceProperties properties, ObjectMapper json,
                               VoiceTranscriptPostProcessor postProcessor) {
        this.properties = properties;
        this.json = json;
        this.postProcessor = postProcessor != null ? postProcessor : new VoiceTranscriptPostProcessor();
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .build();
    }

    public Path binaryPath() {
        return resolvePath(properties.getWhisperBinaryPath());
    }

    public Path cliPath() {
        return resolvePath(properties.getWhisperCliPath());
    }

    public Path modelPath() {
        return resolvePath(properties.getWhisperModelPath());
    }

    private static Path resolvePath(String configured) {
        Path direct = Path.of(configured).toAbsolutePath().normalize();
        if (Files.isRegularFile(direct)) return direct;
        Path rel = Path.of(configured);
        if (!rel.isAbsolute()) {
            Path nested = Path.of("EduRepo").resolve(rel).toAbsolutePath().normalize();
            if (Files.isRegularFile(nested)) return nested;
        }
        return direct;
    }

    public boolean available() {
        return properties.isEnabled()
                && Files.isRegularFile(modelPath())
                && (Files.isRegularFile(binaryPath()) || Files.isRegularFile(cliPath()));
    }

    public String status() {
        if (!properties.isEnabled()) return "DISABLED";
        if (!Files.isRegularFile(modelPath())) return "MODEL_MISSING";
        if (!Files.isRegularFile(binaryPath()) && !Files.isRegularFile(cliPath())) return "BINARY_MISSING";
        return "READY";
    }

    public long loadMillis() {
        return serverStartMillis;
    }

    public boolean isServerWarm() {
        return serverReady && !isCircuitOpen();
    }

    public boolean isCircuitOpen() {
        return circuitOpenUntilNanos > 0L && System.nanoTime() < circuitOpenUntilNanos;
    }

    private void recordServerSuccess() {
        consecutiveFailures = 0;
        circuitOpenUntilNanos = 0L;
    }

    private void recordServerFailure() {
        int fails = ++consecutiveFailures;
        if (fails >= 3) {
            circuitOpenUntilNanos = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        }
    }

    @EventListener(ApplicationReadyEvent.class)
    public void warmUpServerAsync() {
        if (!available() || !Files.isRegularFile(binaryPath())) return;
        Thread warmup = new Thread(() -> {
            try {
                ensureServerRunning();
            } catch (Exception ignored) {
                // Non-fatal: will retry lazily on demand or fall back to CLI
            }
        }, "edurepo-whisper-warmup");
        warmup.setDaemon(true);
        warmup.start();
    }

    public String transcribePcm16(byte[] pcm16Mono, int sampleRate, String languageTag) throws IOException {
        return transcribeDetailed(pcm16Mono, sampleRate, languageTag).text();
    }

    public Transcription transcribeDetailed(byte[] pcm16Mono, int sampleRate, String languageTag) throws IOException {
        if (!available()) throw new IllegalStateException(status());
        if (pcm16Mono == null || pcm16Mono.length < 320) return new Transcription("", false);
        byte[] trimmed = trimSilence(pcm16Mono, sampleRate);
        if (trimmed.length < 320) return new Transcription("", false);
        byte[] normalized = VoiceAudioProcessor.normalizePcm16Gain(trimmed);
        byte[] wav = wrapPcm16AsWav(normalized, sampleRate);
        String lang = normalizeLang(languageTag);

        if (Files.isRegularFile(binaryPath()) && !isCircuitOpen()) {
            try {
                ensureServerRunning();
                Transcription result = transcribeViaServer(wav, lang, sampleRate);
                recordServerSuccess();
                return new Transcription(postProcessor.normalize(result.text()), result.reliable());
            } catch (Exception serverFailure) {
                recordServerFailure();
                if (Files.isRegularFile(cliPath())) {
                    return new Transcription(postProcessor.normalize(transcribeViaCli(wav, lang)), false);
                }
                if (serverFailure instanceof IOException ioe) throw ioe;
                throw new IOException("Whisper server transcription failed", serverFailure);
            }
        }
        return new Transcription(postProcessor.normalize(transcribeViaCli(wav, lang)), false);
    }

    private synchronized void ensureServerRunning() throws IOException {
        if (isServerHealthy()) { serverReady = true; return; }
        Path lockPath = Path.of(".data/whisper-startup.lock").toAbsolutePath();
        Files.createDirectories(lockPath.getParent());
        try (var channel = java.nio.channels.FileChannel.open(lockPath,
                java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.WRITE)) {
            long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
            while (System.nanoTime() < deadline) {
                java.nio.channels.FileLock lock = null;
                try { lock = channel.tryLock(); } catch (java.nio.channels.OverlappingFileLockException ignored) {}
                if (lock != null) {
                    try { startOrReuseServer(); return; } finally { lock.release(); }
                }
                if (isServerHealthy()) { serverReady = true; return; }
                try { Thread.sleep(100); } catch (InterruptedException e) {
                    Thread.currentThread().interrupt(); throw new IOException("Whisper startup interrupted", e);
                }
            }
            throw new IOException("Another Whisper instance is still starting");
        }
    }

    private void startOrReuseServer() throws IOException {
        // A previous JVM can leave a warm local server alive on Windows. Reuse it;
        // starting another listener on the same port can load multiple large models.
        if (isServerHealthy()) { serverReady = true; return; }
        stopServer();
        long start = System.nanoTime();
        Path bin = binaryPath();
        Path model = modelPath();
        int threads = Math.max(1, Math.min(properties.getWhisperThreads(), Runtime.getRuntime().availableProcessors()));
        var args = new java.util.ArrayList<>(List.of(
                bin.toString(),
                "--host", LOOPBACK,
                "--port", String.valueOf(properties.getWhisperPort()),
                "--model", model.toString(),
                "--threads", String.valueOf(threads),
                "--language", normalizeLang(properties.getLanguage()),
                "--no-timestamps", "--beam-size", String.valueOf(properties.getWhisperBeamSize()), "--no-fallback"
        ));
        Path vad = modelPath().resolveSibling("ggml-silero-v6.2.0.bin");
        if (Files.isRegularFile(vad)) args.addAll(List.of("--vad", "--vad-model", vad.toString(), "--vad-speech-pad-ms", "200"));
        ProcessBuilder pb = new ProcessBuilder(args);
        pb.directory(bin.getParent().toFile());
        pb.redirectErrorStream(true);
        pb.redirectOutput(ProcessBuilder.Redirect.DISCARD);
        serverProcess = pb.start();

        long deadline = System.nanoTime() + Duration.ofSeconds(25).toNanos();
        while (System.nanoTime() < deadline) {
            if (!serverProcess.isAlive()) {
                throw new IOException("whisper-server exited with code " + serverProcess.exitValue());
            }
            if (isServerHealthy()) {
                serverReady = true;
                serverStartMillis = (System.nanoTime() - start) / 1_000_000;
                return;
            }
            try { Thread.sleep(150); } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                throw new IOException("Interrupted waiting for whisper-server", ie);
            }
        }
        stopServer();
        throw new IOException("Timed out waiting for whisper-server health");
    }

    private boolean isServerHealthy() {
        try {
            HttpRequest req = HttpRequest.newBuilder(
                            URI.create("http://" + LOOPBACK + ":" + properties.getWhisperPort() + "/health"))
                    .timeout(Duration.ofSeconds(2))
                    .GET()
                    .build();
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
            return resp.statusCode() == 200;
        } catch (Exception ignored) {
            return false;
        }
    }

    private Transcription transcribeViaServer(byte[] wav, String lang, int sampleRate) throws IOException, InterruptedException {
        String boundary = "----EduRepoWhisper" + UUID.randomUUID().toString().replace("-", "");
        ByteArrayOutputStream body = new ByteArrayOutputStream(wav.length + 1024);
        writeField(body, boundary, "language", lang);
        writeField(body, boundary, "temperature", "0.0");
        writeField(body, boundary, "temperature_inc", "0.0");
        writeField(body, boundary, "beam_size", String.valueOf(properties.getWhisperBeamSize()));
        writeField(body, boundary, "best_of", "1");
        // 768 encoder frames cover 15.36 seconds. Keep a margin for short turns,
        // and restore the model's full window for longer recordings.
        boolean shortTurn = wav.length - 44L <= sampleRate * 2L * 12;
        int shortContext = properties.getWhisperShortAudioContext();
        boolean fitsContext = shortContext >= 768 && shortTurn;
        writeField(body, boundary, "audio_ctx", String.valueOf(fitsContext ? shortContext : 0));
        writeField(body, boundary, "translate", "false");
        writeField(body, boundary, "detect_language", "false");
        writeField(body, boundary, "prompt", VIETNAMESE_ACADEMIC_PROMPT);
        writeField(body, boundary, "response_format", "verbose_json");
        writeFile(body, boundary, "file", "audio.wav", "audio/wav", wav);
        body.write(("--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));

        HttpRequest req = HttpRequest.newBuilder(
                        URI.create("http://" + LOOPBACK + ":" + properties.getWhisperPort() + "/inference"))
                .timeout(Duration.ofSeconds(45))
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()))
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (resp.statusCode() != 200) {
            throw new IOException("whisper-server returned HTTP " + resp.statusCode());
        }
        return parseTranscription(json.readTree(resp.body()), lang);
    }

    static Transcription parseTranscription(tools.jackson.databind.JsonNode result, String language) {
        String text = cleanWhisperTranscript(result.path("text").asString(""));
        boolean reliable = !text.isBlank() && result.path("segments").isArray() && !result.path("segments").isEmpty();
        String detected = result.path("language").asString("").toLowerCase(java.util.Locale.ROOT);
        if (!detected.isBlank() && language.equals("vi") && !detected.equals("vi") && !detected.equals("vietnamese")) reliable = false;
        for (var segment : result.path("segments")) {
            if (!segment.path("avg_logprob").isNumber() || segment.path("avg_logprob").asDouble(-99) < -1.0
                    || segment.path("no_speech_prob").asDouble(0) > 0.6
                    || segment.path("compression_ratio").asDouble(0) > 2.4) reliable = false;
        }
        return new Transcription(text, reliable);
    }

    private String transcribeViaCli(byte[] wav, String lang) throws IOException {
        Path tempWav = Files.createTempFile("edurepo-whisper-", ".wav");
        try {
            Files.write(tempWav, wav);
            Path cli = cliPath();
            int threads = Math.max(1, Math.min(properties.getWhisperThreads(), Runtime.getRuntime().availableProcessors()));
            ProcessBuilder pb = new ProcessBuilder(List.of(
                    cli.toString(),
                    "-m", modelPath().toString(),
                    "-f", tempWav.toString(),
                    "-l", lang,
                    "-t", String.valueOf(threads),
                    "--prompt", VIETNAMESE_ACADEMIC_PROMPT,
                    "-nt",
                    "-np"
            ));
            pb.directory(cli.getParent().toFile());
            pb.redirectError(ProcessBuilder.Redirect.DISCARD);
            Process process = pb.start();
            byte[] stdout = process.getInputStream().readAllBytes();
            boolean finished = process.waitFor(45, java.util.concurrent.TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                throw new IOException("whisper-cli timed out");
            }
            if (process.exitValue() != 0) {
                throw new IOException("whisper-cli exited with code " + process.exitValue());
            }
            return cleanWhisperTranscript(new String(stdout, StandardCharsets.UTF_8));
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new IOException("whisper-cli interrupted", ie);
        } finally {
            try { Files.deleteIfExists(tempWav); } catch (IOException ignored) { }
        }
    }

    static byte[] wrapPcm16AsWav(byte[] pcm16Mono, int sampleRate) {
        int dataSize = pcm16Mono.length;
        int byteRate = sampleRate * 2;
        ByteBuffer header = ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN);
        header.put("RIFF".getBytes(StandardCharsets.US_ASCII));
        header.putInt(36 + dataSize);
        header.put("WAVE".getBytes(StandardCharsets.US_ASCII));
        header.put("fmt ".getBytes(StandardCharsets.US_ASCII));
        header.putInt(16);
        header.putShort((short) 1);
        header.putShort((short) 1);
        header.putInt(sampleRate);
        header.putInt(byteRate);
        header.putShort((short) 2);
        header.putShort((short) 16);
        header.put("data".getBytes(StandardCharsets.US_ASCII));
        header.putInt(dataSize);
        header.put(pcm16Mono);
        return header.array();
    }

    static String normalizeLang(String languageTag) {
        if (languageTag == null || languageTag.isBlank()) return "vi";
        String lower = languageTag.trim().toLowerCase();
        if (lower.startsWith("en")) return "en";
        if (lower.startsWith("vi")) return "vi";
        return "auto";
    }

    static byte[] trimSilence(byte[] pcm16Mono, int sampleRate) {
        if (pcm16Mono == null || pcm16Mono.length < 640 || sampleRate <= 0) {
            return pcm16Mono == null ? new byte[0] : pcm16Mono;
        }
        int frameSamples = Math.max(160, sampleRate / 50); // 20ms frames
        int frameBytes = frameSamples * 2;
        int totalFrames = pcm16Mono.length / frameBytes;
        if (totalFrames <= 10) return pcm16Mono;
        int firstSpeech = -1;
        int lastSpeech = -1;
        for (int f = 0; f < totalFrames; f++) {
            int offset = f * frameBytes;
            long sumSq = 0;
            for (int i = 0; i < frameBytes; i += 2) {
                int lo = pcm16Mono[offset + i] & 0xFF;
                int hi = pcm16Mono[offset + i + 1];
                short sample = (short) ((hi << 8) | lo);
                sumSq += (long) sample * sample;
            }
            double rms = Math.sqrt((double) sumSq / frameSamples);
            if (rms >= 200.0) { // ~0.006 normalized amplitude to preserve soft Vietnamese opening syllables
                if (firstSpeech < 0) firstSpeech = f;
                lastSpeech = f;
            }
        }
        if (firstSpeech < 0) return new byte[0];
        int padBefore = 25; // 500ms pre-roll
        int padAfter = 16;  // 320ms tail
        int startByte = Math.max(0, (firstSpeech - padBefore) * frameBytes);
        int endByte = Math.min(pcm16Mono.length, (lastSpeech + 1 + padAfter) * frameBytes);
        if (endByte <= startByte) return pcm16Mono;
        byte[] out = new byte[endByte - startByte];
        System.arraycopy(pcm16Mono, startByte, out, 0, out.length);
        return out;
    }

    static String cleanWhisperTranscript(String text) {
        if (text == null) return "";
        String cleaned = text
                .replaceAll("\\[BLANK_AUDIO\\]|\\(blank audio\\)|\\[SILENCE\\]|\\[MUSIC\\]|\\(nhạc\\)|\\(tiếng nhạc\\)", " ")
                .replaceAll("\\s+", " ")
                .trim();
        String lower = cleaned.toLowerCase(java.util.Locale.ROOT);
        if (lower.matches("^(cảm ơn(?: các bạn)? đã (?:xem|theo dõi|lắng nghe)[^.!?]*[.!?]?|hãy (?:đăng ký|subscribe)[^.!?]*[.!?]?|thank you for watching[.!?]?|subtitles by .*|amara\\.org.*)$")) {
            return "";
        }
        if (looksLikePromptEcho(cleaned)) {
            return "";
        }
        return normalizeTechVoiceTranscript(cleaned);
    }

    /** Detects verbatim Whisper / OpenAI STT prompt-echo hallucinations emitted on silence or noise. */
    static boolean looksLikePromptEcho(String text) {
        if (text == null || text.isBlank()) return false;
        String lower = text.toLowerCase(java.util.Locale.ROOT);
        int markerHits = 0;
        for (String marker : List.of(
                "mở trang chủ, mở kho học liệu",
                "kiểm tra giao diện, bật chế độ tối",
                "quản lý người dùng, quản trị ai cache",
                "chỉ mục rag, kiểm duyệt nội dung",
                "chatbot học liệu, java, spring boot",
                "mở google, coursera, udemy, github",
                "edurepo, edurepo ai, chatbot học liệu",
                "edurepo, edurepo ai, skydive")) {
            if (lower.contains(marker)) markerHits++;
        }
        return markerHits >= 2;
    }

    /** Repairs frequent Vietnamese phonetic STT mishearings of EduRepo and mixed English tech terms. */
    static String normalizeTechVoiceTranscript(String text) {
        if (text == null || text.isBlank()) return "";
        String out = text;
        out = out.replaceAll("(?iu)(?<![\\p{L}\\p{N}])(?:chat|chát|trát)\\s+(?:mốt|một|bốt|bót|bọt|boss|bot)(?![\\p{L}\\p{N}])", "Chatbot");
        out = out.replaceAll("(?iu)(?<![\\p{L}\\p{N}])(?:ê\\s*đu|e\\s*đu|edu)\\s*(?:rê|ri|re)\\s*pô(?![\\p{L}\\p{N}])", "EduRepo");
        out = out.replaceAll("(?iu)(?<![\\p{L}\\p{N}])edu\\s+repo(?![\\p{L}\\p{N}])", "EduRepo");
        out = out.replaceAll("(?iu)(?<![\\p{L}\\p{N}])(?:bách|bắc)\\s+en(?:d)?(?![\\p{L}\\p{N}])", "Backend");
        out = out.replaceAll("(?iu)(?<![\\p{L}\\p{N}])(?:phờ|phơ)\\s*rôn\\s+en(?:d)?(?![\\p{L}\\p{N}])", "Frontend");
        out = out.replaceAll("(?iu)(?<![\\p{L}\\p{N}])(?:rốt\\s*máp|rốt\\s*map|roadmap)\\s*(?:chấm|\\.)\\s*sh(?![\\p{L}\\p{N}])", "roadmap.sh");
        out = out.replaceAll("(?iu)(?<![\\p{L}\\p{N}])(?:xì\\s*p(?:ơ|ờ)\\s*ring|sờ\\s*p(?:ơ|ờ)\\s*ring|spring)\\s+bút(?![\\p{L}\\p{N}])", "Spring Boot");
        out = out.replaceAll("(?iu)(?<![\\p{L}\\p{N}])(?:đốc|đóc)\\s+cơ(?![\\p{L}\\p{N}])", "Docker");
        out = out.replaceAll("(?iu)(?<![\\p{L}\\p{N}])(?:pai|bai|pây)\\s+thân(?![\\p{L}\\p{N}])", "Python");
        out = out.replaceAll("(?iu)(?<![\\p{L}\\p{N}])(?:già|gia)\\s+va(?![\\p{L}\\p{N}])", "Java");
        out = out.replaceAll("(?iu)(?<![\\p{L}\\p{N}])ai\\s+(?:en\\s*gi\\s*ni(?:a|ơ)|en\\s*g[ie]\\s*n(?:ee|e)r)(?![\\p{L}\\p{N}])", "AI Engineer");
        return out.replaceAll("\\s+", " ").trim();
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

    @PreDestroy
    public synchronized void stopServer() {
        serverReady = false;
        if (serverProcess != null) {
            serverProcess.destroy();
            try {
                if (!serverProcess.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)) {
                    serverProcess.destroyForcibly();
                }
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                serverProcess.destroyForcibly();
            }
            serverProcess = null;
        }
    }
}
