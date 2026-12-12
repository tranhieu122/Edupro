package com.hieu.edurepo.assistant.retrieval;

import com.hieu.edurepo.assistant.cache.AiCacheMetrics;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.enums.AuditAction;
import com.hieu.edurepo.enums.AuditResult;
import com.hieu.edurepo.enums.AuditTargetType;
import com.hieu.edurepo.service.AuditLogService;
import com.hieu.edurepo.service.FileStorageService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

/**
 * Service quản trị lập chỉ mục tài liệu AI (Document Indexing Management) cho ADMIN.
 * Cung cấp thống kê trực tiếp từ MySQL, theo dõi tiến trình real-time qua SSE,
 * kích hoạt Re-index thông minh / Force OCR, Pause/Resume, kiểm tra chất lượng nội dung
 * và xuất báo cáo JSON/CSV.
 */
@Service
public class DocumentIndexingAdminService {
    private static final Logger log = LoggerFactory.getLogger(DocumentIndexingAdminService.class);
    private static final int MAX_RECENT_EVENTS = 60;

    public record DocTelemetry(
            int totalPages,
            int nativePages,
            int ocrPages,
            int failedPages,
            double coveragePercent,
            double qualityScore,
            boolean ocrUsed,
            long durationMs,
            String tierSummary,
            String recordedAt
    ) {}

    public record IndexingEvent(
            String type,
            long documentId,
            String status,
            String errorCode,
            int chunkCount,
            int ocrPages,
            long durationMs,
            String message,
            String timestamp
    ) {}

    private final AssistantStore store;
    private final AssistantIndexService indexService;
    private final HybridPdfOcrExtractor hybridExtractor;
    private final AuditLogService auditLogService;
    @Autowired(required = false)
    private EmbeddingBackfillService embeddingBackfillService;
    @Autowired(required = false)
    private AssistantMonitoringService monitoringService;
    @Autowired(required = false)
    private AiCacheMetrics aiCacheMetrics;
    @Autowired(required = false)
    private AssistantProperties assistantProperties;
    @Autowired(required = false)
    private MultimodalDocumentAnalyzer multimodalAnalyzer;
    @Autowired(required = false)
    private FileStorageService fileStorageService;
    private volatile Map<String, Object> cachedGpuInfo = Map.of("gpuName", "N/A", "vramUsedMb", 0, "vramTotalMb", 0, "gpuTempC", 0);
    private volatile long lastGpuProbeMs = 0L;
    private final Map<Long, DocTelemetry> telemetryByDocId = new ConcurrentHashMap<>();
    private final Deque<IndexingEvent> recentEvents = new ConcurrentLinkedDeque<>();
    private final CopyOnWriteArrayList<SseEmitter> sseEmitters = new CopyOnWriteArrayList<>();

    @Autowired
    public DocumentIndexingAdminService(
            AssistantStore store,
            AssistantIndexService indexService,
            @Autowired(required = false) HybridPdfOcrExtractor hybridExtractor,
            @Autowired(required = false) AuditLogService auditLogService
    ) {
        this.store = store;
        this.indexService = indexService;
        this.hybridExtractor = hybridExtractor;
        this.auditLogService = auditLogService;
    }

    public SseEmitter subscribe() {
        SseEmitter emitter = new SseEmitter(0L);
        sseEmitters.add(emitter);
        emitter.onCompletion(() -> sseEmitters.remove(emitter));
        emitter.onTimeout(() -> {
            sseEmitters.remove(emitter);
            emitter.complete();
        });
        emitter.onError(ex -> sseEmitters.remove(emitter));
        try {
            emitter.send(SseEmitter.event().name("snapshot").data(getSummary()));
        } catch (IOException ex) {
            sseEmitters.remove(emitter);
        }
        return emitter;
    }

    public void recordProgress(
            String eventType,
            long documentId,
            String status,
            String errorCode,
            int chunkCount,
            HybridPdfOcrExtractor.ExtractionMetrics metrics,
            long durationMs,
            String message
    ) {
        int ocrPages = 0;
        if (metrics != null) {
            ocrPages = metrics.ocrPages();
            telemetryByDocId.put(documentId, new DocTelemetry(
                    metrics.totalPages(),
                    metrics.nativePages(),
                    metrics.ocrPages(),
                    metrics.failedPages(),
                    metrics.coveragePercent(),
                    metrics.qualityScore(),
                    metrics.ocrUsed(),
                    metrics.durationMs() > 0 ? metrics.durationMs() : durationMs,
                    metrics.tierSummary(),
                    Instant.now().toString()
            ));
        }
        IndexingEvent event = new IndexingEvent(
                eventType, documentId, status, errorCode, chunkCount, ocrPages, durationMs, message,
                Instant.now().toString()
        );
        recentEvents.addFirst(event);
        while (recentEvents.size() > MAX_RECENT_EVENTS) {
            recentEvents.pollLast();
        }
        broadcast("indexing_event", event);
    }

    private void broadcast(String eventName, Object payload) {
        if (sseEmitters.isEmpty()) return;
        for (SseEmitter emitter : sseEmitters) {
            try {
                emitter.send(SseEmitter.event().name(eventName).data(payload));
            } catch (Exception ex) {
                sseEmitters.remove(emitter);
            }
        }
    }

    public Map<String, Object> getSummary() {
        long totalPublished = store.count("select count(*) from documents where status='PUBLISHED'");
        long readyDocs = store.count("""
                select count(distinct i.document_id)
                from assistant_indexes i
                join documents d on d.id = i.document_id
                where d.status='PUBLISHED' and i.scope_type='PUBLIC' and i.status='READY' and i.chunk_count > 0
                """);
        long processingDocs = store.count("""
                select count(distinct i.document_id)
                from assistant_indexes i
                join documents d on d.id = i.document_id
                where d.status='PUBLISHED' and i.scope_type='PUBLIC' and i.status='PROCESSING'
                """);
        long queuedDocs = store.count("""
                select count(distinct i.document_id)
                from assistant_indexes i
                join documents d on d.id = i.document_id
                where d.status='PUBLISHED' and i.scope_type='PUBLIC' and i.status='QUEUED'
                """);
        long totalReadyChunks = store.count("""
                select count(*)
                from assistant_chunks c
                join assistant_indexes i on i.id = c.index_id
                join documents d on d.id = i.document_id
                where d.status='PUBLISHED' and i.scope_type='PUBLIC' and i.status='READY'
                """);
        long totalReadyEmbeddings = store.count("""
                select count(*)
                from assistant_chunk_embeddings e
                join assistant_indexes i on i.id = e.index_id
                join documents d on d.id = i.document_id
                where d.status='PUBLISHED' and i.scope_type='PUBLIC' and i.status='READY'
                """);
        long ocrRecoveredDocs = store.count("""
                select count(distinct i.document_id)
                from assistant_chunks c
                join assistant_indexes i on i.id = c.index_id
                join documents d on d.id = i.document_id
                where d.status='PUBLISHED' and i.scope_type='PUBLIC' and i.status='READY'
                  and c.section_label like '%(OCR)%'
                """);
        long duplicateHashGroups = store.count("""
                select count(*) from (
                    select c.index_id, c.text_hash
                    from assistant_chunks c
                    join assistant_indexes i on i.id = c.index_id
                    where i.scope_type='PUBLIC' and i.status='READY' and c.text_hash is not null
                    group by c.index_id, c.text_hash
                    having count(*) > 1
                ) dup
                """);

        // Breakdown of non-READY PUBLISHED documents by latest status/error
        Map<String, Long> errorBreakdown = new LinkedHashMap<>();
        long failedDocs = 0;
        long notIndexedDocs = 0;
        var nonReadyRows = store.query("""
                select d.id,
                       (select i.status from assistant_indexes i
                        where i.document_id = d.id and i.scope_type='PUBLIC'
                        order by i.created_at desc, i.id desc limit 1) as latest_status,
                       (select i.error_code from assistant_indexes i
                        where i.document_id = d.id and i.scope_type='PUBLIC'
                        order by i.created_at desc, i.id desc limit 1) as latest_error
                from documents d
                where d.status='PUBLISHED'
                  and not exists (
                      select 1 from assistant_indexes r
                      where r.document_id = d.id and r.scope_type='PUBLIC' and r.status='READY' and r.chunk_count > 0
                  )
                """, (r, n) -> new String[]{r.getString("latest_status"), r.getString("latest_error")});
        for (String[] row : nonReadyRows) {
            String st = row[0];
            String err = row[1];
            if (st == null || st.isBlank()) {
                notIndexedDocs++;
                errorBreakdown.merge("NOT_INDEXED", 1L, Long::sum);
            } else if ("INDEX_FAILED".equals(st) || "FAILED".equals(st)) {
                failedDocs++;
                String key = (err == null || err.isBlank()) ? "UNKNOWN_ERROR" : err;
                errorBreakdown.merge(key, 1L, Long::sum);
            }
        }

        double readyRate = totalPublished > 0
                ? Math.round((readyDocs * 1000.0) / totalPublished) / 10.0
                : 100.0;
        Runtime rt = Runtime.getRuntime();
        long jvmUsedMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024);
        long jvmMaxMb = rt.maxMemory() / (1024 * 1024);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("totalPublished", totalPublished);
        out.put("readyDocs", readyDocs);
        out.put("failedDocs", failedDocs);
        out.put("queuedDocs", queuedDocs);
        out.put("processingDocs", processingDocs);
        out.put("notIndexedDocs", notIndexedDocs);
        out.put("notReadyDocs", Math.max(0, totalPublished - readyDocs));
        out.put("readyRatePercent", readyRate);
        out.put("totalReadyChunks", totalReadyChunks);
        out.put("totalReadyEmbeddings", totalReadyEmbeddings);
        out.put("ocrRecoveredDocs", ocrRecoveredDocs);
        out.put("duplicateHashGroups", duplicateHashGroups);
        out.put("errorBreakdown", errorBreakdown);
        out.put("paused", indexService.isPaused());
        out.put("ocrAvailable", hybridExtractor != null && hybridExtractor.isOcrAvailable());
        out.put("activeEmbeddingModel", indexService.expectedEmbeddingModel());
        out.put("activeEmbeddingDimensions", indexService.expectedEmbeddingDimensions());
        out.put("jvmUsedMb", jvmUsedMb);
        out.put("jvmMaxMb", jvmMaxMb);
        out.put("hardware", collectHardwareTelemetry(jvmUsedMb, jvmMaxMb));
        out.put("hybridSearchEnabled", assistantProperties == null || "HYBRID".equalsIgnoreCase(assistantProperties.getRetrievalMode()));
        out.put("rrfEnabled", assistantProperties == null || assistantProperties.isRrfEnabled());
        out.put("localRerankingEnabled", assistantProperties == null || assistantProperties.isLocalRerankingEnabled());
        if (embeddingBackfillService != null) {
            var bf = embeddingBackfillService.getStatus();
            out.put("missingOrMismatchedEmbeddings", bf.missingOrMismatchedChunks());
            out.put("embeddingCoveragePercent", bf.coveragePercent());
            out.put("backfillPaused", bf.paused());
        } else {
            out.put("missingOrMismatchedEmbeddings", Math.max(0, totalReadyChunks - totalReadyEmbeddings));
            out.put("embeddingCoveragePercent", totalReadyChunks > 0
                    ? Math.round((totalReadyEmbeddings * 10000.0) / totalReadyChunks) / 100.0 : 100.0);
            out.put("backfillPaused", false);
        }
        if (monitoringService != null) {
            out.put("rag5Telemetry", monitoringService.rag5Snapshot());
            out.put("agent6Telemetry", monitoringService.agent6Snapshot());
        }
        out.put("cacheTelemetry", collectCacheTelemetry());
        out.put("recentAuditLogs", loadRecentAiAuditLogs());
        out.put("recentEvents", List.copyOf(recentEvents));
        out.put("generatedAt", Instant.now().toString());
        return out;
    }

    public Map<String, Object> inspectMultimodalDocument(long documentId) {
        if (multimodalAnalyzer == null) {
            return Map.of("available", false, "documentId", documentId);
        }
        var idxRows = store.query("""
                select i.id, d.file_path, d.title
                from assistant_indexes i join documents d on d.id = i.document_id
                where i.document_id=? and i.scope_type='PUBLIC' and i.status='READY'
                order by i.created_at desc limit 1
                """, (r, n) -> new String[]{r.getString("id"), r.getString("file_path"), r.getString("title")}, documentId);
        if (idxRows.isEmpty()) {
            return Map.of("available", true, "documentId", documentId, "status", "NOT_READY", "elements", List.of());
        }
        String indexId = idxRows.getFirst()[0];
        String filePath = idxRows.getFirst()[1];
        String title = idxRows.getFirst()[2];
        var blocks = store.query("""
                select page_number, section_label, content, page_width, page_height
                from assistant_chunks where index_id=? order by ordinal asc
                """, (r, n) -> new DocumentTextExtractor.Block(
                r.getObject("page_number") == null ? null : r.getInt("page_number"),
                r.getString("section_label"), r.getString("content"),
                -1, -1, null, null, null, null, "PAGE",
                r.getObject("page_width") == null ? null : r.getDouble("page_width"),
                r.getObject("page_height") == null ? null : r.getDouble("page_height"),
                n, List.of()), indexId);
        Path pdfPath = null;
        if (fileStorageService != null && filePath != null && filePath.toLowerCase(Locale.ROOT).endsWith(".pdf")) {
            try { pdfPath = fileStorageService.load(filePath).getFile().toPath(); } catch (Exception ignored) {}
        }
        var summary = multimodalAnalyzer.analyzeDocument(documentId, blocks, pdfPath);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("documentId", documentId);
        out.put("title", title);
        out.put("totalTables", summary.totalTables());
        out.put("totalFiguresAndDiagrams", summary.totalFiguresAndDiagrams());
        out.put("totalFormulas", summary.totalFormulas());
        out.put("totalCodeBlocks", summary.totalCodeBlocks());
        out.put("pagesWithEmbeddedImages", summary.pagesWithEmbeddedImages());
        out.put("hardwareLimitationNote", summary.hardwareLimitationNote());
        out.put("elements", summary.elements().stream().limit(40).toList());
        return out;
    }

    private Map<String, Object> collectHardwareTelemetry(long jvmUsedMb, long jvmMaxMb) {
        Map<String, Object> hw = new LinkedHashMap<>();
        hw.put("jvmUsedMb", jvmUsedMb);
        hw.put("jvmMaxMb", jvmMaxMb);
        try {
            var os = ManagementFactory.getOperatingSystemMXBean();
            hw.put("availableProcessors", os.getAvailableProcessors());
            if (os instanceof com.sun.management.OperatingSystemMXBean sunOs) {
                double cpu = sunOs.getCpuLoad();
                hw.put("cpuLoadPercent", cpu >= 0 ? Math.round(cpu * 1000.0) / 10.0 : 0.0);
                hw.put("systemRamTotalMb", sunOs.getTotalMemorySize() / (1024 * 1024));
                hw.put("systemRamFreeMb", sunOs.getFreeMemorySize() / (1024 * 1024));
            }
        } catch (Throwable ignored) {}
        long now = System.currentTimeMillis();
        if (now - lastGpuProbeMs > 10_000L) {
            cachedGpuInfo = probeNvidiaSmi();
            lastGpuProbeMs = now;
        }
        hw.putAll(cachedGpuInfo);
        return hw;
    }

    private static Map<String, Object> probeNvidiaSmi() {
        try {
            Process p = new ProcessBuilder("nvidia-smi",
                    "--query-gpu=name,memory.used,memory.total,temperature.gpu",
                    "--format=csv,noheader,nounits").redirectErrorStream(true).start();
            if (!p.waitFor(2, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return Map.of("gpuName", "N/A", "vramUsedMb", 0, "vramTotalMb", 0, "gpuTempC", 0);
            }
            String line = new String(p.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).strip();
            String[] parts = line.split(",");
            if (parts.length >= 4) {
                return Map.of(
                        "gpuName", parts[0].strip(),
                        "vramUsedMb", Integer.parseInt(parts[1].strip()),
                        "vramTotalMb", Integer.parseInt(parts[2].strip()),
                        "gpuTempC", Integer.parseInt(parts[3].strip())
                );
            }
        } catch (Exception ignored) {}
        return Map.of("gpuName", "N/A", "vramUsedMb", 0, "vramTotalMb", 0, "gpuTempC", 0);
    }

    private Map<String, Object> collectCacheTelemetry() {
        Map<String, Object> cache = new LinkedHashMap<>();
        try {
            cache.put("cacheRowsTotal", store.count("select count(*) from ai_response_cache"));
        } catch (Exception ignored) {
            cache.put("cacheRowsTotal", 0L);
        }
        if (aiCacheMetrics != null) {
            var hitLat = aiCacheMetrics.getHitLatencySummary();
            var missLat = aiCacheMetrics.getMissLatencySummary();
            long total = (long) hitLat.sampleCount() + missLat.sampleCount();
            double hitRate = total == 0 ? 0.0 : Math.round((hitLat.sampleCount() * 10000.0) / total) / 100.0;
            cache.put("cacheHitRatePercent", hitRate);
            cache.put("avgHitLatencyMs", hitLat.avgMs());
            cache.put("p95HitLatencyMs", hitLat.p95Ms());
            cache.put("p95MissLatencyMs", missLat.p95Ms());
        } else {
            cache.put("cacheHitRatePercent", 0.0);
        }
        return cache;
    }

    private List<Map<String, Object>> loadRecentAiAuditLogs() {
        try {
            return store.query("""
                    select id, action, target_type, target_id, description, result, created_at
                    from audit_logs
                    where action like 'ASSISTANT%' or action like 'AI_%' or action like 'AGENT%'
                    order by created_at desc
                    limit 15
                    """, (r, n) -> {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", r.getLong("id"));
                row.put("action", r.getString("action"));
                row.put("targetType", r.getString("target_type"));
                row.put("targetId", r.getObject("target_id"));
                row.put("description", r.getString("description"));
                row.put("result", r.getString("result"));
                LocalDateTime ts = r.getObject("created_at", LocalDateTime.class);
                row.put("createdAt", ts == null ? null : ts.toString());
                return row;
            });
        } catch (Exception ignored) {
            return List.of();
        }
    }

    public Map<String, Object> listDocuments(String statusFilter, String errorFilter, String query, int page, int size) {
        int safePage = Math.max(0, page);
        int safeSize = Math.max(10, Math.min(200, size));

        List<Map<String, Object>> allRows = store.query("""
                select d.id, d.title, d.file_name, d.file_type, d.file_size,
                       coalesce(
                           (select r.status from assistant_indexes r
                            where r.document_id = d.id and r.scope_type='PUBLIC' and r.status='READY' and r.chunk_count > 0
                            order by r.created_at desc limit 1),
                           (select l.status from assistant_indexes l
                            where l.document_id = d.id and l.scope_type='PUBLIC'
                            order by l.created_at desc, l.id desc limit 1),
                           'NOT_INDEXED'
                       ) as effective_status,
                       coalesce(
                           (select r.id from assistant_indexes r
                            where r.document_id = d.id and r.scope_type='PUBLIC' and r.status='READY' and r.chunk_count > 0
                            order by r.created_at desc limit 1),
                           (select l.id from assistant_indexes l
                            where l.document_id = d.id and l.scope_type='PUBLIC'
                            order by l.created_at desc, l.id desc limit 1)
                       ) as effective_index_id,
                       (select l.error_code from assistant_indexes l
                        where l.document_id = d.id and l.scope_type='PUBLIC'
                        order by l.created_at desc, l.id desc limit 1) as latest_error,
                       coalesce(
                           (select r.chunk_count from assistant_indexes r
                            where r.document_id = d.id and r.scope_type='PUBLIC' and r.status='READY' and r.chunk_count > 0
                            order by r.created_at desc limit 1),
                           0
                       ) as chunk_count,
                       coalesce(
                           (select r.embedding_model from assistant_indexes r
                            where r.document_id = d.id and r.scope_type='PUBLIC' and r.status='READY' and r.chunk_count > 0
                            order by r.created_at desc limit 1),
                           ''
                       ) as embedding_model,
                       coalesce(
                           (select l.attempts from assistant_indexes l
                            where l.document_id = d.id and l.scope_type='PUBLIC'
                            order by l.created_at desc, l.id desc limit 1),
                           0
                       ) as attempts,
                       (select l.finished_at from assistant_indexes l
                        where l.document_id = d.id and l.scope_type='PUBLIC'
                        order by l.created_at desc, l.id desc limit 1) as finished_at,
                       (select count(*) from assistant_chunks c
                        join assistant_indexes r on r.id = c.index_id
                        where r.document_id = d.id and r.scope_type='PUBLIC' and r.status='READY'
                          and c.section_label like '%(OCR)%') as ocr_chunk_count
                from documents d
                where d.status='PUBLISHED'
                order by
                    case when coalesce(
                        (select r.status from assistant_indexes r
                         where r.document_id = d.id and r.scope_type='PUBLIC' and r.status='READY' and r.chunk_count > 0
                         order by r.created_at desc limit 1),
                        'NOT_READY') = 'READY' then 1 else 0 end asc,
                    d.id asc
                """, (r, n) -> {
            long docId = r.getLong("id");
            String effectiveStatus = r.getString("effective_status");
            String latestError = "READY".equals(effectiveStatus) ? null : r.getString("latest_error");
            int ocrChunks = r.getInt("ocr_chunk_count");
            DocTelemetry tel = telemetryByDocId.get(docId);

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("documentId", docId);
            row.put("title", r.getString("title"));
            row.put("fileName", r.getString("file_name"));
            row.put("fileType", r.getString("file_type"));
            row.put("fileSizeBytes", r.getLong("file_size"));
            row.put("status", effectiveStatus);
            row.put("indexId", r.getString("effective_index_id"));
            row.put("errorCode", latestError);
            row.put("chunkCount", r.getInt("chunk_count"));
            row.put("embeddingModel", r.getString("embedding_model"));
            row.put("attempts", r.getInt("attempts"));
            LocalDateTime finished = r.getObject("finished_at", LocalDateTime.class);
            row.put("finishedAt", finished == null ? null : finished.toString());
            row.put("ocrUsed", ocrChunks > 0 || (tel != null && tel.ocrUsed()));
            row.put("ocrChunkCount", ocrChunks);
            row.put("totalPages", tel != null ? tel.totalPages() : null);
            row.put("ocrPages", tel != null ? tel.ocrPages() : null);
            row.put("coveragePercent", tel != null ? tel.coveragePercent() : ("READY".equals(effectiveStatus) ? 100.0 : 0.0));
            row.put("qualityScore", tel != null ? tel.qualityScore() : null);
            row.put("durationMs", tel != null ? tel.durationMs() : null);
            row.put("tierSummary", tel != null ? tel.tierSummary() : (ocrChunks > 0 ? "TIER2_OCR_RECOVERED" : ("READY".equals(effectiveStatus) ? "TIER1_NATIVE" : "NONE")));
            row.put("recommendation", recommendationFor(effectiveStatus, latestError));
            return row;
        });

        String stNorm = statusFilter == null ? "" : statusFilter.strip().toUpperCase(Locale.ROOT);
        String errNorm = errorFilter == null ? "" : errorFilter.strip().toUpperCase(Locale.ROOT);
        String qNorm = query == null ? "" : query.strip().toLowerCase(Locale.ROOT);

        List<Map<String, Object>> filtered = allRows.stream().filter(row -> {
            if (!stNorm.isEmpty() && !"ALL".equals(stNorm)) {
                String st = String.valueOf(row.get("status"));
                if ("NOT_READY".equals(stNorm)) {
                    if ("READY".equals(st)) return false;
                } else if ("OCR".equals(stNorm)) {
                    if (!Boolean.TRUE.equals(row.get("ocrUsed"))) return false;
                } else if (!stNorm.equals(st)) {
                    return false;
                }
            }
            if (!errNorm.isEmpty() && !"ALL".equals(errNorm)) {
                String err = row.get("errorCode") == null ? "NONE" : String.valueOf(row.get("errorCode"));
                if (!errNorm.equals(err)) return false;
            }
            if (!qNorm.isEmpty()) {
                String hay = (row.get("documentId") + " " + row.get("title") + " " + row.get("fileName") + " " + row.get("errorCode"))
                        .toLowerCase(Locale.ROOT);
                if (!hay.contains(qNorm)) return false;
            }
            return true;
        }).toList();

        int from = Math.min(safePage * safeSize, filtered.size());
        int to = Math.min(from + safeSize, filtered.size());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("total", filtered.size());
        out.put("page", safePage);
        out.put("size", safeSize);
        out.put("items", filtered.subList(from, to));
        return out;
    }

    public Map<String, Object> inspectDocumentQuality(long documentId) {
        var idxRows = store.query("""
                select id, status, error_code, chunk_count, partial_content, embedding_status, embedding_model, finished_at
                from assistant_indexes
                where document_id=? and scope_type='PUBLIC'
                order by case when status='READY' then 0 else 1 end asc, created_at desc limit 1
                """, (r, n) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("indexId", r.getString("id"));
            m.put("status", r.getString("status"));
            m.put("errorCode", r.getString("error_code"));
            m.put("chunkCount", r.getInt("chunk_count"));
            m.put("partialContent", r.getBoolean("partial_content"));
            m.put("embeddingStatus", r.getString("embedding_status"));
            m.put("embeddingModel", r.getString("embedding_model"));
            return m;
        }, documentId);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("documentId", documentId);
        if (idxRows.isEmpty()) {
            out.put("status", "NOT_INDEXED");
            out.put("qualityScore", 0.0);
            out.put("recommendation", recommendationFor("NOT_INDEXED", null));
            out.put("samples", List.of());
            return out;
        }
        Map<String, Object> idx = idxRows.getFirst();
        String indexId = String.valueOf(idx.get("indexId"));
        out.putAll(idx);

        List<Map<String, Object>> sampleChunks = store.query("""
                select ordinal, page_number, section_label, content, text_hash
                from assistant_chunks
                where index_id=?
                order by ordinal asc
                limit 12
                """, (r, n) -> {
            String content = r.getString("content");
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("ordinal", r.getInt("ordinal"));
            c.put("page", r.getObject("page_number"));
            c.put("section", r.getString("section_label"));
            c.put("excerpt", content != null && content.length() > 320 ? content.substring(0, 320) + "…" : content);
            c.put("length", content == null ? 0 : content.length());
            return c;
        }, indexId);

        String combined = sampleChunks.stream()
                .map(c -> String.valueOf(c.getOrDefault("excerpt", "")))
                .collect(StringBuilder::new,
                        (builder, text) -> builder.append('\n').append(text), StringBuilder::append)
                .toString();
        var quality = DocumentContentQualityValidator.evaluateDocument(combined);
        long dupCount = store.count("""
                select count(*) from (
                    select text_hash from assistant_chunks where index_id=? and text_hash is not null
                    group by text_hash having count(*) > 1
                ) d
                """, indexId);

        out.put("qualityScore", quality.qualityScore());
        out.put("validCharRatio", quality.validCharRatio());
        out.put("mojibakeRatio", quality.mojibakeRatio());
        out.put("qualityAcceptable", quality.acceptable());
        out.put("qualityReason", quality.reason());
        out.put("duplicateHashGroups", dupCount);
        out.put("telemetry", telemetryByDocId.get(documentId));
        out.put("recommendation", recommendationFor(String.valueOf(idx.get("status")),
                idx.get("errorCode") == null ? null : String.valueOf(idx.get("errorCode"))));
        out.put("samples", sampleChunks);
        return out;
    }

    public Map<String, Object> reindexSingle(long documentId, boolean forceOcr) {
        var job = indexService.enqueueSingle(documentId, true, forceOcr);
        audit("REINDEX_SINGLE", documentId, "forceOcr=" + forceOcr + ", jobId=" + job.id());
        recordProgress("ENQUEUED", documentId, job.status(), null, 0, null, 0,
                forceOcr ? "Đã xếp hàng Force OCR" : "Đã xếp hàng lập lại chỉ mục");
        return Map.of("documentId", documentId, "indexId", job.id(), "status", job.status(), "forceOcr", forceOcr);
    }

    public Map<String, Object> reindexBatch(List<Long> docIds, boolean forceOcr) {
        var res = indexService.enqueueMany(docIds, true, forceOcr);
        audit("REINDEX_BATCH", null, "count=" + res.enqueued() + ", forceOcr=" + forceOcr);
        broadcast("snapshot", getSummary());
        return Map.of(
                "scope", res.mode(),
                "totalPublished", res.totalPublished(),
                "enqueued", res.enqueued(),
                "alreadyActive", res.alreadyActive(),
                "skipped", res.skipped(),
                "queuedDocumentIds", res.queuedDocumentIds()
        );
    }

    public Map<String, Object> reindexAllFailed(boolean forceOcr) {
        var res = indexService.enqueueAllFailedOrMissing(forceOcr);
        audit("REINDEX_ALL_FAILED", null, "enqueued=" + res.enqueued() + ", forceOcr=" + forceOcr);
        broadcast("snapshot", getSummary());
        return Map.of(
                "scope", "ALL_FAILED_OR_MISSING",
                "candidateCount", res.totalPublished(),
                "enqueued", res.enqueued(),
                "alreadyActive", res.alreadyActive(),
                "skipped", res.skipped(),
                "queuedDocumentIds", res.queuedDocumentIds()
        );
    }

    public Map<String, Object> pause() {
        indexService.pauseIndexing();
        audit("INDEXING_PAUSED", null, "Admin tạm dừng worker lập chỉ mục");
        broadcast("snapshot", getSummary());
        return Map.of("paused", true, "message", "Đã tạm dừng tiến trình lập chỉ mục (checkpoint đã lưu).");
    }

    public Map<String, Object> resume() {
        indexService.resumeIndexing();
        audit("INDEXING_RESUMED", null, "Admin tiếp tục worker lập chỉ mục");
        broadcast("snapshot", getSummary());
        return Map.of("paused", false, "message", "Đã khôi phục tiến trình lập chỉ mục.");
    }

    public String exportCsvReport() {
        var data = listDocuments("ALL", "ALL", "", 0, 2000);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) data.get("items");
        StringBuilder sb = new StringBuilder();
        sb.append("document_id,title,file_name,file_size_bytes,status,error_code,chunk_count,ocr_used,embedding_model,recommendation\n");
        for (var row : items) {
            sb.append(row.get("documentId")).append(',')
              .append(csvEscape(row.get("title"))).append(',')
              .append(csvEscape(row.get("fileName"))).append(',')
              .append(row.get("fileSizeBytes")).append(',')
              .append(csvEscape(row.get("status"))).append(',')
              .append(csvEscape(row.get("errorCode"))).append(',')
              .append(row.get("chunkCount")).append(',')
              .append(row.get("ocrUsed")).append(',')
              .append(csvEscape(row.get("embeddingModel"))).append(',')
              .append(csvEscape(row.get("recommendation"))).append('\n');
        }
        return sb.toString();
    }

    private static String csvEscape(Object val) {
        if (val == null) return "";
        String s = String.valueOf(val).replace("\"", "\"\"");
        return "\"" + s + "\"";
    }

    private void audit(String op, Long docId, String detail) {
        if (auditLogService == null) return;
        try {
            auditLogService.record(
                    AuditAction.ASSISTANT_REINDEX_REQUESTED,
                    docId != null ? AuditTargetType.DOCUMENT : AuditTargetType.SYSTEM,
                    docId,
                    op + ": " + detail,
                    AuditResult.SUCCESS
            );
        } catch (Exception ex) {
            log.debug("Audit record skipped for {}: {}", op, ex.getClass().getSimpleName());
        }
    }

    public static String recommendationFor(String status, String errorCode) {
        if ("READY".equals(status)) return "Đã sẵn sàng cho Local RAG";
        if ("PROCESSING".equals(status)) return "Đang lập chỉ mục...";
        if ("QUEUED".equals(status)) return "Đang chờ worker xử lý";
        if ("NOT_INDEXED".equals(status) || errorCode == null) {
            return "Chưa từng xếp hàng lập chỉ mục — bấm Re-index để xử lý ngay";
        }
        return switch (errorCode) {
            case "PASSWORD_PROTECTED", "ENCRYPTED" ->
                    "PDF có khóa bảo vệ quyền trích xuất/mật khẩu — cần bản PDF không khóa DRM từ tác giả";
            case "PDF_SCAN_ONLY", "NO_TEXT_OCR_REQUIRED" ->
                    "PDF dạng ảnh scan — bấm Force OCR để nhận dạng văn bản bằng Tesseract local";
            case "FILE_NOT_FOUND" ->
                    "Không tìm thấy file gốc trên đĩa — kiểm tra lại thư mục uploads hoặc tải lên lại";
            case "CORRUPTED_FILE" ->
                    "File bị hỏng cấu trúc — cần thay thế bằng file nguồn hợp lệ";
            case "FILE_TOO_LARGE" ->
                    "Vượt giới hạn dung lượng — kiểm tra app.assistant.max-file-bytes";
            case "UNSUPPORTED_FORMAT" ->
                    "Định dạng chưa hỗ trợ — chuyển đổi sang PDF/DOCX/TXT";
            case "INDEX_TIMEOUT", "EXTRACTION_TIMEOUT", "EMBEDDING_FAILED", "DATABASE_ERROR" ->
                    "Lỗi tạm thời — hệ thống tự retry hoặc bấm Re-index để chạy lại";
            default -> "Bấm Re-index với bộ trích xuất 4 tầng mới để khắc phục";
        };
    }
}

