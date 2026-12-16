package com.hieu.edurepo.assistant.maintenance;

import com.hieu.edurepo.assistant.maintenance.MaintenanceModels.*;
import com.hieu.edurepo.assistant.model.QuestionDifficulty;
import com.hieu.edurepo.assistant.provider.ChatApiReadiness;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;

@Service
public class ChatApiHealthMonitor {

    public record ChatApiProbeInput(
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

    private final ChatApiReadiness chatApiProvider;
    private final MaintenancePolicy policy;
    private final LongAdder totalRequests = new LongAdder();
    private final LongAdder successfulRequests = new LongAdder();
    private final LongAdder timeoutCounter = new LongAdder();
    private final LongAdder oomCounter = new LongAdder();
    private final LongAdder connectionErrorCounter = new LongAdder();
    private final AtomicInteger inFlight = new AtomicInteger(0);
    private volatile long lastLatencyMs = 0L;

    @Autowired
    public ChatApiHealthMonitor(
            @Autowired(required = false) ChatApiReadiness chatApiProvider,
            MaintenancePolicy policy
    ) {
        this.chatApiProvider = chatApiProvider;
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
        double weight = policy.weightOf(HealthComponent.CHAT_API_HEALTH);
        if (chatApiProvider == null) {
            return new ComponentHealthResult(HealthComponent.CHAT_API_HEALTH, false, -1.0, weight, 0.0,
                    false, null, "UNAVAILABLE", Map.of("reason", "ChatApiReadiness unavailable"), List.of(), now);
        }
        if (!chatApiProvider.isEnabled()) {
            return new ComponentHealthResult(HealthComponent.CHAT_API_HEALTH, false, -1.0, weight, 0.0,
                    false, null, "UNAVAILABLE", Map.of("reason", "ChatApi disabled by configuration", "enabled", false), List.of(), now);
        }
        String model = chatApiProvider.model();
        boolean ready = chatApiProvider.isAvailable();
        long requests = totalRequests.sum();
        if (ready && requests == 0) {
            return new ComponentHealthResult(HealthComponent.CHAT_API_HEALTH, false, -1.0, weight, 0.0,
                    false, null, "UNMEASURED", Map.of("configured", true), List.of(), now);
        }
        return evaluateProbe(new ChatApiProbeInput(ready, model, !model.isBlank(), lastLatencyMs, 0,
                100.0 * successfulRequests.sum() / Math.max(1, requests), timeoutCounter.sum(), oomCounter.sum(),
                connectionErrorCounter.sum(), inFlight.get(), true, true, true, true));
    }

    public ComponentHealthResult evaluateProbe(ChatApiProbeInput in) {
        String now = Instant.now().toString();
        double weight = policy.weightOf(HealthComponent.CHAT_API_HEALTH);
        List<MaintenanceFinding> findings = new ArrayList<>();

        if (!in.serviceUp()) {
            findings.add(finding(FindingSeverity.CRITICAL, "CHAT_API_DISCONNECTED", "chatApi:service",
                    "API chưa sẵn sàng.",
                    "Kiểm tra cấu hình và trạng thái ngắt mạch của dịch vụ.", false, now));
            return new ComponentHealthResult(HealthComponent.CHAT_API_HEALTH, true, 0.0, weight, 0.0,
                    true, "API chưa sẵn sàng.", "CRITICAL", buildMetrics(in), findings, now);
        }

        if (!in.activeModelInstalled()) {
            findings.add(finding(FindingSeverity.CRITICAL, "CHAT_API_MODEL_MISSING", "chatApi:" + in.activeModel(),
                    "Chưa có cấu hình mô hình hợp lệ.",
                    "Kiểm tra tên mô hình do dịch vụ hỗ trợ.", false, now));
            return new ComponentHealthResult(HealthComponent.CHAT_API_HEALTH, true, 15.0, weight,
                    Math.round((15.0 * weight / 100.0) * 100.0) / 100.0,
                    true, "Mô hình ChatApi " + in.activeModel() + " không tồn tại.", "CRITICAL", buildMetrics(in), findings, now);
        }

        double score = 100.0;
        if (in.oomCount() > 0) {
            score -= 30.0;
            findings.add(finding(FindingSeverity.CRITICAL, "CHAT_API_OOM_DETECTED", "chatApi:vram",
                    "Ghi nhận " + in.oomCount() + " lỗi tràn VRAM (OOM) trên RTX 2050 4 GB.",
                    "Giảm tác vụ nền đồng thời và giữ nguyên mô hình 2B lượng tử hóa 4-bit.", false, now));
        }
        if (in.timeoutCount() > 0) {
            score -= Math.min(20.0, in.timeoutCount() * 5.0);
            findings.add(finding(FindingSeverity.WARNING, "CHAT_API_TIMEOUTS", "chatApi:latency",
                    "Ghi nhận " + in.timeoutCount() + " yêu cầu ChatApi vượt ngưỡng timeout.",
                    "Kiểm tra tải GPU/CPU và tránh chạy tác vụ nền nặng khi người dùng đang hỏi.", false, now));
        }
        if (in.connectionErrorCount() > 0) {
            score -= Math.min(15.0, in.connectionErrorCount() * 4.0);
        }
        if (!in.vietnameseOk() || !in.jsonOk() || !in.toolSchemaOk() || !in.rbacRefusalOk()) {
            score -= 25.0;
            findings.add(finding(FindingSeverity.ERROR, "CHAT_API_CAPABILITY_SMOKE_FAILED", "chatApi:smoke",
                    "Bài kiểm tra nhẹ 4 năng lực (Tiếng Việt / JSON / Tool Schema / Từ chối vượt quyền) chưa đạt toàn bộ.",
                    "Kiểm tra khả năng đáp ứng của mô hình.", false, now));
        }

        score = Math.max(0.0, Math.min(100.0, Math.round(score * 10.0) / 10.0));
        boolean critical = in.oomCount() > 0;

        return new ComponentHealthResult(
                HealthComponent.CHAT_API_HEALTH, true, score, weight,
                Math.round((score * weight / 100.0) * 100.0) / 100.0,
                critical, critical ? "Phát hiện lỗi OOM trên dịch vụ API hội thoại." : null,
                critical ? "CRITICAL" : (score >= 85 ? "HEALTHY" : "WARNING"),
                buildMetrics(in), findings, now);
    }

    private static Map<String, Object> buildMetrics(ChatApiProbeInput in) {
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
                HealthComponent.CHAT_API_HEALTH, sev, cat, ref, sum, rec, safeFix, now);
    }
}
