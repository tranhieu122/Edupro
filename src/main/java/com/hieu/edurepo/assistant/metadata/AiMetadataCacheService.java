package com.hieu.edurepo.assistant.metadata;

import com.hieu.edurepo.assistant.metadata.AiMetadataDtos.AiMetadataResponse;
import com.hieu.edurepo.assistant.metadata.AiMetadataDtos.UsageMetrics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.*;

/**
 * Exact Cache 2 tầng (L1 In-Memory LRU + L2 MySQL Persistent) theo SHA-256 nội dung PDF
 * kết hợp quyền sở hữu người dùng, phiên bản prompt, model, cấu hình chunking và dấu vân tay danh mục/khoa/bộ môn.
 * <p>
 * Cô lập tuyệt đối theo {@code ownerId} ở cả L1 lẫn L2 để không bao giờ tiết lộ metadata riêng tư giữa các người dùng.
 */
@Service
public class AiMetadataCacheService {

    private static final Logger log = LoggerFactory.getLogger(AiMetadataCacheService.class);

    private record CacheEntry(AiMetadataResponse response, Instant expiresAt) {
    }

    private final AiMetadataProperties properties;
    private final Clock clock;
    private final AiMetadataCacheRepository repository;
    private final ObjectMapper json;
    private final Map<String, CacheEntry> l1Cache;

    public AiMetadataCacheService(AiMetadataProperties properties, Clock clock) {
        this(properties, clock, null, null);
    }

    @Autowired
    public AiMetadataCacheService(AiMetadataProperties properties,
                                  @Autowired(required = false) Clock clock,
                                  @Autowired(required = false) AiMetadataCacheRepository repository,
                                  @Autowired(required = false) ObjectMapper json) {
        this.properties = properties;
        this.clock = clock != null ? clock : Clock.systemUTC();
        this.repository = repository;
        this.json = json != null ? json : new ObjectMapper();
        int maxEntries = properties.getCacheMaxEntries();
        this.l1Cache = Collections.synchronizedMap(new LinkedHashMap<>(64, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, CacheEntry> eldest) {
                return size() > maxEntries;
            }
        });
    }

    public String buildKey(long ownerId,
                           String fileSha256,
                           String promptVersion,
                           String model,
                           String chunkConfigFingerprint,
                           String taxonomyVersionHash) {
        String raw = "owner=" + ownerId
                + "|sha256=" + Objects.requireNonNullElse(fileSha256, "")
                + "|prompt=" + Objects.requireNonNullElse(promptVersion, "")
                + "|model=" + Objects.requireNonNullElse(model, "")
                + "|chunk=" + Objects.requireNonNullElse(chunkConfigFingerprint, "")
                + "|tax=" + Objects.requireNonNullElse(taxonomyVersionHash, "");
        return sha256(raw);
    }

    public Optional<AiMetadataResponse> get(String cacheKey) {
        return getFromL1(cacheKey);
    }

    public Optional<AiMetadataResponse> get(String cacheKey, long ownerId) {
        Optional<AiMetadataResponse> l1 = getFromL1(cacheKey);
        if (l1.isPresent()) {
            return l1;
        }
        if (repository == null || cacheKey == null || cacheKey.isBlank()) {
            return Optional.empty();
        }
        try {
            LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
            Optional<AiMetadataCacheEntity> entityOpt =
                    repository.findByCacheKeyAndOwnerIdAndExpiresAtAfter(cacheKey, ownerId, now);
            if (entityOpt.isEmpty()) {
                return Optional.empty();
            }
            AiMetadataCacheEntity entity = entityOpt.get();
            AiMetadataResponse deserialized = json.readValue(entity.getResponseJson(), AiMetadataResponse.class);
            Instant expiresAt = entity.getExpiresAt().toInstant(ZoneOffset.UTC);
            l1Cache.put(cacheKey, new CacheEntry(deserialized, expiresAt));
            return Optional.of(markCacheHit(deserialized));
        } catch (Exception ex) {
            log.warn("L2 metadata cache lookup skipped: {}", ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    public void put(String cacheKey, AiMetadataResponse response) {
        if (cacheKey == null || cacheKey.isBlank() || response == null) return;
        Instant expiresAt = clock.instant().plusSeconds(properties.getCacheTtlMinutes() * 60L);
        l1Cache.put(cacheKey, new CacheEntry(response, expiresAt));
    }

    public void put(String cacheKey,
                    long ownerId,
                    String fileSha256,
                    String model,
                    String promptVersion,
                    AiMetadataResponse response) {
        if (cacheKey == null || cacheKey.isBlank() || response == null) return;
        Instant nowInstant = clock.instant();
        Instant expiresInstant = nowInstant.plusSeconds(properties.getCacheTtlMinutes() * 60L);
        l1Cache.put(cacheKey, new CacheEntry(response, expiresInstant));

        if (repository == null) return;
        try {
            AiMetadataCacheEntity entity = new AiMetadataCacheEntity();
            entity.setCacheKey(cacheKey);
            entity.setOwnerId(ownerId);
            entity.setFileSha256(Objects.requireNonNullElse(fileSha256, ""));
            entity.setModelName(truncate(model, 80));
            entity.setPromptVersion(truncate(promptVersion, 64));
            entity.setResponseJson(json.writeValueAsString(response));
            entity.setCreatedAt(LocalDateTime.ofInstant(nowInstant, ZoneOffset.UTC));
            entity.setExpiresAt(LocalDateTime.ofInstant(expiresInstant, ZoneOffset.UTC));
            repository.save(entity);
        } catch (Exception ex) {
            log.warn("L2 metadata cache persist skipped: {}", ex.getClass().getSimpleName());
        }
    }

    @Scheduled(fixedDelayString = "PT15M", initialDelayString = "PT10M")
    public void cleanupExpiredL2() {
        if (repository == null) return;
        try {
            LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
            int removed = repository.deleteExpired(now);
            if (removed > 0) {
                log.debug("Cleaned up {} expired L2 AI metadata cache rows", removed);
            }
        } catch (Exception ex) {
            log.warn("L2 metadata cache cleanup skipped: {}", ex.getClass().getSimpleName());
        }
    }

    public void invalidateL1() {
        l1Cache.clear();
    }

    public void invalidateAll() {
        l1Cache.clear();
    }

    public int size() {
        return l1Cache.size();
    }

    private Optional<AiMetadataResponse> getFromL1(String cacheKey) {
        if (cacheKey == null || cacheKey.isBlank()) return Optional.empty();
        CacheEntry entry = l1Cache.get(cacheKey);
        if (entry == null) return Optional.empty();
        if (entry.expiresAt().isBefore(clock.instant())) {
            l1Cache.remove(cacheKey);
            return Optional.empty();
        }
        return Optional.of(markCacheHit(entry.response()));
    }

    private static String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() <= max ? s : s.substring(0, max);
    }

    private static AiMetadataResponse markCacheHit(AiMetadataResponse original) {
        UsageMetrics orig = original.usage();
        UsageMetrics hitUsage = new UsageMetrics(
                orig != null ? orig.model() : null,
                0,
                0,
                0,
                0L,
                0.0,
                true
        );
        return new AiMetadataResponse(
                original.title(),
                original.authors(),
                original.description(),
                original.academicSummary(),
                original.keywords(),
                original.categoryId(),
                original.categoryName(),
                original.materialType(),
                original.licenseType(),
                original.academicLevel(),
                original.language(),
                original.facultyId(),
                original.facultyName(),
                original.departmentId(),
                original.departmentName(),
                original.fileName(),
                original.totalPages(),
                original.extractedChunkCount(),
                original.analyzedChunkCount(),
                original.warnings(),
                original.reviewRequiredFields(),
                original.fieldEvidence(),
                hitUsage,
                original.privacyNotice()
        );
    }

    public static String sha256(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
