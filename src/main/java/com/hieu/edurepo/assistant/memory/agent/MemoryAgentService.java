package com.hieu.edurepo.assistant.memory.agent;

import com.hieu.edurepo.assistant.cache.AiResponseCacheService;
import com.hieu.edurepo.assistant.cache.LocalEmbeddingService;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.memory.agent.MemoryAgentModels.*;
import com.hieu.edurepo.assistant.reflection.ReflectionResult.*;
import com.hieu.edurepo.assistant.security.agent.SecurityDecision.AgentIdentity;
import com.hieu.edurepo.assistant.service.QueryNormalizationService;
import com.hieu.edurepo.enums.RoleName;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;

/**
 * EduRepo Agent 7.0 – Phase 03: Unified Intelligent Memory Agent Service.
 *
 * <p>Coordinates all 8 memory capabilities (Working, Short-Term, Long-Term, Episodic, Semantic,
 * Procedural, Shared Agent Memory, and Hybrid Cache coordination), 6-factor Memory Ranking,
 * Content-Hash deduplication, Conflict Resolution against live MySQL, 7-state Lifecycle Management,
 * Restart Persistence, Reflection experience ingestion, Security enforcement, and Night Agent maintenance.</p>
 */
@Service
public class MemoryAgentService {

    private static final Logger log = LoggerFactory.getLogger(MemoryAgentService.class);
    private static final int DEFAULT_MAX_RECORDS = 1500;
    private static final int MAX_EPISODIC_EVENTS = 500;
    private static final int MAX_CONFLICTS = 200;

    private final AssistantProperties assistantProperties;
    private final MemorySecurityService securityService;
    private final WorkingMemoryService workingMemoryService;
    private final ProceduralMemoryService proceduralMemoryService;
    private final MemoryConflictResolver conflictResolver;
    private final MemoryMetricsService metricsService;
    private final LocalEmbeddingService localEmbeddingService;
    private final AiResponseCacheService aiResponseCacheService;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    private final ConcurrentHashMap<String, MemoryRecord> memoryStore = new ConcurrentHashMap<>();
    private final Deque<EpisodicEvent> episodicEvents = new ConcurrentLinkedDeque<>();
    private final Deque<ConflictRecord> conflictHistory = new ConcurrentLinkedDeque<>();

    private volatile RankingWeights rankingWeights = RankingWeights.defaults();
    private volatile int maxCapacityRecords = DEFAULT_MAX_RECORDS;

    @Autowired
    public MemoryAgentService(
            AssistantProperties assistantProperties,
            MemorySecurityService securityService,
            WorkingMemoryService workingMemoryService,
            ProceduralMemoryService proceduralMemoryService,
            MemoryConflictResolver conflictResolver,
            MemoryMetricsService metricsService,
            @Autowired(required = false) LocalEmbeddingService localEmbeddingService,
            @Autowired(required = false) AiResponseCacheService aiResponseCacheService,
            ObjectMapper objectMapper
    ) {
        this(assistantProperties, securityService, workingMemoryService, proceduralMemoryService,
                conflictResolver, metricsService, localEmbeddingService, aiResponseCacheService, objectMapper, Clock.systemUTC());
    }

    public MemoryAgentService(
            AssistantProperties assistantProperties,
            MemorySecurityService securityService,
            WorkingMemoryService workingMemoryService,
            ProceduralMemoryService proceduralMemoryService,
            MemoryConflictResolver conflictResolver,
            MemoryMetricsService metricsService,
            LocalEmbeddingService localEmbeddingService,
            AiResponseCacheService aiResponseCacheService,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this.assistantProperties = assistantProperties;
        this.securityService = securityService;
        this.workingMemoryService = workingMemoryService;
        this.proceduralMemoryService = proceduralMemoryService;
        this.conflictResolver = conflictResolver;
        this.metricsService = metricsService;
        this.localEmbeddingService = localEmbeddingService;
        this.aiResponseCacheService = aiResponseCacheService;
        this.objectMapper = objectMapper;
        this.clock = clock == null ? Clock.systemUTC() : clock;
        loadPersistedState();
    }

    public void setRankingWeights(RankingWeights weights) {
        if (weights != null) this.rankingWeights = weights;
    }

    public void setMaxCapacityRecords(int maxRecords) {
        this.maxCapacityRecords = Math.max(10, maxRecords);
    }

    /**
     * Stores or updates a memory record with mandatory Security check, Content-Hash deduplication,
     * local embedding reuse (never re-embeds unchanged content), and capacity governance.
     */
    public Optional<MemoryRecord> storeMemory(
            MemoryType type,
            VisibilityScope scope,
            Long ownerId,
            String sessionId,
            AgentIdentity agent,
            long actorId,
            Set<RoleName> actorRoles,
            String topic,
            String rawContent,
            String sourceReference,
            double importance,
            double reliability,
            boolean verified,
            boolean sourceDocumentPublished,
            Duration ttl
    ) {
        var check = securityService.validateWrite(scope, ownerId, actorId, actorRoles, agent, rawContent, sourceDocumentPublished);
        if (!check.allowed()) {
            metricsService.recordWrite(false);
            return Optional.empty();
        }
        String sanitized = check.sanitizedContent();
        String hash = sha256(scope.name() + "|" + (ownerId == null ? "0" : ownerId) + "|" + QueryNormalizationService.fold(sanitized));
        String now = clock.instant().toString();
        String exp = (ttl != null && !ttl.isNegative() && !ttl.isZero()) ? clock.instant().plus(ttl).toString() : null;

        // Content-Hash deduplication: refresh existing identical record without duplicating or re-embedding
        for (MemoryRecord existing : memoryStore.values()) {
            if (hash.equals(existing.contentHash()) && existing.visibilityScope() == scope
                    && Objects.equals(existing.ownerId(), ownerId)) {
                MemoryRecord refreshed = new MemoryRecord(
                        existing.memoryId(), existing.memoryType(), existing.ownerId(), existing.sessionId(),
                        existing.agentId(), existing.visibilityScope(),
                        sourceReference != null ? sourceReference : existing.sourceReference(),
                        existing.contentHash(),
                        topic != null ? topic : existing.topic(),
                        existing.content(),
                        Math.max(existing.importanceScore(), clamp01(importance)),
                        Math.max(existing.reliabilityScore(), clamp01(reliability)),
                        existing.usageCount(), existing.successCount(),
                        verified ? LifecycleStatus.VERIFIED : existing.lifecycleStatus(),
                        verified ? "VERIFIED" : existing.verificationStatus(),
                        existing.embeddingVersion(), existing.embeddingVector(), existing.modelVersion(),
                        existing.createdAtUtc(), now, now, exp != null ? exp : existing.expirationAtUtc(),
                        existing.versionNumber() + 1);
                memoryStore.put(refreshed.memoryId(), refreshed);
                metricsService.recordWrite(true);
                persistStateSafely();
                return Optional.of(refreshed);
            }
        }

        // Enforce capacity cap while protecting high-importance verified records (§9, §15)
        enforceCapacityLimit();

        // Compute local embedding safely (graceful degradation if embedding service throws or offline)
        float[] vec = computeEmbeddingSafely(sanitized);
        String embVersion = vec != null ? "local-emb-v1" : null;
        String id = "mem_" + UUID.randomUUID().toString().replace("-", "").substring(0, 14);
        MemoryRecord fresh = new MemoryRecord(
                id, type, ownerId, sessionId, agent == null ? "UNKNOWN" : agent.name(),
                scope, sourceReference == null ? "internal" : sourceReference,
                hash, topic == null ? type.name() : topic, sanitized,
                clamp01(importance), clamp01(reliability), 0, 0,
                verified ? LifecycleStatus.VERIFIED : LifecycleStatus.ACTIVE,
                verified ? "VERIFIED" : "UNVERIFIED",
                embVersion, vec,
                assistantProperties != null ? assistantProperties.getOllamaEduRepoModel() : "edurepo-qwen35:2b",
                now, now, now, exp, 1L);

        // Check for topic conflict with existing active record in the same scope
        resolveTopicConflictIfPresent(fresh);

        memoryStore.put(id, fresh);
        metricsService.recordWrite(true);
        persistStateSafely();
        return Optional.of(fresh);
    }

    /** Records an Episodic experience (e.g. PDF scan -> Force OCR success, or Reflection verified fix). */
    public Optional<EpisodicEvent> recordEpisodicEvent(
            AgentIdentity agent, String taskType, String cause, List<String> toolsUsed,
            String strategy, String outcomeStatus, boolean verified, String modelVersion,
            Integer scoreBefore, Integer scoreAfter, boolean reusable) {
        // Never allow secrets/PII into shared episodic memory
        var check = securityService.validateWrite(VisibilityScope.SHARED_OPERATIONAL, null, 0L,
                Set.of(RoleName.ADMIN), agent, cause + " | " + strategy, true);
        if (!check.allowed()) {
            metricsService.recordSecurityEvent();
            return Optional.empty();
        }
        EpisodicEvent ev = new EpisodicEvent(
                "epi_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12),
                clock.instant().toString(),
                agent == null ? "UNKNOWN" : agent.name(),
                taskType == null ? "GENERAL" : taskType,
                truncate(securityService.sanitizeOnRead(cause), 220),
                toolsUsed == null ? List.of() : List.copyOf(toolsUsed),
                truncate(securityService.sanitizeOnRead(strategy), 220),
                outcomeStatus == null ? "COMPLETED" : outcomeStatus,
                verified ? "VERIFIED" : "UNVERIFIED",
                modelVersion == null ? "edurepo-qwen35:2b" : modelVersion,
                scoreBefore, scoreAfter, verified && reusable);
        episodicEvents.addFirst(ev);
        while (episodicEvents.size() > MAX_EPISODIC_EVENTS) episodicEvents.pollLast();
        persistStateSafely();
        return Optional.of(ev);
    }

    /** Reflection Agent Phase 01 -> Memory Agent Phase 03 integration (§10). */
    public void ingestReflectionExperience(ReflectionInput input, ReflectionOutput output) {
        if (output == null || !output.revised() || output.securityBlocked()) return;
        boolean verifiedGood = (output.verdict() == ReflectionVerdict.EXCELLENT || output.verdict() == ReflectionVerdict.PASS)
                && output.finalScore().totalScore() > output.initialScore().totalScore();
        if (!verifiedGood) return; // ONLY verified improved experiences become reusable guidance (§10)
        String cause = output.detectedIssues().isEmpty() ? "QUALITY_REVISION" : truncate(String.join("; ", output.detectedIssues()), 180);
        String strategy = output.strategiesApplied().stream().map(Enum::name).reduce((a, b) -> a + "->" + b).orElse("NONE");
        recordEpisodicEvent(
                AgentIdentity.REFLECTION_AGENT, output.flowType().name(), cause,
                List.of("reflection_agent"), strategy, output.verdict().name(),
                true, output.modelVersion(), output.initialScore().totalScore(), output.finalScore().totalScore(), true);
    }

    /**
     * Intelligent Multi-Tier Memory Retrieval &amp; 6-Factor Memory Ranking (§5, §6).
     * Access control is strictly enforced BEFORE ranking. Dynamic stats queries bypass stale cache.
     */
    public RetrievalBundle retrieve(MemoryQuery query) {
        long t0 = System.nanoTime();
        List<String> tiers = new ArrayList<>();
        boolean isAdmin = query.actorRoles() != null && query.actorRoles().contains(RoleName.ADMIN);
        boolean bypassCache = query.dynamicStatsQuery() || looksLikeDynamicStatsQuery(query.queryText());

        // 1-2. Cache tiers noted (skipped for live dynamic statistics per §5)
        if (!bypassCache) {
            tiers.add("EXACT_CACHE");
            tiers.add("SEMANTIC_CACHE");
        }

        // 3. Working Memory
        WorkingMemoryState working = null;
        if (query.taskId() != null && !query.taskId().isBlank()) {
            tiers.add("WORKING_MEMORY");
            working = workingMemoryService.getWorkingState(query.taskId(), query.actorId(), isAdmin).orElse(null);
        }

        // 4. Short-Term Memory
        List<ShortTermTurn> shortTurns = List.of();
        String shortSummary = "";
        if (query.sessionId() != null && !query.sessionId().isBlank()) {
            tiers.add("SHORT_TERM_MEMORY");
            shortTurns = workingMemoryService.getRecentTurns(query.actorId(), query.sessionId(), 6);
            shortSummary = workingMemoryService.getSessionSummary(query.actorId(), query.sessionId());
        }

        // 5. Long-Term + Semantic + Shared Memory (pre-filtered by RBAC, expiration & live MySQL check!)
        tiers.add("LONG_TERM_AND_SEMANTIC_MEMORY");
        boolean degradedWithoutEmbedding = false;
        float[] queryVec = computeEmbeddingSafely(query.queryText());
        if (queryVec == null) degradedWithoutEmbedding = true;

        Instant now = clock.instant();
        List<RankedMemoryHit> ranked = new ArrayList<>();
        String qFolded = QueryNormalizationService.fold(query.queryText() == null ? "" : query.queryText());
        Set<String> qTokens = extractTerms(qFolded);

        for (MemoryRecord rec : memoryStore.values()) {
            if (isExpired(rec, now)) continue;
            if (rec.lifecycleStatus() == LifecycleStatus.STALE
                    || rec.lifecycleStatus() == LifecycleStatus.CONFLICTED
                    || rec.lifecycleStatus() == LifecycleStatus.ARCHIVED) continue;
            // Mandatory RBAC filter BEFORE ranking (§6, §11)
            if (!securityService.canRead(rec, query.actorId(), query.actorRoles(), query.requestingAgent(), query.sessionId())) {
                continue;
            }
            if (query.preferredTypes() != null && !query.preferredTypes().isEmpty()
                    && !query.preferredTypes().contains(rec.memoryType())) {
                continue;
            }
            // Live MySQL conflict guard: never return stale catalog count!
            if (query.dynamicStatsQuery() || looksLikeDynamicStatsQuery(rec.content())) {
                var liveCheck = conflictResolver.reconcileAgainstLiveMysql(rec);
                if (liveCheck.isPresent()) {
                    memoryStore.put(rec.memoryId(), liveCheck.get().superseded());
                    addConflict(liveCheck.get().conflictRecord());
                    continue;
                }
            }

            double semSim = (queryVec != null && rec.embeddingVector() != null)
                    ? clamp01(cosine(queryVec, rec.embeddingVector()))
                    : 0.0;
            double kwRel = computeKeywordScore(qTokens, rec.topic() + " " + rec.content());
            if (kwRel < 0.08 && semSim < 0.35) continue;

            double imp = clamp01(rec.importanceScore());
            double recency = computeRecencyScore(rec.updatedAtUtc(), now);
            double rel = clamp01(rec.reliabilityScore());
            // Do not boost low-reliability/unverified records merely due to high usage (§6)
            double usage = rel >= 0.6 ? Math.min(1.0, Math.log1p(rec.successCount() + 1) / Math.log(20.0)) : 0.0;

            RankingWeights w = rankingWeights;
            double score = w.semanticSimilarity() * semSim
                    + w.keywordRelevance() * kwRel
                    + w.importance() * imp
                    + w.recency() * recency
                    + w.reliability() * rel
                    + w.usage() * usage;

            // Sanitize on read so memory stays passive reference data; atomic update NEVER resurrects deleted or QUARANTINED records (Phase 06.5 BUG-01)
            String safeContent = securityService.sanitizeOnRead(rec.content());
            MemoryRecord updatedRef = memoryStore.computeIfPresent(rec.memoryId(), (k, cur) -> {
                if (cur.lifecycleStatus() == LifecycleStatus.QUARANTINED
                        || cur.lifecycleStatus() == LifecycleStatus.EXPIRED
                        || cur.lifecycleStatus() == LifecycleStatus.STALE
                        || cur.lifecycleStatus() == LifecycleStatus.ARCHIVED) {
                    return cur;
                }
                return new MemoryRecord(
                        cur.memoryId(), cur.memoryType(), cur.ownerId(), cur.sessionId(), cur.agentId(),
                        cur.visibilityScope(), cur.sourceReference(), cur.contentHash(), cur.topic(), cur.content(),
                        cur.importanceScore(), cur.reliabilityScore(), cur.usageCount() + 1, cur.successCount(),
                        cur.lifecycleStatus(), cur.verificationStatus(), cur.embeddingVersion(), cur.embeddingVector(),
                        cur.modelVersion(), cur.createdAtUtc(), cur.updatedAtUtc(), now.toString(),
                        cur.expirationAtUtc(), cur.versionNumber());
            });
            if (updatedRef == null || updatedRef.lifecycleStatus() == LifecycleStatus.QUARANTINED
                    || updatedRef.lifecycleStatus() == LifecycleStatus.EXPIRED
                    || updatedRef.lifecycleStatus() == LifecycleStatus.STALE
                    || updatedRef.lifecycleStatus() == LifecycleStatus.ARCHIVED) {
                continue;
            }
            MemoryRecord safeRec = new MemoryRecord(
                    updatedRef.memoryId(), updatedRef.memoryType(), updatedRef.ownerId(), updatedRef.sessionId(), updatedRef.agentId(),
                    updatedRef.visibilityScope(), updatedRef.sourceReference(), updatedRef.contentHash(), updatedRef.topic(), safeContent,
                    updatedRef.importanceScore(), updatedRef.reliabilityScore(), updatedRef.usageCount(), updatedRef.successCount(),
                    updatedRef.lifecycleStatus(), updatedRef.verificationStatus(), updatedRef.embeddingVersion(), updatedRef.embeddingVector(),
                    updatedRef.modelVersion(), updatedRef.createdAtUtc(), updatedRef.updatedAtUtc(), updatedRef.lastAccessedAtUtc(),
                    updatedRef.expirationAtUtc(), updatedRef.versionNumber());
            ranked.add(new RankedMemoryHit(safeRec, round4(score), round4(semSim), round4(kwRel), round4(imp), round4(recency), round4(rel), round4(usage)));
        }
        ranked.sort((a, b) -> Double.compare(b.totalScore(), a.totalScore()));
        int cap = Math.max(1, Math.min(query.maxResults() <= 0 ? 5 : query.maxResults(), 10));
        if (ranked.size() > cap) ranked = new ArrayList<>(ranked.subList(0, cap));

        // 6. Episodic Memory recall (verified reusable experiences only)
        tiers.add("EPISODIC_MEMORY");
        List<EpisodicEvent> episodes = recallVerifiedExperiences(qTokens, 3);

        // 7. Procedural Memory recall (approved playbooks only)
        tiers.add("PROCEDURAL_MEMORY");
        List<ProcedureRecord> procs = proceduralMemoryService.matchApprovedProcedures(query.queryText(), 3);

        long durMs = Math.max(0L, (System.nanoTime() - t0) / 1_000_000L);
        boolean anyHit = !ranked.isEmpty() || !episodes.isEmpty() || !procs.isEmpty() || !shortTurns.isEmpty() || working != null;
        metricsService.recordRetrieval(anyHit, durMs, episodes.size());

        return new RetrievalBundle(tiers, working, shortTurns, shortSummary, ranked, episodes, procs, bypassCache, degradedWithoutEmbedding, durMs);
    }

    /**
     * Memory Consolidation &amp; Nightly Maintenance Cycle (§7, §9, §12).
     * Never deletes original chat history; preserves provenance and auditability.
     */
    public MaintenanceSummary runConsolidationAndMaintenance() {
        Instant now = clock.instant();
        int scanned = memoryStore.size();
        int duplicatesMerged = 0;
        int expiredMarked = 0;
        int staleMarked = 0;
        int conflictsDetected = 0;
        int conflictsResolved = 0;
        int missingEmb = 0;
        int consolidatedExp = 0;
        List<String> notes = new ArrayList<>();

        Map<String, MemoryRecord> seenByHash = new HashMap<>();
        List<MemoryRecord> snapshot = new ArrayList<>(memoryStore.values());
        for (MemoryRecord rec : snapshot) {
            // 1. Expiration check
            if (isExpired(rec, now) && rec.lifecycleStatus() != LifecycleStatus.EXPIRED) {
                updateStatus(rec.memoryId(), LifecycleStatus.EXPIRED, "TTL_EXPIRED");
                expiredMarked++;
                continue;
            }
            // 2. Live MySQL conflict check for catalog stats claims
            var liveCheck = conflictResolver.reconcileAgainstLiveMysql(rec);
            if (liveCheck.isPresent()) {
                memoryStore.put(rec.memoryId(), liveCheck.get().superseded());
                addConflict(liveCheck.get().conflictRecord());
                staleMarked++;
                conflictsDetected++;
                conflictsResolved++;
                continue;
            }
            // 3. Duplicate hash merge (keep higher reliability/newer)
            String dedupKey = rec.visibilityScope() + "|" + rec.ownerId() + "|" + rec.contentHash();
            if (seenByHash.containsKey(dedupKey)) {
                MemoryRecord keep = seenByHash.get(dedupKey);
                updateStatus(rec.memoryId(), LifecycleStatus.ARCHIVED, "MERGED_INTO:" + keep.memoryId());
                duplicatesMerged++;
                continue;
            }
            seenByHash.put(dedupKey, rec);

            // 4. Missing embedding check
            if (rec.embeddingVector() == null && rec.lifecycleStatus() != LifecycleStatus.ARCHIVED) {
                missingEmb++;
            }
        }

        // 5. Promote verified reusable episodic experiences into Shared Operational Long-Term memory
        for (EpisodicEvent ev : episodicEvents) {
            if (ev.reusable() && "VERIFIED".equals(ev.verificationStatus())) {
                String summary = "[" + ev.taskType() + "] Nguyên nhân: " + ev.causeSummary() + " → Phương án hiệu quả: " + ev.strategyApplied();
                String hash = sha256(VisibilityScope.SHARED_OPERATIONAL.name() + "|0|" + QueryNormalizationService.fold(summary));
                boolean exists = memoryStore.values().stream().anyMatch(m -> hash.equals(m.contentHash()));
                if (!exists) {
                    storeMemory(MemoryType.SHARED_AGENT, VisibilityScope.SHARED_OPERATIONAL, null, null,
                            AgentIdentity.NIGHT_AGENT, 0L, Set.of(RoleName.ADMIN),
                            ev.taskType(), summary, "episodic:" + ev.eventId(),
                            0.85, 0.90, true, true, null);
                    consolidatedExp++;
                }
            }
        }

        notes.add("Quét " + scanned + " bản ghi; gộp trùng " + duplicatesMerged + ", hết hạn " + expiredMarked
                + ", lỗi thời/xung đột " + staleMarked + ", thiếu embedding " + missingEmb + ", củng cố kinh nghiệm " + consolidatedExp + ".");

        MaintenanceSummary report = new MaintenanceSummary(
                "maint_" + now.toEpochMilli(), now.toString(),
                scanned, duplicatesMerged, expiredMarked, staleMarked,
                conflictsDetected, conflictsResolved, missingEmb, consolidatedExp, notes);
        metricsService.recordMaintenance(report);
        persistStateSafely();
        return report;
    }

    /** Complete personal-data erasure for a user across memory records, working/short-term, and cache (§9). */
    public Map<String, Object> deleteUserPersonalMemory(long targetUserId, long requestingActorId, Set<RoleName> roles) {
        if (!securityService.canDeleteUserMemory(targetUserId, requestingActorId, roles)) {
            metricsService.recordSecurityEvent();
            throw new SecurityException("Không có quyền xóa bộ nhớ cá nhân của người dùng #" + targetUserId);
        }
        int deletedRecords = 0;
        for (MemoryRecord rec : new ArrayList<>(memoryStore.values())) {
            if (Long.valueOf(targetUserId).equals(rec.ownerId())
                    && (rec.visibilityScope() == VisibilityScope.PERSONAL || rec.visibilityScope() == VisibilityScope.SESSION || rec.visibilityScope() == VisibilityScope.TASK)) {
                memoryStore.remove(rec.memoryId());
                deletedRecords++;
            }
        }
        int purgedVolatile = workingMemoryService.purgeUserMemory(targetUserId);
        if (aiResponseCacheService != null) {
            try { aiResponseCacheService.clearAllMemoryCaches(); } catch (Exception ignored) {}
        }
        persistStateSafely();
        return Map.of("userId", targetUserId, "deletedPersistentRecords", deletedRecords, "deletedSessionAndWorking", purgedVolatile);
    }

    public boolean invalidateRecord(String memoryId, String reason) {
        return updateStatus(memoryId, LifecycleStatus.QUARANTINED, reason == null ? "ADMIN_INVALIDATED" : reason);
    }

    public boolean updateStatus(String memoryId, LifecycleStatus newStatus, String verificationNote) {
        MemoryRecord rec = memoryStore.get(memoryId);
        if (rec == null) return false;
        MemoryRecord updated = new MemoryRecord(
                rec.memoryId(), rec.memoryType(), rec.ownerId(), rec.sessionId(), rec.agentId(),
                rec.visibilityScope(), rec.sourceReference(), rec.contentHash(), rec.topic(), rec.content(),
                rec.importanceScore(), rec.reliabilityScore(), rec.usageCount(), rec.successCount(),
                newStatus, verificationNote != null ? verificationNote : rec.verificationStatus(),
                rec.embeddingVersion(), rec.embeddingVector(), rec.modelVersion(),
                rec.createdAtUtc(), clock.instant().toString(), rec.lastAccessedAtUtc(), rec.expirationAtUtc(),
                rec.versionNumber() + 1);
        memoryStore.put(memoryId, updated);
        persistStateSafely();
        return true;
    }

    public Map<String, Object> searchAdminRecords(String query, String typeFilter, String statusFilter, int page, int size) {
        String qFold = QueryNormalizationService.fold(query == null ? "" : query);
        int safePage = Math.max(0, page);
        int safeSize = Math.max(1, Math.min(size, 50));
        List<MemoryRecord> filtered = memoryStore.values().stream()
                .filter(r -> typeFilter == null || typeFilter.isBlank() || r.memoryType().name().equalsIgnoreCase(typeFilter))
                .filter(r -> statusFilter == null || statusFilter.isBlank() || r.lifecycleStatus().name().equalsIgnoreCase(statusFilter))
                .filter(r -> qFold.isBlank() || QueryNormalizationService.fold(r.topic() + " " + r.content() + " " + r.sourceReference()).contains(qFold))
                .sorted(Comparator.comparing(MemoryRecord::updatedAtUtc).reversed())
                .toList();
        int from = Math.min(safePage * safeSize, filtered.size());
        int to = Math.min(from + safeSize, filtered.size());
        return Map.of("total", filtered.size(), "page", safePage, "size", safeSize, "items", filtered.subList(from, to));
    }

    public Map<String, Object> buildAdminOverview() {
        long bytes = 0L;
        try {
            Path f = resolveStoreFile();
            if (Files.exists(f)) bytes = Files.size(f);
        } catch (Exception ignored) {}
        Map<String, Object> out = metricsService.buildOverviewMetrics(
                memoryStore.values(), episodicEvents.size(), proceduralMemoryService.listAll().size(),
                workingMemoryService.activeTaskCount(), workingMemoryService.activeSessionCount(),
                conflictHistory.size(), bytes);
        out.put("recentConflicts", List.copyOf(conflictHistory).stream().limit(10).toList());
        out.put("recentEpisodes", List.copyOf(episodicEvents).stream().limit(10).toList());
        out.put("procedures", proceduralMemoryService.listAll());
        return out;
    }

    public Map<String, Object> getChartSeries(String range) {
        return metricsService.buildChartSeries(range);
    }

    public WorkingMemoryService workingMemory() { return workingMemoryService; }
    public ProceduralMemoryService proceduralMemory() { return proceduralMemoryService; }
    public int recordCount() { return memoryStore.size(); }

    private void resolveTopicConflictIfPresent(MemoryRecord incoming) {
        if (incoming.topic() == null || incoming.topic().isBlank()) return;
        for (MemoryRecord existing : memoryStore.values()) {
            if (existing.lifecycleStatus() != LifecycleStatus.ACTIVE && existing.lifecycleStatus() != LifecycleStatus.VERIFIED) continue;
            if (existing.visibilityScope() == incoming.visibilityScope()
                    && Objects.equals(existing.ownerId(), incoming.ownerId())
                    && incoming.topic().equalsIgnoreCase(existing.topic())
                    && !existing.contentHash().equals(incoming.contentHash())
                    && hasNumericDisagreement(existing.content(), incoming.content())) {
                var res = conflictResolver.resolvePair(existing, incoming);
                memoryStore.put(res.superseded().memoryId(), res.superseded());
                addConflict(res.conflictRecord());
            }
        }
    }

    private static boolean hasNumericDisagreement(String a, String b) {
        String na = a.replaceAll("[^0-9]", " ").trim();
        String nb = b.replaceAll("[^0-9]", " ").trim();
        return !na.isBlank() && !nb.isBlank() && !na.equals(nb);
    }

    private List<EpisodicEvent> recallVerifiedExperiences(Set<String> qTokens, int limit) {
        if (qTokens.isEmpty()) return List.of();
        List<Map.Entry<EpisodicEvent, Double>> scored = new ArrayList<>();
        for (EpisodicEvent ev : episodicEvents) {
            if (!ev.reusable() || !"VERIFIED".equals(ev.verificationStatus())) continue;
            double kw = computeKeywordScore(qTokens, ev.taskType() + " " + ev.causeSummary() + " " + ev.strategyApplied());
            if (kw > 0.10) scored.add(Map.entry(ev, kw));
        }
        return scored.stream()
                .sorted((a, b) -> Double.compare(b.getValue(), a.getValue()))
                .limit(limit)
                .map(Map.Entry::getKey)
                .toList();
    }

    private void enforceCapacityLimit() {
        if (memoryStore.size() < maxCapacityRecords) return;
        // Evict lowest-priority non-verified / oldest / expired entries first; protect high-importance VERIFIED memories
        memoryStore.values().stream()
                .sorted(Comparator
                        .comparing((MemoryRecord r) -> r.lifecycleStatus() == LifecycleStatus.VERIFIED && r.importanceScore() >= 0.8 ? 1 : 0)
                        .thenComparingDouble(MemoryRecord::importanceScore)
                        .thenComparing(MemoryRecord::updatedAtUtc))
                .limit(Math.max(1, maxCapacityRecords / 10))
                .map(MemoryRecord::memoryId)
                .toList()
                .forEach(memoryStore::remove);
    }

    private float[] computeEmbeddingSafely(String text) {
        if (localEmbeddingService == null || text == null || text.isBlank()) return null;
        try {
            return localEmbeddingService.embed(text);
        } catch (Exception ex) {
            log.debug("Local embedding skipped (graceful degradation): {}", ex.getMessage());
            return null;
        }
    }

    private boolean isExpired(MemoryRecord rec, Instant now) {
        if (rec.expirationAtUtc() == null || rec.expirationAtUtc().isBlank()) return false;
        try {
            return now.isAfter(Instant.parse(rec.expirationAtUtc()));
        } catch (Exception ex) {
            return false;
        }
    }

    private static boolean looksLikeDynamicStatsQuery(String text) {
        String f = QueryNormalizationService.fold(text == null ? "" : text);
        return (f.contains("bao nhieu") || f.contains("thong ke") || f.contains("tong so"))
                && (f.contains("tai lieu") || f.contains("luot tai") || f.contains("luot xem") || f.contains("hom nay"));
    }

    private static Set<String> extractTerms(String folded) {
        Set<String> set = new LinkedHashSet<>();
        for (String tok : folded.split("[^a-z0-9]+")) {
            if (tok.length() >= 3) set.add(tok);
        }
        return set;
    }

    private static double computeKeywordScore(Set<String> qTokens, String text) {
        if (qTokens.isEmpty() || text == null || text.isBlank()) return 0.0;
        String hay = QueryNormalizationService.fold(text);
        long hits = qTokens.stream().filter(hay::contains).count();
        return (double) hits / qTokens.size();
    }

    private static double computeRecencyScore(String updatedIso, Instant now) {
        try {
            long days = Math.max(0L, Duration.between(Instant.parse(updatedIso), now).toDays());
            return Math.exp(-days / 30.0);
        } catch (Exception ex) {
            return 0.5;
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
        return (na == 0 || nb == 0) ? 0.0 : dot / (Math.sqrt(na) * Math.sqrt(nb));
    }

    private void addConflict(ConflictRecord c) {
        conflictHistory.addFirst(c);
        while (conflictHistory.size() > MAX_CONFLICTS) conflictHistory.pollLast();
    }

    private synchronized void persistStateSafely() {
        try {
            Path file = resolveStoreFile();
            Files.createDirectories(file.getParent());
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("savedAtUtc", clock.instant().toString());
            payload.put("records", new ArrayList<>(memoryStore.values()));
            payload.put("episodes", new ArrayList<>(episodicEvents));
            payload.put("conflicts", new ArrayList<>(conflictHistory));
            Files.writeString(file, objectMapper.writeValueAsString(payload), StandardCharsets.UTF_8);
        } catch (Exception ex) {
            log.debug("Could not persist intelligent memory store: {}", ex.getMessage());
        }
    }

    private void loadPersistedState() {
        Path file = resolveStoreFile();
        if (!Files.exists(file)) return;
        try {
            var root = objectMapper.readTree(Files.readString(file, StandardCharsets.UTF_8));
            if (root.has("records") && root.get("records").isArray()) {
                for (var n : root.get("records")) {
                    MemoryRecord r = objectMapper.treeToValue(n, MemoryRecord.class);
                    if (r != null && r.memoryId() != null) memoryStore.put(r.memoryId(), r);
                }
            }
            if (root.has("episodes") && root.get("episodes").isArray()) {
                for (var n : root.get("episodes")) {
                    EpisodicEvent e = objectMapper.treeToValue(n, EpisodicEvent.class);
                    if (e != null) episodicEvents.addLast(e);
                }
            }
            if (root.has("conflicts") && root.get("conflicts").isArray()) {
                for (var n : root.get("conflicts")) {
                    ConflictRecord c = objectMapper.treeToValue(n, ConflictRecord.class);
                    if (c != null) conflictHistory.addLast(c);
                }
            }
        } catch (Exception ex) {
            log.debug("Could not hydrate intelligent memory store: {}", ex.getMessage());
        }
    }

    private Path resolveStoreFile() {
        String dir = assistantProperties != null ? assistantProperties.getLocalTrainerDir() : "local-trainer";
        Path base = (dir == null || dir.isBlank()) ? Path.of("local-trainer") : Path.of(dir);
        return base.resolve("reports").resolve("intelligent_memory_store.json").toAbsolutePath().normalize();
    }

    private static String sha256(String raw) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static double clamp01(double v) { return Math.max(0.0, Math.min(1.0, v)); }
    private static double round4(double v) { return Math.round(v * 10000.0) / 10000.0; }
    private static String truncate(String s, int max) { return s == null ? "" : (s.length() <= max ? s : s.substring(0, max) + "…"); }
}
