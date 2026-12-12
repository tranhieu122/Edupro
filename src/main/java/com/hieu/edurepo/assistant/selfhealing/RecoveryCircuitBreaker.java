package com.hieu.edurepo.assistant.selfhealing;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Recovery Circuit Breaker &amp; Safe Mode Controller (§17).
 *
 * <p>Prevents Self-Healing Agent from repeatedly retrying a failing playbook or incident.
 * When multiple playbooks fail simultaneously, activates Safe Mode (monitoring + reporting +
 * Security Agent remain active; automatic recovery pauses cleanly).</p>
 */
@Service
public class RecoveryCircuitBreaker {

    public record BreakerState(
            String key,
            int consecutiveFailures,
            boolean open,
            Instant openedAtUtc,
            Instant cooldownUntilUtc,
            String lastReason
    ) {}

    private final SelfHealingPolicy policy;
    private final Clock clock;
    private final ConcurrentHashMap<String, BreakerState> states = new ConcurrentHashMap<>();
    private final AtomicBoolean safeModeActive = new AtomicBoolean(false);
    private final AtomicInteger totalTripCount = new AtomicInteger(0);
    private volatile String safeModeReason = null;

    @Autowired
    public RecoveryCircuitBreaker(SelfHealingPolicy policy) {
        this(policy, Clock.systemUTC());
    }

    public RecoveryCircuitBreaker(SelfHealingPolicy policy, Clock clock) {
        this.policy = policy;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public boolean isOpen(String playbookId, String fingerprint) {
        if (!policy.isCircuitBreakerEnabled()) return false;
        Instant now = clock.instant();
        return isKeyOpen(playbookKey(playbookId), now) || isKeyOpen(fpKey(playbookId, fingerprint), now);
    }

    private boolean isKeyOpen(String key, Instant now) {
        BreakerState st = states.get(key);
        if (st == null || !st.open()) return false;
        if (st.cooldownUntilUtc() != null && now.isAfter(st.cooldownUntilUtc())) {
            // Cooldown elapsed -> allow single half-open probe
            states.put(key, new BreakerState(key, st.consecutiveFailures(), false, st.openedAtUtc(), null, st.lastReason()));
            return false;
        }
        return true;
    }

    public void recordSuccess(String playbookId, String fingerprint) {
        states.remove(playbookKey(playbookId));
        states.remove(fpKey(playbookId, fingerprint));
    }

    public boolean recordFailure(String playbookId, String fingerprint, String reason) {
        Instant now = clock.instant();
        int threshold = policy.getCircuitBreakerFailureThreshold();
        long cooldownSec = policy.getCircuitBreakerCooldownSeconds();

        boolean trippedPb = incrementAndMaybeTrip(playbookKey(playbookId), now, threshold, cooldownSec, reason);
        boolean trippedFp = incrementAndMaybeTrip(fpKey(playbookId, fingerprint), now, threshold, cooldownSec, reason);

        if (trippedPb || trippedFp) {
            totalTripCount.incrementAndGet();
            long openPlaybooks = states.values().stream()
                    .filter(s -> s.key().startsWith("pb:") && s.open())
                    .count();
            if (openPlaybooks >= policy.getSafeModeTripThreshold()) {
                safeModeActive.set(true);
                safeModeReason = "Đã kích hoạt Safe Mode do " + openPlaybooks
                        + " Recovery Playbook đồng thời vượt ngưỡng lỗi liên tiếp (Security Agent vẫn hoạt động bình thường).";
            }
            return true;
        }
        return false;
    }

    private boolean incrementAndMaybeTrip(String key, Instant now, int threshold, long cooldownSec, String reason) {
        AtomicBoolean tripped = new AtomicBoolean(false);
        states.compute(key, (k, prev) -> {
            int nextCount = (prev == null ? 0 : prev.consecutiveFailures()) + 1;
            boolean open = nextCount >= threshold;
            if (open && (prev == null || !prev.open())) {
                tripped.set(true);
            }
            return new BreakerState(
                    k, nextCount, open,
                    open ? now : (prev != null ? prev.openedAtUtc() : null),
                    open ? now.plusSeconds(cooldownSec) : null,
                    reason
            );
        });
        return tripped.get();
    }

    public boolean isSafeModeActive() { return safeModeActive.get(); }
    public String getSafeModeReason() { return safeModeReason; }
    public int getTotalTripCount() { return totalTripCount.get(); }

    public void resetSafeMode(String adminActor) {
        safeModeActive.set(false);
        safeModeReason = null;
        states.clear();
    }

    public Map<String, Object> getSummary() {
        long openCount = states.values().stream().filter(BreakerState::open).count();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("safeModeActive", safeModeActive.get());
        m.put("safeModeReason", safeModeReason == null ? "" : safeModeReason);
        m.put("openBreakerCount", openCount);
        m.put("totalTripCount", totalTripCount.get());
        m.put("openKeys", states.values().stream().filter(BreakerState::open).map(BreakerState::key).toList());
        return m;
    }

    private static String playbookKey(String pbId) {
        return "pb:" + (pbId == null ? "unknown" : pbId);
    }

    private static String fpKey(String pbId, String fp) {
        return "fp:" + (pbId == null ? "unknown" : pbId) + ":" + (fp == null ? "none" : fp);
    }
}
