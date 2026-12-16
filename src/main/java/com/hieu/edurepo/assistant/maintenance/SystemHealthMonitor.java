package com.hieu.edurepo.assistant.maintenance;

import com.hieu.edurepo.assistant.maintenance.MaintenanceModels.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.time.Instant;
import java.util.*;

/**
 * Unified System Health Monitor &amp; 100-point Health Score Aggregator (§13).
 *
 * <p>Guarantees:
 * <ul>
 *   <li>Computes weighted score across all 9 real component monitors.</li>
 *   <li>NEVER counts unmeasured/UNAVAILABLE components as 100% — displays {@code coveragePercent} separately.</li>
 *   <li>NEVER returns {@code HEALTHY} when no real monitoring data has been collected ({@code NOT_COLLECTED}).</li>
 *   <li>Elevates grade to {@code CRITICAL} whenever any critical failure occurs (DB disconnect, missing files,
 *       corrupt embeddings, critical resource exhaustion) regardless of raw weighted score.</li>
 * </ul>
 */
@Service
public class SystemHealthMonitor {

    private final MaintenancePolicy policy;
    private final RagHealthMonitor ragMonitor;
    private final DocumentHealthMonitor documentMonitor;
    private final ChunkHealthMonitor chunkMonitor;
    private final EmbeddingHealthMonitor embeddingMonitor;
    private final DatabaseHealthMonitor databaseMonitor;
    private final MemoryHealthMonitor memoryMonitor;
    private final CacheHealthMonitor cacheMonitor;
    private final ChatApiHealthMonitor chatApiMonitor;
    private final ResourceHealthMonitor resourceMonitor;

    private volatile SystemHealthSnapshot latestSnapshot = null;

    @Autowired
    public SystemHealthMonitor(
            MaintenancePolicy policy,
            RagHealthMonitor ragMonitor,
            DocumentHealthMonitor documentMonitor,
            ChunkHealthMonitor chunkMonitor,
            EmbeddingHealthMonitor embeddingMonitor,
            DatabaseHealthMonitor databaseMonitor,
            MemoryHealthMonitor memoryMonitor,
            CacheHealthMonitor cacheMonitor,
            ChatApiHealthMonitor chatApiMonitor,
            ResourceHealthMonitor resourceMonitor
    ) {
        this.policy = policy;
        this.ragMonitor = ragMonitor;
        this.documentMonitor = documentMonitor;
        this.chunkMonitor = chunkMonitor;
        this.embeddingMonitor = embeddingMonitor;
        this.databaseMonitor = databaseMonitor;
        this.memoryMonitor = memoryMonitor;
        this.cacheMonitor = cacheMonitor;
        this.chatApiMonitor = chatApiMonitor;
        this.resourceMonitor = resourceMonitor;
    }

    /** Quick lightweight check: DB + ChatApi + Resource + Memory + Cache (safe while chatbot serves users). */
    public SystemHealthSnapshot runQuickCheck() {
        List<ComponentHealthResult> results = List.of(
                databaseMonitor.inspect(),
                chatApiMonitor.inspect(false),
                resourceMonitor.inspect(),
                memoryMonitor.inspect(),
                cacheMonitor.inspect()
        );
        SystemHealthSnapshot snap = aggregate(results);
        this.latestSnapshot = snap;
        return snap;
    }

    /** Full 9-component inspection across the entire EduRepo AI stack. */
    public SystemHealthSnapshot runFullCheck(Path storageBaseDir, boolean includeChatApiSmoke) {
        List<ComponentHealthResult> results = List.of(
                ragMonitor.inspect(),
                documentMonitor.inspect(storageBaseDir),
                chunkMonitor.inspect(),
                embeddingMonitor.inspect(),
                databaseMonitor.inspect(),
                memoryMonitor.inspect(),
                cacheMonitor.inspect(),
                chatApiMonitor.inspect(includeChatApiSmoke),
                resourceMonitor.inspect()
        );
        SystemHealthSnapshot snap = aggregate(results);
        this.latestSnapshot = snap;
        return snap;
    }

    /** Aggregates any subset or complete set of 9 monitor outputs into a deterministic Health Snapshot (§13). */
    public SystemHealthSnapshot aggregate(Collection<ComponentHealthResult> results) {
        String now = Instant.now().toString();
        Map<HealthComponent, ComponentHealthResult> byComp = new EnumMap<>(HealthComponent.class);
        if (results != null) {
            for (ComponentHealthResult r : results) {
                if (r != null && r.component() != null) byComp.put(r.component(), r);
            }
        }
        // Fill unmeasured placeholders for any component not present (NEVER treated as 100%!)
        for (HealthComponent hc : HealthComponent.values()) {
            byComp.computeIfAbsent(hc, c -> new ComponentHealthResult(
                    c, false, -1.0, policy.weightOf(c), 0.0, false, null,
                    "NOT_COLLECTED", Map.of(), List.of(), now));
        }

        double totalConfigWeight = policy.totalConfiguredWeight();
        double measuredWeight = 0.0;
        double earnedWeightedPoints = 0.0;
        boolean criticalOverride = false;
        List<String> critReasons = new ArrayList<>();
        List<MaintenanceFinding> allFindings = new ArrayList<>();

        for (HealthComponent hc : HealthComponent.values()) {
            ComponentHealthResult r = byComp.get(hc);
            double w = policy.weightOf(hc);
            if (r.measured() && r.scorePercent() >= 0.0) {
                measuredWeight += w;
                earnedWeightedPoints += (Math.max(0.0, Math.min(100.0, r.scorePercent())) * w) / 100.0;
            }
            if (r.criticalCondition()) {
                criticalOverride = true;
                if (r.criticalReason() != null && !r.criticalReason().isBlank()) {
                    critReasons.add(hc.name() + ": " + r.criticalReason());
                }
            }
            if (r.findings() != null) allFindings.addAll(r.findings());
        }

        boolean dataCollected = measuredWeight > 0.0;
        double coveragePct = totalConfigWeight <= 0.0 ? 0.0 : Math.round((measuredWeight * 1000.0) / totalConfigWeight) / 10.0;
        // Score normalized over MEASURED weight only (unmeasured components never inflate score to 100%!)
        double normalizedScore = dataCollected
                ? Math.round(((earnedWeightedPoints * 100.0) / measuredWeight) * 10.0) / 10.0
                : 0.0;
        HealthGrade grade = policy.classifyScore(normalizedScore, dataCollected, criticalOverride);

        return new SystemHealthSnapshot(
                "snap_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12),
                dataCollected,
                normalizedScore,
                grade,
                coveragePct,
                criticalOverride,
                critReasons.isEmpty() ? null : String.join(" | ", critReasons),
                Collections.unmodifiableMap(byComp),
                List.copyOf(allFindings),
                now
        );
    }

    public Optional<SystemHealthSnapshot> getLatestSnapshot() {
        return Optional.ofNullable(latestSnapshot);
    }

    /** Returns an explicit NOT_COLLECTED snapshot before the first real health check runs (§21). */
    public SystemHealthSnapshot getLatestOrNotCollected() {
        if (latestSnapshot != null) return latestSnapshot;
        return aggregate(List.of());
    }
}
