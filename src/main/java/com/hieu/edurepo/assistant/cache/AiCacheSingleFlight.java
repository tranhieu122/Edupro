package com.hieu.edurepo.assistant.cache;

import org.springframework.stereotype.Component;

import java.util.concurrent.*;
import java.util.function.Supplier;

/**
 * Per-(cacheKey, accessScope) Single-Flight / Request Coalescing coordinator.
 * Ensures N concurrent identical requests execute only 1 upstream AI generation call,
 * while never blocking unrelated questions and always releasing locks on error or timeout.
 */
@Component
public class AiCacheSingleFlight {

    public record FlightResult<T>(T value, boolean coalesced, long waitMs) {}

    private final ConcurrentHashMap<String, CompletableFuture<Object>> inflight = new ConcurrentHashMap<>();
    private final AiCacheProperties properties;
    private final AiCacheMetrics metrics;

    public AiCacheSingleFlight(AiCacheProperties properties, AiCacheMetrics metrics) {
        this.properties = properties;
        this.metrics = metrics;
    }

    @SuppressWarnings("unchecked")
    public <T> FlightResult<T> execute(String flightKey, Supplier<T> loader) {
        if (flightKey == null || flightKey.isBlank()) {
            return new FlightResult<>(loader.get(), false, 0L);
        }

        CompletableFuture<Object> created = new CompletableFuture<>();
        CompletableFuture<Object> existing = inflight.putIfAbsent(flightKey, created);

        if (existing == null) {
            // Leader request: runs the upstream supplier and completes the future for all waiters.
            try {
                T result = loader.get();
                created.complete(result);
                return new FlightResult<>(result, false, 0L);
            } catch (Throwable ex) {
                created.completeExceptionally(ex);
                throw propagate(ex);
            } finally {
                inflight.remove(flightKey, created);
            }
        }

        // Follower request: wait up to bounded timeout for the leader's result.
        long startNs = System.nanoTime();
        try {
            int timeoutSec = properties.getSingleFlightTimeoutSeconds();
            T result = (T) existing.get(timeoutSec, TimeUnit.SECONDS);
            long waitMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs);
            metrics.recordSingleFlightCoalesced(flightKey.substring(0, Math.min(12, flightKey.length())), waitMs);
            return new FlightResult<>(result, true, waitMs);
        } catch (TimeoutException te) {
            // Bounded timeout reached: degrade gracefully by executing directly rather than deadlocking.
            return new FlightResult<>(loader.get(), false, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs));
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            return new FlightResult<>(loader.get(), false, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs));
        } catch (ExecutionException ee) {
            Throwable cause = ee.getCause() != null ? ee.getCause() : ee;
            throw propagate(cause);
        }
    }

    public int activeFlights() {
        return inflight.size();
    }

    private RuntimeException propagate(Throwable ex) {
        if (ex instanceof RuntimeException re) return re;
        if (ex instanceof Error err) throw err;
        return new RuntimeException(ex);
    }
}
