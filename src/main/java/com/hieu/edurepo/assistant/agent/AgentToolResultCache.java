package com.hieu.edurepo.assistant.agent;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.hieu.edurepo.assistant.agent.AgentModels.*;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

/**
 * Bounded, scope-isolated Tool Result Cache for EduRepo AI Agent 6.0.
 *
 * <p>Safety &amp; Isolation Guarantees:
 * <ul>
 *   <li>Cache key ALWAYS embeds {@code toolId | canonicalArgs | version | userScope | permissionScope | timeBucket | dataVersion}.</li>
 *   <li>User-scoped tools NEVER share entries across different users.</li>
 *   <li>Admin-only tools ({@code search_internet}) NEVER share entries with non-Admin roles.</li>
 *   <li>Time-sensitive statistics embed a 5-minute time bucket + date in {@code Asia/Ho_Chi_Minh} so today vs yesterday never collide.</li>
 *   <li>Write tools and {@link CachePolicy#NONE} tools are NEVER cached.</li>
 * </ul>
 */
@Service
public class AgentToolResultCache {

    private static final ZoneId VIETNAM_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter DAY_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private record CacheEntry(ToolResult result, Instant expiresAt, Set<Long> referencedDocumentIds, String toolId) {}

    private final Cache<String, CacheEntry> store = Caffeine.newBuilder()
            .maximumSize(512)
            .expireAfterWrite(Duration.ofMinutes(15))
            .recordStats()
            .build();

    private final AtomicLong dataVersion = new AtomicLong(1L);
    private final LongAdder hits = new LongAdder();
    private final LongAdder misses = new LongAdder();
    private final Clock clock;

    public AgentToolResultCache() {
        this(Clock.system(VIETNAM_ZONE));
    }

    public AgentToolResultCache(Clock clock) {
        this.clock = clock == null ? Clock.system(VIETNAM_ZONE) : clock;
    }

    public Optional<ToolResult> get(ToolMetadata meta, Map<String, Object> validatedArgs, ToolExecutionContext ctx) {
        if (!isCacheable(meta) || dependsOnPriorStepOutput(validatedArgs)) {
            return Optional.empty();
        }
        String key = buildKey(meta, validatedArgs, ctx);
        CacheEntry entry = store.getIfPresent(key);
        if (entry == null) {
            misses.increment();
            return Optional.empty();
        }
        if (clock.instant().isAfter(entry.expiresAt())) {
            store.invalidate(key);
            misses.increment();
            return Optional.empty();
        }
        hits.increment();
        ToolResult cached = entry.result();
        return Optional.of(new ToolResult(
                UUID.randomUUID().toString(),
                cached.toolId(),
                cached.status(),
                cached.data(),
                cached.source(),
                cached.warnings(),
                cached.errorCode(),
                0L,
                cached.resultVersion(),
                cached.provenance() + ":cache",
                true
        ));
    }

    public void put(ToolMetadata meta, Map<String, Object> validatedArgs, ToolExecutionContext ctx,
                    ToolResult result, Set<Long> referencedDocumentIds) {
        if (!isCacheable(meta) || dependsOnPriorStepOutput(validatedArgs)
                || result == null || result.status() != ToolStatus.SUCCESS) {
            return;
        }
        Duration ttl = ttlFor(meta.cachePolicy());
        if (ttl.isZero() || ttl.isNegative()) {
            return;
        }
        String key = buildKey(meta, validatedArgs, ctx);
        Instant expiresAt = clock.instant().plus(ttl);
        Set<Long> docIds = referencedDocumentIds == null ? Set.of() : Set.copyOf(referencedDocumentIds);
        store.put(key, new CacheEntry(result, expiresAt, docIds, meta.toolId()));
    }

    /** Invalidates cached results referencing a specific document (e.g., after update/unpublish/reindex). */
    public void invalidateDocument(long documentId) {
        store.asMap().entrySet().removeIf(e -> e.getValue().referencedDocumentIds().contains(documentId));
        dataVersion.incrementAndGet();
    }

    /** Invalidates all cached entries for a given toolId. */
    public void invalidateTool(String toolId) {
        if (toolId == null) return;
        store.asMap().entrySet().removeIf(e -> toolId.equals(e.getValue().toolId()));
    }

    /** Global invalidation bump (e.g., manual cache purge or catalog mutation). */
    public void invalidateAll() {
        store.invalidateAll();
        dataVersion.incrementAndGet();
    }

    public String buildKey(ToolMetadata meta, Map<String, Object> validatedArgs, ToolExecutionContext ctx) {
        String userScope = switch (meta.cachePolicy()) {
            case SHARED_PUBLIC_TTL, SHORT_STATS_TTL -> AgentPermissionGuard.TOOL_SEARCH_INTERNET.equals(meta.toolId())
                    ? "admin_only" : "public";
            case USER_SCOPED_TTL -> "user:" + (ctx == null ? 0L : ctx.actorId()) + ":session:" + (ctx == null ? "" : Objects.toString(ctx.sessionId(), ""));
            case NONE -> "nocache:" + UUID.randomUUID();
        };
        String permissionScope = (ctx != null && ctx.admin()) ? "ADMIN"
                : (ctx != null && ctx.actorRoles() != null
                ? ctx.actorRoles().stream().map(Enum::name).sorted().reduce((a, b) -> a + "," + b).orElse("ANON")
                : "ANON");

        Instant now = clock.instant();
        String timeBucket;
        if (meta.cachePolicy() == CachePolicy.SHORT_STATS_TTL) {
            String day = DAY_FMT.format(now.atZone(VIETNAM_ZONE));
            long fiveMinSlot = now.getEpochSecond() / 300L;
            timeBucket = day + "#" + fiveMinSlot;
        } else {
            timeBucket = DAY_FMT.format(now.atZone(VIETNAM_ZONE));
        }

        String argsHash = AgentConfirmationGate.canonicalDigest(meta.toolId(), validatedArgs);
        String rawKey = meta.toolId() + "|" + meta.version() + "|" + userScope + "|"
                + permissionScope + "|" + timeBucket + "|v" + dataVersion.get() + "|" + argsHash;
        return sha256(rawKey);
    }

    public Map<String, Object> snapshot() {
        long h = hits.sum();
        long m = misses.sum();
        long total = h + m;
        Map<String, Object> snap = new LinkedHashMap<>();
        snap.put("hits", h);
        snap.put("misses", m);
        snap.put("hitRatePercent", total == 0 ? 0.0 : Math.round((h * 1000.0) / total) / 10.0);
        snap.put("estimatedSize", store.estimatedSize());
        snap.put("evictions", store.stats().evictionCount());
        snap.put("dataVersion", dataVersion.get());
        return snap;
    }

    private static boolean isCacheable(ToolMetadata meta) {
        return meta != null && !Set.of(AgentDeterministicTools.TOOL_COMPARE_DOCUMENTS,
                AgentDeterministicTools.TOOL_BUILD_CHART_DATA).contains(meta.toolId()) && meta.readOnly() && meta.cachePolicy() != null && meta.cachePolicy() != CachePolicy.NONE;
    }

    /** Tools referencing an in-flight prior step (sourceStepId) depend on dynamic step output and must never share cache keys. */
    private static boolean dependsOnPriorStepOutput(Map<String, Object> validatedArgs) {
        return validatedArgs != null && validatedArgs.containsKey("sourceStepId");
    }

    private static Duration ttlFor(CachePolicy policy) {
        return switch (policy) {
            case SHARED_PUBLIC_TTL -> Duration.ofMinutes(10);
            case USER_SCOPED_TTL -> Duration.ofMinutes(5);
            case SHORT_STATS_TTL -> Duration.ofMinutes(2);
            case NONE -> Duration.ZERO;
        };
    }

    private static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }
}
