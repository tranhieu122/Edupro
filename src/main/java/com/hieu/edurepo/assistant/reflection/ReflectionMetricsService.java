package com.hieu.edurepo.assistant.reflection;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.reflection.ReflectionResult.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

/**
 * Thread-safe real telemetry and PII-sanitized Experience Memory for Reflection Agent 7.0 (§8, §9, §10).
 *
 * <p>All counters and charts are computed strictly from real runtime executions (zero mock data).
 * Persists sanitized experience records to {@code local-trainer/reports/reflection_experience_memory.json}
 * without storing passwords, OTPs, secrets, or private user conversations.</p>
 */
@Service
public class ReflectionMetricsService {

    private static final Logger log = LoggerFactory.getLogger(ReflectionMetricsService.class);

    private final AssistantProperties assistantProperties;
    private final ReflectionConfiguration config;
    private final ReflectionPolicy policy;
    private final ObjectMapper objectMapper;

    private final LongAdder totalChecked = new LongAdder();
    private final LongAdder passedCount = new LongAdder();
    private final LongAdder revisedSuccessCount = new LongAdder();
    private final LongAdder citationErrorCount = new LongAdder();
    private final LongAdder numericErrorCount = new LongAdder();
    private final LongAdder securityErrorCount = new LongAdder();
    private final LongAdder totalFinalScoreSum = new LongAdder();
    private final LongAdder totalDurationMsSum = new LongAdder();
    private final AtomicLong sequence = new AtomicLong(0L);
    private final Deque<ExperienceEntry> experienceLog = new ConcurrentLinkedDeque<>();

    @Autowired
    public ReflectionMetricsService(
            AssistantProperties assistantProperties,
            ReflectionConfiguration config,
            ReflectionPolicy policy,
            ObjectMapper objectMapper
    ) {
        this.assistantProperties = assistantProperties;
        this.config = config;
        this.policy = policy;
        this.objectMapper = objectMapper;
        loadPersistedExperience();
    }

    public void record(ReflectionInput input, ReflectionOutput output) {
        if (output == null) return;
        totalChecked.increment();
        totalFinalScoreSum.add(output.finalScore().totalScore());
        totalDurationMsSum.add(Math.max(0L, output.durationMs()));

        boolean passed = output.verdict() == ReflectionVerdict.EXCELLENT || output.verdict() == ReflectionVerdict.PASS;
        if (passed) {
            passedCount.increment();
        }
        if (output.revised() && passed) {
            revisedSuccessCount.increment();
        }

        boolean hasCitationErr = hasCategory(output, "FAKE_CITATION", "MISSING_CITATION", "INVALID_PAGE_OR_DOC_ID");
        boolean hasNumericErr = hasCategory(output, "NUMERIC_MISMATCH");
        boolean hasSecurityErr = output.securityBlocked() || hasCategory(output, "SECURITY_RBAC");

        if (hasCitationErr) citationErrorCount.increment();
        if (hasNumericErr) numericErrorCount.increment();
        if (hasSecurityErr) securityErrorCount.increment();

        String errorType = resolvePrimaryErrorType(output, hasSecurityErr, hasCitationErr, hasNumericErr);
        String cause = output.detectedIssues().isEmpty()
                ? "PASSED_ALL_CHECKS"
                : truncate(String.join("; ", output.detectedIssues()), 180);
        String strategy = output.strategiesApplied().isEmpty()
                ? RevisionStrategy.NONE.name()
                : output.strategiesApplied().stream().map(Enum::name).reduce((a, b) -> a + "->" + b).orElse("NONE");

        ExperienceEntry entry = new ExperienceEntry(
                "ref-" + Instant.now().toEpochMilli() + "-" + sequence.incrementAndGet(),
                Instant.now().toString(),
                output.flowType().name(),
                output.modeUsed().name(),
                errorType,
                cause,
                strategy,
                output.initialScore().totalScore(),
                output.finalScore().totalScore(),
                output.revisionCount(),
                output.durationMs(),
                output.modelVersion(),
                output.verdict().name(),
                policy.sanitizeTopicForMemory(input != null ? input.question() : "", output.flowType())
        );
        experienceLog.addFirst(entry);
        int limit = config.getMaxExperienceEntries();
        while (experienceLog.size() > limit) {
            experienceLog.pollLast();
        }
        persistExperienceAsyncSafe();
    }

    public Map<String, Object> buildAdminOverview() {
        long checked = totalChecked.sum();
        double avgScore = checked == 0 ? 0.0 : Math.round((totalFinalScoreSum.sum() * 10.0) / checked) / 10.0;
        double avgLatency = checked == 0 ? 0.0 : Math.round((totalDurationMsSum.sum() * 10.0) / checked) / 10.0;

        List<ExperienceEntry> recent = getRecentHistory(40);
        List<Map<String, Object>> beforeAfterSeries = new ArrayList<>();
        List<ExperienceEntry> chronological = new ArrayList<>(recent.subList(0, Math.min(20, recent.size())));
        Collections.reverse(chronological);
        for (int i = 0; i < chronological.size(); i++) {
            ExperienceEntry e = chronological.get(i);
            Map<String, Object> pt = new LinkedHashMap<>();
            pt.put("label", "#" + (i + 1) + " " + e.flowType());
            pt.put("before", e.scoreBefore());
            pt.put("after", e.scoreAfter());
            pt.put("verdict", e.finalVerdict());
            beforeAfterSeries.add(pt);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("enabled", config.isEnabled());
        out.put("configuredMode", config.getMode().name());
        out.put("maxRevisions", config.getMaxRevisions());
        out.put("timeoutMs", config.getTimeoutMs());
        out.put("llmSemanticEnabled", config.isLlmSemanticEnabled());
        out.put("totalChecked", checked);
        out.put("passedCount", passedCount.sum());
        out.put("revisedSuccessCount", revisedSuccessCount.sum());
        out.put("citationErrors", citationErrorCount.sum());
        out.put("numericErrors", numericErrorCount.sum());
        out.put("securityErrors", securityErrorCount.sum());
        out.put("averageScore", avgScore);
        out.put("averageDurationMs", avgLatency);
        out.put("beforeAfterSeries", beforeAfterSeries);
        out.put("history", recent);
        return out;
    }

    /**
     * Aggregates real Reflection telemetry over the last 24 hours for Night Agent integration (§10).
     */
    public Map<String, Object> buildLast24HoursSummary() {
        Instant cutoff = Instant.now().minus(24, ChronoUnit.HOURS);
        List<ExperienceEntry> recent24h = new ArrayList<>();
        for (ExperienceEntry e : experienceLog) {
            try {
                if (!Instant.parse(e.timestampUtc()).isBefore(cutoff)) {
                    recent24h.add(e);
                }
            } catch (Exception ignored) {
                recent24h.add(e);
            }
        }

        int checked = recent24h.size();
        Map<String, Integer> errorGroups = new LinkedHashMap<>();
        int revisedTotal = 0;
        int revisedSucceeded = 0;
        int scoreSum = 0;
        List<String> unresolvedTopics = new ArrayList<>();

        for (ExperienceEntry e : recent24h) {
            scoreSum += e.scoreAfter();
            if (!"NONE".equals(e.errorType())) {
                errorGroups.merge(e.errorType(), 1, Integer::sum);
            }
            if (e.revisionCount() > 0) {
                revisedTotal++;
                if ("EXCELLENT".equals(e.finalVerdict()) || "PASS".equals(e.finalVerdict())) {
                    revisedSucceeded++;
                }
            }
            if ("FAILED".equals(e.finalVerdict()) || "NEEDS_REVISION".equals(e.finalVerdict())) {
                if (unresolvedTopics.size() < 8) {
                    unresolvedTopics.add("[" + e.flowType() + "] " + e.sanitizedTopicCategory() + " (" + e.errorType() + ")");
                }
            }
        }

        double avgQuality = checked == 0 ? 0.0 : Math.round((scoreSum * 10.0) / checked) / 10.0;
        double revRate = revisedTotal == 0 ? 100.0 : Math.round((revisedSucceeded * 1000.0) / revisedTotal) / 10.0;

        List<String> recommendations = new ArrayList<>();
        if (errorGroups.getOrDefault("EMPTY_RETRIEVAL", 0) + errorGroups.getOrDefault("INSUFFICIENT_EVIDENCE", 0) > 0) {
            recommendations.add("Bổ sung tài liệu và chạy kiểm tra lại chỉ mục/embedding cho các chủ đề thiếu bằng chứng.");
        }
        if (errorGroups.getOrDefault("FAKE_CITATION", 0) + errorGroups.getOrDefault("INVALID_PAGE_OR_DOC_ID", 0) > 0) {
            recommendations.add("Kiểm tra metadata số trang PDF và cấu trúc chunk ở các tài liệu phát sinh lỗi trích dẫn.");
        }
        if (errorGroups.getOrDefault("NUMERIC_MISMATCH", 0) > 0) {
            recommendations.add("Ưu tiên hiển thị trực tiếp bảng số liệu từ công cụ MySQL cho các truy vấn thống kê.");
        }
        if (errorGroups.getOrDefault("SECURITY_RBAC", 0) > 0) {
            recommendations.add("Rà soát nhật ký bảo mật: phát hiện nỗ lực vượt quyền RBAC hoặc Prompt Injection trong 24h qua.");
        }
        if (recommendations.isEmpty()) {
            recommendations.add("Chất lượng phản hồi Reflection 24h qua ổn định — duy trì cấu hình hiện tại.");
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("windowHours", 24);
        out.put("checkedCount", checked);
        out.put("commonErrorGroups", errorGroups);
        out.put("revisionAttemptedCount", revisedTotal);
        out.put("revisionSuccessRatePercent", revRate);
        out.put("averageQualityScore", avgQuality);
        out.put("unresolvedQuestions", unresolvedTopics);
        out.put("ragRecommendations", recommendations);
        return out;
    }

    public List<ExperienceEntry> getRecentHistory(int limit) {
        int max = Math.max(1, Math.min(limit, 200));
        List<ExperienceEntry> out = new ArrayList<>(max);
        for (ExperienceEntry e : experienceLog) {
            out.add(e);
            if (out.size() >= max) break;
        }
        return out;
    }

    private static boolean hasCategory(ReflectionOutput out, String... categories) {
        Set<String> set = Set.of(categories);
        for (CriterionCheck c : out.criteria()) {
            if (!c.passed() && set.contains(c.errorCategory())) return true;
        }
        for (String issue : out.detectedIssues()) {
            for (String cat : categories) {
                if (issue.contains(cat)) return true;
            }
        }
        return false;
    }

    private static String resolvePrimaryErrorType(ReflectionOutput out, boolean sec, boolean cit, boolean num) {
        if (sec) return "SECURITY_RBAC";
        if (cit) return "FAKE_CITATION";
        if (num) return "NUMERIC_MISMATCH";
        for (CriterionCheck c : out.criteria()) {
            if (!c.passed() && c.errorCategory() != null && !"NONE".equals(c.errorCategory())) {
                return c.errorCategory();
            }
        }
        return "NONE";
    }

    private synchronized void persistExperienceAsyncSafe() {
        try {
            Path file = resolveMemoryFile();
            Files.createDirectories(file.getParent());
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("updatedAtUtc", Instant.now().toString());
            payload.put("totalChecked", totalChecked.sum());
            payload.put("passedCount", passedCount.sum());
            payload.put("revisedSuccessCount", revisedSuccessCount.sum());
            payload.put("citationErrors", citationErrorCount.sum());
            payload.put("numericErrors", numericErrorCount.sum());
            payload.put("securityErrors", securityErrorCount.sum());
            payload.put("entries", getRecentHistory(config.getMaxExperienceEntries()));
            Files.writeString(file, objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(payload),
                    StandardCharsets.UTF_8);
        } catch (Exception ex) {
            log.debug("Could not persist reflection experience memory: {}", ex.getMessage());
        }
    }

    private void loadPersistedExperience() {
        Path file = resolveMemoryFile();
        if (!Files.exists(file)) return;
        try {
            var root = objectMapper.readTree(Files.readString(file, StandardCharsets.UTF_8));
            if (root.has("entries") && root.get("entries").isArray()) {
                for (var node : root.get("entries")) {
                    ExperienceEntry entry = objectMapper.treeToValue(node, ExperienceEntry.class);
                    if (entry != null) {
                        experienceLog.addLast(entry);
                        totalChecked.increment();
                        totalFinalScoreSum.add(entry.scoreAfter());
                        totalDurationMsSum.add(Math.max(0L, entry.durationMs()));
                        if ("EXCELLENT".equals(entry.finalVerdict()) || "PASS".equals(entry.finalVerdict())) {
                            passedCount.increment();
                            if (entry.revisionCount() > 0) revisedSuccessCount.increment();
                        }
                        if ("FAKE_CITATION".equals(entry.errorType()) || "MISSING_CITATION".equals(entry.errorType())
                                || "INVALID_PAGE_OR_DOC_ID".equals(entry.errorType())) citationErrorCount.increment();
                        if ("NUMERIC_MISMATCH".equals(entry.errorType())) numericErrorCount.increment();
                        if ("SECURITY_RBAC".equals(entry.errorType())) securityErrorCount.increment();
                    }
                }
            }
        } catch (Exception ex) {
            log.debug("Could not load persisted reflection memory: {}", ex.getMessage());
        }
    }

    private Path resolveMemoryFile() {
        String dir = assistantProperties != null ? assistantProperties.getLocalTrainerDir() : "local-trainer";
        Path base = (dir == null || dir.isBlank()) ? Path.of("local-trainer") : Path.of(dir);
        return base.resolve("reports").resolve("reflection_experience_memory.json").toAbsolutePath().normalize();
    }

    private static String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }
}
