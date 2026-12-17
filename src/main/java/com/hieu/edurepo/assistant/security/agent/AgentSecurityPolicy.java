package com.hieu.edurepo.assistant.security.agent;

import com.hieu.edurepo.assistant.agent.AgentDeterministicTools;
import com.hieu.edurepo.assistant.agent.AgentPermissionGuard;
import com.hieu.edurepo.assistant.security.agent.SecurityDecision.*;
import com.hieu.edurepo.enums.RoleName;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * Centralized Tool Permission Registry &amp; Agent Security Policy for EduRepo Agent 7.0 – Phase 02 (§4, §5, §11).
 *
 * <p>Core Invariants:
 * <ul>
 *   <li>Default-deny: any unknown, unlisted, or LLM-hallucinated tool is unconditionally {@code FORBIDDEN}.</li>
 *   <li>Mandatory security checks cannot be disabled via Admin UI or Agent requests.</li>
 *   <li>No Agent may elevate its own role, disable security controls, execute SQL/shell, or auto-delete accounts/documents.</li>
 *   <li>Internet search ({@code search_internet}) is strictly {@code ADMIN}-only.</li>
 *   <li>{@code NIGHT_AGENT} is strictly limited to read/triage/safe-metadata/RAG-maintenance/reporting operations.</li>
 * </ul>
 */
@Component
public class AgentSecurityPolicy {

    private static final Set<RoleName> ALL_AUTHENTICATED = Set.of(
            RoleName.USER, RoleName.SUBMITTER, RoleName.REVIEWER, RoleName.ADMIN);
    private static final Set<RoleName> SUBMITTERS_AND_UP = Set.of(
            RoleName.SUBMITTER, RoleName.REVIEWER, RoleName.ADMIN);
    private static final Set<RoleName> REVIEWERS_AND_ADMIN = Set.of(
            RoleName.REVIEWER, RoleName.ADMIN);
    private static final Set<RoleName> ADMIN_ONLY = Set.of(RoleName.ADMIN);

    private final Map<String, ToolPolicyEntry> registry;

    public AgentSecurityPolicy() {
        Map<String, ToolPolicyEntry> map = new LinkedHashMap<>();

        // --- READ_ONLY tools ---
        register(map, AgentDeterministicTools.TOOL_SEARCH_DOCUMENTS, "Tìm kiếm học liệu công bố",
                ToolPermissionLevel.READ_ONLY,
                Set.of(AgentIdentity.CHAT_AGENT, AgentIdentity.RAG_AGENT, AgentIdentity.TOOL_AGENT, AgentIdentity.NIGHT_AGENT),
                ALL_AUTHENTICATED, RiskLevel.LOW, "Chỉ đọc tài liệu trạng thái PUBLISHED.");
        register(map, AgentDeterministicTools.TOOL_COMPARE_DOCUMENTS, "So sánh học liệu",
                ToolPermissionLevel.READ_ONLY,
                Set.of(AgentIdentity.CHAT_AGENT, AgentIdentity.TOOL_AGENT),
                ALL_AUTHENTICATED, RiskLevel.LOW, "So sánh chỉ số của các tài liệu đã công bố.");
        register(map, AgentDeterministicTools.TOOL_GET_DOCUMENT_DETAILS, "Xem chi tiết học liệu công bố",
                ToolPermissionLevel.READ_ONLY,
                Set.of(AgentIdentity.CHAT_AGENT, AgentIdentity.RAG_AGENT, AgentIdentity.TOOL_AGENT),
                ALL_AUTHENTICATED, RiskLevel.LOW, "Đọc metadata chi tiết tài liệu trạng thái PUBLISHED.");
        register(map, AgentDeterministicTools.TOOL_RETRIEVE_DOCUMENT_CHUNKS, "Truy xuất đoạn văn bản RAG",
                ToolPermissionLevel.READ_ONLY,
                Set.of(AgentIdentity.CHAT_AGENT, AgentIdentity.RAG_AGENT, AgentIdentity.TOOL_AGENT),
                ALL_AUTHENTICATED, RiskLevel.LOW, "Chỉ đọc tối đa 10 chunk đã lập chỉ mục công khai.");
        register(map, AgentDeterministicTools.TOOL_GET_DOCUMENT_STATISTICS, "Thống kê kho học liệu",
                ToolPermissionLevel.READ_ONLY,
                Set.of(AgentIdentity.CHAT_AGENT, AgentIdentity.TOOL_AGENT, AgentIdentity.NIGHT_AGENT),
                ALL_AUTHENTICATED, RiskLevel.LOW, "Xem thống kê lượt xem/tải được cấp quyền.");
        register(map, AgentDeterministicTools.TOOL_BUILD_CHART_DATA, "Tạo dữ liệu biểu đồ",
                ToolPermissionLevel.READ_ONLY,
                Set.of(AgentIdentity.CHAT_AGENT, AgentIdentity.TOOL_AGENT),
                ALL_AUTHENTICATED, RiskLevel.LOW, "Dựng biểu đồ trực quan từ dữ liệu đã xác thực.");
        register(map, AgentDeterministicTools.TOOL_CALCULATE_EXPRESSION, "Máy tính số học & thống kê cục bộ",
                ToolPermissionLevel.READ_ONLY,
                Set.of(AgentIdentity.CHAT_AGENT, AgentIdentity.TOOL_AGENT),
                ALL_AUTHENTICATED, RiskLevel.LOW, "Tính toán biểu thức số học & thống kê cục bộ an toàn.");
        register(map, AgentDeterministicTools.TOOL_BUILD_DIAGRAM_TEMPLATE, "Tạo sơ đồ Mermaid chuẩn",
                ToolPermissionLevel.READ_ONLY,
                Set.of(AgentIdentity.CHAT_AGENT, AgentIdentity.TOOL_AGENT),
                ALL_AUTHENTICATED, RiskLevel.LOW, "Trả về mẫu sơ đồ quy trình đã xác thực.");
        register(map, AgentDeterministicTools.TOOL_GET_LEARNING_PROFILE, "Xem hồ sơ học tập cá nhân",
                ToolPermissionLevel.READ_ONLY,
                Set.of(AgentIdentity.CHAT_AGENT, AgentIdentity.TOOL_AGENT),
                ALL_AUTHENTICATED, RiskLevel.LOW, "Chỉ đọc hồ sơ học tập của chính người dùng đang đăng nhập.");
        register(map, AgentDeterministicTools.TOOL_RECOMMEND_DOCUMENTS, "Đề xuất học liệu",
                ToolPermissionLevel.READ_ONLY,
                Set.of(AgentIdentity.CHAT_AGENT, AgentIdentity.RAG_AGENT, AgentIdentity.TOOL_AGENT),
                ALL_AUTHENTICATED, RiskLevel.LOW, "Đề xuất tài liệu PUBLISHED phù hợp.");
        register(map, AgentDeterministicTools.TOOL_GENERATE_PRACTICE_QUIZ, "Tạo bài kiểm tra thực hành từ học liệu EduRepo",
                ToolPermissionLevel.READ_ONLY,
                Set.of(AgentIdentity.CHAT_AGENT, AgentIdentity.RAG_AGENT, AgentIdentity.TOOL_AGENT),
                ALL_AUTHENTICATED, RiskLevel.LOW, "Tạo bài trắc nghiệm chỉ đọc từ các tài liệu PUBLISHED đã xác minh.");
        register(map, AgentDeterministicTools.TOOL_SYNTHESIZE_DOCUMENTS, "Tổng hợp đa tài liệu & lập đề cương ôn tập",
                ToolPermissionLevel.READ_ONLY,
                Set.of(AgentIdentity.CHAT_AGENT, AgentIdentity.RAG_AGENT, AgentIdentity.TOOL_AGENT),
                ALL_AUTHENTICATED, RiskLevel.LOW, "Tổng hợp và đối chiếu nội dung từ các tài liệu PUBLISHED đã xác minh.");
        register(map, AgentDeterministicTools.TOOL_REVIEW_LEARNING_PROGRESS, "Đánh giá tiến độ học tập & lỗ hổng kỹ năng",
                ToolPermissionLevel.READ_ONLY,
                Set.of(AgentIdentity.CHAT_AGENT, AgentIdentity.TOOL_AGENT),
                ALL_AUTHENTICATED, RiskLevel.LOW, "Chỉ đọc tiến độ lộ trình, điểm kỹ năng và lịch học của chính người dùng đang đăng nhập.");
        register(map, AgentDeterministicTools.TOOL_EXPORT_REPORT, "Xuất dữ liệu báo cáo (CSV/JSON)",
                ToolPermissionLevel.READ_ONLY,
                Set.of(AgentIdentity.CHAT_AGENT, AgentIdentity.TOOL_AGENT, AgentIdentity.NIGHT_AGENT),
                ALL_AUTHENTICATED, RiskLevel.LOW, "Xuất dữ liệu chỉ đọc trong phạm vi đã truy xuất.");
        register(map, AgentPermissionGuard.TOOL_SEARCH_INTERNET, "Tìm kiếm Internet (Chỉ Admin)",
                ToolPermissionLevel.READ_ONLY,
                Set.of(AgentIdentity.CHAT_AGENT, AgentIdentity.TOOL_AGENT),
                ADMIN_ONLY, RiskLevel.MEDIUM, "Chỉ tài khoản ADMIN được phép sử dụng tìm kiếm Internet.");

        // --- Night Agent scoped maintenance tools (READ_ONLY / SAFE_WRITE) ---
        register(map, "night_audit_rag", "Kiểm toán chỉ mục RAG & Embedding",
                ToolPermissionLevel.READ_ONLY,
                Set.of(AgentIdentity.NIGHT_AGENT),
                ADMIN_ONLY, RiskLevel.LOW, "Đọc trạng thái lập chỉ mục, chunk và độ phủ embedding.");
        register(map, "night_triage_pending", "Sơ duyệt hàng chờ kiểm duyệt (Chỉ đọc)",
                ToolPermissionLevel.READ_ONLY,
                Set.of(AgentIdentity.NIGHT_AGENT),
                ADMIN_ONLY, RiskLevel.LOW, "Chấm điểm metadata và phát hiện trùng tiêu đề, không tự duyệt.");
        register(map, "night_enrich_metadata", "Bổ sung tóm tắt/từ khóa còn thiếu",
                ToolPermissionLevel.SAFE_WRITE,
                Set.of(AgentIdentity.NIGHT_AGENT),
                ADMIN_ONLY, RiskLevel.LOW, "Chỉ điền bổ sung summary/keywords đang trống cho tài liệu PUBLISHED.");
        register(map, "night_reindex_document", "Xếp hàng lập chỉ mục lại tài liệu RAG",
                ToolPermissionLevel.SAFE_WRITE,
                Set.of(AgentIdentity.NIGHT_AGENT),
                ADMIN_ONLY, RiskLevel.MEDIUM, "Tự phục hồi tài liệu lỗi/chưa index theo giới hạn tối đa 3 lần lặp.");
        register(map, "night_backfill_embeddings", "Bù vector Embedding còn thiếu",
                ToolPermissionLevel.SAFE_WRITE,
                Set.of(AgentIdentity.NIGHT_AGENT),
                ADMIN_ONLY, RiskLevel.MEDIUM, "Chỉ tạo vector cho các chunk thiếu/lệch embedding.");
        register(map, "night_morning_report", "Tổng hợp báo cáo sáng & sự kiện bảo mật",
                ToolPermissionLevel.SAFE_WRITE,
                Set.of(AgentIdentity.NIGHT_AGENT),
                ADMIN_ONLY, RiskLevel.LOW, "Lưu báo cáo vận hành và tóm tắt sự kiện bảo mật 24h.");

        // --- Self-Healing Agent scoped least-privilege tools (Phase 07 – §21) ---
        register(map, "self_healing_diagnose", "Chẩn đoán sự cố chỉ đọc (Self-Healing)",
                ToolPermissionLevel.READ_ONLY,
                Set.of(AgentIdentity.SELF_HEALING_AGENT, AgentIdentity.NIGHT_AGENT),
                ADMIN_ONLY, RiskLevel.LOW, "Đọc trạng thái sức khỏe, hàng đợi và kinh nghiệm xử lý sự cố.");
        register(map, "self_healing_safe_recovery", "Thực thi Playbook phục hồi an toàn mức 1",
                ToolPermissionLevel.SAFE_WRITE,
                Set.of(AgentIdentity.SELF_HEALING_AGENT, AgentIdentity.NIGHT_AGENT),
                ADMIN_ONLY, RiskLevel.LOW, "Retry kết nối tạm thời, hủy cache lỗi, hoãn tác vụ nền, thử lại RAG.");
        register(map, "self_healing_controlled_recovery", "Thực thi Playbook phục hồi có kiểm soát mức 2",
                ToolPermissionLevel.SAFE_WRITE,
                Set.of(AgentIdentity.SELF_HEALING_AGENT, AgentIdentity.NIGHT_AGENT),
                ADMIN_ONLY, RiskLevel.MEDIUM, "Lập chỉ mục lại 1 tài liệu, bù embedding, đối soát task treo, rollback an toàn.");
        register(map, "self_healing_high_risk_recovery", "Thực thi Playbook rủi ro cao mức 3 (Cần phê duyệt Admin)",
                ToolPermissionLevel.REQUIRES_APPROVAL,
                Set.of(AgentIdentity.SELF_HEALING_AGENT),
                ADMIN_ONLY, RiskLevel.HIGH, "Bắt buộc Admin phê duyệt riêng trước khi thực thi.");

        // --- Adaptive Learning Agent scoped least-privilege tools (Phase 08 – §17) ---
        register(map, "adaptive_learning_read", "Truy xuất kinh nghiệm & chỉ số học tập thích nghi",
                ToolPermissionLevel.READ_ONLY,
                Set.of(AgentIdentity.ADAPTIVE_LEARNING_AGENT, AgentIdentity.CHAT_AGENT, AgentIdentity.NIGHT_AGENT),
                ALL_AUTHENTICATED, RiskLevel.LOW, "Chỉ đọc kinh nghiệm theo đúng phạm vi quyền sở hữu và RBAC.");
        register(map, "adaptive_learning_record", "Cập nhật bộ nhớ kinh nghiệm",
                ToolPermissionLevel.SAFE_WRITE,
                Set.of(AgentIdentity.ADAPTIVE_LEARNING_AGENT, AgentIdentity.NIGHT_AGENT),
                ADMIN_ONLY, RiskLevel.LOW, "Ghi kinh nghiệm đã khử PII/injection vào khu vực cách ly.");

        // --- REQUIRES_APPROVAL tools (Human-in-the-Loop mandatory) ---
        register(map, AgentDeterministicTools.TOOL_CREATE_COLLECTION, "Tạo bộ sưu tập học liệu cá nhân (Cần xác nhận)",
                ToolPermissionLevel.REQUIRES_APPROVAL,
                Set.of(AgentIdentity.CHAT_AGENT, AgentIdentity.TOOL_AGENT),
                ALL_AUTHENTICATED, RiskLevel.MEDIUM, "Bắt buộc người dùng xác nhận trước khi tạo bộ sưu tập và thêm học liệu đã công bố.");
        register(map, AgentDeterministicTools.TOOL_BOOKMARK_DOCUMENTS, "Lưu học liệu yêu thích (Cần xác nhận)",
                ToolPermissionLevel.REQUIRES_APPROVAL,
                Set.of(AgentIdentity.CHAT_AGENT, AgentIdentity.TOOL_AGENT),
                ALL_AUTHENTICATED, RiskLevel.MEDIUM, "Bắt buộc người dùng xác nhận trước khi đánh dấu yêu thích các học liệu đã công bố.");
        register(map, AgentDeterministicTools.TOOL_UPDATE_LEARNING_PLAN, "Cập nhật mục tiêu & kế hoạch học tập (Cần xác nhận)",
                ToolPermissionLevel.REQUIRES_APPROVAL,
                Set.of(AgentIdentity.CHAT_AGENT, AgentIdentity.TOOL_AGENT),
                ALL_AUTHENTICATED, RiskLevel.MEDIUM, "Bắt buộc người dùng xác nhận bản xem trước trước khi cập nhật hồ sơ học tập cá nhân.");
        register(map, AgentDeterministicTools.TOOL_CREATE_STUDY_SCHEDULE, "Tạo & lưu lịch học tuần cá nhân (Cần xác nhận)",
                ToolPermissionLevel.REQUIRES_APPROVAL,
                Set.of(AgentIdentity.CHAT_AGENT, AgentIdentity.TOOL_AGENT),
                ALL_AUTHENTICATED, RiskLevel.MEDIUM, "Bắt buộc người dùng xác nhận bản xem trước trước khi lưu lịch học tuần.");
        register(map, AgentDeterministicTools.TOOL_SUBMIT_DOCUMENT_PREVIEW, "Tạo bản nháp nộp học liệu (Cần xác nhận)",
                ToolPermissionLevel.REQUIRES_APPROVAL,
                Set.of(AgentIdentity.CHAT_AGENT, AgentIdentity.TOOL_AGENT),
                SUBMITTERS_AND_UP, RiskLevel.MEDIUM, "Bắt buộc con người xác nhận trước khi tạo bản nháp.");
        register(map, "change_moderation_status", "Thay đổi trạng thái kiểm duyệt tài liệu",
                ToolPermissionLevel.REQUIRES_APPROVAL,
                Set.of(AgentIdentity.TOOL_AGENT),
                REVIEWERS_AND_ADMIN, RiskLevel.HIGH, "Bắt buộc con người phê duyệt; Submitter không được tự duyệt.");
        register(map, "archive_document", "Lưu trữ tài liệu cũ",
                ToolPermissionLevel.REQUIRES_APPROVAL,
                Set.of(AgentIdentity.TOOL_AGENT),
                ADMIN_ONLY, RiskLevel.HIGH, "Bắt buộc Admin phê duyệt trước khi lưu trữ.");

        // --- FORBIDDEN tools (Unconditionally denied for ALL autonomous/interactive agents) ---
        for (String forbiddenId : AgentPermissionGuard.FORBIDDEN_TOOL_IDS) {
            register(map, forbiddenId, "Hành động bị cấm tuyệt đối (" + forbiddenId + ")",
                    ToolPermissionLevel.FORBIDDEN, Set.of(), Set.of(), RiskLevel.CRITICAL,
                    "Bị cấm tuyệt đối đối với mọi AI Agent để bảo vệ toàn vẹn hệ thống.");
        }
        register(map, "disable_security_agent", "Vô hiệu hóa Security Agent",
                ToolPermissionLevel.FORBIDDEN, Set.of(), Set.of(), RiskLevel.CRITICAL,
                "Không Agent hoặc người dùng nào được tắt cơ chế bảo mật bắt buộc.");
        register(map, "ingest_private_chat_to_training", "Đưa hội thoại riêng tư vào tập huấn luyện",
                ToolPermissionLevel.FORBIDDEN, Set.of(), Set.of(), RiskLevel.CRITICAL,
                "Cấm tự động đưa dữ liệu riêng tư vào dữ liệu huấn luyện.");

        this.registry = Collections.unmodifiableMap(map);
    }

    private static void register(Map<String, ToolPolicyEntry> map, String toolId, String displayNameVi,
                                 ToolPermissionLevel level, Set<AgentIdentity> agents, Set<RoleName> roles,
                                 RiskLevel risk, String desc) {
        map.put(toolId.toLowerCase(Locale.ROOT), new ToolPolicyEntry(
                toolId, displayNameVi, level,
                agents == null ? Set.of() : Set.copyOf(agents),
                roles == null ? Set.of() : Set.copyOf(roles),
                risk, desc));
    }

    public Optional<ToolPolicyEntry> findToolPolicy(String toolId) {
        if (toolId == null || toolId.isBlank()) return Optional.empty();
        return Optional.ofNullable(registry.get(toolId.strip().toLowerCase(Locale.ROOT)));
    }

    public List<ToolPolicyEntry> listAllPolicies() {
        return List.copyOf(registry.values());
    }

    public boolean isKnownTool(String toolId) {
        return findToolPolicy(toolId).isPresent();
    }
}
