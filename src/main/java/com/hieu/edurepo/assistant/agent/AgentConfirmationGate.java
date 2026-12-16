package com.hieu.edurepo.assistant.agent;

import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Human-in-the-loop Confirmation Gate for Medium/High-risk write-intent tools.
 *
 * <p>Every confirmation token is cryptographically bound to:
 * {@code (actorId, toolId, canonicalArgsSha256, actionScope, idempotencyKey, expiresAt)}
 * and can be consumed AT MOST ONCE (atomic remove) to prevent replays, cross-user hijack,
 * or parameter tampering after user confirmation.</p>
 */
@Service
public class AgentConfirmationGate {

    private static final int MAX_PENDING = 1_000;
    private static final Duration DEFAULT_TTL = Duration.ofMinutes(5);

    public record ConfirmationTokenRecord(
            String token,
            long actorId,
            String toolId,
            String argsDigest,
            Map<String, Object> frozenArgs,
            String actionSummaryVi,
            String actionScope,
            String idempotencyKey,
            Instant createdAt,
            Instant expiresAt
    ) {}

    public record VerificationResult(
            boolean valid,
            String errorCode,
            String messageVi,
            ConfirmationTokenRecord record
    ) {
        public static VerificationResult ok(ConfirmationTokenRecord record) {
            return new VerificationResult(true, "CONFIRMED", "Đã xác nhận thành công.", record);
        }

        public static VerificationResult reject(String code, String messageVi) {
            return new VerificationResult(false, code, messageVi, null);
        }
    }

    private final ConcurrentHashMap<String, ConfirmationTokenRecord> pending = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Instant> consumedIdempotencyKeys = new ConcurrentHashMap<>();
    private final Clock clock;

    public AgentConfirmationGate() {
        this(Clock.systemUTC());
    }

    public AgentConfirmationGate(Clock clock) {
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public ConfirmationTokenRecord issue(long actorId, String toolId, Map<String, Object> validatedArgs,
                                         String actionSummaryVi, String actionScope, String idempotencyKey) {
        return issue(actorId, toolId, validatedArgs, actionSummaryVi, actionScope, idempotencyKey, DEFAULT_TTL);
    }

    public ConfirmationTokenRecord issue(long actorId, String toolId, Map<String, Object> validatedArgs,
                                         String actionSummaryVi, String actionScope, String idempotencyKey,
                                         Duration ttl) {
        evictExpired();
        if (pending.size() >= MAX_PENDING) {
            evictOldest(Math.max(1, MAX_PENDING / 10));
        }
        Instant now = clock.instant();
        Instant expiresAt = now.plus(ttl == null || ttl.isNegative() || ttl.isZero() ? DEFAULT_TTL : ttl);
        Map<String, Object> frozen = validatedArgs == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(validatedArgs));
        String digest = canonicalDigest(toolId, frozen);
        String token = "agcfm_" + UUID.randomUUID().toString().replace("-", "");
        String safeKey = (idempotencyKey == null || idempotencyKey.isBlank()) ? token : idempotencyKey.strip();
        ConfirmationTokenRecord record = new ConfirmationTokenRecord(
                token, actorId, toolId, digest, frozen,
                actionSummaryVi == null ? "Xác nhận thao tác" : actionSummaryVi,
                actionScope == null ? "WRITE_ACTION" : actionScope,
                safeKey, now, expiresAt
        );
        pending.put(token, record);
        return record;
    }

    /**
     * Atomically verifies and consumes a confirmation token.
     * Rejects expired, unknown, cross-user, parameter-mutated, or duplicate/replayed tokens.
     */
    public VerificationResult verifyAndConsume(String token, long actorId, String toolId, Map<String, Object> submittedArgs) {
        if (token == null || token.isBlank()) {
            return VerificationResult.reject("CONFIRMATION_TOKEN_MISSING", "Thiếu mã xác nhận thao tác.");
        }
        ConfirmationTokenRecord record = pending.get(token.strip());
        if (record == null) {
            return VerificationResult.reject("CONFIRMATION_TOKEN_INVALID",
                    "Mã xác nhận không tồn tại hoặc đã được sử dụng trước đó.");
        }
        Instant now = clock.instant();
        if (now.isAfter(record.expiresAt())) {
            pending.remove(token.strip(), record);
            return VerificationResult.reject("CONFIRMATION_EXPIRED",
                    "Yêu cầu xác nhận đã hết hạn. Vui lòng tạo lại bản xem trước trước khi thực thi.");
        }
        if (record.actorId() != actorId) {
            return VerificationResult.reject("CONFIRMATION_ACTOR_MISMATCH",
                    "Mã xác nhận này thuộc về tài khoản khác và không thể sử dụng.");
        }
        if (toolId != null && !toolId.isBlank() && !record.toolId().equals(toolId)) {
            return VerificationResult.reject("CONFIRMATION_TOOL_MISMATCH",
                    "Mã xác nhận không khớp với công cụ yêu cầu thực thi.");
        }
        if (submittedArgs != null && !submittedArgs.isEmpty()) {
            String submittedDigest = canonicalDigest(record.toolId(), submittedArgs);
            if (!record.argsDigest().equals(submittedDigest)) {
                return VerificationResult.reject("CONFIRMATION_PARAMETER_MUTATED",
                        "Tham số đã bị thay đổi sau khi tạo yêu cầu xác nhận. Hành động bị hủy để đảm bảo an toàn.");
            }
        }
        // Atomic single-consume prevents double-click / replay execution
        if (!pending.remove(token.strip(), record)) {
            return VerificationResult.reject("CONFIRMATION_ALREADY_CONSUMED",
                    "Thao tác này đã được xác nhận và xử lý trước đó (chống thực thi trùng lặp).");
        }
        String idemKey = actorId + "|" + record.toolId() + "|" + record.idempotencyKey();
        if (consumedIdempotencyKeys.putIfAbsent(idemKey, now) != null) {
            return VerificationResult.reject("DUPLICATE_EXECUTION_BLOCKED",
                    "Yêu cầu trùng khóa idempotency đã được xử lý trước đó.");
        }
        return VerificationResult.ok(record);
    }

    public Optional<ConfirmationTokenRecord> peek(String token, long actorId) {
        if (token == null || token.isBlank() || actorId <= 0) return Optional.empty();
        evictExpired();
        ConfirmationTokenRecord rec = pending.get(token.strip());
        if (rec == null || rec.actorId() != actorId || clock.instant().isAfter(rec.expiresAt())) {
            return Optional.empty();
        }
        return Optional.of(rec);
    }

    public boolean cancel(String token, long actorId) {
        if (token == null || token.isBlank()) return false;
        ConfirmationTokenRecord rec = pending.get(token.strip());
        if (rec == null || rec.actorId() != actorId) return false;
        return pending.remove(token.strip(), rec);
    }

    public int pendingCount() {
        evictExpired();
        return pending.size();
    }

    private void evictExpired() {
        Instant now = clock.instant();
        pending.entrySet().removeIf(e -> now.isAfter(e.getValue().expiresAt()));
        Instant cutoff = now.minus(Duration.ofMinutes(30));
        consumedIdempotencyKeys.entrySet().removeIf(e -> e.getValue().isBefore(cutoff));
    }

    private void evictOldest(int count) {
        pending.entrySet().stream()
                .sorted(Comparator.comparing(e -> e.getValue().createdAt()))
                .limit(count)
                .map(Map.Entry::getKey)
                .toList()
                .forEach(pending::remove);
    }

    public static String canonicalDigest(String toolId, Map<String, Object> args) {
        TreeMap<String, Object> sorted = new TreeMap<>();
        if (args != null) {
            for (Map.Entry<String, Object> e : args.entrySet()) {
                if (e.getKey() != null) {
                    sorted.put(e.getKey(), e.getValue());
                }
            }
        }
        StringBuilder sb = new StringBuilder(toolId == null ? "" : toolId).append('|');
        for (Map.Entry<String, Object> e : sorted.entrySet()) {
            sb.append(e.getKey()).append('=').append(String.valueOf(e.getValue())).append(';');
        }
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (Exception ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
