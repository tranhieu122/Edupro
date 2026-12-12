package com.hieu.edurepo.assistant.memory.agent;

import com.hieu.edurepo.assistant.memory.agent.MemoryAgentModels.ProcedureRecord;
import com.hieu.edurepo.assistant.security.agent.AgentSecurityPolicy;
import com.hieu.edurepo.assistant.security.agent.SecurityDecision.ToolPermissionLevel;
import com.hieu.edurepo.assistant.service.QueryNormalizationService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Procedural Memory Service (§4.6).
 *
 * <p>Stores verified operational playbooks with trigger conditions, ordered steps, allowed tools,
 * stop conditions, expected outcomes, versioning, and approval status. Strictly blocks LLMs
 * from registering or activating procedures that contain forbidden or dangerous tools.</p>
 */
@Service
public class ProceduralMemoryService {

    private final AgentSecurityPolicy securityPolicy;
    private final ConcurrentHashMap<String, ProcedureRecord> procedures = new ConcurrentHashMap<>();

    @Autowired
    public ProceduralMemoryService(@Autowired(required = false) AgentSecurityPolicy securityPolicy) {
        this.securityPolicy = securityPolicy != null ? securityPolicy : new AgentSecurityPolicy();
        seedVerifiedProcedures();
    }

    private void seedVerifiedProcedures() {
        String now = Instant.now().toString();
        putSeed("proc_missing_embedding", "Kiểm tra & bù tài liệu thiếu Embedding",
                "missingEmbeddings > 0 hoặc chunk chưa có vector nomic-embed-text",
                List.of("Gọi embedding.verifyIntegrity() đo độ phủ vector",
                        "Kiểm tra JVM Heap < 85% và backfill không bị pause",
                        "Chạy backfillAllMissingOrMismatched theo batch nhỏ",
                        "Kiểm chứng lại độ phủ vector sau khi chạy"),
                List.of("night_audit_rag", "night_backfill_embeddings"),
                "Độ phủ đạt 100% hoặc hết ngân sách maxItemsPerRun",
                "Các chunk READY đều có vector 768-d đồng bộ", now);

        putSeed("proc_scanned_pdf_ocr", "Xử lý PDF scan không có lớp văn bản",
                "errorCode in (EMPTY_TEXT, SCANNED_PDF, OCR_NEEDED) hoặc REINDEX_RETRY thất bại lần 1",
                List.of("Xác minh tệp vật lý tồn tại (không phải FILE_NOT_FOUND)",
                        "Kiểm tra bộ đếm thử lại < 3 chu kỳ",
                        "Xếp hàng reindexSingle(docId, forceOcr=true)",
                        "Đánh giá lại chunkCount > 0 ở chu kỳ kế tiếp"),
                List.of("night_audit_rag", "night_reindex_document"),
                "Tài liệu chuyển READY hoặc đạt giới hạn 3 lần thử → báo Admin",
                "PDF scan được trích xuất chữ bằng OCR cục bộ và lập chỉ mục", now);

        putSeed("proc_citation_verification", "Kiểm tra & sửa lỗi trích dẫn nguồn",
                "Câu trả lời RAG/PDF chứa [S#] ngoài phạm vi hoặc sai số trang PDF",
                List.of("Đối chiếu chỉ số trích dẫn [1..N] với danh sách chunk truy xuất",
                        "Xác minh số trang PDF khớp chunk.pageNumber()",
                        "Loại bỏ trích dẫn/URL giả và thay bằng nguồn hợp lệ"),
                List.of("retrieve_document_chunks"),
                "Tất cả trích dẫn và số trang hợp lệ hoặc chuyển sang báo thiếu bằng chứng",
                "Không còn trích dẫn ảo hoặc URL bịa đặt", now);

        putSeed("proc_rag_recovery", "Phục hồi lỗi truy xuất RAG",
                "Self-RAG đánh giá INSUFFICIENT_CONTEXT hoặc kết quả truy xuất rỗng",
                List.of("Viết lại truy vấn tìm kiếm rõ nghĩa hơn (tối đa 1-2 lần)",
                        "Chạy Corrective RAG với giới hạn <= 10 chunk",
                        "Nếu vẫn thiếu bằng chứng → trả thông báo không đủ dữ liệu trung thực"),
                List.of("search_documents", "retrieve_document_chunks"),
                "Tìm được bằng chứng hỗ trợ hoặc hết 2 vòng phục hồi",
                "Câu trả lời có căn cứ thực tế hoặc từ chối trung thực", now);

        putSeed("proc_tool_calling_check", "Kiểm tra kết quả Tool Calling & số liệu MySQL",
                "Luồng gọi công cụ hoặc phân tích số liệu thống kê",
                List.of("Xác thực schema & quyền RBAC qua ToolSecurityValidator",
                        "Đối chiếu toàn bộ con số trong câu trả lời với dữ liệu ToolResult",
                        "Nếu lệch số liệu → thay thế trực tiếp bằng kết quả công cụ thật"),
                List.of("search_documents", "get_document_statistics", "compare_documents"),
                "Số liệu khớp 100% với MySQL/ToolResult",
                "Không có sai lệch số liệu thống kê", now);

        putSeed("proc_missing_metadata", "Bổ sung metadata còn thiếu cho tài liệu PUBLISHED",
                "Tài liệu PUBLISHED bị trống summary hoặc keywords",
                List.of("Kiểm tra không ghi đè nội dung đã có của tác giả",
                        "Sinh tóm tắt ngắn gọn và kiểm chứng chất lượng (>= 24 ký tự)",
                        "Trích xuất từ khóa chuẩn hóa và lưu lại"),
                List.of("night_enrich_metadata"),
                "Đạt giới hạn maxItemsPerRun hoặc không còn tài liệu trống",
                "Kho PUBLISHED có đủ tóm tắt & từ khóa phục vụ tìm kiếm", now);
    }

    private void putSeed(String key, String title, String trigger, List<String> steps, List<String> tools,
                         String stop, String expected, String now) {
        procedures.put(key, new ProcedureRecord(
                "pid_" + key, key, title, trigger, List.copyOf(steps), List.copyOf(tools),
                stop, expected, 1, "APPROVED", now));
    }

    /**
     * Registers or proposes a procedure. Strictly rejects any procedure containing FORBIDDEN or unknown tools
     * and never allows an LLM to self-approve a new procedure (§4.6).
     */
    public boolean registerProcedure(ProcedureRecord candidate, boolean approvedByAdmin) {
        if (candidate == null || candidate.procedureKey() == null || candidate.procedureKey().isBlank()) return false;
        if (candidate.allowedTools() == null || candidate.allowedTools().isEmpty()) return false;
        for (String tool : candidate.allowedTools()) {
            var pol = securityPolicy.findToolPolicy(tool);
            if (pol.isEmpty() || pol.get().permissionLevel() == ToolPermissionLevel.FORBIDDEN) {
                return false; // block dangerous / unknown tools in procedures
            }
        }
        String status = approvedByAdmin ? "APPROVED" : "PENDING_APPROVAL";
        ProcedureRecord safe = new ProcedureRecord(
                candidate.procedureId() == null ? "pid_" + candidate.procedureKey() : candidate.procedureId(),
                candidate.procedureKey(), candidate.title(), candidate.triggerCondition(),
                List.copyOf(candidate.steps()), List.copyOf(candidate.allowedTools()),
                candidate.stopCondition(), candidate.expectedOutcome(),
                Math.max(1, candidate.version()), status, Instant.now().toString());
        procedures.put(safe.procedureKey(), safe);
        return true;
    }

    /** Matches ONLY APPROVED procedures relevant to a query/task description. */
    public List<ProcedureRecord> matchApprovedProcedures(String query, int limit) {
        if (query == null || query.isBlank()) return List.of();
        String folded = QueryNormalizationService.fold(query);
        String[] tokens = folded.split("[^a-z0-9]+");
        List<Map.Entry<ProcedureRecord, Integer>> scored = new ArrayList<>();
        for (ProcedureRecord p : procedures.values()) {
            if (!"APPROVED".equals(p.approvalStatus())) continue;
            String hay = QueryNormalizationService.fold(p.title() + " " + p.triggerCondition() + " " + String.join(" ", p.steps()));
            int hits = 0;
            for (String tok : tokens) {
                if (tok.length() >= 3 && hay.contains(tok)) hits++;
            }
            if (hits > 0) scored.add(Map.entry(p, hits));
        }
        return scored.stream()
                .sorted((a, b) -> Integer.compare(b.getValue(), a.getValue()))
                .limit(Math.max(1, limit))
                .map(Map.Entry::getKey)
                .toList();
    }

    public List<ProcedureRecord> listAll() {
        return List.copyOf(procedures.values());
    }
}
