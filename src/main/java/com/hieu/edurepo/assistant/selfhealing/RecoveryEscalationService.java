package com.hieu.edurepo.assistant.selfhealing;

import com.hieu.edurepo.assistant.selfhealing.SelfHealingModels.*;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;

/**
 * Intelligent Escalation Service (§18).
 *
 * <p>Builds structured Admin Escalation Dossiers when Self-Healing cannot safely recover,
 * exhausts budgets, encounters security/integrity violations, or fails rollback.</p>
 */
@Service
public class RecoveryEscalationService {

    public EscalationReport buildEscalation(
            IncidentRecord incident,
            String reasonVi,
            List<RecoveryAttempt> attempts,
            List<RecoveryRollback> rollbacks
    ) {
        List<String> attemptedPlaybooks = attempts == null ? List.of()
                : attempts.stream().map(a -> a.playbookId() + "@" + a.playbookVersion()).distinct().toList();
        List<String> attemptResults = attempts == null ? List.of()
                : attempts.stream().map(a -> "#" + a.attemptNumber() + " " + a.playbookId() + ": " + a.outcome() + " — " + a.summaryVi()).toList();

        String rollbackStatus = "NOT_NEEDED";
        if (rollbacks != null && !rollbacks.isEmpty()) {
            RecoveryRollback lastRb = rollbacks.get(rollbacks.size() - 1);
            rollbackStatus = lastRb.status();
        }

        String urgency = switch (incident.severity()) {
            case P0_CRITICAL -> "IMMEDIATE";
            case P1_HIGH -> "HIGH";
            case P2_MEDIUM -> "NORMAL";
            case P3_LOW -> "LOW";
        };

        RootCauseCertainty certainty = incident.rca() != null
                ? incident.rca().certainty() : RootCauseCertainty.UNKNOWN;
        String rcaSummary = incident.rca() != null
                ? incident.rca().rootCauseSummaryVi() : "Chưa có chẩn đoán xác minh.";

        List<String> manualActions = buildManualRecommendations(incident, reasonVi, rollbackStatus);
        String impact = buildImpactSummary(incident);

        return new EscalationReport(
                "esc_" + UUID.randomUUID().toString().substring(0, 10),
                incident.incidentId(),
                incident.title(),
                incident.severity(),
                incident.sourceComponent(),
                incident.affectedResource(),
                incident.firstDetectedAtUtc(),
                certainty,
                rcaSummary + (reasonVi != null && !reasonVi.isBlank() ? " | Lý do chuyển cấp: " + reasonVi : ""),
                attemptedPlaybooks,
                attemptResults,
                rollbackStatus,
                impact,
                manualActions,
                urgency,
                Instant.now().toString()
        );
    }

    private static List<String> buildManualRecommendations(IncidentRecord inc, String reason, String rbStatus) {
        List<String> recs = new ArrayList<>();
        if ("ROLLBACK_FAILED".equals(rbStatus)) {
            recs.add("KHẨN CẤP: Kiểm tra tính toàn vẹn dữ liệu ngay do rollback tự động thất bại.");
        }
        switch (inc.incidentType()) {
            case SECURITY_INCIDENT -> {
                recs.add("Kiểm tra Security Audit Log và phiên người dùng liên quan.");
                recs.add("Xác minh quy tắc RBAC/DLP, không tắt Security Agent.");
            }
            case DATA_INTEGRITY_FAILURE -> {
                recs.add("Đối chiếu checksum/backup gần nhất trước khi khôi phục thủ công.");
                recs.add("Không ghi đè hoặc xóa tài liệu gốc trước khi hoàn tất kiểm tra.");
            }
            case OLLAMA_FAILURE -> {
                recs.add("Kiểm tra tiến trình Ollama local (http://localhost:11434) và mô hình edurepo-qwen35:2b.");
                recs.add("Xác minh mức sử dụng VRAM trên RTX 2050 (4 GB) bằng nvidia-smi.");
            }
            case DATABASE_FAILURE -> {
                recs.add("Kiểm tra kết nối MySQL 8, trạng thái HikariCP pool và slow/deadlock query log.");
            }
            case RESOURCE_EXHAUSTED -> {
                recs.add("Kiểm tra tiến trình chiếm RAM/VRAM/Disk và giải phóng không gian lưu trữ an toàn.");
            }
            default -> {
                recs.add("Xem chi tiết chẩn đoán RCA và nhật ký thử phục hồi trong bảng Self-Healing Admin.");
                recs.add("Sử dụng tính năng Dry Run hoặc phê duyệt thủ công sau khi kiểm tra nguyên nhân.");
            }
        }
        return recs;
    }

    private static String buildImpactSummary(IncidentRecord inc) {
        return switch (inc.incidentType()) {
            case OLLAMA_FAILURE -> "Phản hồi AI cục bộ có thể chậm hoặc chuyển sang chế độ suy thoái.";
            case DATABASE_FAILURE -> "Truy vấn dữ liệu, lưu hội thoại và tác vụ lập chỉ mục có thể bị gián đoạn.";
            case SECURITY_INCIDENT -> "Rủi ro vi phạm chính sách bảo mật — hành động liên quan đã bị chặn fail-closed.";
            case RESOURCE_EXHAUSTED -> "Các tác vụ nền nặng đã bị tạm hoãn để bảo vệ chatbot người dùng.";
            default -> "Ảnh hưởng cục bộ tới tài nguyên " + inc.affectedResource() + ".";
        };
    }
}
