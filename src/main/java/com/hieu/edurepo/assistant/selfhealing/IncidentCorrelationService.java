package com.hieu.edurepo.assistant.selfhealing;

import com.hieu.edurepo.assistant.selfhealing.SelfHealingModels.*;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * Incident Correlation Engine (§6).
 *
 * <p>Uses Error Fingerprint, Dependency Mapping, Affected Resource, Service Name, Error Code,
 * and Time Window to correlate cascading failures (e.g., ChatApi down causing Chatbot, Reflection,
 * Knowledge, and Night Agent to fail) into a single root incident — preventing Incident Storm
 * and Recovery Storm while NEVER merging unrelated failures that merely share a generic exception text.</p>
 */
@Service
public class IncidentCorrelationService {

    /** Root infrastructure service -> downstream dependent components. */
    private static final Map<String, Set<String>> DEPENDENCY_MAP = Map.of(
            "CHAT_API", Set.of("CHAT_API", "CHATBOT", "CHAT_AGENT", "REFLECTION", "REFLECTION_AGENT", "KNOWLEDGE", "KNOWLEDGE_AGENT", "NIGHT_AGENT"),
            "MYSQL", Set.of("MYSQL", "DATABASE", "RAG", "INDEXING", "MEMORY", "MEMORY_AGENT", "SCHEDULER", "CACHE", "KNOWLEDGE", "NIGHT_AGENT"),
            "GPU_VRAM", Set.of("GPU", "GPU_VRAM", "CHAT_API", "EMBEDDING", "OCR", "TRAINING"),
            "DISK", Set.of("DISK", "STORAGE", "INDEXING", "BACKUP", "EXPORT", "NIGHT_AGENT")
    );

    public record CorrelationDecision(
            boolean mergeIntoExisting,
            boolean reopenedRecurrence,
            String targetIncidentId,
            String correlationId,
            String rootCauseCandidate,
            String reasonVi
    ) {}

    /**
     * Evaluates incoming classified signal against active and recently resolved incidents.
     *
     * <p>Rules:
     * <ol>
     *   <li>Exact fingerprint match against an active incident within window -> deduplicate/merge.</li>
     *   <li>Exact fingerprint match against a {@code RESOLVED} incident -> flag as {@code REOPENED} recurrence (§16).</li>
     *   <li>Shared root infrastructure dependency (e.g. CHAT_API_FAILURE across CHATBOT + REFLECTION + KNOWLEDGE + NIGHT_AGENT)
     *       within correlation window -> correlate under the same {@code correlationId} and merge storm!</li>
     *   <li>Independent resources (e.g. different documentIds or unrelated services with generic IllegalStateException) -> NEVER merge!</li>
     * </ol>
     */
    public CorrelationDecision correlate(
            IncidentSignal signal,
            IncidentType type,
            String fingerprint,
            Collection<IncidentRecord> existingIncidents,
            long windowSeconds,
            Instant now
    ) {
        String rootCandidate = detectRootCauseCandidate(signal, type);

        // 1. Exact fingerprint match against active (non-resolved/dismissed) incidents inside window
        for (IncidentRecord existing : existingIncidents) {
            if (isActive(existing.status()) && fingerprint.equals(existing.errorFingerprint())) {
                if (withinWindow(existing.lastDetectedAtUtc(), now, windowSeconds)) {
                    return new CorrelationDecision(
                            true, false, existing.incidentId(), existing.correlationId(),
                            rootCandidate, "Gộp tín hiệu trùng Error Fingerprint trong cửa sổ " + windowSeconds + "s.");
                }
            }
        }

        // 2. Cascading dependency correlation (only when both share a real upstream root infrastructure cause)
        if (!"LOCAL_COMPONENT".equals(rootCandidate)) {
            for (IncidentRecord existing : existingIncidents) {
                if (!isActive(existing.status())) continue;
                if (!withinWindow(existing.lastDetectedAtUtc(), now, windowSeconds)) continue;
                String existingRoot = detectRootCauseCandidateFromIncident(existing);
                if (rootCandidate.equals(existingRoot) && isDependentComponent(rootCandidate, signal.sourceComponent())) {
                    // Never merge if they target completely distinct documents for doc-scoped errors
                    if (signal.documentId() != null && existing.documentId() != null
                            && !Objects.equals(signal.documentId(), existing.documentId())) {
                        continue;
                    }
                    return new CorrelationDecision(
                            true, false, existing.incidentId(), existing.correlationId(),
                            rootCandidate,
                            "Gộp lỗi dây chuyền có chung nguyên nhân gốc (" + rootCandidate + ") để ngăn Recovery Storm.");
                }
            }
        }

        // 3. Recurrence check: exact fingerprint previously RESOLVED (§16 — must record recurrence, never hide!)
        for (IncidentRecord existing : existingIncidents) {
            if (existing.status() == IncidentStatus.RESOLVED && fingerprint.equals(existing.errorFingerprint())) {
                return new CorrelationDecision(
                        false, true, existing.incidentId(), existing.correlationId(),
                        rootCandidate, "Phát hiện sự cố tái phát từ sự cố đã RESOLVED: " + existing.incidentId());
            }
        }

        // 4. Independent incident -> fresh correlationId
        String corrId = "corr_" + UUID.randomUUID().toString().substring(0, 10);
        return new CorrelationDecision(
                false, false, null, corrId, rootCandidate, "Sự cố độc lập mới.");
    }

    public String detectRootCauseCandidate(IncidentSignal signal, IncidentType type) {
        String combined = (norm(signal.errorCode()) + " " + norm(signal.message()) + " " + norm(signal.sourceComponent()));
        if (type == IncidentType.CHAT_API_FAILURE || combined.contains("CHAT_API")) return "CHAT_API";
        if (type == IncidentType.DATABASE_FAILURE && !combined.contains("DEADLOCK")) return "MYSQL";
        if (combined.contains("GPU_OOM") || combined.contains("CUDA_OOM") || combined.contains("VRAM")) return "GPU_VRAM";
        if (combined.contains("DISK_FULL") || combined.contains("DISK_PRESSURE")) return "DISK";
        return "LOCAL_COMPONENT";
    }

    private String detectRootCauseCandidateFromIncident(IncidentRecord inc) {
        String combined = norm(inc.errorCode()) + " " + norm(inc.sanitizedMessage()) + " " + norm(inc.sourceComponent());
        if (inc.incidentType() == IncidentType.CHAT_API_FAILURE || combined.contains("CHAT_API")) return "CHAT_API";
        if (inc.incidentType() == IncidentType.DATABASE_FAILURE && !combined.contains("DEADLOCK")) return "MYSQL";
        if (combined.contains("GPU_OOM") || combined.contains("CUDA_OOM") || combined.contains("VRAM")) return "GPU_VRAM";
        if (combined.contains("DISK_FULL") || combined.contains("DISK_PRESSURE")) return "DISK";
        return "LOCAL_COMPONENT";
    }

    private boolean isDependentComponent(String rootCandidate, String component) {
        Set<String> deps = DEPENDENCY_MAP.get(rootCandidate);
        if (deps == null) return false;
        String c = norm(component);
        for (String d : deps) {
            if (c.contains(d) || d.contains(c)) return true;
        }
        return false;
    }

    private static boolean isActive(IncidentStatus status) {
        return status != IncidentStatus.RESOLVED && status != IncidentStatus.DISMISSED;
    }

    private static boolean withinWindow(String lastUtc, Instant now, long windowSeconds) {
        try {
            Instant last = Instant.parse(lastUtc);
            return Math.abs(Duration.between(last, now).getSeconds()) <= windowSeconds;
        } catch (Exception ex) {
            return true;
        }
    }

    private static String norm(String s) {
        return s == null ? "" : s.strip().toUpperCase(Locale.ROOT);
    }
}
