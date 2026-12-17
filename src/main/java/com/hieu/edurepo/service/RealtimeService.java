package com.hieu.edurepo.service;

import com.hieu.edurepo.security.CustomUserPrincipal;
import com.hieu.edurepo.observability.OperationalMetrics;
import jakarta.annotation.PreDestroy;
import jakarta.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.time.Duration;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/** Sends authoritative database snapshots; reconnects never depend on an in-memory event history. */
@Service
public class RealtimeService {
    private final RealtimeSnapshotService snapshots;
    private final RealtimeChangeTracker changes;
    private final long interval;
    private final long safetyRefresh;
    private final OperationalMetrics metrics;
    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(4, new ThreadFactory() {
        private final ThreadFactory delegate = Executors.defaultThreadFactory();
        private final AtomicInteger count = new AtomicInteger();

        @Override
        public Thread newThread(Runnable task) {
            Thread thread = delegate.newThread(task);
            thread.setDaemon(true);
            thread.setName("realtime-" + count.getAndIncrement());
            return thread;
        }
    });
    private final Set<Connection> connections = ConcurrentHashMap.newKeySet();
    private final Map<Long, Integer> slotsByUser = new HashMap<>();
    private final Semaphore initialSnapshots = new Semaphore(4);
    private int reservedSlots;
    public RealtimeService(RealtimeSnapshotService snapshots, RealtimeChangeTracker changes,
                           @Value("${app.realtime.interval-ms:2000}") long interval,
                           @Value("${app.realtime.safety-refresh-ms:30000}") long safetyRefresh) {
        this(snapshots, changes, interval, safetyRefresh,
                new OperationalMetrics(new io.micrometer.core.instrument.simple.SimpleMeterRegistry()));
    }

    @org.springframework.beans.factory.annotation.Autowired
    public RealtimeService(RealtimeSnapshotService snapshots, RealtimeChangeTracker changes,
                           @Value("${app.realtime.interval-ms:2000}") long interval,
                           @Value("${app.realtime.safety-refresh-ms:30000}") long safetyRefresh,
                           OperationalMetrics metrics) {
        this.snapshots = snapshots;
        this.changes = changes;
        this.interval = Math.max(100, interval);
        this.safetyRefresh = Math.max(this.interval, safetyRefresh);
        this.metrics = metrics;
    }
    public SseEmitter connect(CustomUserPrincipal principal, HttpSession session) {
        Long userId = principal.getId();
        // A page reload closes the old HTTP stream before the next heartbeat.
        // Probe only this account's streams near the cap, outside the slot lock.
        if (nearLimit(userId)) {
            connections.stream().filter(c -> userId.equals(c.principal.getId())).forEach(Connection::probe);
        }
        reserveSlot(userId);
        Connection connection = null;
        try {
            // Authenticate and load data outside the lock used for connection limits.
            var initial = loadInitialSnapshot(principal);
            var opened = new Connection(principal, session, initial);
            opened.emitter.onCompletion(() -> opened.close("CLIENT"));
            opened.emitter.onTimeout(() -> opened.close("TIMEOUT"));
            opened.emitter.onError(error -> opened.close("SEND_ERROR"));
            metrics.sseOpened();
            connection = opened;
            connections.add(opened);
            var task = scheduler.scheduleWithFixedDelay(opened::tick, 100, interval, TimeUnit.MILLISECONDS);
            opened.task = task;
            if (opened.closed.get()) task.cancel(false);
            return opened.emitter;
        } catch (RuntimeException | Error failure) {
            if (connection == null) releaseSlot(userId);
            else connection.close("OPEN_ERROR");
            throw failure;
        }
    }

    private RealtimeSnapshotService.Snapshot loadInitialSnapshot(CustomUserPrincipal principal) {
        if (!initialSnapshots.tryAcquire()) {
            metrics.sseRejected("SNAPSHOT_LIMIT");
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Quá nhiều kết nối đang mở.");
        }
        try {
            long started = System.nanoTime();
            var snapshot = snapshots.snapshot(principal);
            metrics.realtimeSnapshot(Duration.ofNanos(System.nanoTime() - started));
            return snapshot;
        } finally {
            initialSnapshots.release();
        }
    }

    private synchronized boolean nearLimit(Long userId) {
        return slotsByUser.getOrDefault(userId, 0) >= 4;
    }

    private synchronized void reserveSlot(Long userId) {
        if (reservedSlots >= 500) {
            metrics.sseRejected("SYSTEM_LIMIT");
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Quá nhiều kết nối đang mở.");
        }
        int userSlots = slotsByUser.getOrDefault(userId, 0);
        if (userSlots >= 5) {
            metrics.sseRejected("USER_LIMIT");
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Quá nhiều kết nối đang mở.");
        }
        slotsByUser.put(userId, userSlots + 1);
        reservedSlots++;
    }

    private synchronized void releaseSlot(Long userId) {
        slotsByUser.computeIfPresent(userId, (id, slots) -> slots == 1 ? null : slots - 1);
        reservedSlots--;
    }
    @PreDestroy public void shutdown() {
        connections.forEach(connection -> connection.close("SHUTDOWN"));
        scheduler.shutdownNow();
    }
    private final class Connection {
        final CustomUserPrincipal principal;
        final HttpSession session;
        final SseEmitter emitter = new SseEmitter(60_000L);
        final AtomicBoolean closed = new AtomicBoolean();
        volatile ScheduledFuture<?> task;
        RealtimeSnapshotService.Snapshot previous;
        long heartbeat;
        long lastSnapshotAt;
        final long started = System.currentTimeMillis();
        long sequence;
        RealtimeChangeTracker.Revision observedRevision;
        final RealtimeSnapshotService.Snapshot initial;
        Connection(CustomUserPrincipal principal, HttpSession session, RealtimeSnapshotService.Snapshot initial) {
            this.principal = principal; this.session = session; this.initial = initial;
            this.observedRevision = initial.revision();
        }
        void probe() {
            if (closed.get()) return;
            try {
                emitter.send(SseEmitter.event().comment("keepalive"));
            } catch (java.io.IOException | IllegalStateException disconnected) {
                close("CLIENT");
            }
        }
        void tick() {
            if (closed.get()) return;
            try {
                // SSE là kết nối dài, nên tự kiểm tra thời hạn session thay vì chờ request mới.
                if (session.getMaxInactiveInterval() > 0 && System.currentTimeMillis() - session.getLastAccessedTime() > session.getMaxInactiveInterval() * 1000L)
                    throw new AccessDeniedException("Session expired");
                long now = System.currentTimeMillis();
                boolean canReview = principal.getAuthorities().stream().anyMatch(authority ->
                        authority.getAuthority().equals("ROLE_ADMIN") || authority.getAuthority().equals("ROLE_REVIEWER"));
                var latestRevision = changes.current(principal.getId(), canReview);
                boolean revisionChanged = !Objects.equals(observedRevision, latestRevision);
                boolean safetyRefreshDue = previous != null && !revisionChanged
                        && now - lastSnapshotAt >= safetyRefresh;
                boolean refresh = previous == null || revisionChanged || safetyRefreshDue;
                RealtimeSnapshotService.Snapshot current = null;
                if (refresh) {
                    if (previous == null) {
                        current = initial;
                    } else {
                        long snapshotStarted = System.nanoTime();
                        current = snapshots.snapshot(principal);
                        metrics.realtimeSnapshot(Duration.ofNanos(System.nanoTime() - snapshotStarted));
                    }
                    if (safetyRefreshDue) metrics.realtimeSafetyRefresh();
                    observedRevision = latestRevision;
                    lastSnapshotAt = now;
                } else {
                    metrics.realtimeDatabaseSkipped();
                }
                if (current != null && !Objects.equals(previous, current)) {
                    // Chỉ gửi snapshot khi dữ liệu thay đổi để giảm traffic và tránh render lại không cần thiết.
                    emitter.send(SseEmitter.event().name("snapshot").id(Long.toString(++sequence)).reconnectTime(2000).data(current));
                    metrics.realtimeEventSent();
                    previous = current; heartbeat = now;
                } else if (now - heartbeat >= 15_000) {
                    // Keepalive giữ kết nối qua proxy/browser và giúp client biết stream vẫn sống.
                    emitter.send(SseEmitter.event().comment("keepalive")); heartbeat = System.currentTimeMillis();
                }
                if (now - started >= 55_000) close("ROTATION");
            } catch (AccessDeniedException | IllegalStateException expired) {
                // Không gửi chi tiết lỗi bảo mật; client chỉ cần biết phải đăng nhập lại/đồng bộ lại.
                try { emitter.send(SseEmitter.event().name("session-expired").data("expired")); } catch (Exception ignored) { }
                close("SESSION_EXPIRED");
            } catch (Exception failure) {
                // Network/DB failures are recoverable by reconnect; never serialize exception details.
                close("SEND_ERROR");
            }
        }
        void close(String reason) {
            if (closed.compareAndSet(false, true)) {
                if (task != null) task.cancel(false);
                connections.remove(this);
                releaseSlot(principal.getId());
                metrics.sseClosed(reason);
                emitter.complete();
            }
        }
    }
}
