package com.hieu.edurepo.assistant.voice;

import jakarta.annotation.PreDestroy;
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
    private final VoiceProperties properties;
    private final ObjectMapper json;
    private final HttpClient http;
    private Process serverProcess;
    private long serverStartMillis;

    public WhisperLocalService(VoiceProperties properties, ObjectMapper json) {
        this.properties = properties;
        this.json = json;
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

    public String transcribePcm16(byte[] pcm16Mono, int sampleRate, String languageTag) throws IOException {
        if (!available()) throw new IllegalStateException(status());
        if (pcm16Mono == null || pcm16Mono.length < 320) return "";
        byte[] wav = wrapPcm16AsWav(pcm16Mono, sampleRate);
        String lang = normalizeLang(languageTag);

        if (Files.isRegularFile(binaryPath())) {
            try {
                ensureServerRunning();
                return transcribeViaServer(wav, lang);
            } catch (Exception serverFailure) {
                if (Files.isRegularFile(cliPath())) {
                    return transcribeViaCli(wav, lang);
                }
                if (serverFailure instanceof IOException ioe) throw ioe;
                throw new IOException("Whisper server transcription failed", serverFailure);
            }
        }
        return transcribeViaCli(wav, lang);
    }

    private synchronized void ensureServerRunning() throws IOException {
        if (serverProcess != null && serverProcess.isAlive() && isServerHealthy()) return;
        stopServer();
        long start = System.nanoTime();
        Path bin = binaryPath();
        Path model = modelPath();
        int threads = Math.max(1, Math.min(properties.getWhisperThreads(), Runtime.getRuntime().availableProcessors()));
        ProcessBuilder pb = new ProcessBuilder(
                bin.toString(),
                "--host", LOOPBACK,
                "--port", String.valueOf(properties.getWhisperPort()),
                "--model", model.toString(),
                "--threads", String.valueOf(threads),
                "--language", normalizeLang(properties.getLanguage()),
                "--no-timestamps"
        );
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

    private String transcribeViaServer(byte[] wav, String lang) throws IOException, InterruptedException {
        String boundary = "----EduRepoWhisper" + UUID.randomUUID().toString().replace("-", "");
        ByteArrayOutputStream body = new ByteArrayOutputStream(wav.length + 1024);
        writeField(body, boundary, "language", lang);
        writeField(body, boundary, "temperature", "0.0");
        writeField(body, boundary, "response_format", "json");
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
        String raw = json.readTree(resp.body()).path("text").asString("");
        return cleanWhisperTranscript(raw);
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

    static String cleanWhisperTranscript(String text) {
        if (text == null) return "";
        return text
                .replaceAll("\\[BLANK_AUDIO\\]|\\(blank audio\\)|\\[SILENCE\\]|\\[MUSIC\\]|\\(nhạc\\)|\\(tiếng nhạc\\)", " ")
                .replaceAll("\\s+", " ")
                .trim();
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
