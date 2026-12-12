package com.hieu.edurepo.assistant.learning;

import com.hieu.edurepo.assistant.learning.AdaptiveLearningModels.*;
import com.hieu.edurepo.assistant.security.agent.DataLeakageProtectionService;
import com.hieu.edurepo.assistant.security.agent.PromptInjectionDetector;
import com.hieu.edurepo.assistant.security.agent.SecurityDecision.InjectionSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Module 07 – Automated Dataset Generation &amp; Validation Pipeline (EduRepo Agent 8.0 – Phase 08, §9).
 *
 * <p>Generates isolated dataset candidates across all 10 categories with strict gates:
 * PUBLISHED-only documents, PII/OTP/API-key/password blocking, prompt-injection blocking,
 * JSON schema verification, citation verification, exact &amp; semantic deduplication,
 * frozen benchmark leakage prevention, Admin approval staging, and deterministic 80/10/10 splitting.</p>
 */
@Service
public class AutomatedDatasetService {

    private static final Set<String> VALID_SOURCE_TYPES = Set.of(
            "PUBLISHED_DOC", "VERIFIED_ANSWER", "VERIFIED_EXPERIENCE",
            "VERIFIED_RECOVERY", "MODERATED_FEEDBACK", "VALID_TOOL_RECORD", "VERIFIED_TEST"
    );

    private static final Pattern EXTRA_SENSITIVE_PATTERN = Pattern.compile(
            "(?i)(?:\\b(?:otp|mã\\s*xác\\s*thực|secret_key|private_key)\\s*[:=]?\\s*[A-Za-z0-9_-]{4,}"
                    + "|\\bsk-[A-Za-z0-9_-]{12,}\\b|\\bAIza[0-9A-Za-z_-]{16,}\\b"
                    + "|\\b(?:password|mật\\s*khẩu)\\s*[:=]\\s*\\S{3,}"
                    + "|\\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}\\b"
                    + "|\\b0[35789][0-9]{8}\\b)");

    private final AdaptiveLearningPolicy policy;
    private final DataLeakageProtectionService dlpService;
    private final PromptInjectionDetector injectionDetector;
    private final ObjectMapper objectMapper;

    private final ConcurrentHashMap<String, DatasetCandidateRecord> candidates = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, String> hashIndex = new ConcurrentHashMap<>();
    private final Set<String> frozenBenchmarkHashes = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<String, DatasetVersionRecord> datasetVersions = new ConcurrentHashMap<>();

    @Autowired
    public AutomatedDatasetService(
            AdaptiveLearningPolicy policy,
            @Autowired(required = false) DataLeakageProtectionService dlpService,
            @Autowired(required = false) PromptInjectionDetector injectionDetector,
            ObjectMapper objectMapper
    ) {
        this.policy = policy;
        this.dlpService = dlpService != null ? dlpService : new DataLeakageProtectionService(null);
        this.injectionDetector = injectionDetector != null ? injectionDetector : new PromptInjectionDetector();
        this.objectMapper = objectMapper;
    }

    /** Registers frozen benchmark prompts so training/candidate datasets can NEVER leak benchmark items (§9). */
    public void registerFrozenBenchmarkPrompt(String promptText) {
        if (promptText != null && !promptText.isBlank()) {
            frozenBenchmarkHashes.add(sha256(normalizeText(promptText)));
        }
    }

    /** Validates and stages a new Dataset Candidate into isolated PENDING_APPROVAL storage (§9). */
    public DatasetCandidateRecord submitCandidate(DatasetCandidateInput input) {
        String now = Instant.now().toString();
        String id = "cand_" + UUID.randomUUID().toString().substring(0, 10);

        if (input == null || input.category() == null
                || input.promptText() == null || input.promptText().isBlank()
                || input.responseText() == null || input.responseText().isBlank()) {
            return saveRejected(id, input, "EMPTY_OR_MISSING_FIELDS", now);
        }

        // 1. Source eligibility & PUBLISHED-only document gate
        String srcType = input.sourceType() == null ? "" : input.sourceType().strip().toUpperCase(Locale.ROOT);
        if (!VALID_SOURCE_TYPES.contains(srcType)) {
            return saveRejected(id, input, "INVALID_SOURCE_TYPE:" + srcType, now);
        }
        if (input.containsPrivateData()) {
            return saveRejected(id, input, "PRIVATE_DATA_FORBIDDEN", now);
        }
        if (input.sourceDocumentStatus() != null && !input.sourceDocumentStatus().isBlank()
                && !"PUBLISHED".equalsIgnoreCase(input.sourceDocumentStatus().strip())) {
            return saveRejected(id, input, "UNPUBLISHED_DOCUMENT_FORBIDDEN:" + input.sourceDocumentStatus(), now);
        }

        String combined = input.promptText() + "\n" + input.responseText();

        // 2. PII / OTP / Password / API Key screening (§9, §17)
        if (EXTRA_SENSITIVE_PATTERN.matcher(combined).find()
                || dlpService.inspectAndRedact(combined, true).leakDetected()) {
            return saveRejected(id, input, "PII_OR_SECRET_DETECTED", now);
        }

        // 3. Prompt Injection screening (§9, §17)
        if (injectionDetector.inspect(input.promptText(), InjectionSource.USER_PROMPT).detected()
                || injectionDetector.inspect(input.responseText(), InjectionSource.CHAT_HISTORY).detected()) {
            return saveRejected(id, input, "PROMPT_INJECTION_DETECTED", now);
        }

        // 4. JSON Schema validation when structured JSON output is expected (§9)
        if (input.jsonExpected()
                || input.category() == DatasetCategory.INTENT_CLASSIFICATION
                || input.category() == DatasetCategory.TOOL_SELECTION) {
            try {
                objectMapper.readTree(input.responseText());
            } catch (Exception ex) {
                return saveRejected(id, input, "INVALID_JSON_SCHEMA", now);
            }
        }

        // 5. Citation verification gate for grounded answering (§9)
        if (input.category() == DatasetCategory.GROUNDED_ANSWERING && !input.citationsVerified()) {
            return saveRejected(id, input, "UNVERIFIED_CITATIONS", now);
        }

        // 6. Benchmark leakage guard (§9)
        String promptHash = sha256(normalizeText(input.promptText()));
        if (frozenBenchmarkHashes.contains(promptHash)) {
            return saveRejected(id, input, "BENCHMARK_LEAKAGE_PREVENTED", now);
        }

        // 7. Exact & semantic near-duplicate detection (§9)
        String contentHash = sha256(input.category().name() + "|" + normalizeText(input.promptText()) + "|" + normalizeText(input.responseText()));
        if (hashIndex.containsKey(contentHash)) {
            return saveRejected(id, input, "EXACT_DUPLICATE", now);
        }
        Set<String> newTokens = tokenize(input.promptText());
        for (DatasetCandidateRecord existing : candidates.values()) {
            if ("REJECTED".equals(existing.status())) continue;
            if (existing.category() == input.category() && jaccard(newTokens, tokenize(existing.promptText())) >= 0.88) {
                return saveRejected(id, input, "SEMANTIC_DUPLICATE", now);
            }
        }

        double qualityScore = computeQualityScore(input);
        DatasetCandidateRecord staged = new DatasetCandidateRecord(
                id, input.category(), srcType,
                input.sourceReference() == null ? "internal" : input.sourceReference(),
                input.promptText().strip(), input.responseText().strip(),
                contentHash, qualityScore, "UNASSIGNED",
                "PENDING_APPROVAL", // Strictly isolated until Admin approval!
                null, null, null, now, null);
        candidates.put(id, staged);
        hashIndex.put(contentHash, id);
        return staged;
    }

    /** Admin approves a staged PENDING_APPROVAL candidate for inclusion in future dataset versions. */
    public Optional<DatasetCandidateRecord> approveCandidate(String candidateId, String adminActor) {
        return Optional.ofNullable(candidates.computeIfPresent(candidateId, (k, cur) -> {
            if (!"PENDING_APPROVAL".equals(cur.status())) return cur;
            return new DatasetCandidateRecord(
                    cur.candidateId(), cur.category(), cur.sourceType(), cur.sourceReference(),
                    cur.promptText(), cur.responseText(), cur.contentHash(), cur.qualityScore(),
                    cur.splitBucket(), "APPROVED", null, cur.datasetVersionId(),
                    adminActor == null ? "admin" : adminActor, cur.createdAtUtc(), Instant.now().toString());
        }));
    }

    /** Admin rejects a staged candidate. */
    public Optional<DatasetCandidateRecord> rejectCandidate(String candidateId, String adminActor, String reason) {
        return Optional.ofNullable(candidates.computeIfPresent(candidateId, (k, cur) -> new DatasetCandidateRecord(
                cur.candidateId(), cur.category(), cur.sourceType(), cur.sourceReference(),
                cur.promptText(), cur.responseText(), cur.contentHash(), cur.qualityScore(),
                "UNASSIGNED", "REJECTED",
                reason == null ? "Bị từ chối bởi Admin." : reason,
                cur.datasetVersionId(), adminActor == null ? "admin" : adminActor,
                cur.createdAtUtc(), Instant.now().toString())));
    }

    /**
     * Packages all APPROVED candidates into a versioned 80/10/10 split with deterministic
     * content-hash assignment (guarantees zero train/val/test leakage!).
     */
    public Optional<DatasetVersionRecord> buildVersionedDataset(String adminActor) {
        List<DatasetCandidateRecord> approved = candidates.values().stream()
                .filter(c -> "APPROVED".equals(c.status()))
                .sorted(Comparator.comparing(DatasetCandidateRecord::contentHash))
                .toList();
        if (approved.isEmpty()) return Optional.empty();

        String versionId = "ds_v8_" + UUID.randomUUID().toString().substring(0, 8);
        int n = approved.size();
        int trainTarget = n >= 10 ? (int) Math.round(n * policy.getDatasetTrainRatio()) : Math.max(1, n - Math.min(2, n - 1));
        int valTarget = n >= 10 ? (int) Math.round(n * policy.getDatasetValRatio()) : (n >= 2 ? 1 : 0);

        int train = 0, val = 0, test = 0;
        StringBuilder checksumInput = new StringBuilder();
        double totalQuality = 0.0;

        for (int i = 0; i < n; i++) {
            DatasetCandidateRecord c = approved.get(i);
            String bucket;
            if (i < trainTarget) { bucket = "TRAIN"; train++; }
            else if (i < trainTarget + valTarget) { bucket = "VALIDATION"; val++; }
            else { bucket = "TEST"; test++; }

            checksumInput.append(c.contentHash()).append(':').append(bucket).append('\n');
            totalQuality += c.qualityScore();
            candidates.put(c.candidateId(), new DatasetCandidateRecord(
                    c.candidateId(), c.category(), c.sourceType(), c.sourceReference(),
                    c.promptText(), c.responseText(), c.contentHash(), c.qualityScore(),
                    bucket, c.status(), c.rejectionReason(), versionId, c.reviewedBy(),
                    c.createdAtUtc(), c.reviewedAtUtc()));
        }

        int rejected = (int) candidates.values().stream().filter(c -> "REJECTED".equals(c.status())).count();
        DatasetVersionRecord version = new DatasetVersionRecord(
                versionId, candidates.size(), n, rejected, train, val, test,
                Math.round((totalQuality / n) * 100.0) / 100.0,
                sha256(checksumInput.toString()),
                "APPROVED",
                adminActor == null ? "admin" : adminActor,
                Instant.now().toString());
        datasetVersions.put(versionId, version);
        return Optional.of(version);
    }

    public List<DatasetCandidateRecord> listCandidates(String statusFilter) {
        return candidates.values().stream()
                .filter(c -> statusFilter == null || statusFilter.isBlank() || statusFilter.equalsIgnoreCase(c.status()))
                .sorted(Comparator.comparing(DatasetCandidateRecord::createdAtUtc).reversed())
                .toList();
    }

    public List<DatasetVersionRecord> listVersions() {
        return datasetVersions.values().stream()
                .sorted(Comparator.comparing(DatasetVersionRecord::createdAtUtc).reversed())
                .toList();
    }

    public Map<String, Object> getSummaryMetrics() {
        int pending = 0, approved = 0, rejected = 0;
        Map<String, Integer> byCategory = new LinkedHashMap<>();
        for (DatasetCandidateRecord c : candidates.values()) {
            switch (c.status()) {
                case "PENDING_APPROVAL" -> pending++;
                case "APPROVED" -> approved++;
                case "REJECTED" -> rejected++;
            }
            byCategory.merge(c.category().name(), 1, Integer::sum);
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("totalCandidates", candidates.size());
        m.put("pendingApproval", pending);
        m.put("approvedSamples", approved);
        m.put("rejectedSamples", rejected);
        m.put("totalDatasetVersions", datasetVersions.size());
        m.put("byCategory", byCategory);
        return m;
    }

    private DatasetCandidateRecord saveRejected(String id, DatasetCandidateInput input, String reason, String now) {
        DatasetCandidateRecord rej = new DatasetCandidateRecord(
                id,
                input != null && input.category() != null ? input.category() : DatasetCategory.GROUNDED_ANSWERING,
                input != null && input.sourceType() != null ? input.sourceType() : "UNKNOWN",
                input != null && input.sourceReference() != null ? input.sourceReference() : "unknown",
                "[REDACTED_REJECTED]", "[REDACTED_REJECTED]",
                sha256(id + ":" + reason), 0.0, "UNASSIGNED", "REJECTED", reason, null, "auto-validator", now, now);
        candidates.put(id, rej);
        return rej;
    }

    private static double computeQualityScore(DatasetCandidateInput in) {
        double score = 0.65;
        if (in.citationsVerified()) score += 0.15;
        if (in.responseText().strip().length() >= 40) score += 0.10;
        if ("PUBLISHED_DOC".equalsIgnoreCase(in.sourceType()) || "VERIFIED_ANSWER".equalsIgnoreCase(in.sourceType())) {
            score += 0.10;
        }
        return Math.round(Math.min(1.0, score) * 100.0) / 100.0;
    }

    private static String normalizeText(String s) {
        return s == null ? "" : s.strip().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }

    private static Set<String> tokenize(String s) {
        Set<String> out = new HashSet<>();
        for (String p : normalizeText(s).split("[^\\p{L}\\p{N}]+")) {
            if (p.length() >= 2) out.add(p);
        }
        return out;
    }

    private static double jaccard(Set<String> a, Set<String> b) {
        if (a.isEmpty() || b.isEmpty()) return 0.0;
        int inter = 0;
        for (String t : a) if (b.contains(t)) inter++;
        int union = a.size() + b.size() - inter;
        return union == 0 ? 0.0 : (double) inter / union;
    }

    private static String sha256(String raw) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] h = md.digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : h) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception ex) {
            return Integer.toHexString(raw.hashCode());
        }
    }
}
