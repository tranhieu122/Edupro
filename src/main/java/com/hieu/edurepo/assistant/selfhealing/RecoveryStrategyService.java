package com.hieu.edurepo.assistant.selfhealing;

import com.hieu.edurepo.assistant.scheduler.SchedulerModels.TaskResourceClass;
import com.hieu.edurepo.assistant.selfhealing.SelfHealingModels.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Recovery Strategy Selection Engine (§10).
 *
 * <p>Ranks approved playbooks by: low risk, evidence/subCategory match, rollback reversibility,
 * low resource footprint, minimal chatbot impact, and verified historical success rate —
 * NEVER picking a playbook solely because it succeeded once in the past without validating current status.</p>
 */
@Service
public class RecoveryStrategyService {

    private final RecoveryPlaybookRegistry registry;
    private final SelfHealingPolicy policy;
    /** Tracks [attempts, verifiedSuccesses] per playbookId for history-informed ranking. */
    private final ConcurrentHashMap<String, int[]> historicalStats = new ConcurrentHashMap<>();

    @Autowired
    public RecoveryStrategyService(RecoveryPlaybookRegistry registry, SelfHealingPolicy policy) {
        this.registry = registry;
        this.policy = policy;
    }

    public void recordHistoricalOutcome(String playbookId, boolean verifiedSuccess) {
        if (playbookId == null || playbookId.isBlank()) return;
        historicalStats.compute(playbookId, (k, prev) -> {
            int[] arr = prev == null ? new int[2] : prev;
            arr[0]++;
            if (verifiedSuccess) arr[1]++;
            return arr;
        });
    }

    /**
     * Selects up to {@code policy.getMaxStrategies()} distinct ordered candidate playbooks
     * for the given classified incident.
     */
    public List<RecoveryPlaybook> selectStrategies(
            IncidentRecord incident,
            String subCategory,
            Set<String> alreadyTriedPlaybooks
    ) {
        if (incident == null) return List.of();
        if (incident.incidentType() == IncidentType.SECURITY_INCIDENT
                || incident.incidentType() == IncidentType.DATA_INTEGRITY_FAILURE
                || incident.incidentType() == IncidentType.UNKNOWN_FAILURE) {
            return List.of();
        }

        Set<String> excluded = alreadyTriedPlaybooks == null ? Set.of() : alreadyTriedPlaybooks;
        List<RecoveryPlaybook> pool = new ArrayList<>();

        for (RecoveryPlaybook pb : registry.findByIncidentType(incident.incidentType())) {
            if (excluded.contains(pb.playbookId())) continue;
            // Only select executable & approved/active playbooks for automatic planning
            if (!pb.executableHandlerImplemented()) continue;
            if (policy.isRequireApprovedPlaybook() && !pb.status().isAutoExecutable()) continue;
            // When subCategory is identified, require exact match here (vetted fallbacks are added explicitly below!)
            if (subCategory != null && !subCategory.isBlank() && !subCategory.equalsIgnoreCase(pb.subCategory())) {
                continue;
            }
            pool.add(pb);
        }

        // Cross-playbook safe fallback pairing (e.g. PDF extraction -> OCR recovery; Missing embedding -> Indexing recovery)
        addApprovedFallbackIfRelevant(pool, incident, subCategory, excluded);

        pool.sort(Comparator.comparingDouble((RecoveryPlaybook pb) -> scoreCandidate(pb, incident, subCategory)).reversed());

        int limit = Math.max(1, policy.getMaxStrategies());
        return pool.size() <= limit ? List.copyOf(pool) : List.copyOf(pool.subList(0, limit));
    }

    private void addApprovedFallbackIfRelevant(
            List<RecoveryPlaybook> pool,
            IncidentRecord incident,
            String subCategory,
            Set<String> excluded
    ) {
        String fallbackId = switch (subCategory == null ? "" : subCategory) {
            case "PDF_EXTRACTION" -> RecoveryPlaybookRegistry.PB_11_OCR_RECOVERY;
            case "INDEXING_RECOVERY" -> RecoveryPlaybookRegistry.PB_10_PDF_EXTRACTION;
            case "CHAT_API_CONNECTION" -> RecoveryPlaybookRegistry.PB_02_MODEL_LOADING;
            case "GPU_OOM" -> RecoveryPlaybookRegistry.PB_04_RAM_PRESSURE;
            case "RAG_EMPTY_RESULT" -> RecoveryPlaybookRegistry.PB_07_INDEXING_RECOVERY;
            default -> null;
        };
        if (fallbackId == null || excluded.contains(fallbackId)) return;
        boolean alreadyPresent = pool.stream().anyMatch(p -> p.playbookId().equals(fallbackId));
        if (alreadyPresent) return;
        registry.get(fallbackId).ifPresent(pb -> {
            if (pb.executableHandlerImplemented() && pb.status().isAutoExecutable()) {
                pool.add(pb);
            }
        });
    }

    private double scoreCandidate(RecoveryPlaybook pb, IncidentRecord incident, String subCategory) {
        double score = 0.0;
        // 1. Exact subcategory match carries highest weight
        if (subCategory != null && subCategory.equalsIgnoreCase(pb.subCategory())) {
            score += 50.0;
        }
        // 2. Lower risk preferred (§10 priority #1)
        score += switch (pb.riskLevel()) {
            case LOW -> 25.0;
            case MEDIUM -> 15.0;
            case HIGH -> 5.0;
            case CRITICAL -> 0.0;
        };
        // 3. Reversibility preferred (§10 priority #4)
        if (pb.rollbackSupported()) score += 12.0;
        if (!pb.modifiesData()) score += 8.0;
        // 4. Lower resource cost / minimal chatbot impact (§10 priority #5-6)
        if (pb.resourceClass() == TaskResourceClass.CPU_LIGHT) score += 10.0;
        // 5. Historical verified success rate (bounded weight so past success NEVER overrides current fit!)
        int[] stats = historicalStats.get(pb.playbookId());
        if (stats != null && stats[0] > 0) {
            double rate = (double) stats[1] / stats[0];
            score += rate * 10.0;
        }
        return score;
    }
}
