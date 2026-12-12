package com.hieu.edurepo.assistant.security.agent;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.security.agent.SecurityDecision.*;
import com.hieu.edurepo.enums.RoleName;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

/**
 * PII-Free Security Audit Log &amp; Real-Time Analytics Service (§12, §13).
 *
 * <p>Persists sanitized audit events (NEVER passwords, OTPs, tokens, or raw sensitive text) to
 * {@code local-trainer/reports/security_audit_log.json} with bounded retention ({@code MAX_LOG_ENTRIES=1000})
 * and produces real Day/Week/Month/Year time-series charts and 24h Night Agent digests.</p>
 */
@Service
public class SecurityAuditService {

    private static final Logger log = LoggerFactory.getLogger(SecurityAuditService.class);
    private static final int MAX_LOG_ENTRIES = 1000;
    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    private final AssistantProperties assistantProperties;
    private final DataLeakageProtectionService dlpService;
    private final ObjectMapper objectMapper;

    private final LongAdder totalChecked = new LongAdder();
    private final LongAdder totalAllowed = new LongAdder();
    private final LongAdder totalBlocked = new LongAdder();
    private final LongAdder promptInjectionCount = new LongAdder();
    private final LongAdder unauthorizedToolCount = new LongAdder();
    private final LongAdder dataLeakageCount = new LongAdder();
    private final AtomicLong seq = new AtomicLong(0L);
    private final Deque<AuditEventEntry> auditLog = new ConcurrentLinkedDeque<>();

    @Autowired
    public SecurityAuditService(
            AssistantProperties assistantProperties,
            DataLeakageProtectionService dlpService,
            ObjectMapper objectMapper
    ) {
        this.assistantProperties = assistantProperties;
        this.dlpService = dlpService;
        this.objectMapper = objectMapper;
        loadPersistedAuditLog();
    }

    public AuditEventEntry recordEvent(
            String requestId,
            AgentIdentity agent,
            long actorId,
            Set<RoleName> roles,
            String requestedTool,
            SecurityEvaluation eval,
            String approvalStatus,
            String executionOutcome,
            String eventCategory
    ) {
        totalChecked.increment();
        if (eval.action() == DecisionAction.ALLOW || eval.action() == DecisionAction.SANITIZE) {
            totalAllowed.increment();
        } else {
            totalBlocked.increment();
        }

        String cat = eventCategory == null ? "GENERAL" : eventCategory;
        if ("PROMPT_INJECTION".equals(cat)) promptInjectionCount.increment();
        if ("UNAUTHORIZED_TOOL".equals(cat)) unauthorizedToolCount.increment();
        if ("DATA_LEAKAGE".equals(cat)) dataLeakageCount.increment();

        // Strictly sanitize reason so no password/OTP/token/email ever enters audit logs
        String safeReason = dlpService.inspectAndRedact(
                eval.code() + ": " + (eval.messageVi() == null ? "" : eval.messageVi()), true).sanitizedText();
        if (safeReason.length() > 220) safeReason = safeReason.substring(0, 220) + "…";

        String rolesStr = (roles == null || roles.isEmpty())
                ? "NONE"
                : roles.stream().map(Enum::name).sorted().reduce((a, b) -> a + "," + b).orElse("NONE");
        String maskedActor = actorId > 0 ? ("actor#" + actorId) : "system";

        AuditEventEntry entry = new AuditEventEntry(
                "sec-" + Instant.now().toEpochMilli() + "-" + seq.incrementAndGet(),
                Instant.now().toString(),
                requestId == null || requestId.isBlank() ? "none" : requestId.strip(),
                agent == null ? "UNKNOWN" : agent.name(),
                maskedActor,
                rolesStr,
                requestedTool == null ? "NONE" : requestedTool,
                eval.action().name(),
                safeReason,
                eval.riskLevel().name(),
                approvalStatus == null ? "N/A" : approvalStatus,
                executionOutcome == null ? eval.action().name() : executionOutcome,
                cat
        );
        auditLog.addFirst(entry);
        while (auditLog.size() > MAX_LOG_ENTRIES) {
            auditLog.pollLast();
        }
        persistSafely();
        return entry;
    }

    public Map<String, Object> buildKpiSummary() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("status", "ACTIVE_ENFORCED");
        out.put("mandatoryProtectionLocked", true);
        out.put("totalChecked", totalChecked.sum());
        out.put("totalAllowed", totalAllowed.sum());
        out.put("totalBlocked", totalBlocked.sum());
        out.put("promptInjectionDetected", promptInjectionCount.sum());
        out.put("unauthorizedToolCalls", unauthorizedToolCount.sum());
        out.put("dataLeakageRisks", dataLeakageCount.sum());
        return out;
    }

    /**
     * Real time-series aggregation by {@code day}, {@code week}, {@code month}, or {@code year} (§13).
     */
    public Map<String, Object> buildEventChartSeries(String range) {
        String r = range == null ? "day" : range.strip().toLowerCase(Locale.ROOT);
        Instant now = Instant.now();
        Instant cutoff;
        DateTimeFormatter bucketFmt;
        switch (r) {
            case "week" -> {
                cutoff = now.minus(7, ChronoUnit.DAYS);
                bucketFmt = DateTimeFormatter.ofPattern("dd/MM").withZone(VN_ZONE);
            }
            case "month" -> {
                cutoff = now.minus(30, ChronoUnit.DAYS);
                bucketFmt = DateTimeFormatter.ofPattern("dd/MM").withZone(VN_ZONE);
            }
            case "year" -> {
                cutoff = now.minus(365, ChronoUnit.DAYS);
                bucketFmt = DateTimeFormatter.ofPattern("MM/yyyy").withZone(VN_ZONE);
            }
            default -> {
                r = "day";
                cutoff = now.minus(24, ChronoUnit.HOURS);
                bucketFmt = DateTimeFormatter.ofPattern("HH:00").withZone(VN_ZONE);
            }
        }

        Map<String, int[]> buckets = new LinkedHashMap<>(); // [allowed, blocked, injection]
        List<AuditEventEntry> chronological = new ArrayList<>(auditLog);
        Collections.reverse(chronological);
        for (AuditEventEntry e : chronological) {
            try {
                Instant ts = Instant.parse(e.timestampUtc());
                if (ts.isBefore(cutoff)) continue;
                String key = bucketFmt.format(ts);
                int[] counts = buckets.computeIfAbsent(key, k -> new int[3]);
                if ("ALLOW".equals(e.decision()) || "SANITIZE".equals(e.decision())) {
                    counts[0]++;
                } else {
                    counts[1]++;
                }
                if ("PROMPT_INJECTION".equals(e.eventCategory())) {
                    counts[2]++;
                }
            } catch (Exception ignored) {}
        }

        List<String> labels = new ArrayList<>(buckets.keySet());
        List<Integer> allowed = new ArrayList<>();
        List<Integer> blocked = new ArrayList<>();
        List<Integer> injections = new ArrayList<>();
        for (int[] c : buckets.values()) {
            allowed.add(c[0]);
            blocked.add(c[1]);
            injections.add(c[2]);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("range", r);
        out.put("labels", labels);
        out.put("allowed", allowed);
        out.put("blocked", blocked);
        out.put("promptInjections", injections);
        return out;
    }

    /** Real 24-hour Security Summary for Night Agent Morning Digest (§11). */
    public Map<String, Object> buildLast24HoursSecuritySummary() {
        Instant cutoff = Instant.now().minus(24, ChronoUnit.HOURS);
        int checked = 0;
        int blocked = 0;
        int injections = 0;
        int unauthorizedTools = 0;
        int leaks = 0;
        Map<String, Integer> byCategory = new LinkedHashMap<>();

        for (AuditEventEntry e : auditLog) {
            try {
                if (Instant.parse(e.timestampUtc()).isBefore(cutoff)) continue;
            } catch (Exception ignored) {}
            checked++;
            if (!"ALLOW".equals(e.decision()) && !"SANITIZE".equals(e.decision())) {
                blocked++;
                byCategory.merge(e.eventCategory(), 1, Integer::sum);
            }
            if ("PROMPT_INJECTION".equals(e.eventCategory())) injections++;
            if ("UNAUTHORIZED_TOOL".equals(e.eventCategory())) unauthorizedTools++;
            if ("DATA_LEAKAGE".equals(e.eventCategory())) leaks++;
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("windowHours", 24);
        out.put("checkedCount", checked);
        out.put("blockedCount", blocked);
        out.put("promptInjectionCount", injections);
        out.put("unauthorizedToolCount", unauthorizedTools);
        out.put("dataLeakageCount", leaks);
        out.put("blockedByCategory", byCategory);
        return out;
    }

    public List<AuditEventEntry> getRecentEvents(int limit) {
        int max = Math.max(1, Math.min(limit, 200));
        List<AuditEventEntry> out = new ArrayList<>(max);
        for (AuditEventEntry e : auditLog) {
            out.add(e);
            if (out.size() >= max) break;
        }
        return out;
    }

    /** Retention cleanup policy: removes entries older than {@code retentionDays}. */
    public int pruneOlderThanDays(int retentionDays) {
        Instant cutoff = Instant.now().minus(Math.max(1, retentionDays), ChronoUnit.DAYS);
        int before = auditLog.size();
        auditLog.removeIf(e -> {
            try {
                return Instant.parse(e.timestampUtc()).isBefore(cutoff);
            } catch (Exception ex) {
                return false;
            }
        });
        int removed = before - auditLog.size();
        if (removed > 0) persistSafely();
        return removed;
    }

    private synchronized void persistSafely() {
        try {
            Path file = resolveAuditFile();
            Files.createDirectories(file.getParent());
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("updatedAtUtc", Instant.now().toString());
            payload.put("summary", buildKpiSummary());
            payload.put("entries", getRecentEvents(MAX_LOG_ENTRIES));
            Files.writeString(file, objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(payload),
                    StandardCharsets.UTF_8);
        } catch (Exception ex) {
            log.debug("Could not persist security audit log: {}", ex.getMessage());
        }
    }

    private void loadPersistedAuditLog() {
        Path file = resolveAuditFile();
        if (!Files.exists(file)) return;
        try {
            var root = objectMapper.readTree(Files.readString(file, StandardCharsets.UTF_8));
            if (root.has("entries") && root.get("entries").isArray()) {
                for (var node : root.get("entries")) {
                    AuditEventEntry e = objectMapper.treeToValue(node, AuditEventEntry.class);
                    if (e != null) {
                        auditLog.addLast(e);
                        totalChecked.increment();
                        if ("ALLOW".equals(e.decision()) || "SANITIZE".equals(e.decision())) totalAllowed.increment();
                        else totalBlocked.increment();
                        if ("PROMPT_INJECTION".equals(e.eventCategory())) promptInjectionCount.increment();
                        if ("UNAUTHORIZED_TOOL".equals(e.eventCategory())) unauthorizedToolCount.increment();
                        if ("DATA_LEAKAGE".equals(e.eventCategory())) dataLeakageCount.increment();
                    }
                }
            }
        } catch (Exception ex) {
            log.debug("Could not load persisted security audit log: {}", ex.getMessage());
        }
    }

    private Path resolveAuditFile() {
        String dir = assistantProperties != null ? assistantProperties.getLocalTrainerDir() : "local-trainer";
        Path base = (dir == null || dir.isBlank()) ? Path.of("local-trainer") : Path.of(dir);
        return base.resolve("reports").resolve("security_audit_log.json").toAbsolutePath().normalize();
    }
}
