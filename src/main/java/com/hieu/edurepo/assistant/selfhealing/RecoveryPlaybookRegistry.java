package com.hieu.edurepo.assistant.selfhealing;

import com.hieu.edurepo.assistant.scheduler.SchedulerModels.TaskResourceClass;
import com.hieu.edurepo.assistant.security.agent.SecurityDecision.RiskLevel;
import com.hieu.edurepo.assistant.selfhealing.SelfHealingModels.*;
import com.hieu.edurepo.enums.RoleName;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Recovery Playbook Registry (§8, §9).
 *
 * <p>Holds all 20 structured, versioned, permission-scoped Recovery Playbooks.
 * Only playbooks in {@code APPROVED} or {@code ACTIVE} state may be auto-executed.
 * Proposed/LLM-suggested playbooks enter as {@code DRAFT} and can NEVER auto-execute
 * until explicitly approved by Admin.</p>
 */
@Service
public class RecoveryPlaybookRegistry {

    public static final String PB_01_OLLAMA_CONNECTION = "PB_01_OLLAMA_CONNECTION";
    public static final String PB_02_MODEL_LOADING = "PB_02_MODEL_LOADING";
    public static final String PB_03_GPU_OOM = "PB_03_GPU_OOM";
    public static final String PB_04_RAM_PRESSURE = "PB_04_RAM_PRESSURE";
    public static final String PB_05_DATABASE_CONNECTION = "PB_05_DATABASE_CONNECTION";
    public static final String PB_06_DATABASE_DEADLOCK = "PB_06_DATABASE_DEADLOCK";
    public static final String PB_07_INDEXING_RECOVERY = "PB_07_INDEXING_RECOVERY";
    public static final String PB_08_MISSING_EMBEDDING = "PB_08_MISSING_EMBEDDING";
    public static final String PB_09_INVALID_EMBEDDING = "PB_09_INVALID_EMBEDDING";
    public static final String PB_10_PDF_EXTRACTION = "PB_10_PDF_EXTRACTION";
    public static final String PB_11_OCR_RECOVERY = "PB_11_OCR_RECOVERY";
    public static final String PB_12_CACHE_INVALIDATION = "PB_12_CACHE_INVALIDATION";
    public static final String PB_13_MEMORY_CONFLICT = "PB_13_MEMORY_CONFLICT";
    public static final String PB_14_CITATION_RECOVERY = "PB_14_CITATION_RECOVERY";
    public static final String PB_15_STUCK_TASK = "PB_15_STUCK_TASK";
    public static final String PB_16_DUPLICATE_TASK = "PB_16_DUPLICATE_TASK";
    public static final String PB_17_TOOL_CALLING = "PB_17_TOOL_CALLING";
    public static final String PB_18_RAG_EMPTY_RESULT = "PB_18_RAG_EMPTY_RESULT";
    public static final String PB_19_DISK_PRESSURE = "PB_19_DISK_PRESSURE";
    public static final String PB_20_NIGHT_AGENT_RECOVERY = "PB_20_NIGHT_AGENT_RECOVERY";

    private static final Set<RoleName> ADMIN_ONLY = Set.of(RoleName.ADMIN);

    private final Map<String, RecoveryPlaybook> playbooks = new ConcurrentHashMap<>();

    public RecoveryPlaybookRegistry() {
        registerBuiltInPlaybooks();
    }

    private void registerBuiltInPlaybooks() {
        // 9.1 Ollama Connection Recovery (Priority #1)
        put(new RecoveryPlaybook(
                PB_01_OLLAMA_CONNECTION, "Ollama Connection Recovery",
                IncidentType.OLLAMA_FAILURE, "OLLAMA_CONNECTION",
                List.of("Ollama health check lỗi hoặc timeout kết nối local"),
                List.of("Không tự cài đặt lại hoặc đổi mô hình khác"),
                List.of("self_healing_safe_recovery"),
                List.of("Kiểm tra kết nối Ollama local", "Tạm dừng hàng đợi phụ thuộc Ollama", "Thử kết nối lại có giới hạn", "Khôi phục hàng đợi khi Ollama sẵn sàng"),
                HealingLevel.LEVEL_1_SAFE_AUTO_RECOVERY, RiskLevel.LOW, ADMIN_ONLY,
                TaskResourceClass.CPU_LIGHT, 20_000L, 3, true, false,
                "Khôi phục trạng thái pause hàng đợi trước khi xử lý.",
                "Ollama isHealthy() == true và mô hình edurepo-qwen35:2b sẵn sàng.",
                "1.0.0", PlaybookStatus.ACTIVE, true));

        // 9.2 Model Loading Recovery
        put(new RecoveryPlaybook(
                PB_02_MODEL_LOADING, "Model Loading Recovery",
                IncidentType.OLLAMA_FAILURE, "MODEL_LOADING",
                List.of("Mô hình edurepo-qwen35:2b chưa nạp hoặc sai trạng thái"),
                List.of("CẤM tải thêm mô hình mới hoặc thay thế edurepo-qwen35:2b"),
                List.of("self_healing_controlled_recovery"),
                List.of("Kiểm tra tên mô hình hiện tại (edurepo-qwen35:2b)", "Kiểm tra danh sách model đã cài & VRAM", "Xác nhận mô hình khả dụng trên Ollama local"),
                HealingLevel.LEVEL_2_CONTROLLED_RECOVERY, RiskLevel.MEDIUM, ADMIN_ONLY,
                TaskResourceClass.CPU_LIGHT, 25_000L, 2, true, false,
                "Giữ nguyên cấu hình mô hình hiện hành, chuyển Admin nếu model bị mất.",
                "listInstalledModels() chứa đúng edurepo-qwen35:2b và Ollama healthy.",
                "1.0.0", PlaybookStatus.ACTIVE, true));

        // 9.3 GPU OOM Recovery (Priority #7)
        put(new RecoveryPlaybook(
                PB_03_GPU_OOM, "GPU Resource & OOM Recovery",
                IncidentType.RESOURCE_EXHAUSTED, "GPU_OOM",
                List.of("VRAM RTX 2050 vượt ngưỡng an toàn hoặc lỗi CUDA/GPU OOM"),
                List.of("Không tự kill tiến trình ngoài phạm vi quản lý của EduRepo"),
                List.of("self_healing_safe_recovery"),
                List.of("Tạm dừng cấp phát tác vụ nền GPU mới", "Tạm dừng backfill embedding", "Kiểm tra khóa GPU trong GpuExecutionManager", "Kiểm chứng lại trạng thái VRAM/GPU"),
                HealingLevel.LEVEL_1_SAFE_AUTO_RECOVERY, RiskLevel.LOW, ADMIN_ONLY,
                TaskResourceClass.CPU_LIGHT, 15_000L, 2, true, false,
                "Khôi phục trạng thái hàng đợi và backfill ban đầu.",
                "Hàng đợi bảo trì GPU đã tạm dừng và không có cấp phát GPU chồng chéo.",
                "1.0.0", PlaybookStatus.ACTIVE, true));

        // 9.4 RAM Pressure Recovery
        put(new RecoveryPlaybook(
                PB_04_RAM_PRESSURE, "RAM Pressure Recovery",
                IncidentType.RESOURCE_EXHAUSTED, "RAM_PRESSURE",
                List.of("JVM Heap hoặc System RAM vượt ngưỡng an toàn"),
                List.of("Không dùng System.gc() cưỡng bức làm phương án sửa Memory Leak"),
                List.of("self_healing_safe_recovery"),
                List.of("Tạm hoãn tác vụ nền nặng", "Tạm dừng backfill embedding", "Giải phóng L1 memory cache tạm thời hợp lệ", "Đo lại mức sử dụng RAM/Heap"),
                HealingLevel.LEVEL_1_SAFE_AUTO_RECOVERY, RiskLevel.LOW, ADMIN_ONLY,
                TaskResourceClass.CPU_LIGHT, 15_000L, 2, true, false,
                "Khôi phục hàng đợi bảo trì khi áp lực RAM giảm.",
                "Hàng đợi nặng đã tạm hoãn, cache tạm đã giải phóng và snapshot RAM đã cập nhật.",
                "1.0.0", PlaybookStatus.ACTIVE, true));

        // 9.5 Database Connection Recovery
        put(new RecoveryPlaybook(
                PB_05_DATABASE_CONNECTION, "Database Connection Recovery",
                IncidentType.DATABASE_FAILURE, "DATABASE_CONNECTION",
                List.of("Mất kết nối MySQL hoặc timeout HikariCP"),
                List.of("Không tự khởi động lại hoặc sửa cấu hình MySQL"),
                List.of("self_healing_safe_recovery"),
                List.of("Tạm dừng tác vụ nền ghi DB", "Kiểm tra kết nối MySQL bằng probe có backoff", "Khôi phục hàng đợi nếu DB hoạt động lại"),
                HealingLevel.LEVEL_1_SAFE_AUTO_RECOVERY, RiskLevel.MEDIUM, ADMIN_ONLY,
                TaskResourceClass.CPU_LIGHT, 20_000L, 3, true, false,
                "Giữ nguyên cấu hình DB và trạng thái hàng đợi an toàn.",
                "DatabaseHealthMonitor.inspect().status() == HEALTHY.",
                "1.0.0", PlaybookStatus.ACTIVE, true));

        // 9.6 Database Deadlock Recovery
        put(new RecoveryPlaybook(
                PB_06_DATABASE_DEADLOCK, "Database Deadlock Recovery",
                IncidentType.DATABASE_FAILURE, "DATABASE_DEADLOCK",
                List.of("Phát hiện MySQL deadlock hoặc lock wait timeout trên tác vụ idempotent"),
                List.of("Không retry giao dịch ghi không idempotent"),
                List.of("self_healing_controlled_recovery"),
                List.of("Xác minh tính idempotent của tác vụ/giao dịch", "Xếp lịch thử lại có giới hạn qua Task Scheduler", "Chuyển Admin nếu deadlock tái diễn"),
                HealingLevel.LEVEL_2_CONTROLLED_RECOVERY, RiskLevel.MEDIUM, ADMIN_ONLY,
                TaskResourceClass.CPU_LIGHT, 20_000L, 2, true, false,
                "Hủy thử lại nếu vượt giới hạn deadlock.",
                "Giao dịch/tác vụ idempotent đã xếp lịch lại hoặc xác nhận không còn khóa treo.",
                "1.0.0", PlaybookStatus.ACTIVE, true));

        // 9.7 Indexing Recovery (Priority #3)
        put(new RecoveryPlaybook(
                PB_07_INDEXING_RECOVERY, "Single-Document Indexing Recovery",
                IncidentType.INDEXING_FAILURE, "INDEXING_RECOVERY",
                List.of("Một tài liệu cụ thể lỗi lập chỉ mục hoặc thiếu chunk"),
                List.of("CẤM lập chỉ mục lại toàn bộ kho cho lỗi của một tài liệu"),
                List.of("self_healing_controlled_recovery"),
                List.of("Kiểm tra trạng thái & chất lượng tài liệu theo documentId", "Gọi reindexSingle(documentId, false) trong phạm vi 1 tài liệu", "Kiểm chứng lại chunk và trạng thái chỉ mục"),
                HealingLevel.LEVEL_2_CONTROLLED_RECOVERY, RiskLevel.MEDIUM, ADMIN_ONLY,
                TaskResourceClass.CPU_HEAVY, 45_000L, 2, true, true,
                "Ghi nhận snapshot trạng thái tài liệu trước khi reindex.",
                "reindexSingle thành công và chất lượng chỉ mục tài liệu hợp lệ.",
                "1.0.0", PlaybookStatus.ACTIVE, true));

        // 9.8 Missing Embedding Recovery (Priority #2)
        put(new RecoveryPlaybook(
                PB_08_MISSING_EMBEDDING, "Missing Embedding Recovery",
                IncidentType.EMBEDDING_FAILURE, "MISSING_EMBEDDING",
                List.of("Phát hiện chunk thiếu vector embedding cục bộ"),
                List.of("Không thay đổi mô hình embedding đang dùng"),
                List.of("self_healing_controlled_recovery"),
                List.of("Kiểm tra trạng thái backfill & integrity", "Chạy backfillAllMissingOrMismatched theo batch nhỏ", "Kiểm chứng độ phủ & tính hợp lệ vector"),
                HealingLevel.LEVEL_2_CONTROLLED_RECOVERY, RiskLevel.MEDIUM, ADMIN_ONLY,
                TaskResourceClass.EMBEDDING_WORKLOAD, 60_000L, 2, true, true,
                "Tạm dừng backfill nếu thất bại, không xóa vector hợp lệ hiện có.",
                "verifyIntegrity() xác nhận giảm/hết missingEmbeddings và không có vector lỗi.",
                "1.0.0", PlaybookStatus.ACTIVE, true));

        // 9.9 Invalid Embedding Recovery
        put(new RecoveryPlaybook(
                PB_09_INVALID_EMBEDDING, "Invalid Embedding Vector Recovery",
                IncidentType.EMBEDDING_FAILURE, "INVALID_EMBEDDING",
                List.of("Vector sai số chiều, lệch phiên bản hoặc chứa NaN/Infinity"),
                List.of("Không thay đổi mô hình embedding"),
                List.of("self_healing_controlled_recovery"),
                List.of("Kiểm toán vector sai số chiều/thế hệ", "Tạo lại vector hợp lệ theo batch nhỏ", "Xác minh mismatchedGenerationEmbeddings == 0"),
                HealingLevel.LEVEL_2_CONTROLLED_RECOVERY, RiskLevel.MEDIUM, ADMIN_ONLY,
                TaskResourceClass.EMBEDDING_WORKLOAD, 60_000L, 2, true, true,
                "Dừng batch và giữ nguyên cấu hình embedding hiện hành.",
                "verifyIntegrity().healthy() == true và mismatchedGenerationEmbeddings == 0.",
                "1.0.0", PlaybookStatus.ACTIVE, true));

        // 9.10 PDF Extraction Recovery
        put(new RecoveryPlaybook(
                PB_10_PDF_EXTRACTION, "PDF Extraction Local OCR Fallback Recovery",
                IncidentType.EXTRACTION_FAILURE, "PDF_EXTRACTION",
                List.of("PDF không có lớp văn bản hoặc trích xuất rỗng (tài liệu scan)"),
                List.of("CẤM ghi đè hoặc xóa file tài liệu gốc"),
                List.of("self_healing_controlled_recovery"),
                List.of("Kiểm tra chất lượng trích xuất hiện tại của documentId", "Chuyển sang OCR local bằng reindexSingle(documentId, true)", "Kiểm tra chất lượng văn bản đầu ra"),
                HealingLevel.LEVEL_2_CONTROLLED_RECOVERY, RiskLevel.MEDIUM, ADMIN_ONLY,
                TaskResourceClass.CPU_HEAVY, 60_000L, 2, true, true,
                "File gốc bất biến; rollback ghi nhận trạng thái trước khi chạy OCR.",
                "Kết quả OCR tạo ra văn bản/chunk hợp lệ mà không thay đổi file gốc.",
                "1.0.0", PlaybookStatus.ACTIVE, true));

        // 9.11 OCR Recovery
        put(new RecoveryPlaybook(
                PB_11_OCR_RECOVERY, "Local OCR Bounded Retry Recovery",
                IncidentType.OCR_FAILURE, "OCR_RECOVERY",
                List.of("OCR gặp lỗi tạm thời hoặc thiếu tài nguyên xử lý"),
                List.of("Chuyển thủ công nếu chất lượng vẫn không đạt"),
                List.of("self_healing_controlled_recovery"),
                List.of("Kiểm tra tài nguyên & cấu hình OCR", "Thử lại OCR cục bộ 1 tài liệu theo cấu hình kiểm thử", "Chuyển Admin nếu vẫn lỗi"),
                HealingLevel.LEVEL_2_CONTROLLED_RECOVERY, RiskLevel.MEDIUM, ADMIN_ONLY,
                TaskResourceClass.CPU_HEAVY, 60_000L, 2, true, true,
                "Giữ nguyên file gốc, đánh dấu cần xử lý thủ công nếu OCR thất bại.",
                "OCR hoàn tất thành công hoặc chuyển trạng thái thủ công an toàn.",
                "1.0.0", PlaybookStatus.ACTIVE, true));

        // 9.12 Cache Invalidation Recovery (Priority #4)
        put(new RecoveryPlaybook(
                PB_12_CACHE_INVALIDATION, "Cache Invalidation Recovery",
                IncidentType.CACHE_FAILURE, "CACHE_INVALIDATION",
                List.of("Bản ghi cache lỗi thời, sai phiên bản hoặc cần vô hiệu hóa"),
                List.of("Không trả dữ liệu cache của user/Admin khác"),
                List.of("self_healing_safe_recovery"),
                List.of("Xác định cacheId hoặc documentId bị lỗi", "Vô hiệu hóa bản ghi cache không hợp lệ", "Dọn các bản ghi hết hạn và xác minh"),
                HealingLevel.LEVEL_1_SAFE_AUTO_RECOVERY, RiskLevel.LOW, ADMIN_ONLY,
                TaskResourceClass.CPU_LIGHT, 15_000L, 2, true, true,
                "Cache là dữ liệu dẫn xuất — có thể tạo lại từ nguồn thật khi truy vấn.",
                "Bản ghi cache lỗi đã bị vô hiệu hóa hoặc làm sạch thành công.",
                "1.0.0", PlaybookStatus.ACTIVE, true));

        // 9.13 Memory Conflict Recovery
        put(new RecoveryPlaybook(
                PB_13_MEMORY_CONFLICT, "Agent Memory Conflict Recovery",
                IncidentType.MEMORY_FAILURE, "MEMORY_CONFLICT",
                List.of("Phát hiện bản ghi bộ nhớ mâu thuẫn hoặc lỗi thời"),
                List.of("Không xóa lịch sử hội thoại gốc trái phép"),
                List.of("self_healing_controlled_recovery"),
                List.of("Chạy đối soát và hợp nhất bộ nhớ qua MemoryAgentService", "Đánh dấu STALE/QUARANTINED với bản ghi xung đột", "Xác minh không còn xung đột đang hoạt động"),
                HealingLevel.LEVEL_2_CONTROLLED_RECOVERY, RiskLevel.LOW, ADMIN_ONLY,
                TaskResourceClass.CPU_LIGHT, 20_000L, 2, true, true,
                "Chỉ chuyển vòng đời STALE/QUARANTINED, không xóa vật lý lịch sử gốc.",
                "MemoryAgentService consolidation hoàn tất và không có lỗi mới.",
                "1.0.0", PlaybookStatus.ACTIVE, true));

        // 9.14 Citation Recovery
        put(new RecoveryPlaybook(
                PB_14_CITATION_RECOVERY, "Citation Verification & Sanitization Recovery",
                IncidentType.RAG_FAILURE, "CITATION_RECOVERY",
                List.of("Phát hiện trích dẫn sai Document ID, sai trang hoặc URL bịa đặt"),
                List.of("Không tự tạo nguồn thay thế; không lặp vô hạn với Reflection Agent"),
                List.of("self_healing_safe_recovery"),
                List.of("Gọi ReflectionAgentService kiểm chứng trong giới hạn GlobalExecutionContext", "Loại bỏ trích dẫn không kiểm chứng được", "Xác minh đầu ra sạch trích dẫn ảo"),
                HealingLevel.LEVEL_1_SAFE_AUTO_RECOVERY, RiskLevel.LOW, ADMIN_ONLY,
                TaskResourceClass.CPU_LIGHT, 20_000L, 2, true, false,
                "Trả về câu trả lời đã được lọc an toàn.",
                "Reflection xác nhận không còn trích dẫn ảo.",
                "1.0.0", PlaybookStatus.ACTIVE, true));

        // 9.15 Stuck Task Recovery (Priority #5)
        put(new RecoveryPlaybook(
                PB_15_STUCK_TASK, "Stuck Task Timeout & Safe Recovery",
                IncidentType.SCHEDULER_FAILURE, "STUCK_TASK",
                List.of("Nhiệm vụ vượt timeout hoặc mất heartbeat trong Task Scheduler"),
                List.of("Chỉ retry nếu tác vụ an toàn/idempotent"),
                List.of("self_healing_controlled_recovery"),
                List.of("Kiểm tra trạng thái tác vụ trong IntelligentTaskSchedulerService", "Hủy tác vụ treo an toàn nếu còn mở", "Chỉ retry tác vụ an toàn trong giới hạn Retry Count"),
                HealingLevel.LEVEL_2_CONTROLLED_RECOVERY, RiskLevel.MEDIUM, ADMIN_ONLY,
                TaskResourceClass.CPU_LIGHT, 20_000L, 2, true, true,
                "Giữ nguyên trạng thái hủy/DLQ nếu retry không an toàn.",
                "Tác vụ treo đã được hủy sạch hoặc xếp lại hợp lệ.",
                "1.0.0", PlaybookStatus.ACTIVE, true));

        // 9.16 Duplicate Task Recovery (Priority #6)
        put(new RecoveryPlaybook(
                PB_16_DUPLICATE_TASK, "Duplicate Idempotency Task Recovery",
                IncidentType.SCHEDULER_FAILURE, "DUPLICATE_TASK",
                List.of("Phát hiện nhiệm vụ trùng Idempotency Key"),
                List.of("Không hủy nhầm nhiệm vụ hợp lệ đang ghi dữ liệu"),
                List.of("self_healing_safe_recovery"),
                List.of("Tra cứu tác vụ gốc theo Idempotency Key", "Ngăn tạo/chạy bản sao trùng lặp", "Bảo toàn tác vụ chính đang thực thi hợp lệ"),
                HealingLevel.LEVEL_1_SAFE_AUTO_RECOVERY, RiskLevel.LOW, ADMIN_ONLY,
                TaskResourceClass.CPU_LIGHT, 15_000L, 2, true, false,
                "Không thay đổi kết quả của tác vụ gốc.",
                "Chỉ còn một tác vụ hợp lệ cho mỗi Idempotency Key.",
                "1.0.0", PlaybookStatus.ACTIVE, true));

        // 9.17 Tool Calling Recovery
        put(new RecoveryPlaybook(
                PB_17_TOOL_CALLING, "Tool Calling Schema & Allowlist Recovery",
                IncidentType.TOOL_FAILURE, "TOOL_CALLING",
                List.of("JSON gọi công cụ sai schema hoặc tham số không hợp lệ"),
                List.of("CẤM thực thi công cụ không có trong danh sách được phép"),
                List.of("self_healing_safe_recovery"),
                List.of("Kiểm tra tên công cụ trong AgentSecurityPolicy", "Chuẩn hóa/loại bỏ tham số sai kiểu trong ngân sách chung", "Chặn và báo lỗi nếu công cụ không tồn tại"),
                HealingLevel.LEVEL_1_SAFE_AUTO_RECOVERY, RiskLevel.LOW, ADMIN_ONLY,
                TaskResourceClass.CPU_LIGHT, 10_000L, 2, true, false,
                "Không có thay đổi trạng thái hệ thống.",
                "Công cụ hợp lệ được kiểm chứng schema hoặc công cụ lạ bị từ chối an toàn.",
                "1.0.0", PlaybookStatus.ACTIVE, true));

        // 9.18 RAG Empty Result Recovery (Priority #8)
        put(new RecoveryPlaybook(
                PB_18_RAG_EMPTY_RESULT, "RAG Empty Result & Retrieval Gap Recovery",
                IncidentType.RAG_FAILURE, "RAG_EMPTY_RESULT",
                List.of("RAG trả kết quả rỗng hoặc suy giảm độ bao phủ truy xuất"),
                List.of("Không cố sửa lỗi kỹ thuật khi kho thực sự thiếu tài liệu (CONTENT_GAP)"),
                List.of("self_healing_safe_recovery"),
                List.of("Kiểm tra sức khỏe RAG & phân biệt RETRIEVAL_GAP vs CONTENT_GAP", "Định tuyến RETRIEVAL_GAP sang kiểm tra chỉ mục/embedding", "Dừng an toàn nếu là CONTENT_GAP và ghi nhận Knowledge Gap"),
                HealingLevel.LEVEL_1_SAFE_AUTO_RECOVERY, RiskLevel.LOW, ADMIN_ONLY,
                TaskResourceClass.CPU_LIGHT, 20_000L, 2, true, false,
                "Không sửa đổi dữ liệu tài liệu hay tự động đóng Knowledge Gap.",
                "Đã phân biệt rõ nguyên nhân và kiểm chứng trạng thái truy xuất.",
                "1.0.0", PlaybookStatus.ACTIVE, true));

        // 9.19 Disk Pressure Recovery
        put(new RecoveryPlaybook(
                PB_19_DISK_PRESSURE, "Disk Pressure Safe Relief Recovery",
                IncidentType.RESOURCE_EXHAUSTED, "DISK_PRESSURE",
                List.of("Dung lượng ổ đĩa trống xuống dưới ngưỡng cảnh báo"),
                List.of("CẤM xóa tài liệu gốc, adapter, mô hình hoặc backup quan trọng"),
                List.of("self_healing_controlled_recovery"),
                List.of("Tạm dừng export/backup tạo file lớn", "Chỉ dọn tệp .tmp hết hạn trong thư mục staging tạm cho phép", "Đo lại dung lượng trống và báo Admin nếu vẫn thiếu"),
                HealingLevel.LEVEL_2_CONTROLLED_RECOVERY, RiskLevel.MEDIUM, ADMIN_ONLY,
                TaskResourceClass.CPU_LIGHT, 20_000L, 1, true, true,
                "Khôi phục cờ tạm dừng hàng đợi; dữ liệu gốc & backup không bao giờ bị xóa.",
                "Tác vụ ghi lớn đã tạm dừng và dung lượng ổ đĩa được kiểm chứng lại.",
                "1.0.0", PlaybookStatus.ACTIVE, true));

        // 9.20 Night Agent Recovery
        put(new RecoveryPlaybook(
                PB_20_NIGHT_AGENT_RECOVERY, "Night Agent Partial Failure Recovery",
                IncidentType.SCHEDULER_FAILURE, "NIGHT_AGENT_RECOVERY",
                List.of("Chu kỳ Night Agent 02:00 hoàn thành một phần hoặc gián đoạn ở một bước"),
                List.of("Không chạy lại toàn bộ quy trình Night Agent nếu không cần thiết"),
                List.of("self_healing_controlled_recovery"),
                List.of("Đối soát các bước đã hoàn thành của Night Agent", "Chỉ tiếp tục các bước độc lập còn hợp lệ", "Ghi nhận PARTIAL_SUCCESS nếu chỉ phục hồi được một phần"),
                HealingLevel.LEVEL_2_CONTROLLED_RECOVERY, RiskLevel.MEDIUM, ADMIN_ONLY,
                TaskResourceClass.CPU_LIGHT, 30_000L, 2, true, false,
                "Bảo toàn các bước đã hoàn thành trước đó.",
                "Các bước độc lập hợp lệ đã hoàn tất hoặc báo cáo PARTIAL_SUCCESS chính xác.",
                "1.0.0", PlaybookStatus.ACTIVE, true));
    }

    private void put(RecoveryPlaybook pb) {
        playbooks.put(pb.playbookId(), pb);
    }

    public Optional<RecoveryPlaybook> get(String playbookId) {
        return playbookId == null ? Optional.empty() : Optional.ofNullable(playbooks.get(playbookId));
    }

    public List<RecoveryPlaybook> listAll() {
        return playbooks.values().stream()
                .sorted(Comparator.comparing(RecoveryPlaybook::playbookId))
                .toList();
    }

    public List<RecoveryPlaybook> findByIncidentType(IncidentType type) {
        return playbooks.values().stream()
                .filter(p -> p.incidentType() == type)
                .sorted(Comparator.comparing(RecoveryPlaybook::playbookId))
                .toList();
    }

    /**
     * Registers a proposed playbook (e.g. suggested from Memory/LLM).
     * Strictly forced to {@code DRAFT} status — NEVER auto-activated (§8, §19)!
     */
    public RecoveryPlaybook registerProposedDraft(RecoveryPlaybook proposal) {
        if (proposal == null || proposal.playbookId() == null || proposal.playbookId().isBlank()) {
            throw new IllegalArgumentException("Playbook đề xuất thiếu playbookId.");
        }
        RecoveryPlaybook forcedDraft = new RecoveryPlaybook(
                proposal.playbookId(), proposal.name(), proposal.incidentType(), proposal.subCategory(),
                proposal.applicableConditions(), proposal.exclusionConditions(), proposal.allowedTools(),
                proposal.stepsVi(), proposal.requiredLevel(), proposal.riskLevel(), proposal.requiredRoles(),
                proposal.resourceClass(), proposal.timeoutMs(), proposal.maxAttempts(),
                proposal.rollbackSupported(), proposal.modifiesData(), proposal.rollbackPlanVi(),
                proposal.verificationCriteriaVi(), proposal.version(),
                PlaybookStatus.DRAFT, // NEVER auto-activated!
                false
        );
        playbooks.put(forcedDraft.playbookId(), forcedDraft);
        return forcedDraft;
    }

    /** Admin-controlled playbook status change (e.g. DISABLED / ACTIVE). */
    public Optional<RecoveryPlaybook> updateStatus(String playbookId, PlaybookStatus newStatus) {
        RecoveryPlaybook existing = playbooks.get(playbookId);
        if (existing == null || newStatus == null) return Optional.empty();
        RecoveryPlaybook updated = new RecoveryPlaybook(
                existing.playbookId(), existing.name(), existing.incidentType(), existing.subCategory(),
                existing.applicableConditions(), existing.exclusionConditions(), existing.allowedTools(),
                existing.stepsVi(), existing.requiredLevel(), existing.riskLevel(), existing.requiredRoles(),
                existing.resourceClass(), existing.timeoutMs(), existing.maxAttempts(),
                existing.rollbackSupported(), existing.modifiesData(), existing.rollbackPlanVi(),
                existing.verificationCriteriaVi(), existing.version(),
                newStatus, existing.executableHandlerImplemented());
        playbooks.put(playbookId, updated);
        return Optional.of(updated);
    }
}
