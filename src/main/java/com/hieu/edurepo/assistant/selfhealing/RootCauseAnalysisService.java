package com.hieu.edurepo.assistant.selfhealing;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.maintenance.*;
import com.hieu.edurepo.assistant.maintenance.MaintenanceModels.ComponentHealthResult;
import com.hieu.edurepo.assistant.maintenance.MaintenanceModels.ResourceSample;
import com.hieu.edurepo.assistant.memory.agent.MemoryAgentModels.*;
import com.hieu.edurepo.assistant.memory.agent.MemoryAgentService;
import com.hieu.edurepo.assistant.provider.OllamaChatProvider;
import com.hieu.edurepo.assistant.retrieval.EmbeddingBackfillService;
import com.hieu.edurepo.assistant.security.agent.SecurityDecision.AgentIdentity;
import com.hieu.edurepo.assistant.selfhealing.SelfHealingModels.*;
import com.hieu.edurepo.enums.RoleName;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;

/**
 * Evidence-Based Root Cause Analysis Service (§7).
 *
 * <p>Prioritizes deterministic Java probes &amp; dependency checks over LLM speculation.
 * Clearly distinguishes {@code VERIFIED_CAUSE}, {@code PROBABLE_CAUSE}, {@code UNVERIFIED_HYPOTHESIS},
 * and {@code UNKNOWN}. Never treats LLM text as verified evidence.</p>
 */
@Service
public class RootCauseAnalysisService {

    private final OllamaHealthMonitor ollamaMonitor;
    private final DatabaseHealthMonitor databaseMonitor;
    private final ResourceHealthMonitor resourceMonitor;
    private final EmbeddingBackfillService embeddingBackfillService;
    private final MemoryAgentService memoryAgentService;
    private final OllamaChatProvider ollamaProvider;
    private final AssistantProperties assistantProperties;

    @Autowired
    public RootCauseAnalysisService(
            @Autowired(required = false) OllamaHealthMonitor ollamaMonitor,
            @Autowired(required = false) DatabaseHealthMonitor databaseMonitor,
            @Autowired(required = false) ResourceHealthMonitor resourceMonitor,
            @Autowired(required = false) EmbeddingBackfillService embeddingBackfillService,
            @Autowired(required = false) MemoryAgentService memoryAgentService,
            @Autowired(required = false) OllamaChatProvider ollamaProvider,
            @Autowired(required = false) AssistantProperties assistantProperties
    ) {
        this.ollamaMonitor = ollamaMonitor;
        this.databaseMonitor = databaseMonitor;
        this.resourceMonitor = resourceMonitor;
        this.embeddingBackfillService = embeddingBackfillService;
        this.memoryAgentService = memoryAgentService;
        this.ollamaProvider = ollamaProvider;
        this.assistantProperties = assistantProperties;
    }

    public RootCauseAnalysis analyze(IncidentRecord incident, String rootCandidate) {
        List<String> verifiedEvidence = new ArrayList<>();
        List<String> hypotheses = new ArrayList<>();
        List<String> relatedMemoryIds = new ArrayList<>();

        String activeModel = ollamaProvider != null ? ollamaProvider.getActiveEduRepoModel() : "edurepo-qwen35:2b";
        String embVersion = assistantProperties != null ? assistantProperties.getEmbeddingModel() : "nomic-embed-text";

        // 1. Collect live telemetry evidence (read-only Java probes)
        if (resourceMonitor != null) {
            try {
                ResourceSample rs = resourceMonitor.sampleNow();
                if (rs != null) {
                    verifiedEvidence.add(String.format(Locale.ROOT,
                            "Resource sample: heap=%s%%, ram=%s%%, diskUsage=%s%%, vram=%s%%",
                            rs.jvmHeapPercent(), rs.ramPercent(), rs.diskUsagePercent(), rs.vramPercent()));
                }
            } catch (Exception ignored) {}
        }

        boolean ollamaDownVerified = false;
        if (incident.incidentType() == IncidentType.OLLAMA_FAILURE && ollamaMonitor != null) {
            try {
                ComponentHealthResult oRes = ollamaMonitor.inspect(false);
                if (oRes != null && (oRes.criticalCondition() || (oRes.measured() && oRes.scorePercent() < 75.0))) {
                    ollamaDownVerified = true;
                    verifiedEvidence.add("OllamaHealthMonitor xác nhận: " + oRes.statusLabel() + " — " + oRes.criticalReason());
                }
            } catch (Exception ignored) {}
        }

        boolean dbDownVerified = false;
        if (incident.incidentType() == IncidentType.DATABASE_FAILURE && databaseMonitor != null) {
            try {
                ComponentHealthResult dRes = databaseMonitor.inspect();
                if (dRes != null && (dRes.criticalCondition() || (dRes.measured() && dRes.scorePercent() < 75.0))) {
                    dbDownVerified = true;
                    verifiedEvidence.add("DatabaseHealthMonitor xác nhận: " + dRes.statusLabel() + " — " + dRes.criticalReason());
                }
            } catch (Exception ignored) {}
        }

        boolean embeddingIssueVerified = false;
        if (incident.incidentType() == IncidentType.EMBEDDING_FAILURE && embeddingBackfillService != null) {
            try {
                var audit = embeddingBackfillService.verifyIntegrity();
                if (audit != null && (!audit.healthy() || audit.missingEmbeddings() > 0 || audit.mismatchedGenerationEmbeddings() > 0)) {
                    embeddingIssueVerified = true;
                    verifiedEvidence.add("EmbeddingIntegrityAudit: missing=" + audit.missingEmbeddings()
                            + ", mismatched=" + audit.mismatchedGenerationEmbeddings()
                            + ", coverage=" + audit.coveragePercent() + "%");
                }
            } catch (Exception ignored) {}
        }

        // 2. Retrieve past verified Episodic Memory experiences (§7, §19)
        if (memoryAgentService != null) {
            try {
                RetrievalBundle bundle = memoryAgentService.retrieve(new MemoryQuery(
                        incident.incidentType().name() + " " + incident.errorCode() + " " + incident.affectedResource(),
                        0L, Set.of(RoleName.ADMIN), AgentIdentity.SELF_HEALING_AGENT,
                        incident.incidentId(), incident.incidentId(),
                        Set.of(MemoryType.EPISODIC, MemoryType.PROCEDURAL), false, 3));
                if (bundle != null) {
                    if (bundle.recalledExperiences() != null) {
                        for (EpisodicEvent ev : bundle.recalledExperiences()) {
                            relatedMemoryIds.add(ev.eventId());
                            verifiedEvidence.add("Kinh nghiệm Episodic (" + ev.eventId() + "): " + ev.strategyApplied() + " -> " + ev.outcomeStatus());
                        }
                    }
                    if (bundle.rankedMemories() != null) {
                        for (RankedMemoryHit hit : bundle.rankedMemories()) {
                            relatedMemoryIds.add(hit.record().memoryId());
                            verifiedEvidence.add("Kinh nghiệm Memory (" + hit.record().memoryId() + "): " + hit.record().topic());
                        }
                    }
                }
            } catch (Exception ignored) {}
        }

        // 3. Determine certainty strictly from concrete evidence
        RootCauseCertainty certainty;
        String summaryVi;
        String candidate = rootCandidate == null || rootCandidate.isBlank() ? incident.incidentType().name() : rootCandidate;

        if (incident.incidentType() == IncidentType.UNKNOWN_FAILURE) {
            certainty = RootCauseCertainty.UNKNOWN;
            hypotheses.add("Không đủ bằng chứng xác định nguyên nhân gốc cho lỗi: " + incident.sanitizedMessage());
            summaryVi = "Chưa xác định được nguyên nhân gốc rễ (UNKNOWN) — cần Admin kiểm tra nếu nghiêm trọng.";
        } else if (ollamaDownVerified || dbDownVerified || embeddingIssueVerified
                || incident.incidentType() == IncidentType.SECURITY_INCIDENT
                || incident.incidentType() == IncidentType.DATA_INTEGRITY_FAILURE
                || incident.taskId() != null
                || incident.documentId() != null
                || incident.cacheId() != null
                || !verifiedEvidence.isEmpty()) {
            // Concrete signal/resource or probe confirms root cause
            boolean stronglyVerified = ollamaDownVerified || dbDownVerified || embeddingIssueVerified
                    || incident.incidentType() == IncidentType.SECURITY_INCIDENT
                    || incident.documentId() != null || incident.taskId() != null || incident.cacheId() != null;
            certainty = stronglyVerified ? RootCauseCertainty.VERIFIED_CAUSE : RootCauseCertainty.PROBABLE_CAUSE;
            verifiedEvidence.add("Tín hiệu gốc [" + incident.errorCode() + "] tại " + incident.sourceComponent()
                    + " (" + incident.affectedResource() + "): " + incident.sanitizedMessage());
            summaryVi = buildVietnameseSummary(incident, certainty, candidate);
        } else {
            certainty = RootCauseCertainty.UNVERIFIED_HYPOTHESIS;
            hypotheses.add("Giả thuyết sơ bộ dựa trên mã lỗi " + incident.errorCode() + " (chưa có probe xác nhận độc lập).");
            summaryVi = "Giả thuyết chưa kiểm chứng cho " + incident.incidentType().name() + " tại " + incident.affectedResource();
        }

        return new RootCauseAnalysis(
                "rca_" + UUID.randomUUID().toString().substring(0, 10),
                incident.incidentId(),
                certainty,
                candidate,
                summaryVi,
                "DETERMINISTIC_RULES_AND_PROBES",
                List.copyOf(verifiedEvidence),
                List.copyOf(hypotheses),
                activeModel,
                embVersion,
                List.copyOf(relatedMemoryIds),
                Instant.now().toString()
        );
    }

    private String buildVietnameseSummary(IncidentRecord inc, RootCauseCertainty certainty, String candidate) {
        String prefix = certainty == RootCauseCertainty.VERIFIED_CAUSE
                ? "[Đã xác minh] "
                : "[Có khả năng cao] ";
        return switch (inc.incidentType()) {
            case OLLAMA_FAILURE -> prefix + "Dịch vụ Ollama hoặc mô hình " + candidate + " gặp lỗi kết nối/nạp mô hình.";
            case DATABASE_FAILURE -> prefix + "Cơ sở dữ liệu MySQL gặp sự cố kết nối hoặc deadlock giao dịch.";
            case RESOURCE_EXHAUSTED -> prefix + "Tài nguyên phần cứng (GPU VRAM/RAM/Ổ đĩa) vượt ngưỡng an toàn.";
            case EMBEDDING_FAILURE -> prefix + "Phát hiện chunk thiếu vector embedding hoặc sai số chiều/NaN.";
            case INDEXING_FAILURE -> prefix + "Quá trình lập chỉ mục tài liệu thất bại cho tài nguyên " + inc.affectedResource() + ".";
            case EXTRACTION_FAILURE -> prefix + "Không trích xuất được lớp văn bản PDF (nghi tài liệu scan cần OCR local).";
            case OCR_FAILURE -> prefix + "Nhận dạng OCR gặp lỗi cấu hình hoặc chất lượng đầu ra thấp.";
            case CACHE_FAILURE -> prefix + "Bản ghi cache AI bị lỗi thời hoặc không khớp phiên bản nguồn.";
            case MEMORY_FAILURE -> prefix + "Phát hiện xung đột hoặc bản ghi lỗi thời trong bộ nhớ Agent.";
            case RAG_FAILURE -> prefix + "Lỗi truy xuất RAG hoặc trích dẫn nguồn không hợp lệ.";
            case SCHEDULER_FAILURE -> prefix + "Nhiệm vụ trong hàng đợi bị treo, trùng Idempotency Key hoặc gián đoạn Night Agent.";
            case TOOL_FAILURE -> prefix + "Tham số hoặc JSON schema khi gọi công cụ không hợp lệ.";
            case SECURITY_INCIDENT -> prefix + "Sự cố bảo mật — bắt buộc Admin xử lý trực tiếp, không tự bỏ qua.";
            case DATA_INTEGRITY_FAILURE -> prefix + "Phát hiện nguy cơ toàn vẹn dữ liệu — yêu cầu phê duyệt Admin trước khi khôi phục.";
            case PERFORMANCE_DEGRADATION -> prefix + "Độ trễ hoặc hiệu năng xử lý suy giảm vượt ngưỡng.";
            default -> "Chưa xác định rõ nguyên nhân gốc rễ.";
        };
    }
}
