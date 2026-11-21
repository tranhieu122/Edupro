package com.hieu.edurepo.assistant;

import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.repository.DocumentRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static com.hieu.edurepo.assistant.AssistantData.*;

/**
 * Service trích xuất nội dung (Retrieval) chuyên biệt và an toàn khi hỏi riêng một tài liệu cụ thể.
 * Luôn giới hạn chặt chẽ theo documentId, kiểm tra tính toàn vẹn và xử lý mọi trạng thái chỉ mục.
 */
@Service
@Transactional(readOnly = true)
public class ScopedRetrievalService {

    private static final Logger log = LoggerFactory.getLogger(ScopedRetrievalService.class);

    private final DocumentRepository documentRepository;
    private final AssistantStore store;
    private final AssistantAccessPolicy access;
    private final DocumentRetrievalService retrieval;
    private final AssistantProperties properties;
    private final AssistantMonitoringService monitoring;

    public enum RetrievalState {
        READY,
        NOT_FOUND,
        NOT_PUBLISHED,
        INDEX_PROCESSING,
        INDEX_FAILED,
        NO_CHUNKS,
        NO_EVIDENCE
    }

    public record ScopedRetrievalResult(
            RetrievalState state,
            String message,
            Index index,
            DocumentRetrievalService.Context context
    ) {
        public boolean isUsable() {
            return state == RetrievalState.READY && context != null && !context.chunks().isEmpty();
        }
    }

    public ScopedRetrievalService(DocumentRepository documentRepository,
                                  AssistantStore store,
                                  AssistantAccessPolicy access,
                                  DocumentRetrievalService retrieval,
                                  AssistantProperties properties) {
        this(documentRepository, store, access, retrieval, properties, AssistantMonitoringService.noop());
    }

    @org.springframework.beans.factory.annotation.Autowired
    public ScopedRetrievalService(DocumentRepository documentRepository,
                                  AssistantStore store,
                                  AssistantAccessPolicy access,
                                  DocumentRetrievalService retrieval,
                                  AssistantProperties properties,
                                  @org.springframework.beans.factory.annotation.Autowired(required = false) AssistantMonitoringService monitoring) {
        this.documentRepository = documentRepository;
        this.store = store;
        this.access = access;
        this.retrieval = retrieval;
        this.properties = properties;
        this.monitoring = monitoring != null ? monitoring : AssistantMonitoringService.noop();
    }

    public ScopedRetrievalResult retrieveForDocument(long documentId, String question, String recentQuestion) {
        long startedNanos = System.nanoTime();
        // 1. Kiểm tra tài liệu tồn tại
        Document document = documentRepository.findById(documentId).orElse(null);
        if (document == null) {
            log.warn("Scoped retrieval failed: documentId={} not found", documentId);
            monitoring.recordRetrieval("DOCUMENT", retrieval.runtimeMode(), 0, 0, 1, 0, true, elapsedMs(startedNanos));
            return new ScopedRetrievalResult(RetrievalState.NOT_FOUND,
                    "Không tìm thấy tài liệu này trong hệ thống.", null, null);
        }

        // 2. Kiểm tra tài liệu có trạng thái PUBLISHED không
        if (document.getStatus() != DocumentStatus.PUBLISHED) {
            log.warn("Scoped retrieval rejected: documentId={} status={}", documentId, document.getStatus());
            monitoring.recordRetrieval("DOCUMENT", retrieval.runtimeMode(), 0, 0, 1, 0, true, elapsedMs(startedNanos));
            return new ScopedRetrievalResult(RetrievalState.NOT_PUBLISHED,
                    "Tài liệu chưa được xuất bản chính thức nên chưa thể tra cứu nội dung.", null, null);
        }

        // 3. Kiểm tra thông tin file vật lý
        if (document.getFilePath() == null || document.getFileName() == null) {
            return new ScopedRetrievalResult(RetrievalState.INDEX_FAILED,
                    "Tài liệu chưa có tệp tin đính kèm để trích xuất nội dung.", null, null);
        }

        // 4. Lấy chỉ mục mới nhất của tài liệu (ưu tiên generation OpenAI hiện hành,
        // fallback sang generation v4 READY cũ cho keyword-only nếu chưa kịp reindex)
        var indexes = store.query(
                "select * from assistant_indexes where document_id=? and scope_type='PUBLIC' and algorithm=? order by created_at desc limit 1",
                AssistantStore.INDEX, documentId, AssistantIndexService.algorithm(properties));

        if (indexes.isEmpty()) {
            boolean processingAny = store.count(
                    "select count(*) from assistant_indexes where document_id=? and scope_type='PUBLIC' and status='PROCESSING'",
                    documentId) > 0;
            if (!processingAny) {
                indexes = store.query(
                        "select * from assistant_indexes where document_id=? and scope_type='PUBLIC' and status='READY' and partial_content=false and chunk_count>0 and algorithm like ? order by created_at desc limit 1",
                        AssistantStore.INDEX, documentId, AssistantIndexService.ALGORITHM_PREFIX + "%");
            }
        }

        if (indexes.isEmpty()) {
            monitoring.recordRetrieval("DOCUMENT", retrieval.runtimeMode(), 0, 0, 0, 1, true, elapsedMs(startedNanos));
            return new ScopedRetrievalResult(RetrievalState.INDEX_PROCESSING,
                    "Tài liệu đang được xử lý, vui lòng thử lại sau.", null, null);
        }

        Index index = indexes.getFirst();

        // Nếu job mới nhất chỉ mới QUEUED (chưa PROCESSING), tạm dùng bản READY trước đó nếu còn hợp lệ
        if ("QUEUED".equals(index.status())) {
            boolean processingAny = store.count(
                    "select count(*) from assistant_indexes where document_id=? and scope_type='PUBLIC' and status='PROCESSING'",
                    documentId) > 0;
            if (!processingAny) {
                var priorReady = store.query(
                        "select * from assistant_indexes where document_id=? and scope_type='PUBLIC' and status='READY' and partial_content=false and chunk_count>0 and (algorithm=? or algorithm like ?) order by case when algorithm=? then 0 else 1 end, created_at desc limit 1",
                        AssistantStore.INDEX, documentId, AssistantIndexService.algorithm(properties),
                        AssistantIndexService.ALGORITHM_PREFIX + "%", AssistantIndexService.algorithm(properties));
                if (!priorReady.isEmpty() && access.current(priorReady.getFirst())) {
                    index = priorReady.getFirst();
                }
            }
        }

        // 5. Kiểm tra trạng thái chỉ mục
        switch (index.status()) {
            case "QUEUED":
            case "PROCESSING":
                return new ScopedRetrievalResult(RetrievalState.INDEX_PROCESSING,
                        "Tài liệu đang được xử lý, vui lòng thử lại sau.", index, null);

            case "FAILED":
            case "INDEX_FAILED":
                return new ScopedRetrievalResult(RetrievalState.INDEX_FAILED,
                        "Tài liệu chưa thể lập chỉ mục, vui lòng liên hệ quản trị viên.", index, null);

            case "SUPERSEDED":
                monitoring.recordRetrieval("DOCUMENT", retrieval.runtimeMode(), 0, 0, 0, 1, true, elapsedMs(startedNanos));
                return new ScopedRetrievalResult(RetrievalState.INDEX_PROCESSING,
                        "Tài liệu đã được lập lại chỉ mục, vui lòng thử lại.", index, null);

            case "READY":
                break; // Tiếp tục xử lý trích xuất

            default:
                return new ScopedRetrievalResult(RetrievalState.INDEX_PROCESSING,
                        "Tài liệu đang được chuẩn bị chỉ mục (" + index.status() + "). Vui lòng thử lại sau.", index, null);
        }

        // 6. Kiểm tra phiên bản hiện hành của chỉ mục
        if (!access.current(index)) {
            monitoring.recordRetrieval("DOCUMENT", retrieval.runtimeMode(), 0, 0, 0, 1, true, elapsedMs(startedNanos));
            return new ScopedRetrievalResult(RetrievalState.INDEX_PROCESSING,
                    "Tài liệu đã có phiên bản cập nhật mới, đang chuẩn bị lại chỉ mục.", index, null);
        }

        if (index.partialContent()) {
            return new ScopedRetrievalResult(RetrievalState.INDEX_FAILED,
                    "Chỉ mục tài liệu chưa đầy đủ. Vui lòng lập lại chỉ mục trước khi hỏi.", index, null);
        }

        // 7. Kiểm tra số lượng chunk
        if (index.chunkCount() <= 0) {
            monitoring.recordRetrieval("DOCUMENT", retrieval.runtimeMode(), 0, 0, 0, 0, true, elapsedMs(startedNanos));
            return new ScopedRetrievalResult(RetrievalState.NO_CHUNKS,
                    "Tôi không tìm thấy nội dung văn bản trong tài liệu này (có thể là tệp scan không chứa chữ).", index, null);
        }

        // 8. Thực hiện retrieval CHỈ TRÊN ĐÚNG INDEX CỦA TÀI LIỆU NÀY
        try {
            var context = retrieval.retrieve(index, question, recentQuestion);
            validateDocumentScope(documentId, index, context, startedNanos);
            if (context.chunks().isEmpty()) {
                return new ScopedRetrievalResult(RetrievalState.NO_EVIDENCE,
                        "Mình chưa tìm được phần thông tin đủ rõ để trả lời chính xác. Bạn thử hỏi cụ thể hơn hoặc chọn một tài liệu để mình tìm kỹ hơn nhé.", index, context);
            }
            return new ScopedRetrievalResult(RetrievalState.READY, "Thành công", index, context);
        } catch (AssistantFailure e) {
            throw e;
        } catch (Exception e) {
            log.error("Error during retrieval for documentId={}, indexRef={}, causeType={}",
                    documentId, AssistantMonitoringService.safeId(index.id()), e.getClass().getSimpleName());
            return new ScopedRetrievalResult(RetrievalState.NO_EVIDENCE,
                    "Mình chưa tìm được phần thông tin đủ rõ để trả lời chính xác. Bạn thử hỏi cụ thể hơn hoặc chọn một tài liệu để mình tìm kỹ hơn nhé.", index, null);
        }
    }

    /**
     * Defence in depth: retrieval currently filters by index id, but the
     * authorization invariant is document based. Verify both relations before
     * any chunk can enter the model context.
     */
    private void validateDocumentScope(long documentId, Index index, DocumentRetrievalService.Context context, long startedNanos) {
        if (index.documentId() != documentId) {
            monitoring.recordRetrieval("DOCUMENT", retrieval.runtimeMode(), context.chunks().size(), 0,
                    context.chunks().size(), 0, true, elapsedMs(startedNanos));
            throw scopeViolation();
        }
        for (Chunk chunk : context.chunks()) {
            long matches = store.count("""
                    select count(*) from assistant_chunks c
                    join assistant_indexes i on i.id=c.index_id
                    where c.id=? and c.index_id=? and i.document_id=?
                    """, chunk.id(), index.id(), documentId);
            if (matches != 1) {
                log.error("Document scope violation: requestedDocumentId={}, indexRef={}, chunkRef={}",
                        documentId, AssistantMonitoringService.safeId(index.id()), AssistantMonitoringService.safeId(chunk.id()));
                monitoring.recordRetrieval("DOCUMENT", retrieval.runtimeMode(), context.chunks().size(), 0,
                        1, 0, true, elapsedMs(startedNanos));
                throw scopeViolation();
            }
        }
    }

    private static long elapsedMs(long startedNanos) {
        return java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos);
    }

    private static AssistantFailure scopeViolation() {
        return new AssistantFailure(403, "DOCUMENT_SCOPE_VIOLATION",
                "Đoạn dữ liệu không thuộc tài liệu đang hỏi.");
    }
}

