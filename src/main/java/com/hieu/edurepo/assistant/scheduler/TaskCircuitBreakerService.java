package com.hieu.edurepo.assistant.scheduler;

import com.hieu.edurepo.assistant.scheduler.SchedulerModels.*;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-Dependency Circuit Breaker Service (§18).
 *
 * <p>Protects MySQL, ChatApi, Embedding, OCR, Extraction, Local RAG, and Internal Tools independently
 * with {@code CLOSED -> OPEN -> HALF_OPEN -> CLOSED} transitions so one failing dependency
 * never crashes or freezes the entire EduRepo AI stack.</p>
 */
@Service
public class TaskCircuitBreakerService {

    public record BreakerSnapshot(
            DependencyTarget target,
            CircuitBreakerState state,
            int consecutiveFailures,
            String lastError,
            String openedAtUtc
    ) {}

    private static final class MutableBreaker {
        CircuitBreakerState state = CircuitBreakerState.CLOSED;
        int consecutiveFailures = 0;
        String lastError = null;
        Instant openedAt = null;
    }

    private final ConcurrentHashMap<DependencyTarget, MutableBreaker> breakers = new ConcurrentHashMap<>();
    private final Clock clock;
    private volatile int failureThreshold = 3;
    private volatile long openCooldownMs = 30_000L;

    public TaskCircuitBreakerService() {
        this(Clock.systemUTC());
    }

    public TaskCircuitBreakerService(Clock clock) {
        this.clock = clock == null ? Clock.systemUTC() : clock;
        for (DependencyTarget t : DependencyTarget.values()) {
            breakers.put(t, new MutableBreaker());
        }
    }

    public void configure(int failureThreshold, long openCooldownMs) {
        this.failureThreshold = Math.max(1, failureThreshold);
        this.openCooldownMs = Math.max(50L, openCooldownMs);
    }

    public synchronized boolean allowExecution(DependencyTarget target) {
        if (target == null) return true;
        MutableBreaker b = breakers.computeIfAbsent(target, k -> new MutableBreaker());
        if (b.state == CircuitBreakerState.CLOSED) return true;
        if (b.state == CircuitBreakerState.OPEN) {
            if (b.openedAt != null && clock.instant().toEpochMilli() - b.openedAt.toEpochMilli() >= openCooldownMs) {
                b.state = CircuitBreakerState.HALF_OPEN;
                return true; // Allow lightweight recovery probe
            }
            return false;
        }
        return true; // HALF_OPEN probe allowed
    }

    public synchronized void recordSuccess(DependencyTarget target) {
        if (target == null) return;
        MutableBreaker b = breakers.computeIfAbsent(target, k -> new MutableBreaker());
        b.state = CircuitBreakerState.CLOSED;
        b.consecutiveFailures = 0;
        b.lastError = null;
        b.openedAt = null;
    }

    public synchronized void recordFailure(DependencyTarget target, String error) {
        if (target == null) return;
        MutableBreaker b = breakers.computeIfAbsent(target, k -> new MutableBreaker());
        b.consecutiveFailures++;
        b.lastError = error;
        if (b.state == CircuitBreakerState.HALF_OPEN || b.consecutiveFailures >= failureThreshold) {
            b.state = CircuitBreakerState.OPEN;
            b.openedAt = clock.instant();
        }
    }

    public synchronized BreakerSnapshot getState(DependencyTarget target) {
        MutableBreaker b = breakers.computeIfAbsent(target, k -> new MutableBreaker());
        // Refresh OPEN -> HALF_OPEN view if cooldown elapsed
        if (b.state == CircuitBreakerState.OPEN && b.openedAt != null
                && clock.instant().toEpochMilli() - b.openedAt.toEpochMilli() >= openCooldownMs) {
            b.state = CircuitBreakerState.HALF_OPEN;
        }
        return new BreakerSnapshot(target, b.state, b.consecutiveFailures, b.lastError,
                b.openedAt == null ? null : b.openedAt.toString());
    }

    public Map<String, BreakerSnapshot> snapshotAll() {
        Map<String, BreakerSnapshot> out = new LinkedHashMap<>();
        for (DependencyTarget t : DependencyTarget.values()) {
            out.put(t.name(), getState(t));
        }
        return out;
    }
}
