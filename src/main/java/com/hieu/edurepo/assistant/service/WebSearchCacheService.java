package com.hieu.edurepo.assistant.service;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Expiry;
import com.hieu.edurepo.assistant.config.WebSearchProperties;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Web Search Cache dùng Caffeine với TTL phân tầng theo loại thông tin,
 * giới hạn kích thước, thống kê hit/miss và chống cache stampede.
 */
@Service
public class WebSearchCacheService {

    private record SearchEntry(AdminWebResearchService.Result result, long ttlNanos) {}
    private record PlanEntry(Object plan) {}

    private final WebSearchProperties properties;
    private final WebSearchMetrics metrics;
    private final Cache<String, SearchEntry> searchCache;
    private final Cache<String, PlanEntry> planCache;
    private final Cache<String, Boolean> verifiedUrlCache;
    private final Cache<String, AdminWebResearchService.Resource> sourceMetadataCache;
    private final ConcurrentHashMap<String, CompletableFuture<AdminWebResearchService.Result>> inFlightSearches = new ConcurrentHashMap<>();

    public WebSearchCacheService(WebSearchProperties properties, WebSearchMetrics metrics) {
        this.properties = properties != null ? properties : new WebSearchProperties();
        this.metrics = metrics != null ? metrics : WebSearchMetrics.noop();
        int maxEntries = this.properties.getCacheTtl().getMaxEntries();

        this.searchCache = Caffeine.newBuilder()
                .maximumSize(maxEntries)
                .expireAfter(new Expiry<String, SearchEntry>() {
                    @Override
                    public long expireAfterCreate(String key, SearchEntry value, long currentTime) {
                        return value.ttlNanos();
                    }

                    @Override
                    public long expireAfterUpdate(String key, SearchEntry value, long currentTime, long currentDuration) {
                        return value.ttlNanos();
                    }

                    @Override
                    public long expireAfterRead(String key, SearchEntry value, long currentTime, long currentDuration) {
                        return currentDuration;
                    }
                })
                .recordStats()
                .build();

        this.planCache = Caffeine.newBuilder()
                .maximumSize(Math.min(256, maxEntries))
                .expireAfterWrite(Duration.ofSeconds(this.properties.getCacheTtl().getPlanSeconds()))
                .recordStats()
                .build();

        this.verifiedUrlCache = Caffeine.newBuilder()
                .maximumSize(Math.max(512, maxEntries * 2L))
                .expireAfterWrite(Duration.ofSeconds(this.properties.getCacheTtl().getMetadataSeconds()))
                .recordStats()
                .build();

        this.sourceMetadataCache = Caffeine.newBuilder()
                .maximumSize(Math.max(512, maxEntries * 2L))
                .expireAfterWrite(Duration.ofSeconds(this.properties.getCacheTtl().getMetadataSeconds()))
                .recordStats()
                .build();
    }

    public AdminWebResearchService.Result getOrLoadSearch(
            String key,
            boolean cacheable,
            AdaptiveWebSearchRouter.CacheTier tier,
            Supplier<AdminWebResearchService.Result> loader) {
        if (cacheable) {
            SearchEntry hit = searchCache.getIfPresent(key);
            if (hit != null) {
                metrics.recordCacheAccess("search", true);
                return hit.result();
            }
        }
        metrics.recordCacheAccess("search", false);

        if (!cacheable) {
            return loader.get();
        }

        // Chống cache stampede: nhiều luồng cùng hỏi 1 khóa sẽ dùng chung 1 lần gọi provider.
        CompletableFuture<AdminWebResearchService.Result> created = new CompletableFuture<>();
        CompletableFuture<AdminWebResearchService.Result> existing = inFlightSearches.putIfAbsent(key, created);
        if (existing != null) {
            try {
                return existing.get();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted waiting for in-flight web search", interrupted);
            } catch (ExecutionException failed) {
                if (failed.getCause() instanceof RuntimeException runtime) throw runtime;
                throw new IllegalStateException(failed.getCause());
            }
        }

        try {
            AdminWebResearchService.Result loaded = loader.get();
            if (loaded != null && !loaded.resources().isEmpty()) {
                long ttlNanos = TimeUnit.SECONDS.toNanos(resolveTtlSeconds(tier));
                searchCache.put(key, new SearchEntry(loaded, ttlNanos));
                for (AdminWebResearchService.Resource resource : loaded.resources()) {
                    putSourceMetadata(resource);
                }
            }
            created.complete(loaded);
            return loaded;
        } catch (Throwable error) {
            created.completeExceptionally(error);
            if (error instanceof RuntimeException runtime) throw runtime;
            throw new IllegalStateException(error);
        } finally {
            inFlightSearches.remove(key, created);
        }
    }

    public AdminWebResearchService.Result peekSearch(String key) {
        SearchEntry entry = searchCache.getIfPresent(key);
        return entry != null ? entry.result() : null;
    }

    @SuppressWarnings("unchecked")
    public <T> T getOrLoadPlan(String key, Supplier<T> loader) {
        PlanEntry hit = planCache.getIfPresent(key);
        if (hit != null) {
            metrics.recordCacheAccess("plan", true);
            return (T) hit.plan();
        }
        metrics.recordCacheAccess("plan", false);
        T loaded = loader.get();
        if (loaded != null) {
            planCache.put(key, new PlanEntry(loaded));
        }
        return loaded;
    }

    public Boolean getVerifiedUrl(String canonicalUrl) {
        Boolean cached = verifiedUrlCache.getIfPresent(canonicalUrl);
        metrics.recordCacheAccess("url_validation", cached != null);
        return cached;
    }

    public void putVerifiedUrl(String canonicalUrl, boolean valid) {
        if (canonicalUrl != null && !canonicalUrl.isBlank()) {
            verifiedUrlCache.put(canonicalUrl, valid);
        }
    }

    public AdminWebResearchService.Resource getSourceMetadata(String canonicalUrl) {
        AdminWebResearchService.Resource cached = sourceMetadataCache.getIfPresent(canonicalUrl);
        metrics.recordCacheAccess("source_metadata", cached != null);
        return cached;
    }

    public void putSourceMetadata(AdminWebResearchService.Resource resource) {
        if (resource != null && resource.url() != null && !resource.url().isBlank()) {
            sourceMetadataCache.put(resource.url(), resource);
        }
    }

    public int resolveTtlSeconds(AdaptiveWebSearchRouter.CacheTier tier) {
        var ttl = properties.getCacheTtl();
        if (tier == null) return properties.getCacheSeconds();
        return switch (tier) {
            case NEWS -> ttl.getNewsSeconds();
            case SOFTWARE_VERSION -> ttl.getSoftwareVersionSeconds();
            case BOOK_COURSE -> ttl.getBookCourseSeconds();
            case FOUNDATIONAL -> ttl.getFoundationalSeconds();
        };
    }

    public void invalidateAll() {
        searchCache.invalidateAll();
        planCache.invalidateAll();
        verifiedUrlCache.invalidateAll();
        sourceMetadataCache.invalidateAll();
    }
}
