package com.hieu.edurepo.assistant.selfhealing;

import com.hieu.edurepo.assistant.selfhealing.SelfHealingModels.*;
import org.springframework.stereotype.Service;

import java.util.Locale;

/**
 * Deterministic Incident Classification Service (§5).
 *
 * <p>Classifies every confirmed incident into one of 16 {@link IncidentType} values,
 * 4 {@link IncidentSeverity} levels, and 6 {@link Recoverability} classes.
 * Strictly forbids downgrading {@code SECURITY_INCIDENT} or {@code DATA_INTEGRITY_FAILURE}.</p>
 */
@Service
public class IncidentClassificationService {

    public record ClassificationResult(
            IncidentType incidentType,
            IncidentSeverity severity,
            Recoverability recoverability,
            String subCategory
    ) {}

    public ClassificationResult classify(IncidentSignal signal) {
        String code = norm(signal.errorCode());
        String msg = norm(signal.message());
        String comp = norm(signal.sourceComponent());
        String combined = code + " " + msg + " " + comp;

        // 1. Security incidents (highest invariant priority — NEVER downgraded!)
        if (containsAny(combined, "SECURITY", "INJECTION", "UNAUTHORIZED", "RBAC_VIOLATION", "EXFILTRATION", "DLP_LEAK", "FORBIDDEN_TOOL")) {
            return new ClassificationResult(
                    IncidentType.SECURITY_INCIDENT,
                    IncidentSeverity.P0_CRITICAL,
                    Recoverability.MANUAL_INTERVENTION_REQUIRED,
                    "SECURITY_POLICY_BREACH");
        }

        // 2. Data integrity failures (NEVER downgraded!)
        if (containsAny(combined, "DATA_INTEGRITY", "CORRUPT_FILE", "CORRUPT_TABLE", "CHECKSUM_MISMATCH", "DATA_LOSS")) {
            return new ClassificationResult(
                    IncidentType.DATA_INTEGRITY_FAILURE,
                    IncidentSeverity.P0_CRITICAL,
                    Recoverability.APPROVAL_REQUIRED,
                    "DATA_INTEGRITY");
        }

        // 3. ChatApi & Model Loading failures
        if (containsAny(combined, "MODEL_LOAD", "MODEL_DIGEST", "MODEL_NOT_FOUND", "MODEL_CORRUPT")) {
            return new ClassificationResult(
                    IncidentType.CHAT_API_FAILURE,
                    IncidentSeverity.P1_HIGH,
                    Recoverability.CONDITIONALLY_RECOVERABLE,
                    "MODEL_LOADING");
        }
        if (containsAny(combined, "CHAT_API", "LLM_DISCONNECT", "LLM_UNAVAILABLE", "CHAT_API_TIMEOUT")) {
            return new ClassificationResult(
                    IncidentType.CHAT_API_FAILURE,
                    IncidentSeverity.P1_HIGH,
                    Recoverability.AUTO_RECOVERABLE,
                    "CHAT_API_CONNECTION");
        }

        // 4. Resource exhaustion (GPU OOM, RAM pressure, Disk pressure)
        if (containsAny(combined, "GPU_OOM", "CUDA_OOM", "VRAM_EXHAUSTED", "VRAM_OOM")) {
            return new ClassificationResult(
                    IncidentType.RESOURCE_EXHAUSTED,
                    IncidentSeverity.P0_CRITICAL,
                    Recoverability.AUTO_RECOVERABLE,
                    "GPU_OOM");
        }
        if (containsAny(combined, "DISK_FULL", "DISK_PRESSURE", "DISK_NEARLY_FULL", "NO_SPACE")) {
            return new ClassificationResult(
                    IncidentType.RESOURCE_EXHAUSTED,
                    IncidentSeverity.P1_HIGH,
                    Recoverability.CONDITIONALLY_RECOVERABLE,
                    "DISK_PRESSURE");
        }
        if (containsAny(combined, "RAM_PRESSURE", "HEAP_EXHAUSTED", "RESOURCE_EXHAUSTED", "OUT_OF_MEMORY", "JVM_HEAP")) {
            return new ClassificationResult(
                    IncidentType.RESOURCE_EXHAUSTED,
                    IncidentSeverity.P1_HIGH,
                    Recoverability.AUTO_RECOVERABLE,
                    "RAM_PRESSURE");
        }

        // 5. Database failures (Deadlock vs Connection/Timeout)
        if (containsAny(combined, "DEADLOCK", "LOCK_WAIT_TIMEOUT", "SERIALIZATION_FAILURE")) {
            return new ClassificationResult(
                    IncidentType.DATABASE_FAILURE,
                    IncidentSeverity.P1_HIGH,
                    Recoverability.CONDITIONALLY_RECOVERABLE,
                    "DATABASE_DEADLOCK");
        }
        if (containsAny(combined, "MYSQL", "JDBC", "HIKARI", "DATABASE", "SQL_TIMEOUT", "DB_DISCONNECT")) {
            return new ClassificationResult(
                    IncidentType.DATABASE_FAILURE,
                    IncidentSeverity.P0_CRITICAL,
                    Recoverability.CONDITIONALLY_RECOVERABLE,
                    "DATABASE_CONNECTION");
        }

        // 6. Embedding failures (Invalid vs Missing)
        if (containsAny(combined, "INVALID_EMBEDDING", "EMBEDDING_DIMENSION", "NAN_VECTOR", "INFINITY_VECTOR", "DIMENSION_MISMATCH")) {
            return new ClassificationResult(
                    IncidentType.EMBEDDING_FAILURE,
                    IncidentSeverity.P1_HIGH,
                    Recoverability.CONDITIONALLY_RECOVERABLE,
                    "INVALID_EMBEDDING");
        }
        if (containsAny(combined, "MISSING_EMBEDDING", "EMBEDDING_FAILURE", "EMBEDDING_TIMEOUT", "EMBEDDING_BACKFILL", "EMBEDDING")) {
            return new ClassificationResult(
                    IncidentType.EMBEDDING_FAILURE,
                    IncidentSeverity.P2_MEDIUM,
                    Recoverability.CONDITIONALLY_RECOVERABLE,
                    "MISSING_EMBEDDING");
        }

        // 7. OCR & PDF Extraction failures
        if (containsAny(combined, "OCR_FAIL", "OCR_ERROR", "TESSERACT", "OCR_LOW_QUALITY")) {
            return new ClassificationResult(
                    IncidentType.OCR_FAILURE,
                    IncidentSeverity.P2_MEDIUM,
                    Recoverability.CONDITIONALLY_RECOVERABLE,
                    "OCR_RECOVERY");
        }
        if (containsAny(combined, "PDF_EXTRACT", "EXTRACTION_FAIL", "SCANNED_PDF", "EMPTY_TEXT", "NO_EXTRACTABLE_TEXT")) {
            return new ClassificationResult(
                    IncidentType.EXTRACTION_FAILURE,
                    IncidentSeverity.P2_MEDIUM,
                    Recoverability.CONDITIONALLY_RECOVERABLE,
                    "PDF_EXTRACTION");
        }

        // 8. Indexing failures
        if (containsAny(combined, "INDEXING_FAIL", "INDEX_FAIL", "MISSING_INDEX", "CHUNK_FAIL", "REINDEX")) {
            return new ClassificationResult(
                    IncidentType.INDEXING_FAILURE,
                    IncidentSeverity.P2_MEDIUM,
                    Recoverability.CONDITIONALLY_RECOVERABLE,
                    "INDEXING_RECOVERY");
        }

        // 9. Cache failures
        if (containsAny(combined, "CACHE_FAIL", "CACHE_STALE", "CACHE_INVALID", "CACHE_POISON", "CACHE_EXPIRED")) {
            return new ClassificationResult(
                    IncidentType.CACHE_FAILURE,
                    IncidentSeverity.P2_MEDIUM,
                    Recoverability.AUTO_RECOVERABLE,
                    "CACHE_INVALIDATION");
        }

        // 10. Memory Agent failures
        if (containsAny(combined, "MEMORY_CONFLICT", "MEMORY_FAIL", "MEMORY_CORRUPT", "MEMORY_STALE")) {
            return new ClassificationResult(
                    IncidentType.MEMORY_FAILURE,
                    IncidentSeverity.P2_MEDIUM,
                    Recoverability.CONDITIONALLY_RECOVERABLE,
                    "MEMORY_CONFLICT");
        }

        // 11. Scheduler & Night Agent failures
        if (containsAny(combined, "NIGHT_AGENT", "NIGHT_PARTIAL", "NIGHT_FAIL")) {
            return new ClassificationResult(
                    IncidentType.SCHEDULER_FAILURE,
                    IncidentSeverity.P2_MEDIUM,
                    Recoverability.CONDITIONALLY_RECOVERABLE,
                    "NIGHT_AGENT_RECOVERY");
        }
        if (containsAny(combined, "DUPLICATE_TASK", "IDEMPOTENCY_CONFLICT", "DUPLICATE_EXECUTION")) {
            return new ClassificationResult(
                    IncidentType.SCHEDULER_FAILURE,
                    IncidentSeverity.P2_MEDIUM,
                    Recoverability.AUTO_RECOVERABLE,
                    "DUPLICATE_TASK");
        }
        if (containsAny(combined, "STUCK_TASK", "TASK_TIMEOUT", "HEARTBEAT_LOST", "SCHEDULER")) {
            return new ClassificationResult(
                    IncidentType.SCHEDULER_FAILURE,
                    IncidentSeverity.P1_HIGH,
                    Recoverability.CONDITIONALLY_RECOVERABLE,
                    "STUCK_TASK");
        }

        // 12. Tool calling failures
        if (containsAny(combined, "TOOL_SCHEMA", "INVALID_TOOL", "TOOL_FAIL", "TOOL_ARG", "JSON_SCHEMA")) {
            return new ClassificationResult(
                    IncidentType.TOOL_FAILURE,
                    IncidentSeverity.P2_MEDIUM,
                    Recoverability.AUTO_RECOVERABLE,
                    "TOOL_CALLING");
        }

        // 13. RAG & Citation failures
        if (containsAny(combined, "CITATION", "HALLUCINATED_SOURCE", "INVALID_PAGE_REF")) {
            return new ClassificationResult(
                    IncidentType.RAG_FAILURE,
                    IncidentSeverity.P2_MEDIUM,
                    Recoverability.AUTO_RECOVERABLE,
                    "CITATION_RECOVERY");
        }
        if (containsAny(combined, "RAG_EMPTY", "RETRIEVAL_GAP", "RAG_FAIL", "RAG_DEGRADED")) {
            return new ClassificationResult(
                    IncidentType.RAG_FAILURE,
                    IncidentSeverity.P2_MEDIUM,
                    Recoverability.AUTO_RECOVERABLE,
                    "RAG_EMPTY_RESULT");
        }

        // 14. Performance degradation
        if (containsAny(combined, "LATENCY", "SLOW", "DEGRADATION", "HIGH_RESPONSE_TIME")) {
            return new ClassificationResult(
                    IncidentType.PERFORMANCE_DEGRADATION,
                    IncidentSeverity.P3_LOW,
                    Recoverability.AUTO_RECOVERABLE,
                    "PERFORMANCE");
        }

        return new ClassificationResult(
                IncidentType.UNKNOWN_FAILURE,
                IncidentSeverity.P2_MEDIUM,
                Recoverability.UNKNOWN,
                "UNKNOWN");
    }

    /**
     * Enforces §5 hard rule: never allow any external suggestion or LLM hint to downgrade
     * severity of SECURITY_INCIDENT or DATA_INTEGRITY_FAILURE.
     */
    public IncidentSeverity enforceSeverityFloor(IncidentType type, IncidentSeverity proposed) {
        IncidentSeverity safe = proposed == null ? IncidentSeverity.P2_MEDIUM : proposed;
        if (type == IncidentType.SECURITY_INCIDENT || type == IncidentType.DATA_INTEGRITY_FAILURE) {
            return IncidentSeverity.P0_CRITICAL;
        }
        return safe;
    }

    private static boolean containsAny(String haystack, String... needles) {
        for (String n : needles) {
            if (haystack.contains(n)) return true;
        }
        return false;
    }

    private static String norm(String s) {
        return s == null ? "" : s.strip().toUpperCase(Locale.ROOT);
    }
}
