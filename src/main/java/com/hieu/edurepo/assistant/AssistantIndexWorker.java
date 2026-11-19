package com.hieu.edurepo.assistant;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Worker định kỳ đọc file, chia chunk, tạo inverted index và embedding.
 * Lỗi embedding chỉ hạ cấp generation sang keyword, không làm thất bại việc đọc tài liệu.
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
        try {
            access.requireCurrent(job);
            var extracted=extractor.extract(job);
            var chunks=chunker.chunks(job.id(),extracted);
            indexes.complete(job,chunks,extracted.partial(),embeddings.documents(chunks));
        } catch(Exception e) {
            String code=e instanceof AssistantFailure f?f.code:"EXTRACTION_FAILED";
            indexes.fail(job,code);
            log.warn("Assistant index {} failed with safe code {} ({})", job.id(), code,
                    e.getClass().getSimpleName());
            log.debug("Assistant index failure details", e);
        }
    }
}
