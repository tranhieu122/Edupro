package com.hieu.edurepo.assistant.retrieval;

import com.hieu.edurepo.assistant.security.AssistantAccessPolicy;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import java.time.Instant;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Worker định kỳ đọc file, chia chunk, tạo inverted index và embedding.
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
    public AssistantIndexWorker(AssistantIndexService indexes,AssistantAccessPolicy access,IsolatedDocumentExtractor extractor,DocumentChunker chunker,EmbeddingService embeddings) {
        this.indexes=indexes;this.access=access;this.extractor=extractor;this.chunker=chunker;this.embeddings=embeddings;
    }
    @Scheduled(fixedDelay=3000,initialDelay=10000)
    public void runOnce() {
        var job=indexes.claim();
        if(job==null) return;
        Instant startedAt=Instant.now();
        int extractedChunks=0;
        try {
            access.requireCurrent(job);
            if ("REVIEW_PRIVATE".equals(job.scopeType())
                    && !access.reviewFileChecksumMatches(job.documentId()))
                throw new AssistantFailure(409,"CHECKSUM_MISMATCH","Tệp tài liệu đã thay đổi.");
            var extracted=extractor.extract(job);
            var chunks=chunker.chunks(job.id(),extracted);
            extractedChunks=chunks.size();
            if(chunks.isEmpty()) {
                indexes.fail(job,"NO_CHUNKS",startedAt,0,0);
                return;
            }
            EmbeddingService.Outcome outcome = "REVIEW_PRIVATE".equals(job.scopeType())
                    ? EmbeddingService.Outcome.fallback("REVIEW_PRIVATE_NO_EMBEDDING")
                    : embeddings.documents(chunks);
            indexes.complete(job,chunks,extracted.partial(),outcome,startedAt);
            if ("READY".equals(outcome.status())) {
                indexes.requeueAuthFailedIndexes();
            }
            log.info("Assistant index completed: indexRef={} documentId={} scope={} chunks={} embeddingStatus={} validVectors={} embeddingModel={}",
                    AssistantMonitoringService.safeId(job.id()), job.documentId(), job.scopeType(), chunks.size(),
                    outcome.status(), outcome.vectors().size(), outcome.model() == null ? "none" : outcome.model());
        } catch(Exception e) {
            String code=e instanceof AssistantFailure f?f.code:"EXTRACTION_FAILED";
            indexes.fail(job,code,startedAt,0,extractedChunks);
            log.warn("Assistant index ref={} failed with safe code={} causeType={}",
                    AssistantMonitoringService.safeId(job.id()), code, e.getClass().getSimpleName());
        }
    }
}
