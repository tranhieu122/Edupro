package com.hieu.edurepo.assistant.maintenance;

import com.hieu.edurepo.assistant.maintenance.MaintenanceModels.*;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.time.Instant;
import java.util.*;

/**
 * Database Health Monitor (§8, Weight 10).
 *
 * <p>Strictly READ-ONLY monitoring of MySQL/H2 connectivity, Hikari connection pool saturation,
 * query latency, Flyway migration status, and orphan integrity. NEVER executes DROP, TRUNCATE,
 * ALTER TABLE, bulk DELETE, or LLM-generated SQL.</p>
 */
@Service
public class DatabaseHealthMonitor {

    public record DatabaseProbeInput(
            boolean connected,
            long pingLatencyMs,
            int activeConnections,
            int totalConnections,
            int maxConnections,
            int waitingThreads,
            long failedFlywayMigrations,
            long latestFlywayCount,
            long orphanRecordsCount,
            long slowQueryCount,
            long deadlockCount,
            String errorMessage
    ) {}

    private final DataSource dataSource;
    private final JdbcTemplate jdbcTemplate;
    private final MaintenancePolicy policy;

    @Autowired
    public DatabaseHealthMonitor(
            @Autowired(required = false) DataSource dataSource,
            @Autowired(required = false) JdbcTemplate jdbcTemplate,
            MaintenancePolicy policy
    ) {
        this.dataSource = dataSource;
        this.jdbcTemplate = jdbcTemplate;
        this.policy = policy;
    }

    public ComponentHealthResult inspect() {
        String now = Instant.now().toString();
        double weight = policy.weightOf(HealthComponent.DATABASE_HEALTH);
        if (jdbcTemplate == null && dataSource == null) {
            return new ComponentHealthResult(HealthComponent.DATABASE_HEALTH, false, -1.0, weight, 0.0,
                    false, null, "UNAVAILABLE", Map.of("reason", "DataSource/JdbcTemplate unavailable"), List.of(), now);
        }
        long t0 = System.nanoTime();
        boolean connected = false;
        String err = null;
        try {
            Integer ping = jdbcTemplate != null ? jdbcTemplate.queryForObject("SELECT 1", Integer.class) : 1;
            connected = ping != null && ping == 1;
        } catch (Exception ex) {
            connected = false;
            err = ex.getMessage();
        }
        long latencyMs = Math.max(0L, (System.nanoTime() - t0) / 1_000_000L);

        int active = 0, total = 0, max = 0, waiting = 0;
        if (dataSource instanceof HikariDataSource hds) {
            max = hds.getMaximumPoolSize();
            HikariPoolMXBean mx = hds.getHikariPoolMXBean();
            if (mx != null) {
                active = mx.getActiveConnections();
                total = mx.getTotalConnections();
                waiting = mx.getThreadsAwaitingConnection();
            }
        }

        long failedMigrations = 0;
        long totalMigrations = 0;
        long orphans = 0;
        if (connected && jdbcTemplate != null) {
            try {
                Long fm = jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM flyway_schema_history WHERE success = 0", Long.class);
                Long tm = jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM flyway_schema_history", Long.class);
                if (fm != null) failedMigrations = fm;
                if (tm != null) totalMigrations = tm;
            } catch (Exception ignored) {}
            try {
                Long oc = jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM ai_document_chunks c LEFT JOIN ai_document_indexes i ON c.index_id = i.id WHERE i.id IS NULL",
                        Long.class);
                if (oc != null) orphans = oc;
            } catch (Exception ignored) {}
        }

        return evaluateProbe(new DatabaseProbeInput(
                connected, latencyMs, active, total, max, waiting,
                failedMigrations, totalMigrations, orphans, 0L, 0L, err));
    }

    public ComponentHealthResult evaluateProbe(DatabaseProbeInput in) {
        String now = Instant.now().toString();
        double weight = policy.weightOf(HealthComponent.DATABASE_HEALTH);
        List<MaintenanceFinding> findings = new ArrayList<>();

        if (!in.connected()) {
            findings.add(finding(FindingSeverity.CRITICAL, "DATABASE_DISCONNECTED", "mysql:connection",
                    "Mất kết nối cơ sở dữ liệu MySQL: " + (in.errorMessage() == null ? "Không phản hồi SELECT 1" : in.errorMessage()),
                    "Kiểm tra dịch vụ MySQL và cấu hình kết nối ngay lập tức.", false, now));
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("connected", false);
            m.put("pingLatencyMs", in.pingLatencyMs());
            m.put("error", in.errorMessage() == null ? "CONNECTION_FAILED" : in.errorMessage());
            return new ComponentHealthResult(HealthComponent.DATABASE_HEALTH, true, 0.0, weight, 0.0,
                    true, "Mất kết nối cơ sở dữ liệu MySQL.", "CRITICAL", m, findings, now);
        }

        double score = 100.0;
        if (in.pingLatencyMs() > 500) {
            score -= 20.0;
            findings.add(finding(FindingSeverity.WARNING, "DATABASE_HIGH_LATENCY", "mysql:latency",
                    "Thời gian phản hồi truy vấn MySQL cao (" + in.pingLatencyMs() + " ms).",
                    "Kiểm tra tải I/O, chỉ mục và truy vấn chậm.", false, now));
        } else if (in.pingLatencyMs() > 150) {
            score -= 8.0;
        }
        if (in.maxConnections() > 0 && ((double) in.activeConnections() / in.maxConnections()) >= 0.85) {
            score -= 15.0;
            findings.add(finding(FindingSeverity.WARNING, "POOL_SATURATION", "mysql:pool",
                    "Connection Pool đang sử dụng cao (" + in.activeConnections() + "/" + in.maxConnections()
                            + ", đang chờ: " + in.waitingThreads() + ").",
                    "Tạm hoãn tác vụ bảo trì nền để nhường kết nối cho người dùng.", false, now));
        }
        if (in.failedFlywayMigrations() > 0) {
            score -= 30.0;
            findings.add(finding(FindingSeverity.CRITICAL, "FLYWAY_MIGRATION_FAILED", "mysql:flyway",
                    "Có " + in.failedFlywayMigrations() + " Flyway Migration thất bại trong flyway_schema_history.",
                    "Kiểm tra và xử lý migration theo quy trình chuẩn (không tự ý sửa bảng trực tiếp).", false, now));
        }
        if (in.orphanRecordsCount() > 0) {
            score -= Math.min(15.0, in.orphanRecordsCount() * 3.0);
            findings.add(finding(FindingSeverity.WARNING, "DATABASE_ORPHAN_RECORDS", "mysql:integrity",
                    "Phát hiện " + in.orphanRecordsCount() + " bản ghi AI không còn liên kết hợp lệ.",
                    "Lập danh sách bản ghi mồ côi để Admin phê duyệt dọn dẹp.", false, now));
        }
        if (in.deadlockCount() > 0) {
            score -= Math.min(15.0, in.deadlockCount() * 5.0);
            findings.add(finding(FindingSeverity.WARNING, "DATABASE_DEADLOCKS", "mysql:deadlock",
                    "Ghi nhận " + in.deadlockCount() + " deadlock gần đây.",
                    "Xem lại các tác vụ ghi đồng thời và thu nhỏ batch cập nhật.", false, now));
        }

        score = Math.max(0.0, Math.min(100.0, Math.round(score * 10.0) / 10.0));
        boolean critical = in.failedFlywayMigrations() > 0;
        String criticalReason = critical ? "Flyway Migration có bản ghi thất bại." : null;

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("connected", true);
        m.put("pingLatencyMs", in.pingLatencyMs());
        m.put("activeConnections", in.activeConnections());
        m.put("totalConnections", in.totalConnections());
        m.put("maxConnections", in.maxConnections());
        m.put("waitingThreads", in.waitingThreads());
        m.put("flywayMigrationsCount", in.latestFlywayCount());
        m.put("failedFlywayMigrations", in.failedFlywayMigrations());
        m.put("orphanRecordsCount", in.orphanRecordsCount());
        m.put("slowQueryCount", in.slowQueryCount());
        m.put("deadlockCount", in.deadlockCount());

        return new ComponentHealthResult(
                HealthComponent.DATABASE_HEALTH, true, score, weight,
                Math.round((score * weight / 100.0) * 100.0) / 100.0,
                critical, criticalReason, critical ? "CRITICAL" : (score >= 85 ? "HEALTHY" : "WARNING"),
                m, findings, now);
    }

    private static MaintenanceFinding finding(FindingSeverity sev, String cat, String ref, String sum, String rec, boolean safeFix, String now) {
        return new MaintenanceFinding("f_db_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10),
                HealthComponent.DATABASE_HEALTH, sev, cat, ref, sum, rec, safeFix, now);
    }
}
