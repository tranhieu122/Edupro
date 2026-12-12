package com.hieu.edurepo.assistant.retrieval;

import com.hieu.edurepo.assistant.security.AssistantAccessPolicy;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import java.time.Duration;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Worker định kỳ đọc file bằng cơ chế 4 tầng (Native + Per-Page Local OCR Fallback + Quality Validation),
 * chia chunk không trùng lặp, tạo inverted index và embedding cục bộ.
 * Chỉ chuyển generation sang READY khi toàn bộ chunk và embedding hợp lệ.
 */
@Component
@EnableScheduling
@ConditionalOnProperty(prefix="app.assistant",name={"enabled","worker-enabled"},havingValue="true",matchIfMissing=true)
public class AssistantIndexWorker {
    private static final Logger log=LoggerFactory.getLogger(AssistantIndexWorker.class);
    private final AssistantIndexService indexes;
    private final AssistantAccessPolicy access;
    private final IsolatedDocumentExtractor extractor;
    private final DocumentChunker chunker;
    private final EmbeddingService embeddings;
    @Autowired(required = false)
    private DocumentIndexingAdminService adminIndexing;

    public AssistantIndexWorker(AssistantIndexService indexes,AssistantAccessPolicy access,IsolatedDocumentExtractor extractor,DocumentChunker chunker,EmbeddingService embeddings) {
        this.indexes=indexes;this.access=access;this.extractor=extractor;this.chunker=chunker;this.embeddings=embeddings;
    }

    @Scheduled(fixedDelay=3000,initialDelay=10000)
    public void runOnce() {
        if (indexes.isPaused()) return;
        var job=indexes.claim();
        if(job==null) return;
        Instant startedAt=Instant.now();
        int extractedChunks=0;
        HybridPdfOcrExtractor.ExtractionMetrics metrics = null;
        boolean forceOcr = indexes.consumeForceOcr(job.documentId());
        if (adminIndexing != null) {
            adminIndexing.recordProgress("STARTED", job.documentId(), "PROCESSING", null, 0, null, 0,
                    forceOcr ? "Bắt đầu trích xuất (Force OCR)" : "Bắt đầu trích xuất 4 tầng");
        }
        try {
            access.requireCurrent(job);
            if ("REVIEW_PRIVATE".equals(job.scopeType())
                    && !access.reviewFileChecksumMatches(job.documentId()))
                throw new AssistantFailure(409,"CHECKSUM_MISMATCH","Tệp tài liệu đã thay đổi.");
            var hybrid = extractor.extractHybrid(job, forceOcr);
            var extracted = hybrid.extracted();
            metrics = hybrid.metrics();
            var chunks=chunker.chunks(job.id(),extracted);
            extractedChunks=chunks.size();
            if(chunks.isEmpty()) {
                indexes.fail(job,"NO_CHUNKS",startedAt,0,0);
                notifyAdmin("FAILED", job.documentId(), "INDEX_FAILED", "NO_CHUNKS", 0, metrics, startedAt,
                        "Không sinh được chunk hợp lệ");
                return;
            }
            EmbeddingService.Outcome outcome;
            if ("REVIEW_PRIVATE".equals(job.scopeType())) {
                outcome = EmbeddingService.Outcome.fallback("REVIEW_PRIVATE_NO_EMBEDDING");
            } else {
                outcome = computeIncrementalEmbeddings(job.documentId(), chunks);
            }
            indexes.complete(job,chunks,extracted.partial(),outcome,startedAt);
            if ("READY".equals(outcome.status())) {
                indexes.requeueAuthFailedIndexes();
            }
            notifyAdmin("COMPLETED", job.documentId(), "READY", null, chunks.size(), metrics, startedAt,
                    metrics != null && metrics.ocrUsed()
                            ? "Hoàn tất lập chỉ mục với OCR (" + metrics.ocrPages() + " trang OCR)"
                            : "Hoàn tất lập chỉ mục (" + chunks.size() + " chunks)");
            log.info("Assistant index completed: indexRef={} documentId={} scope={} tier={} ocrPages={} chunks={} embeddingStatus={} validVectors={} embeddingModel={}",
                    AssistantMonitoringService.safeId(job.id()), job.documentId(), job.scopeType(),
                    metrics == null ? "NATIVE" : metrics.tierSummary(),
                    metrics == null ? 0 : metrics.ocrPages(),
                    chunks.size(), outcome.status(), outcome.vectors().size(),
                    outcome.model() == null ? "none" : outcome.model());
        } catch(Exception e) {
            String code=e instanceof AssistantFailure f?f.code:"EXTRACTION_FAILED";
            indexes.fail(job,code,startedAt,0,extractedChunks);
            notifyAdmin("FAILED", job.documentId(), "INDEX_FAILED", code, extractedChunks, metrics, startedAt,
                    "Lỗi lập chỉ mục: " + code);
            log.warn("Assistant index ref={} documentId={} failed with safe code={} causeType={}",
                    AssistantMonitoringService.safeId(job.id()), job.documentId(), code, e.getClass().getSimpleName());
        }
    }

    private void notifyAdmin(String type, long docId, String status, String errCode, int chunks,
                             HybridPdfOcrExtractor.ExtractionMetrics metrics, Instant startedAt, String msg) {
        if (adminIndexing == null) return;
        long ms = Duration.between(startedAt, Instant.now()).toMillis();
        try {
            adminIndexing.recordProgress(type, docId, status, errCode, chunks, metrics, ms, msg);
        } catch (RuntimeException ignored) {
            // Live UI telemetry must never interrupt background indexing.
        }
    }

    private EmbeddingService.Outcome computeIncrementalEmbeddings(
            long documentId,
            java.util.List<com.hieu.edurepo.assistant.dto.AssistantData.Chunk> chunks
    ) {
        if (!indexes.isIncrementalIndexingEnabled() || chunks == null || chunks.isEmpty()) {
            return embeddings.documents(chunks);
        }
        String activeModel = embeddings.activeModel();
        int activeDims = embeddings.activeDimensions();
        var reusable = indexes.findReusableEmbeddings(documentId, activeModel, activeDims);
        if (reusable.isEmpty()) {
            return embeddings.documents(chunks);
        }
        var merged = new java.util.LinkedHashMap<String, byte[]>(chunks.size());
        var toCompute = new java.util.ArrayList<com.hieu.edurepo.assistant.dto.AssistantData.Chunk>();
        for (var c : chunks) {
            byte[] hit = c.textHash() != null ? reusable.get(c.textHash()) : null;
            if (hit != null) {
                merged.put(c.id(), hit);
            } else {
                toCompute.add(c);
            }
        }
        if (toCompute.isEmpty()) {
            log.info("Incremental indexing reused 100% ({}/{}) chunk embeddings for documentId={} model={}",
                    merged.size(), chunks.size(), documentId, activeModel);
            return new EmbeddingService.Outcome(java.util.Map.copyOf(merged), "READY", activeModel, null);
        }
        var computed = embeddings.documents(toCompute);
        if (!"READY".equals(computed.status())) {
            return computed;
        }
        merged.putAll(computed.vectors());
        if (merged.size() != chunks.size()) {
            return embeddings.documents(chunks);
        }
        log.info("Incremental indexing reused {}/{} chunk embeddings and computed {} new for documentId={} model={}",
                chunks.size() - toCompute.size(), chunks.size(), toCompute.size(), documentId, activeModel);
        return new EmbeddingService.Outcome(java.util.Map.copyOf(merged), "READY", computed.model(), null);
    }
}
