package com.hieu.edurepo.service;

import com.hieu.edurepo.dto.ProfileView;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.security.CustomUserPrincipal;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import com.hieu.edurepo.observability.OperationalMetrics;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Kiểm thử dịch vụ truyền phát sự kiện thời gian thực (Realtime Service Test).
 * <p>
 * Mục đích kiểm thử:
 * <ul>
 *   <li>Tối ưu hóa hiệu năng cơ sở dữ liệu: Không thực hiện truy vấn lặp lại nếu thông tin người dùng không có thay đổi (Revision không đổi).</li>
 *   <li>Kích hoạt đồng bộ tức thời: Khi dữ liệu người dùng thay đổi (sau commit), hệ thống lập tức phát sóng (Broadcast) bản chụp mới tới SSE Client.</li>
 *   <li>Giám sát chỉ số vận hành (Observability): Gauge đo số lượng kết nối đang mở tự động trở về 0 khi dịch vụ dừng hoạt động (Shutdown).</li>
 * </ul>
 */
class RealtimeServiceTest {

    @Test
    void aSlowSnapshotDoesNotBlockOtherUsersFromConnecting() throws Exception {
        var snapshots = mock(RealtimeSnapshotService.class);
        var changes = new RealtimeChangeTracker();
        var slow = mock(CustomUserPrincipal.class);
        var fast = mock(CustomUserPrincipal.class);
        when(slow.getId()).thenReturn(101L);
        when(fast.getId()).thenReturn(102L);
        var profile = new ProfileView("Fast", "fast@example.test", null, null, null, "default");
        var snapshot = new RealtimeSnapshotService.Snapshot(profile, List.of(), List.of(), false,
                changes.current(fast.getId(), false));
        var slowStarted = new CountDownLatch(1);
        var releaseSlow = new CountDownLatch(1);
        when(snapshots.snapshot(slow)).thenAnswer(call -> {
            slowStarted.countDown();
            assertTrue(releaseSlow.await(10, TimeUnit.SECONDS));
            return snapshot;
        });
        when(snapshots.snapshot(fast)).thenReturn(snapshot);
        var service = new RealtimeService(snapshots, changes, 1000, 60_000);
        try (var callers = Executors.newFixedThreadPool(2)) {
            try {
                var pending = callers.submit(() -> service.connect(slow, mock(HttpSession.class)));
                assertTrue(slowStarted.await(3, TimeUnit.SECONDS));
                var unrelated = callers.submit(() -> service.connect(fast, mock(HttpSession.class)));
                assertNotNull(unrelated.get(3, TimeUnit.SECONDS));
                releaseSlow.countDown();
                assertNotNull(pending.get(3, TimeUnit.SECONDS));
            } finally {
                releaseSlow.countDown();
            }
        } finally {
            service.shutdown();
        }
    }

    /**
     * Kiểm thử kết nối tĩnh không truy vấn lặp lại DB nhưng khi có thay đổi sẽ lập tức kích hoạt làm mới:
     * <ul>
     *   <li><b>Given:</b> Người dùng kết nối SSE với phiên làm việc và bản chụp thông tin ban đầu.</li>
     *   <li><b>When:</b> Kết nối duy trì mà không có dữ liệu thay đổi trong 450ms, sau đó kích hoạt {@code changedForUserAfterCommit}.</li>
     *   <li><b>Then:</b> Giai đoạn tĩnh chỉ gọi snapshot đúng 1 lần; khi có tín hiệu thay đổi, hệ thống gọi snapshot lần 2 để cập nhật cho người dùng.</li>
     * </ul>
     */
    // Test Case: UT45
    @Test
    @DisplayName("Kết nối tĩnh không query lặp DB; chỉ kích hoạt làm mới khi có tín hiệu thay đổi sau Commit")
    void unchangedConnectionsDoNotRepeatedlyQueryDatabaseButChangesTriggerRefresh() {
        var snapshots = mock(RealtimeSnapshotService.class);
        var changes = new RealtimeChangeTracker();
        var account = new User();
        account.setId(42L); account.setEmail("realtime@example.test"); account.setPassword("hash");
        account.setFullName("Realtime User"); account.setEnabled(true);
        var principal = CustomUserPrincipal.from(account);
        var revision = changes.current(account.getId(), false);
        var snapshot = new RealtimeSnapshotService.Snapshot(
                new ProfileView(account.getFullName(), account.getEmail(), null, null, null, "default"),
                List.of(), List.of(), false, revision);
        when(snapshots.snapshot(principal)).thenReturn(snapshot,
                new RealtimeSnapshotService.Snapshot(snapshot.profile(), List.of(), List.of(), false,
                        new RealtimeChangeTracker.Revision(1, 0)));
        HttpSession session = mock(HttpSession.class);
        when(session.getMaxInactiveInterval()).thenReturn(0);
        var service = new RealtimeService(snapshots, changes, 100, 60_000);

        try {
            service.connect(principal, session);
            verify(snapshots, after(450).times(1)).snapshot(principal);

            changes.changedForUserAfterCommit(account.getId());
            verify(snapshots, timeout(1_000).times(2)).snapshot(principal);
        } finally {
            service.shutdown();
        }
    }

    /**
     * Kiểm thử chỉ số đo lường kết nối hoạt động (Active Connection Gauge) trở về 0 khi tắt dịch vụ:
     * <ul>
     *   <li><b>Given:</b> Dịch vụ Realtime đang chạy và có 1 kết nối SSE đang mở.</li>
     *   <li><b>When:</b> Kiểm tra gauge kết nối, sau đó gọi lệnh tắt dịch vụ {@code service.shutdown()}.</li>
     *   <li><b>Then:</b> Gauge ban đầu bằng 1.0, sau khi tắt trở về 0.0 và bộ đếm kết nối đóng ghi nhận lý do SHUTDOWN.</li>
     * </ul>
     */
    // Test Case: UT56
    @Test
    @DisplayName("Chỉ số đo lường kết nối SSE hoạt động trở về 0 và ghi nhận số lượng đóng khi Shutdown")
    void activeConnectionGaugeReturnsToZeroOnShutdown() {
        var snapshots = mock(RealtimeSnapshotService.class);
        var changes = new RealtimeChangeTracker();
        var account = new User();
        account.setId(7L); account.setEmail("metrics@example.test"); account.setPassword("hash");
        account.setFullName("Metrics User"); account.setEnabled(true);
        var principal = CustomUserPrincipal.from(account);
        var snapshot = new RealtimeSnapshotService.Snapshot(
                new ProfileView(account.getFullName(), account.getEmail(), null, null, null, "default"),
                List.of(), List.of(), false, changes.current(account.getId(), false));
        when(snapshots.snapshot(principal)).thenReturn(snapshot);
        HttpSession session = mock(HttpSession.class);
        when(session.getMaxInactiveInterval()).thenReturn(0);
        var registry = new SimpleMeterRegistry();
        var service = new RealtimeService(snapshots, changes, 1_000, 60_000,
                new OperationalMetrics(registry));

        service.connect(principal, session);
        org.junit.jupiter.api.Assertions.assertEquals(1.0,
                registry.get("edurepo.realtime.connections.active").gauge().value());
        service.shutdown();
        org.junit.jupiter.api.Assertions.assertEquals(0.0,
                registry.get("edurepo.realtime.connections.active").gauge().value());
        org.junit.jupiter.api.Assertions.assertEquals(1.0,
                registry.get("edurepo.realtime.connections.closed").tag("reason", "SHUTDOWN").counter().count());
    }
}
