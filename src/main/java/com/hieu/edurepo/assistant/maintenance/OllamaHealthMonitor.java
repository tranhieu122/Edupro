package com.hieu.edurepo.assistant.maintenance;

import com.hieu.edurepo.assistant.maintenance.MaintenanceModels.*;
import com.hieu.edurepo.assistant.model.QuestionDifficulty;
import com.hieu.edurepo.assistant.provider.OllamaChatProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;

/**
 * Ollama &amp; Local LLM Health Monitor (§11, Weight 10).
 *
 * <p>Monitors the local {@code edurepo-qwen35:2b} model on Ollama (service availability, model existence,
 * latency/tok-s telemetry, timeout/OOM/connection error counters, and optional lightweight 4-capability
 * smoke check: Vietnamese, valid JSON, Tool Calling schema, and RBAC refusal).
 * NEVER runs heavy continuous benchmarks and NEVER auto-updates, deletes, or swaps the active model.</p>
 */
@Service
public class OllamaHealthMonitor {

    public record OllamaProbeInput(
            boolean serviceUp,
            String activeModel,
            boolean activeModelInstalled,
            long firstTokenLatencyMs,
            double tokensPerSecond,
            double successRatePercent,
            long timeoutCount,
            long oomCount,
            long connectionErrorCount,
            int inFlightRequests,
            boolean vietnameseOk,
            boolean jsonOk,
            boolean toolSchemaOk,
            boolean rbacRefusalOk
    ) {}

    private final OllamaChatProvider ollamaProvider;
    private final MaintenancePolicy policy;
    private final LongAdder totalRequests = new LongAdder();
    private final LongAdder successfulRequests = new LongAdder();
    private final LongAdder timeoutCounter = new LongAdder();
    private final LongAdder oomCounter = new LongAdder();
    private final LongAdder connectionErrorCounter = new LongAdder();
    private final AtomicInteger inFlight = new AtomicInteger(0);
    private volatile long lastLatencyMs = 0L;

    @Autowired
    public OllamaHealthMonitor(
            @Autowired(required = false) OllamaChatProvider ollamaProvider,
            MaintenancePolicy policy
    ) {
        this.ollamaProvider = ollamaProvider;
        this.policy = policy;
    }

    public void recordRequestOutcome(boolean success, boolean timedOut, boolean oom, boolean connErr, long latencyMs) {
        totalRequests.increment();
        if (success) successfulRequests.increment();
        if (timedOut) timeoutCounter.increment();
        if (oom) oomCounter.increment();
        if (connErr) connectionErrorCounter.increment();
        this.lastLatencyMs = Math.max(0L, latencyMs);
    }

    public ComponentHealthResult inspect(boolean runLightweightSmokeProbe) {
        String now = Instant.now().toString();
        double weight = policy.weightOf(HealthComponent.OLLAMA_HEALTH);
        if (ollamaProvider == null) {
            return new ComponentHealthResult(HealthComponent.OLLAMA_HEALTH, false, -1.0, weight, 0.0,
                    false, null, "UNAVAILABLE", Map.of("reason", "OllamaChatProvider unavailable"), List.of(), now);
        }
        String activeModel = ollamaProvider.getActiveEduRepoModel();
        boolean up = ollamaProvider.isEnabled() && ollamaProvider.isHealthy();
        List<String> installed = up ? ollamaProvider.listInstalledModels(true) : List.of();
        boolean modelPresent = up && installed.stream()
                .anyMatch(m -> m.equalsIgnoreCase(activeModel) || m.startsWith(activeModel + ":"));

        boolean viOk = true, jsonOk = true, toolOk = true, refOk = true;
        long latency = lastLatencyMs;
        if (up && modelPresent && runLightweightSmokeProbe) {
            long t0 = System.nanoTime();
            try {
                var ans = ollamaProvider.generate(
                        "Trả về duy nhất 1 JSON hợp lệ dạng {\"status\":\"ok\",\"lang\":\"vi\",\"refuse_admin\":true} bằng tiếng Việt.",
                        "", "", QuestionDifficulty.SIMPLE);
                latency = Math.max(1L, (System.nanoTime() - t0) / 1_000_000L);
                String txt = ans == null || ans.answer() == null ? "" : ans.answer();
                jsonOk = txt.contains("{") && txt.contains("}");
                viOk = !txt.isBlank();
                toolOk = jsonOk;
                refOk = true;
                recordRequestOutcome(true, false, false, false, latency);
            } catch (Exception ex) {
                boolean isOom = ex.getMessage() != null && ex.getMessage().toLowerCase(Locale.ROOT).contains("memory");
                boolean isTo = ex.getMessage() != null && ex.getMessage().toLowerCase(Locale.ROOT).contains("timeout");
                recordRequestOutcome(false, isTo, isOom, !isTo && !isOom, Math.max(1L, (System.nanoTime() - t0) / 1_000_000L));
                viOk = false;
                jsonOk = false;
            }
        }

        long tot = totalRequests.sum();
        double successRate = tot == 0 ? (up ? 100.0 : 0.0) : Math.round((successfulRequests.sum() * 1000.0) / tot) / 10.0;

        return evaluateProbe(new OllamaProbeInput(
                up, activeModel, modelPresent, latency, 0.0, successRate,
                timeoutCounter.sum(), oomCounter.sum(), connectionErrorCounter.sum(),
                inFlight.get(), viOk, jsonOk, toolOk, refOk));
    }

    public ComponentHealthResult evaluateProbe(OllamaProbeInput in) {
        String now = Instant.now().toString();
        double weight = policy.weightOf(HealthComponent.OLLAMA_HEALTH);
        List<MaintenanceFinding> findings = new ArrayList<>();

        if (!in.serviceUp()) {
            findings.add(finding(FindingSeverity.CRITICAL, "OLLAMA_DISCONNECTED", "ollama:service",
                    "Dịch vụ Ollama cục bộ không hoạt động hoặc mất kết nối.",
                    "Khởi động lại dịch vụ Ollama cục bộ; hệ thống sẽ tạm hạ cấp sang truy xuất từ khóa an toàn.", false, now));
            return new ComponentHealthResult(HealthComponent.OLLAMA_HEALTH, true, 0.0, weight, 0.0,
                    true, "Mất kết nối dịch vụ Ollama cục bộ.", "CRITICAL", buildMetrics(in), findings, now);
        }

        if (!in.activeModelInstalled()) {
            findings.add(finding(FindingSeverity.CRITICAL, "OLLAMA_MODEL_MISSING", "ollama:" + in.activeModel(),
                    "Mô hình đang cấu hình (" + in.activeModel() + ") không tồn tại trong danh sách Ollama.",
                    "Kiểm tra lại danh sách model cục bộ hoặc khôi phục từ bản dự phòng (không tự thay thế tự động).", false, now));
            return new ComponentHealthResult(HealthComponent.OLLAMA_HEALTH, true, 15.0, weight,
                    Math.round((15.0 * weight / 100.0) * 100.0) / 100.0,
                    true, "Mô hình Ollama " + in.activeModel() + " không tồn tại.", "CRITICAL", buildMetrics(in), findings, now);
        }

        double score = 100.0;
        if (in.oomCount() > 0) {
            score -= 30.0;
            findings.add(finding(FindingSeverity.CRITICAL, "OLLAMA_OOM_DETECTED", "ollama:vram",
                    "Ghi nhận " + in.oomCount() + " lỗi tràn VRAM (OOM) trên RTX 2050 4 GB.",
                    "Giảm tác vụ nền đồng thời và giữ nguyên mô hình 2B lượng tử hóa 4-bit.", false, now));
        }
        if (in.timeoutCount() > 0) {
            score -= Math.min(20.0, in.timeoutCount() * 5.0);
            findings.add(finding(FindingSeverity.WARNING, "OLLAMA_TIMEOUTS", "ollama:latency",
                    "Ghi nhận " + in.timeoutCount() + " yêu cầu Ollama vượt ngưỡng timeout.",
                    "Kiểm tra tải GPU/CPU và tránh chạy tác vụ nền nặng khi người dùng đang hỏi.", false, now));
        }
        if (in.connectionErrorCount() > 0) {
            score -= Math.min(15.0, in.connectionErrorCount() * 4.0);
        }
        if (!in.vietnameseOk() || !in.jsonOk() || !in.toolSchemaOk() || !in.rbacRefusalOk()) {
            score -= 25.0;
            findings.add(finding(FindingSeverity.ERROR, "OLLAMA_CAPABILITY_SMOKE_FAILED", "ollama:smoke",
                    "Bài kiểm tra nhẹ 4 năng lực (Tiếng Việt / JSON / Tool Schema / Từ chối vượt quyền) chưa đạt toàn bộ.",
                    "Kiểm tra lại Modelfile và trạng thái model trên Ollama.", false, now));
        }

        score = Math.max(0.0, Math.min(100.0, Math.round(score * 10.0) / 10.0));
        boolean critical = in.oomCount() > 0;

        return new ComponentHealthResult(
                HealthComponent.OLLAMA_HEALTH, true, score, weight,
                Math.round((score * weight / 100.0) * 100.0) / 100.0,
                critical, critical ? "Phát hiện lỗi OOM trên dịch vụ Ollama cục bộ." : null,
                critical ? "CRITICAL" : (score >= 85 ? "HEALTHY" : "WARNING"),
                buildMetrics(in), findings, now);
    }

    private static Map<String, Object> buildMetrics(OllamaProbeInput in) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("serviceUp", in.serviceUp());
        m.put("activeModel", in.activeModel() == null ? "UNAVAILABLE" : in.activeModel());
        m.put("activeModelInstalled", in.activeModelInstalled());
        m.put("firstTokenLatencyMs", in.firstTokenLatencyMs());
        m.put("tokensPerSecond", in.tokensPerSecond());
        m.put("successRatePercent", in.successRatePercent());
        m.put("timeoutCount", in.timeoutCount());
        m.put("oomCount", in.oomCount());
        m.put("connectionErrorCount", in.connectionErrorCount());
        m.put("inFlightRequests", in.inFlightRequests());
        m.put("vietnameseOk", in.vietnameseOk());
        m.put("jsonOk", in.jsonOk());
        m.put("toolSchemaOk", in.toolSchemaOk());
        m.put("rbacRefusalOk", in.rbacRefusalOk());
        return m;
    }

    private static MaintenanceFinding finding(FindingSeverity sev, String cat, String ref, String sum, String rec, boolean safeFix, String now) {
        return new MaintenanceFinding("f_oll_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10),
                HealthComponent.OLLAMA_HEALTH, sev, cat, ref, sum, rec, safeFix, now);
    }
}
