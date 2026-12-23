package com.hieu.edurepo.assistant.skydive;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.*;

/** Private stdio connection; credentials never go into arguments, disk or logs. */
@Service
public class SkydiveBrowserService {
    private final AssistantProperties properties;
    private final ObjectMapper json;
    private final SkydiveModelRouter models;
    private final Map<Long, Worker> workers = new ConcurrentHashMap<>();
    private final ExecutorService reads = Executors.newVirtualThreadPerTaskExecutor();
    @Value("${assistant.skydive.browser.node:node}") private String node = "node";
    @Value("${assistant.skydive.browser.enabled:true}") private boolean enabled = true;
    @Value("${assistant.skydive.browser.headless:false}") private boolean headless;
    @Value("${assistant.skydive.browser.attach-existing:true}") private boolean attachExisting = true;
    @Value("${assistant.skydive.browser.cdp-endpoint:}") private String cdpEndpoint = "";
    public SkydiveBrowserService(AssistantProperties properties, ObjectMapper json, SkydiveModelRouter models) {
        this.properties = properties; this.json = json; this.models = models;
    }
    public JsonNode run(long actor, String instruction) {
        if (!enabled) throw new AssistantFailure(503, "BROWSER_UNAVAILABLE", "Chưa bật trình duyệt Skydive.");
        return exchange(actor, Map.of("instruction", instruction));
    }
    public JsonNode diagnostics(long actor) { return exchange(actor, Map.of("operation", "diagnostics")); }
    private synchronized Worker worker(long actor) throws IOException {
        if (!enabled) throw new AssistantFailure(503, "BROWSER_DISABLED", "Trình duyệt Skydive đã tắt.");
        long cutoff = System.currentTimeMillis() - TimeUnit.MINUTES.toMillis(15);
        workers.entrySet().removeIf(e -> { if (e.getValue().lastUsed < cutoff) { e.getValue().close(); return true; } return false; });
        Worker previous = workers.get(actor);
        if (previous != null && previous.process.isAlive()) return previous;
        if (previous != null) { previous.close(); workers.remove(actor); }
        if (workers.size() >= 4) throw new AssistantFailure(429, "BROWSER_BUSY", "Đã đủ số phiên trình duyệt. Hãy đóng phiên cũ.");
        Path scriptPath = Path.of("scripts/skydive-browser-worker.mjs").toAbsolutePath().normalize();
        if (!java.nio.file.Files.isRegularFile(scriptPath)) {
            Path nested = Path.of("EduRepo/scripts/skydive-browser-worker.mjs").toAbsolutePath().normalize();
            if (java.nio.file.Files.isRegularFile(nested)) scriptPath = nested;
        }
        var builder = new ProcessBuilder(node, scriptPath.toString())
                .redirectError(ProcessBuilder.Redirect.DISCARD);
        Path projectDir = scriptPath.getParent() != null ? scriptPath.getParent().getParent() : null;
        if (projectDir != null && java.nio.file.Files.isDirectory(projectDir)) {
            builder.directory(projectDir.toFile());
        }
        // Inference stays in Java; the browser worker needs no inherited application secrets.
        builder.environment().keySet().removeIf(name -> name.toUpperCase(java.util.Locale.ROOT)
                .matches(".*(API_KEY|PASSWORD|SECRET|TOKEN).*"));
        if (headless) builder.environment().put("SKYDIVE_BROWSER_HEADLESS", "true");
        builder.environment().put("SKYDIVE_BROWSER_ATTACH_EXISTING", String.valueOf(attachExisting));
        if (cdpEndpoint != null && !cdpEndpoint.isBlank()) {
            builder.environment().put("SKYDIVE_BROWSER_CDP_ENDPOINT", cdpEndpoint.trim());
        }
        Process process = builder.start();
        Worker created = new Worker(process); workers.put(actor, created); return created;
    }
    private JsonNode exchange(long actor, Map<String, String> request) {
        Worker worker;
        try { worker = worker(actor); } catch (IOException e) { throw new AssistantFailure(503, "BROWSER_START_FAILED", "Không mở được Node.js/Playwright MCP. Hãy chạy npm ci."); }
        if (!worker.lock.tryAcquire()) throw new AssistantFailure(429, "BROWSER_BUSY", "Trình duyệt đang xử lý yêu cầu trước.");
        Future<String> pending = null;
        try {
            worker.lastUsed = System.currentTimeMillis();
            worker.input.write(json.writeValueAsString(request)); worker.input.newLine(); worker.input.flush();
            pending = reads.submit(() -> {
                for(int turn=0;turn<12;turn++) {
                    StringBuilder result = new StringBuilder();
                    int c;
                    while ((c = worker.output.read()) != -1 && c != '\n') {
                        if (result.length() >= 160000) throw new IOException("response limit");
                        result.append((char) c);
                    }
                    if (c == -1 && result.isEmpty()) throw new IOException("worker exited");
                    JsonNode message=json.readTree(result.toString());
                    if(message==null || !"completion".equals(message.path("type").asString())) return result.toString();
                    Object response;
                    try { response=Map.of("type","completion_result","ok",true,"body",models.complete(message.path("body"))); }
                    catch(AssistantFailure failure) { response=Map.of("type","completion_result","ok",false,"code",failure.code,"message",failure.getMessage()); }
                    worker.input.write(json.writeValueAsString(response)); worker.input.newLine(); worker.input.flush();
                }
                throw new IOException("completion limit");
            });
            JsonNode result = json.readTree(pending.get(150, TimeUnit.SECONDS));
            if (result == null || !result.isObject()) throw new IOException("empty response");
            worker.lastUsed = System.currentTimeMillis();
            return result;
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            workers.remove(actor, worker);
            worker.close();
            throw new AssistantFailure(503, "BROWSER_FAILED", "Đã dừng trình duyệt do lỗi hoặc quá thời gian. Hãy thử lại.");
        } finally { if (pending != null) pending.cancel(true); worker.lock.release(); }
    }
    public synchronized void stop(long actor) { Worker worker = workers.remove(actor); if (worker != null) worker.close(); }
    @PreDestroy public void close() { workers.values().forEach(Worker::close); workers.clear(); reads.shutdownNow(); }
    private static final class Worker {
        final Process process; final BufferedWriter input; final BufferedReader output;
        final Semaphore lock = new Semaphore(1); volatile long lastUsed = System.currentTimeMillis();
        Worker(Process process) {
            this.process = process;
            input = process.outputWriter(StandardCharsets.UTF_8); output = process.inputReader(StandardCharsets.UTF_8);
        }
        void close() {
            // Only terminate processes created for this admin's worker.
            process.descendants().forEach(ProcessHandle::destroy);
            process.destroy();
        }
    }
}
