package com.hieu.edurepo.assistant.learning;

import com.hieu.edurepo.assistant.cache.LocalEmbeddingService;
import com.hieu.edurepo.assistant.learning.AdaptiveLearningModels.*;
import com.hieu.edurepo.assistant.memory.agent.MemoryAgentService;
import com.hieu.edurepo.assistant.security.agent.DataLeakageProtectionService;
import com.hieu.edurepo.assistant.security.agent.PromptInjectionDetector;
import com.hieu.edurepo.assistant.security.agent.SecurityDecision.AgentIdentity;
import com.hieu.edurepo.assistant.security.agent.SecurityDecision.InjectionSource;
import com.hieu.edurepo.enums.RoleName;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Module 01 – Experience Memory System (EduRepo Agent 8.0 – Phase 08, §3).
 *
 * <p>Stores sanitized, permission-partitioned short-term and long-term execution experiences,
 * supports semantic + lexical retrieval, time-decay down-weighting of stale experiences,
 * duplicate elimination, capacity bounds, and automatic TTL cleanup. Strictly isolates
 * {@code USER_PRIVATE} experiences by {@code ownerId} and NEVER overrides live source data
 * or security policies.</p>
 */
@Service
public class ExperienceMemoryService {

    private static final String AGENT_VERSION = "edurepo-agent-8.0-p08";

    private final AdaptiveLearningPolicy policy;
    private final DataLeakageProtectionService dlpService;
    private final PromptInjectionDetector injectionDetector;
    private final LocalEmbeddingService localEmbeddingService;
    private final MemoryAgentService memoryAgentService;
    private final Clock clock;

    private final ConcurrentHashMap<String, ExperienceRecord> store = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, String> idByContentHash = new ConcurrentHashMap<>();
    private final AtomicInteger deduplicatedCount = new AtomicInteger(0);
    private final AtomicInteger blockedInjectionCount = new AtomicInteger(0);

    @Autowired
    public ExperienceMemoryService(
            AdaptiveLearningPolicy policy,
            @Autowired(required = false) DataLeakageProtectionService dlpService,
            @Autowired(required = false) PromptInjectionDetector injectionDetector,
            @Autowired(required = false) LocalEmbeddingService localEmbeddingService,
            @Autowired(required = false) MemoryAgentService memoryAgentService
    ) {
        this(policy, dlpService, injectionDetector, localEmbeddingService, memoryAgentService, Clock.systemUTC());
    }

    public ExperienceMemoryService(
            AdaptiveLearningPolicy policy,
            DataLeakageProtectionService dlpService,
            PromptInjectionDetector injectionDetector,
            LocalEmbeddingService localEmbeddingService,
            MemoryAgentService memoryAgentService,
            Clock clock
    ) {
        this.policy = policy;
        this.dlpService = dlpService != null ? dlpService : new DataLeakageProtectionService(null);
        this.injectionDetector = injectionDetector != null ? injectionDetector : new PromptInjectionDetector();
        this.localEmbeddingService = localEmbeddingService;
        this.memoryAgentService = memoryAgentService;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    /**
     * Records a new execution experience after strict DLP redaction, prompt-injection screening,
     * RBAC scope validation, and duplicate detection.
     */
    public Optional<ExperienceRecord> recordExperience(ExperienceWriteRequest req) {
        if (!policy.isEnabled() || req == null) return Optional.empty();
        if (req.rawContext() == null || req.rawContext().isBlank()) return Optional.empty();

        // 1. Block memory poisoning / prompt injection before storing (§3, §17)
        var inj = injectionDetector.inspect(req.rawContext(), InjectionSource.INTER_AGENT);
        if (inj.detected()) {
            blockedInjectionCount.incrementAndGet();
            return Optional.empty();
        }

        // 2. Enforce RBAC for shared/admin scopes
        ExperienceScope scope = req.scope() == null ? ExperienceScope.USER_PRIVATE : req.scope();
        boolean isAdmin = req.actorRoles() != null && req.actorRoles().contains(RoleName.ADMIN);
        if (scope == ExperienceScope.ADMIN_OPERATIONAL && !isAdmin) {
            return Optional.empty();
        }
        if (scope == ExperienceScope.USER_PRIVATE && req.ownerId() == null) {
            return Optional.empty();
        }

        // 3. Redact PII / secrets / tokens (§3, §17)
        String sanitized = dlpService.inspectAndRedact(req.rawContext(), true).sanitizedText();
        if (sanitized.length() > 1_200) sanitized = sanitized.substring(0, 1_200) + "…";

        String intent = norm(req.intent(), "GENERAL");
        String taskType = norm(req.taskType(), "CHAT_TASK");
        String strategy = norm(req.strategyUsed(), "HYBRID_RAG");
        ExperienceTier tier = req.tier() == null ? ExperienceTier.LONG_TERM : req.tier();
        String hash = computeHash(scope.name() + "|" + req.ownerId() + "|" + intent + "|" + strategy + "|" + sanitized.toLowerCase(Locale.ROOT));

        Instant now = clock.instant();
        String expiresAt = (tier == ExperienceTier.SHORT_TERM)
                ? now.plus(policy.getShortTermExperienceTtlHours(), ChronoUnit.HOURS).toString()
                : now.plus(policy.getLongTermExperienceTtlDays(), ChronoUnit.DAYS).toString();

        // 4. Duplicate detection & atomic reinforcement (never duplicates identical experience!)
        String existingId = idByContentHash.get(hash);
        if (existingId != null) {
            ExperienceRecord reinforced = store.computeIfPresent(existingId, (k, cur) -> new ExperienceRecord(
                    cur.experienceId(), cur.taskType(), cur.intent(), cur.scope(), tier, cur.ownerId(),
                    cur.sanitizedContext(), cur.strategyUsed(), cur.toolsSelected(),
                    req.executionOutcome() != null ? req.executionOutcome() : cur.executionOutcome(),
                    req.succeeded(),
                    Math.min(1.0, (cur.confidenceScore() + clamp01(req.confidenceScore())) / 2.0 + (req.succeeded() ? 0.05 : -0.05)),
                    1.0, // refreshed recency
                    req.durationMs() > 0 ? req.durationMs() : cur.durationMs(),
                    req.userFeedback() != null ? req.userFeedback() : cur.userFeedback(),
                    AGENT_VERSION,
                    req.modelVersion() != null ? req.modelVersion() : cur.modelVersion(),
                    cur.contentHash(), cur.embeddingVector(),
                    cur.usageCount() + 1, cur.createdAtUtc(), now.toString(), expiresAt));
            if (reinforced != null) {
                deduplicatedCount.incrementAndGet();
                return Optional.of(reinforced);
            }
        }

        // 5. Capacity & TTL enforcement before inserting
        purgeExpiredAndEnforceCapacity();

        float[] vec = embedSafely(intent + " " + strategy + " " + sanitized);
        String expId = "exp_" + UUID.randomUUID().toString().substring(0, 12);
        ExperienceRecord fresh = new ExperienceRecord(
                expId, taskType, intent, scope, tier, req.ownerId(), sanitized, strategy,
                req.toolsSelected() == null ? List.of() : List.copyOf(req.toolsSelected()),
                req.executionOutcome() == null ? (req.succeeded() ? "SUCCESS" : "FAILED") : req.executionOutcome(),
                req.succeeded(),
                clamp01(req.confidenceScore()),
                1.0,
                Math.max(0L, req.durationMs()),
                req.userFeedback(),
                AGENT_VERSION,
                req.modelVersion() == null ? "edurepo-qwen35:2b" : req.modelVersion(),
                hash, vec, 0, now.toString(), now.toString(), expiresAt);

        store.put(expId, fresh);
        idByContentHash.put(hash, expId);

        // Bridge verified shared successes into Phase 03 MemoryAgentService (no duplicate silos!)
        if (memoryAgentService != null && scope != ExperienceScope.USER_PRIVATE && req.succeeded() && req.confidenceScore() >= 0.75) {
            try {
                memoryAgentService.recordEpisodicEvent(
                        AgentIdentity.ADAPTIVE_LEARNING_AGENT,
                        taskType,
                        "intent=" + intent + "; " + sanitized,
                        fresh.toolsSelected(),
                        strategy,
                        "RESOLVED",
                        true,
                        fresh.modelVersion(),
                        null, null, true);
            } catch (Exception ignored) {}
        }

        return Optional.of(fresh);
    }

    /**
     * Retrieves top-K similar experiences strictly partitioned by access rights (RBAC + ownerId).
     * Applies time-decay to stale experiences so fresh verified experiences rank above outdated ones.
     */
    public List<ExperienceMatch> retrieveSimilar(ExperienceQuery query) {
        if (!policy.isEnabled() || query == null || query.queryText() == null || query.queryText().isBlank()) {
            return List.of();
        }
        Instant now = clock.instant();
        boolean isAdmin = query.actorRoles() != null && query.actorRoles().contains(RoleName.ADMIN);
        float[] qVec = embedSafely((query.intent() == null ? "" : query.intent() + " ") + query.queryText());
        Set<String> qTokens = tokenize(query.queryText() + " " + (query.intent() == null ? "" : query.intent()));

        List<ExperienceMatch> matches = new ArrayList<>();
        for (ExperienceRecord rec : store.values()) {
            if (isExpired(rec, now)) continue;
            if (!query.includeShortTerm() && rec.tier() == ExperienceTier.SHORT_TERM) continue;
            // Strict RBAC & owner isolation — NEVER leak USER_PRIVATE across users (§3, §17)!
            if (!canAccess(rec, query.actorId(), isAdmin)) continue;

            double semSim = (qVec != null && rec.embeddingVector() != null)
                    ? Math.max(0.0, cosine(qVec, rec.embeddingVector()))
                    : 0.0;
            double lexSim = jaccard(qTokens, tokenize(rec.intent() + " " + rec.sanitizedContext() + " " + rec.strategyUsed()));
            double intentBonus = (query.intent() != null && !query.intent().isBlank()
                    && query.intent().equalsIgnoreCase(rec.intent())) ? 0.20 : 0.0;

            double sim = (qVec != null && rec.embeddingVector() != null)
                    ? Math.min(1.0, 0.65 * semSim + 0.35 * lexSim + intentBonus)
                    : Math.min(1.0, lexSim + intentBonus);
            if (sim < 0.12) continue;

            double decay = computeDecayWeight(rec.lastUsedAtUtc(), now);
            double outcomeBoost = rec.succeeded() ? 1.0 : 0.45;
            double rank = sim * decay * (0.45 + 0.55 * rec.confidenceScore()) * outcomeBoost;
            matches.add(new ExperienceMatch(rec, round4(sim), round4(rank)));
        }

        matches.sort(Comparator.comparingDouble(ExperienceMatch::effectiveRankScore).reversed());
        int limit = Math.max(1, Math.min(query.maxResults() <= 0 ? 5 : query.maxResults(), 20));
        List<ExperienceMatch> top = matches.size() <= limit ? matches : matches.subList(0, limit);

        // Atomically update usage stats on accessed live records (Phase 06.5 BUG-01 safe pattern!)
        for (ExperienceMatch m : top) {
            store.computeIfPresent(m.record().experienceId(), (k, cur) -> new ExperienceRecord(
                    cur.experienceId(), cur.taskType(), cur.intent(), cur.scope(), cur.tier(), cur.ownerId(),
                    cur.sanitizedContext(), cur.strategyUsed(), cur.toolsSelected(), cur.executionOutcome(),
                    cur.succeeded(), cur.confidenceScore(), computeDecayWeight(cur.lastUsedAtUtc(), now),
                    cur.durationMs(), cur.userFeedback(), cur.agentVersion(), cur.modelVersion(),
                    cur.contentHash(), cur.embeddingVector(), cur.usageCount() + 1,
                    cur.createdAtUtc(), now.toString(), cur.expiresAtUtc()));
        }
        return List.copyOf(top);
    }

    /** Updates an existing experience record with validated user/admin feedback. */
    public Optional<ExperienceRecord> applyFeedback(String experienceId, boolean positive, String feedbackLabel) {
        if (experienceId == null) return Optional.empty();
        return Optional.ofNullable(store.computeIfPresent(experienceId, (k, cur) -> {
            double nextConf = clamp01(cur.confidenceScore() + (positive ? 0.08 : -0.20));
            return new ExperienceRecord(
                    cur.experienceId(), cur.taskType(), cur.intent(), cur.scope(), cur.tier(), cur.ownerId(),
                    cur.sanitizedContext(), cur.strategyUsed(), cur.toolsSelected(), cur.executionOutcome(),
                    positive ? cur.succeeded() : false, nextConf, cur.decayWeight(), cur.durationMs(),
                    feedbackLabel, cur.agentVersion(), cur.modelVersion(), cur.contentHash(),
                    cur.embeddingVector(), cur.usageCount(), cur.createdAtUtc(), clock.instant().toString(), cur.expiresAtUtc());
        }));
    }

    /** Purges expired experiences and enforces max capacity by evicting lowest-value stale entries first. */
    public int purgeExpiredAndEnforceCapacity() {
        Instant now = clock.instant();
        int removed = 0;
        for (ExperienceRecord rec : List.copyOf(store.values())) {
            if (isExpired(rec, now)) {
                if (store.remove(rec.experienceId()) != null) {
                    idByContentHash.remove(rec.contentHash(), rec.experienceId());
                    removed++;
                }
            }
        }
        int cap = policy.getMaxExperienceRecords();
        if (store.size() > cap) {
            int toEvict = store.size() - cap;
            List<ExperienceRecord> candidates = store.values().stream()
                    .sorted(Comparator.comparingDouble(r -> computeDecayWeight(r.lastUsedAtUtc(), now) * r.confidenceScore()))
                    .limit(toEvict)
                    .toList();
            for (ExperienceRecord ev : candidates) {
                if (store.remove(ev.experienceId()) != null) {
                    idByContentHash.remove(ev.contentHash(), ev.experienceId());
                    removed++;
                }
            }
        }
        return removed;
    }

    public double computeDecayWeight(String lastUsedUtc, Instant now) {
        try {
            long ageHours = Math.max(0L, Duration.between(Instant.parse(lastUsedUtc), now).toHours());
            double ageDays = ageHours / 24.0;
            return Math.max(0.10, Math.exp(-policy.getStaleDecayPerDay() * ageDays));
        } catch (Exception ex) {
            return 1.0;
        }
    }

    public Map<String, Object> getSummaryMetrics() {
        int total = store.size();
        int succeeded = 0, failed = 0, shortTerm = 0, longTerm = 0;
        for (ExperienceRecord r : store.values()) {
            if (r.succeeded()) succeeded++;
            else failed++;
            if (r.tier() == ExperienceTier.SHORT_TERM) shortTerm++;
            else longTerm++;
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("totalExperiences", total);
        m.put("succeededExperiences", succeeded);
        m.put("failedExperiences", failed);
        m.put("shortTermCount", shortTerm);
        m.put("longTermCount", longTerm);
        m.put("deduplicatedCount", deduplicatedCount.get());
        m.put("blockedInjectionCount", blockedInjectionCount.get());
        return m;
    }

    public List<ExperienceRecord> listRecent(int limit) {
        return store.values().stream()
                .sorted(Comparator.comparing(ExperienceRecord::lastUsedAtUtc).reversed())
                .limit(Math.max(1, limit))
                .toList();
    }

    private static boolean canAccess(ExperienceRecord rec, long actorId, boolean isAdmin) {
        return switch (rec.scope()) {
            case USER_PRIVATE -> rec.ownerId() != null && rec.ownerId() == actorId;
            case SHARED_VERIFIED -> true;
            case ADMIN_OPERATIONAL -> isAdmin;
        };
    }

    private static boolean isExpired(ExperienceRecord rec, Instant now) {
        if (rec.expiresAtUtc() == null || rec.expiresAtUtc().isBlank()) return false;
        try {
            return now.isAfter(Instant.parse(rec.expiresAtUtc()));
        } catch (Exception ex) {
            return false;
        }
    }

    private float[] embedSafely(String text) {
        if (localEmbeddingService == null || text == null || text.isBlank()) return null;
        try {
            return localEmbeddingService.embed(text);
        } catch (Exception ex) {
            return null;
        }
    }

    private static double cosine(float[] a, float[] b) {
        if (a == null || b == null || a.length != b.length || a.length == 0) return 0.0;
        double dot = 0, na = 0, nb = 0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
            na += a[i] * a[i];
            nb += b[i] * b[i];
        }
        return (na <= 1e-9 || nb <= 1e-9) ? 0.0 : dot / (Math.sqrt(na) * Math.sqrt(nb));
    }

    private static Set<String> tokenize(String s) {
        if (s == null || s.isBlank()) return Set.of();
        String[] parts = s.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+");
        Set<String> out = new HashSet<>();
        for (String p : parts) {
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

    private static String computeHash(String raw) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] h = md.digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 16; i++) sb.append(String.format("%02x", h[i]));
            return sb.toString();
        } catch (Exception ex) {
            return Integer.toHexString(raw.hashCode());
        }
    }

    private static String norm(String s, String def) {
        return (s == null || s.isBlank()) ? def : s.strip();
    }

    private static double clamp01(double v) {
        return Math.max(0.0, Math.min(1.0, v));
    }

    private static double round4(double v) {
        return Math.round(v * 10000.0) / 10000.0;
    }
}
