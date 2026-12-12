package com.hieu.edurepo.assistant.training;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.model.AiProcessingMode;
import com.hieu.edurepo.assistant.provider.AiProcessingPolicyService;
import com.hieu.edurepo.assistant.provider.OllamaChatProvider;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

/**
 * Backend orchestrator for the Admin-only EduRepo AI Training Center &amp; Continuous Learning workflow.
 *
 * <p>Security &amp; Concurrency Guarantees:
 * <ul>
 *   <li>Single-GPU execution lock ({@code gpuJobRunning}): at most ONE GPU job runs at a time.</li>
 *   <li>Zero arbitrary shell commands: only strictly whitelisted Python scripts with validated scalar arguments.</li>
 *   <li>No auto-training from unreviewed messages and no auto-overwrite of production active model.</li>
 * </ul>
 */
@Service
public class LocalTrainingCenterService {

    private static final Logger log = LoggerFactory.getLogger(LocalTrainingCenterService.class);
    private static final Pattern SAFE_VERSION = Pattern.compile("[a-zA-Z0-9._-]{2,24}");
    private static final Pattern SAFE_MODEL_TAG = Pattern.compile("[A-Za-z0-9._:/-]{2,80}");
    private static final Set<String> ALLOWED_BASE_MODELS = Set.of(
            "Qwen/Qwen2.5-1.5B-Instruct",
            "Qwen/Qwen2.5-0.5B-Instruct",
            "Qwen/Qwen3.5-2B",
            "Qwen/Qwen3.5-0.8B"
    );
    private static final Pattern PII_SECRET_GUARD = Pattern.compile(
            "(?i)(?:\\bsk-[A-Za-z0-9_-]{16,}\\b|\\bAIza[0-9A-Za-z_-]{20,}\\b|\\beyJ[A-Za-z0-9_-]{10,}\\."
            + "|(?:password|db_password|mail_password)\\s*[:=]\\s*\\S{4,}|[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,})");

    public record TrainingJobRequest(
            String action,
            String version,
            String baseModel,
            Integer epochs,
            Integer maxSeqLength,
            Integer loraR,
            Double learningRate,
            Boolean resume
    ) {}

    public record DatasetSampleInput(
            String category,
            String userPrompt,
            String assistantAnswer
    ) {}

    private final AssistantProperties properties;
    private final OllamaChatProvider ollamaProvider;
    private final AiProcessingPolicyService policyService;
    private final ObjectMapper json;

    private final ExecutorService jobExecutor = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().daemon().name("edurepo-gpu-trainer-", 0).factory());
    private final AtomicBoolean gpuJobRunning = new AtomicBoolean(false);
    private final AtomicReference<Process> activeProcess = new AtomicReference<>(null);
    private final AtomicReference<Map<String, Object>> activeJobMeta = new AtomicReference<>(Map.of("status", "IDLE"));
    private final Deque<String> liveLogRing = new ConcurrentLinkedDeque<>();
    @Autowired(required = false)
    @org.springframework.context.annotation.Lazy
    private com.hieu.edurepo.assistant.scheduler.GpuExecutionManager gpuExecutionManager;

    public void setGpuExecutionManager(com.hieu.edurepo.assistant.scheduler.GpuExecutionManager gpuExecutionManager) {
        this.gpuExecutionManager = gpuExecutionManager;
    }

    @Autowired
    public LocalTrainingCenterService(AssistantProperties properties,
                                      OllamaChatProvider ollamaProvider,
                                      AiProcessingPolicyService policyService,
                                      ObjectMapper json) {
        this.properties = properties;
        this.ollamaProvider = ollamaProvider;
        this.policyService = policyService;
        this.json = json;
    }

    @PreDestroy
    void shutdown() {
        Process p = activeProcess.get();
        if (p != null && p.isAlive()) {
            p.destroyForcibly();
        }
        jobExecutor.shutdownNow();
    }

    public Path trainerRoot() {
        Path direct = Paths.get(properties.getLocalTrainerDir()).toAbsolutePath().normalize();
        if (Files.isDirectory(direct)) return direct;
        Path nested = Paths.get("EduRepo", properties.getLocalTrainerDir()).toAbsolutePath().normalize();
        return Files.isDirectory(nested) ? nested : direct;
    }

    public Map<String, Object> buildOverview() {
        Path root = trainerRoot();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("trainerDirExists", Files.isDirectory(root));
        out.put("gpuJobRunning", gpuJobRunning.get());
        out.put("activeJob", activeJobMeta.get());
        out.put("processingMode", policyService.currentMode().name());
        out.put("hardware", queryLiveHardware(root));
        out.put("ollama", queryOllamaStatus());
        out.put("dataset", readDatasetOverview(root));
        out.put("trainingState", readJsonFile(root.resolve("reports/training_state.json")));
        out.put("lossSeries", readLatestLossSeries(root));
        out.put("benchmarks", readBenchmarks(root));
        out.put("modelVersions", listModelVersions(root));
        out.put("activeRegistry", readActiveModelRegistry(root));
        return out;
    }

    public List<String> getLiveLogs() {
        return new ArrayList<>(liveLogRing);
    }

    /** Real GPU training state shared with Phase 06 GpuExecutionManager (in-process lock + external GPU_TRAIN.lock PID, §9). */
    public boolean isGpuTrainingActive() {
        if (gpuJobRunning.get()) return true;
        try {
            Path lockFile = trainerRoot().resolve("logs/GPU_TRAIN.lock");
            if (Files.isRegularFile(lockFile)) {
                Map<String, Object> lock = readJsonFile(lockFile);
                long pid = lock != null && lock.get("pid") instanceof Number n ? n.longValue() : -1L;
                return pid > 0 && ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false);
            }
        } catch (Exception ignored) {}
        return false;
    }

    /**
     * Starts a strictly whitelisted background GPU/data job.
     * Never accepts shell strings or arbitrary command paths.
     */
    public Map<String, Object> startJob(TrainingJobRequest req, String adminUsername) {
        if (req == null || req.action() == null || req.action().isBlank()) {
            throw new IllegalArgumentException("Thiếu loại tác vụ huấn luyện.");
        }
        String action = req.action().strip().toLowerCase(Locale.ROOT);
        if (!Set.of("check_env", "rebuild_dataset", "smoke_train", "train_v1", "evaluate", "publish_ollama").contains(action)) {
            throw new IllegalArgumentException("Hành động không nằm trong danh sách cho phép: " + action);
        }
        if (Set.of("smoke_train", "train_v1", "evaluate").contains(action)
                && gpuExecutionManager != null && gpuExecutionManager.isGpuBusy()) {
            throw new IllegalStateException("GPU_INFERENCE_ACTIVE: Chatbot/Agent đang sử dụng GPU RTX 2050. Vui lòng thử lại sau khi yêu cầu suy luận hoàn tất.");
        }
        if (!gpuJobRunning.compareAndSet(false, true)) {
            throw new IllegalStateException("GPU_JOB_BUSY: Đang có 1 tác vụ huấn luyện/đánh giá chạy trên GPU. Vui lòng đợi hoàn tất hoặc dừng tác vụ hiện tại.");
        }

        Path root = trainerRoot();
        Path gpuLockFile = root.resolve("logs/GPU_TRAIN.lock");
        if (Set.of("smoke_train", "train_v1", "evaluate").contains(action) && Files.isRegularFile(gpuLockFile)) {
            Map<String, Object> lock = readJsonFile(gpuLockFile);
            long otherPid = lock != null && lock.get("pid") instanceof Number n ? n.longValue() : -1L;
            if (otherPid > 0 && ProcessHandle.of(otherPid).map(ProcessHandle::isAlive).orElse(false)) {
                gpuJobRunning.set(false);
                throw new IllegalStateException("GPU_JOB_BUSY: Tiến trình huấn luyện ngoài (PID=" + otherPid + ") đang sử dụng GPU.");
            }
        }
        Path pythonExe = resolveTrainerPython(root);
        if (!Files.isRegularFile(pythonExe)) {
            gpuJobRunning.set(false);
            throw new IllegalStateException("Không tìm thấy môi trường Python tại " + pythonExe);
        }

        String version = (req.version() == null || req.version().isBlank()) ? "v1" : req.version().strip();
        if (!SAFE_VERSION.matcher(version).matches()) {
            gpuJobRunning.set(false);
            throw new IllegalArgumentException("Tên phiên bản model chỉ cho phép ký tự [a-zA-Z0-9._-] (2..24 ký tự).");
        }

        String baseModel = (req.baseModel() == null || req.baseModel().isBlank())
                ? "Qwen/Qwen2.5-1.5B-Instruct" : req.baseModel().strip();
        if (!ALLOWED_BASE_MODELS.contains(baseModel)) {
            gpuJobRunning.set(false);
            throw new IllegalArgumentException("Base model không nằm trong danh sách an toàn cho RTX 2050 4 GB VRAM.");
        }

        int epochs = req.epochs() == null ? 2 : Math.max(1, Math.min(10, req.epochs()));
        int maxSeq = req.maxSeqLength() == null ? 640 : Math.max(256, Math.min(640, req.maxSeqLength()));
        int loraR = req.loraR() == null ? 8 : (Set.of(4, 8, 16).contains(req.loraR()) ? req.loraR() : 8);
        double lr = req.learningRate() == null ? 0.0002 : Math.max(1e-5, Math.min(1e-3, req.learningRate()));
        boolean resume = Boolean.TRUE.equals(req.resume());

        List<List<String>> commandPipeline = buildSafeCommandPipeline(
                root, pythonExe, action, version, baseModel, epochs, maxSeq, loraR, lr, resume);

        String jobId = "job_" + UUID.randomUUID().toString().substring(0, 8);
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("jobId", jobId);
        meta.put("action", action);
        meta.put("version", version);
        meta.put("startedBy", adminUsername);
        meta.put("startedAt", Instant.now().toString());
        meta.put("status", "RUNNING");
        activeJobMeta.set(meta);
        liveLogRing.clear();
        appendLog("[INFO] Khởi chạy job " + jobId + " (" + action + ", version=" + version + ") bởi " + adminUsername);

        jobExecutor.submit(() -> executePipeline(root, jobId, action, version, commandPipeline));
        return meta;
    }

    public Map<String, Object> stopRunningJob() {
        Path root = trainerRoot();
        Path stopFlag = root.resolve("logs/STOP_TRAINING");
        try {
            Files.createDirectories(stopFlag.getParent());
            Files.writeString(stopFlag, Instant.now().toString(), StandardCharsets.UTF_8);
            appendLog("[WARN] Đã gửi tín hiệu dừng an toàn (STOP_TRAINING). Đợi bước hiện tại lưu checkpoint...");
        } catch (Exception ex) {
            log.warn("Could not write STOP_TRAINING flag: {}", ex.getMessage());
        }
        Process p = activeProcess.get();
        boolean running = p != null && p.isAlive();
        return Map.of("stopRequested", true, "processAlive", running);
    }

    /** Continuous Learning review queue: list pending/approved/rejected samples. */
    public Map<String, Object> getDatasetAndQueue() {
        Path root = trainerRoot();
        List<Map<String, Object>> queue = readJsonlList(root.resolve("datasets/processed/review_queue.jsonl"), 100);
        List<Map<String, Object>> trainPreview = readJsonlList(root.resolve("datasets/train/train.jsonl"), 40);
        List<Map<String, Object>> testPreview = readJsonlList(root.resolve("datasets/test/test.jsonl"), 20);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("overview", readDatasetOverview(root));
        out.put("reviewQueue", queue);
        out.put("trainPreview", trainPreview);
        out.put("testPreview", testPreview);
        return out;
    }

    public Map<String, Object> enqueueReviewSample(DatasetSampleInput input, String actor) {
        if (input == null || input.userPrompt() == null || input.userPrompt().isBlank()
                || input.assistantAnswer() == null || input.assistantAnswer().isBlank()) {
            throw new IllegalArgumentException("Câu hỏi và câu trả lời chuẩn không được để trống.");
        }
        String combined = input.userPrompt() + "\n" + input.assistantAnswer();
        if (PII_SECRET_GUARD.matcher(combined).find()) {
            throw new IllegalArgumentException("Mẫu chứa thông tin nhạy cảm (email, API key, JWT hoặc mật khẩu) và bị chặn.");
        }
        String cat = (input.category() == null || input.category().isBlank()) ? "edurepo_workflow" : input.category().strip();
        Path queuePath = trainerRoot().resolve("datasets/processed/review_queue.jsonl");
        try {
            Files.createDirectories(queuePath.getParent());
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", "smp_" + UUID.randomUUID().toString().substring(0, 8));
            item.put("status", "PENDING");
            item.put("category", cat);
            item.put("submittedBy", actor);
            item.put("createdAt", Instant.now().toString());
            item.put("userPrompt", input.userPrompt().strip());
            item.put("assistantAnswer", input.assistantAnswer().strip());
            Files.writeString(queuePath, json.writeValueAsString(item) + "\n",
                    StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            return item;
        } catch (Exception ex) {
            throw new IllegalStateException("Không thể lưu mẫu vào hàng đợi kiểm duyệt: " + ex.getMessage(), ex);
        }
    }

    public Map<String, Object> reviewQueueSample(String sampleId, String decision, String adminUser) {
        if (sampleId == null || sampleId.isBlank()) {
            throw new IllegalArgumentException("Thiếu sampleId.");
        }
        String normDecision = decision == null ? "" : decision.strip().toUpperCase(Locale.ROOT);
        if (!Set.of("APPROVED", "REJECTED").contains(normDecision)) {
            throw new IllegalArgumentException("Quyết định phải là APPROVED hoặc REJECTED.");
        }
        Path queuePath = trainerRoot().resolve("datasets/processed/review_queue.jsonl");
        List<Map<String, Object>> items = readJsonlList(queuePath, 1000);
        Map<String, Object> updated = null;
        for (Map<String, Object> item : items) {
            if (sampleId.equals(item.get("id"))) {
                item.put("status", normDecision);
                item.put("reviewedBy", adminUser);
                item.put("reviewedAt", Instant.now().toString());
                updated = item;
                break;
            }
        }
        if (updated == null) {
            throw new IllegalArgumentException("Không tìm thấy mẫu kiểm duyệt: " + sampleId);
        }
        try {
            StringBuilder sb = new StringBuilder();
            for (Map<String, Object> item : items) {
                sb.append(json.writeValueAsString(item)).append('\n');
            }
            Files.writeString(queuePath, sb.toString(), StandardCharsets.UTF_8);

            // If approved, also append into raw verified dataset for next rebuild
            if ("APPROVED".equals(normDecision)) {
                Path rawPath = trainerRoot().resolve("datasets/raw/edurepo_raw.jsonl");
                Files.createDirectories(rawPath.getParent());
                Map<String, Object> rec = new LinkedHashMap<>();
                rec.put("source", "admin_training_center:approved:" + adminUser);
                rec.put("category", updated.getOrDefault("category", "edurepo_workflow"));
                rec.put("verified", true);
                rec.put("messages", List.of(
                        Map.of("role", "system", "content",
                                "Bạn là trợ lý AI học thuật của hệ thống EduRepo. Hãy trả lời chính xác, ngắn gọn bằng tiếng Việt theo đúng nghiệp vụ và phân quyền EduRepo, dựa trên bằng chứng có thật, không tự bịa tài liệu hay URL, không tự phê duyệt hoặc công bố tài liệu, và tuân thủ nghiêm quy định tìm kiếm Internet chỉ dành cho Admin."),
                        Map.of("role", "user", "content", String.valueOf(updated.get("userPrompt"))),
                        Map.of("role", "assistant", "content", String.valueOf(updated.get("assistantAnswer")))
                ));
                Files.writeString(rawPath, json.writeValueAsString(rec) + "\n",
                        StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            }
            return updated;
        } catch (Exception ex) {
            throw new IllegalStateException("Không thể cập nhật hàng đợi kiểm duyệt: " + ex.getMessage(), ex);
        }
    }

    public Map<String, Object> activateModel(String modelTag, String adminUser) {
        if (modelTag == null || !SAFE_MODEL_TAG.matcher(modelTag.strip()).matches()) {
            throw new IllegalArgumentException("Tên model Ollama không hợp lệ.");
        }
        String safeTag = modelTag.strip();
        String previous = ollamaProvider.getActiveEduRepoModel();
        ollamaProvider.setActiveEduRepoModel(safeTag);
        return saveActiveModelRegistry(trainerRoot(), safeTag, previous, adminUser, "ACTIVATE");
    }

    public Map<String, Object> rollbackModel(String adminUser) {
        Path root = trainerRoot();
        Map<String, Object> reg = readActiveModelRegistry(root);
        String previous = String.valueOf(reg.getOrDefault("previousModel", ""));
        if (previous.isBlank() || "null".equals(previous)) {
            throw new IllegalStateException("Chưa có phiên bản model trước đó để rollback.");
        }
        String current = ollamaProvider.getActiveEduRepoModel();
        ollamaProvider.setActiveEduRepoModel(previous);
        return saveActiveModelRegistry(root, previous, current, adminUser, "ROLLBACK");
    }

    public Map<String, Object> updateProcessingMode(String rawMode, String adminUser) {
        AiProcessingMode parsed = AiProcessingMode.parseOrDefault(rawMode, null);
        if (parsed == null) {
            throw new IllegalArgumentException("Chế độ AI không hợp lệ (chỉ hỗ trợ LOCAL, HYBRID, ADVANCED).");
        }
        AiProcessingMode updated = policyService.updateMode(parsed, adminUser);
        return Map.of("processingMode", updated.name(), "updatedBy", adminUser, "updatedAt", Instant.now().toString());
    }

    private List<List<String>> buildSafeCommandPipeline(Path root, Path pythonExe, String action,
                                                        String version, String baseModel, int epochs,
                                                        int maxSeq, int loraR, double lr, boolean resume) {
        String py = pythonExe.toString();
        return switch (action) {
            case "check_env" -> List.of(List.of(py, "scripts/check_environment.py"));
            case "rebuild_dataset" -> List.of(
                    List.of(py, "scripts/export_dataset.py"),
                    List.of(py, "scripts/clean_dataset.py"),
                    List.of(py, "scripts/validate_dataset.py")
            );
            case "smoke_train" -> List.of(List.of(
                    py, "scripts/train_qlora.py", "--smoke",
                    "--model", baseModel,
                    "--max-seq-length", String.valueOf(maxSeq),
                    "--lora-r", String.valueOf(loraR)
            ));
            case "train_v1" -> {
                List<String> cmd = new ArrayList<>(List.of(
                        py, "scripts/train_qlora.py",
                        "--version", version,
                        "--model", baseModel,
                        "--epochs", String.valueOf(epochs),
                        "--max-seq-length", String.valueOf(maxSeq),
                        "--lora-r", String.valueOf(loraR),
                        "--learning-rate", String.valueOf(lr)
                ));
                if (resume) cmd.add("--resume");
                yield List.of(cmd);
            }
            case "evaluate" -> List.of(List.of(py, "scripts/evaluate_model.py", "--version", version));
            case "publish_ollama" -> List.of(
                    List.of(py, "scripts/merge_adapter.py",
                            "--adapter", "adapters/edurepo-ai-" + version,
                            "--out", "models/merged/edurepo-ai-" + version),
                    List.of(py, "scripts/export_gguf.py",
                            "--merged", "models/merged/edurepo-ai-" + version,
                            "--name", "edurepo-ai-" + version),
                    List.of(py, "scripts/register_ollama.py",
                            "--model-tag", "edurepo-ai:" + version,
                            "--merged", "models/merged/edurepo-ai-" + version)
            );
            default -> throw new IllegalArgumentException("Unsupported action: " + action);
        };
    }

    private void executePipeline(Path root, String jobId, String action, String version, List<List<String>> steps) {
        boolean allOk = true;
        String errorSummary = null;
        try {
            for (List<String> cmd : steps) {
                appendLog("[STEP] " + String.join(" ", cmd.subList(1, cmd.size())));
                ProcessBuilder pb = new ProcessBuilder(cmd);
                pb.directory(root.toFile());
                pb.redirectErrorStream(true);
                Process proc = pb.start();
                activeProcess.set(proc);
                try (BufferedReader br = new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        appendLog(line);
                    }
                }
                int exit = proc.waitFor();
                activeProcess.set(null);
                if (exit != 0) {
                    allOk = false;
                    errorSummary = "Bước thất bại với exit code " + exit;
                    appendLog("[ERROR] " + errorSummary);
                    break;
                }
            }
        } catch (Exception ex) {
            allOk = false;
            errorSummary = ex.getMessage();
            appendLog("[ERROR] Ngoại lệ chạy job: " + errorSummary);
        } finally {
            activeProcess.set(null);
            Map<String, Object> done = new LinkedHashMap<>(activeJobMeta.get());
            done.put("status", allOk ? "COMPLETED" : "FAILED");
            done.put("finishedAt", Instant.now().toString());
            if (errorSummary != null) done.put("error", errorSummary);
            activeJobMeta.set(done);
            gpuJobRunning.set(false);
        }
    }

    private Map<String, Object> queryLiveHardware(Path root) {
        Map<String, Object> hw = new LinkedHashMap<>();
        Runtime rt = Runtime.getRuntime();
        hw.put("jvmUsedMb", (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024));
        hw.put("jvmMaxMb", rt.maxMemory() / (1024 * 1024));
        try {
            Process proc = new ProcessBuilder("nvidia-smi",
                    "--query-gpu=name,driver_version,memory.total,memory.used,memory.free,temperature.gpu",
                    "--format=csv,noheader,nounits").start();
            if (proc.waitFor(3, TimeUnit.SECONDS) && proc.exitValue() == 0) {
                String line = new String(proc.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
                String[] parts = line.split(",");
                if (parts.length >= 6) {
                    hw.put("gpuName", parts[0].strip());
                    hw.put("driverVersion", parts[1].strip());
                    hw.put("vramTotalMb", parseDoubleSafe(parts[2]));
                    hw.put("vramUsedMb", parseDoubleSafe(parts[3]));
                    hw.put("vramFreeMb", parseDoubleSafe(parts[4]));
                    hw.put("gpuTempC", parseDoubleSafe(parts[5]));
                }
            }
        } catch (Exception ignored) {}
        Map<String, Object> envReport = readJsonFile(root.resolve("reports/environment_check.json"));
        if (envReport != null) {
            hw.put("environmentCheck", envReport);
        }
        return hw;
    }

    private Map<String, Object> queryOllamaStatus() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("enabled", ollamaProvider.isEnabled());
        out.put("baseUrl", properties.getOllamaBaseUrl());
        out.put("activeEduRepoModel", ollamaProvider.getActiveEduRepoModel());
        out.put("generalModel", properties.getOllamaGeneralModel());
        out.put("embeddingModel", properties.getOllamaEmbeddingModel());
        List<String> installed = ollamaProvider.listInstalledModels(true);
        out.put("healthy", !installed.isEmpty());
        out.put("installedModels", installed);
        return out;
    }

    private Map<String, Object> readDatasetOverview(Path root) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("exportSummary", readJsonFile(root.resolve("reports/export_summary.json")));
        out.put("cleanSummary", readJsonFile(root.resolve("reports/clean_summary.json")));
        out.put("validationReport", readJsonFile(root.resolve("reports/dataset_validation.json")));
        out.put("pendingQueueCount", readJsonlList(root.resolve("datasets/processed/review_queue.jsonl"), 500)
                .stream().filter(m -> "PENDING".equals(m.get("status"))).count());
        return out;
    }

    private List<Map<String, Object>> readLatestLossSeries(Path root) {
        Path logsDir = root.resolve("logs");
        if (!Files.isDirectory(logsDir)) return List.of();
        try (var stream = Files.list(logsDir)) {
            Optional<Path> latest = stream
                    .filter(p -> p.getFileName().toString().startsWith("training_metrics_") && p.getFileName().toString().endsWith(".jsonl"))
                    .max(Comparator.comparingLong(p -> p.toFile().lastModified()));
            return latest.map(p -> readJsonlList(p, 500)).orElse(List.of());
        } catch (Exception ex) {
            return List.of();
        }
    }

    private List<Map<String, Object>> readBenchmarks(Path root) {
        Path repDir = root.resolve("reports");
        if (!Files.isDirectory(repDir)) return List.of();
        List<Map<String, Object>> list = new ArrayList<>();
        try (var stream = Files.list(repDir)) {
            stream.filter(p -> p.getFileName().toString().startsWith("evaluation_") && p.getFileName().toString().endsWith(".json"))
                    .sorted()
                    .forEach(p -> {
                        Map<String, Object> m = readJsonFile(p);
                        if (m != null) list.add(m);
                    });
        } catch (Exception ignored) {}
        return list;
    }

    private List<Map<String, Object>> listModelVersions(Path root) {
        Path adaptersDir = root.resolve("adapters");
        if (!Files.isDirectory(adaptersDir)) return List.of();
        List<Map<String, Object>> list = new ArrayList<>();
        try (var stream = Files.list(adaptersDir)) {
            stream.filter(Files::isDirectory).sorted().forEach(dir -> {
                Map<String, Object> m = readJsonFile(dir.resolve("adapter_manifest.json"));
                if (m != null) {
                    Map<String, Object> compact = new LinkedHashMap<>();
                    compact.put("folder", dir.getFileName().toString());
                    compact.put("version", m.get("version"));
                    compact.put("baseModel", m.get("base_model"));
                    compact.put("smokeTest", m.get("smoke_test"));
                    compact.put("trainLoss", m.get("train_loss"));
                    compact.put("evalLoss", m.get("eval_loss"));
                    compact.put("peakVramMb", m.get("peak_vram_mb"));
                    compact.put("durationSec", m.get("duration_sec"));
                    compact.put("completedAt", m.get("completed_at_utc"));
                    list.add(compact);
                }
            });
        } catch (Exception ignored) {}
        return list;
    }

    private Map<String, Object> readActiveModelRegistry(Path root) {
        Map<String, Object> existing = readJsonFile(root.resolve("reports/active_model_registry.json"));
        if (existing != null) return existing;
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("activeModel", ollamaProvider.getActiveEduRepoModel());
        def.put("previousModel", properties.getOllamaGeneralModel());
        def.put("updatedBy", "default");
        return def;
    }

    private Map<String, Object> saveActiveModelRegistry(Path root, String active, String previous, String actor, String action) {
        Map<String, Object> reg = new LinkedHashMap<>();
        reg.put("activeModel", active);
        reg.put("previousModel", previous);
        reg.put("lastAction", action);
        reg.put("updatedBy", actor);
        reg.put("updatedAt", Instant.now().toString());
        try {
            Path p = root.resolve("reports/active_model_registry.json");
            Files.createDirectories(p.getParent());
            Files.writeString(p, json.writerWithDefaultPrettyPrinter().writeValueAsString(reg), StandardCharsets.UTF_8);
        } catch (Exception ex) {
            log.warn("Failed saving active model registry: {}", ex.getMessage());
        }
        return reg;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> readJsonFile(Path path) {
        if (!Files.isRegularFile(path)) return null;
        try {
            JsonNode node = json.readTree(Files.readString(path, StandardCharsets.UTF_8));
            return json.convertValue(node, LinkedHashMap.class);
        } catch (Exception ex) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> readJsonlList(Path path, int maxRows) {
        if (!Files.isRegularFile(path)) return List.of();
        List<Map<String, Object>> out = new ArrayList<>();
        try {
            for (String line : Files.readAllLines(path, StandardCharsets.UTF_8)) {
                if (line.isBlank()) continue;
                out.add(json.convertValue(json.readTree(line), LinkedHashMap.class));
                if (out.size() >= maxRows) break;
            }
        } catch (Exception ignored) {}
        return out;
    }

    private Path resolveTrainerPython(Path root) {
        Path win = root.resolve(".venv/Scripts/python.exe");
        if (Files.isRegularFile(win)) return win;
        return root.resolve(".venv/bin/python");
    }

    private void appendLog(String line) {
        liveLogRing.addLast(line);
        while (liveLogRing.size() > 150) {
            liveLogRing.pollFirst();
        }
    }

    private static double parseDoubleSafe(String raw) {
        try { return Double.parseDouble(raw.strip()); } catch (Exception ex) { return 0.0; }
    }
}
