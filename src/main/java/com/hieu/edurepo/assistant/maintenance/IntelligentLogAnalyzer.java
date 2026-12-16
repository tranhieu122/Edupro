package com.hieu.edurepo.assistant.maintenance;

import com.hieu.edurepo.assistant.maintenance.MaintenanceModels.*;
import com.hieu.edurepo.assistant.security.agent.DataLeakageProtectionService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Intelligent Java-First Log Analyzer (§16).
 *
 * <p>Classifies operational logs into INFO/WARNING/ERROR/CRITICAL across all 10 fault families,
 * groups repeated events by normalized root-cause signature with first/last timestamps and occurrence
 * counts, and redacts PII/secrets BEFORE any log summary can enter shared memory or reports.</p>
 */
@Service
public class IntelligentLogAnalyzer {

    private static final Pattern DYNAMIC_TOKENS = Pattern.compile("\\b(?:\\d{4,}|[0-9a-fA-F]{8}-[0-9a-fA-F-]{27}|0x[0-9a-fA-F]+)\\b");
    private static final int MAX_GROUPED_SIGNATURES = 250;

    private final DataLeakageProtectionService dlpService;
    private final ConcurrentHashMap<String, GroupedLogAnomaly> groupedAnomalies = new ConcurrentHashMap<>();

    @Autowired
    public IntelligentLogAnalyzer(@Autowired(required = false) DataLeakageProtectionService dlpService) {
        this.dlpService = dlpService != null ? dlpService : new DataLeakageProtectionService(null);
    }

    public GroupedLogAnomaly ingestLogLine(String rawLine, String timestampUtc) {
        if (rawLine == null || rawLine.isBlank()) return null;
        String ts = (timestampUtc == null || timestampUtc.isBlank()) ? Instant.now().toString() : timestampUtc;
        // Strip secrets/PII unconditionally BEFORE grouping or storing (§16)
        String sanitized = dlpService.inspectAndRedact(rawLine, true).sanitizedText();
        LogErrorCategory category = classifyCategory(sanitized);
        FindingSeverity severity = classifySeverity(sanitized, category);
        String signature = category.name() + ":" + buildSignature(sanitized);

        if (groupedAnomalies.size() >= MAX_GROUPED_SIGNATURES && !groupedAnomalies.containsKey(signature)) {
            groupedAnomalies.entrySet().stream()
                    .min(Comparator.comparing(e -> e.getValue().lastSeenUtc()))
                    .map(Map.Entry::getKey)
                    .ifPresent(groupedAnomalies::remove);
        }

        return groupedAnomalies.compute(signature, (k, prev) -> {
            String sample = sanitized.length() > 260 ? sanitized.substring(0, 260) + "…" : sanitized;
            String impact = severity == FindingSeverity.CRITICAL ? "HIGH"
                    : (severity == FindingSeverity.ERROR ? "MEDIUM" : "LOW");
            if (prev == null) {
                return new GroupedLogAnomaly(signature, category, severity, 1, ts, ts, sample, impact);
            }
            return new GroupedLogAnomaly(signature, category,
                    prev.severity().ordinal() >= severity.ordinal() ? prev.severity() : severity,
                    prev.occurrenceCount() + 1, prev.firstSeenUtc(), ts, prev.sampleMessageSanitized(), impact);
        });
    }

    public List<GroupedLogAnomaly> analyzeBatch(List<String> logLines) {
        if (logLines == null) return List.of();
        String now = Instant.now().toString();
        for (String line : logLines) {
            ingestLogLine(line, now);
        }
        return getTopAnomalies(25);
    }

    public List<GroupedLogAnomaly> getTopAnomalies(int limit) {
        return groupedAnomalies.values().stream()
                .filter(a -> a.severity() != FindingSeverity.INFO)
                .sorted(Comparator.comparingInt((GroupedLogAnomaly a) -> a.severity().ordinal()).reversed()
                        .thenComparingInt(GroupedLogAnomaly::occurrenceCount).reversed())
                .limit(Math.max(1, limit))
                .toList();
    }

    public Map<String, Integer> countByCategory() {
        Map<String, Integer> map = new LinkedHashMap<>();
        for (LogErrorCategory c : LogErrorCategory.values()) {
            if (c != LogErrorCategory.GENERAL_INFO) map.put(c.name(), 0);
        }
        for (GroupedLogAnomaly a : groupedAnomalies.values()) {
            if (a.category() != LogErrorCategory.GENERAL_INFO) {
                map.merge(a.category().name(), a.occurrenceCount(), Integer::sum);
            }
        }
        return map;
    }

    public void clearForTest() {
        groupedAnomalies.clear();
    }

    public static LogErrorCategory classifyCategory(String text) {
        String l = text == null ? "" : text.toLowerCase(Locale.ROOT);
        if (l.contains("outofmemoryerror") || l.contains("cuda out of memory") || l.contains("oom")) {
            return LogErrorCategory.OUT_OF_MEMORY;
        }
        if (l.contains("communications link failure") || l.contains("hikaripool") || l.contains("mysql") && (l.contains("connection") || l.contains("timeout") || l.contains("deadlock"))) {
            return LogErrorCategory.DATABASE_CONNECTION_ERROR;
        }
        if ((l.contains("chatapi") || l.contains("chat_api")) && (l.contains("connect") || l.contains("refused") || l.contains("timeout") || l.contains("unhealthy"))) {
            return LogErrorCategory.CHAT_API_CONNECTION_ERROR;
        }
        if (l.contains("embedding") && (l.contains("fail") || l.contains("error") || l.contains("nan") || l.contains("dimension"))) {
            return LogErrorCategory.EMBEDDING_FAILURE;
        }
        if (l.contains("extract") || l.contains("pdfbox") || l.contains("ocr_needed") || l.contains("scanned_pdf")) {
            return LogErrorCategory.EXTRACTION_FAILURE;
        }
        if (l.contains("reindex") || l.contains("indexing") && (l.contains("fail") || l.contains("error"))) {
            return LogErrorCategory.INDEXING_FAILURE;
        }
        if (l.contains("retrieval") || l.contains("hybrid search") || l.contains("insufficient_context")) {
            return LogErrorCategory.RETRIEVAL_FAILURE;
        }
        if (l.contains("cache") && (l.contains("fail") || l.contains("error") || l.contains("invalidated") || l.contains("corrupt"))) {
            return LogErrorCategory.CACHE_FAILURE;
        }
        if (l.contains("security") || l.contains("prompt injection") || l.contains("access denied") || l.contains("permission_denied") || l.contains("unauthorized")) {
            return LogErrorCategory.SECURITY_VIOLATION;
        }
        if (l.contains("tool") && (l.contains("fail") || l.contains("error") || l.contains("schema") || l.contains("timeout"))) {
            return LogErrorCategory.TOOL_EXECUTION_FAILURE;
        }
        return LogErrorCategory.GENERAL_INFO;
    }

    public static FindingSeverity classifySeverity(String text, LogErrorCategory cat) {
        String l = text == null ? "" : text.toLowerCase(Locale.ROOT);
        if (cat == LogErrorCategory.OUT_OF_MEMORY || cat == LogErrorCategory.DATABASE_CONNECTION_ERROR
                || l.contains("critical") || l.contains("fatal")) {
            return FindingSeverity.CRITICAL;
        }
        if (cat == LogErrorCategory.SECURITY_VIOLATION || cat == LogErrorCategory.CHAT_API_CONNECTION_ERROR
                || cat == LogErrorCategory.EMBEDDING_FAILURE || cat == LogErrorCategory.INDEXING_FAILURE
                || l.contains("error") || l.contains("exception")) {
            return FindingSeverity.ERROR;
        }
        if (cat != LogErrorCategory.GENERAL_INFO || l.contains("warn")) {
            return FindingSeverity.WARNING;
        }
        return FindingSeverity.INFO;
    }

    private static String buildSignature(String sanitized) {
        String normalized = DYNAMIC_TOKENS.matcher(sanitized.toLowerCase(Locale.ROOT)).replaceAll("#")
                .replaceAll("[^a-z0-9# ]", " ").replaceAll("\\s+", " ").trim();
        return normalized.length() > 72 ? normalized.substring(0, 72) : normalized;
    }
}
