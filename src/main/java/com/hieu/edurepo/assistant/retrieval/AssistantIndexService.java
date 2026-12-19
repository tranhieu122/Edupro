package com.hieu.edurepo.assistant.retrieval;

import com.hieu.edurepo.assistant.security.AssistantAccessPolicy;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.assistant.model.TextLanguage;
import jakarta.annotation.PreDestroy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.PlatformTransactionManager;
import static com.hieu.edurepo.assistant.dto.AssistantData.*;

/**
 * Quản lý generation index và durable job xử lý tài liệu.
 * Job có trạng thái, attempts, lease và claim token để phục hồi sau restart
 * và tránh hai worker xử lý trùng cùng một generation.
 */
@Service
public class AssistantIndexService {
    private static final Logger log = LoggerFactory.getLogger(AssistantIndexService.class);
    private static final Set<String> REVIEWABLE_STATUSES = Set.of("SUBMITTED", "RESUBMITTED", "UNDER_REVIEW");
    private static final int WORKFLOW_INDEX_TRANSACTION_TIMEOUT_SECONDS = 5;
    static final String ALGORITHM_PREFIX = "hybrid-v4-pdfbox-openai-";
    static final String VERIFIED_EMBEDDING_PREFIX = ALGORITHM_PREFIX + "emb-";
    private static final int JDBC_BATCH_SIZE = 500;
    private static final Set<String> RETRYABLE_ERROR_CODES = Set.of(
            "INDEX_TIMEOUT", "EXTRACTION_TIMEOUT", "EMBEDDING_FAILED", "DATABASE_ERROR",
            "FILE_UNAVAILABLE", "EXTRACTION_INTERRUPTED", "EMBEDDING_RATE_LIMIT",
            "EMBEDDING_TIMEOUT", "EMBEDDING_NETWORK"
    );
    private static final Path CHECKPOINT_PATH = Path.of("artifacts", "indexing-checkpoint.json");
    private final AssistantStore store;
    private final AssistantAccessPolicy access;
    private final AssistantProperties properties;
    private final TransactionTemplate tx;
    private final TransactionTemplate workflowIndexTransaction;
    private final AssistantMonitoringService monitoring;
    private final AtomicBoolean indexingPaused = new AtomicBoolean(false);
    private final Set<Long> forceOcrDocIds = ConcurrentHashMap.newKeySet();
    @Autowired(required = false)
    private com.hieu.edurepo.assistant.cache.AiResponseCacheService aiResponseCache;
    @Autowired(required = false)
    private EmbeddingService embeddingService;
    private final ThreadPoolExecutor workflowIndexExecutor = new ThreadPoolExecutor(
            1, 1, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(256),
            Thread.ofPlatform().daemon().name("assistant-index-enqueue-", 0).factory());

    public AssistantIndexService(AssistantStore store, AssistantAccessPolicy access, AssistantProperties properties,
            PlatformTransactionManager manager) {
        this(store, access, properties, manager, AssistantMonitoringService.noop());
    }

    @Autowired
    public AssistantIndexService(AssistantStore store, AssistantAccessPolicy access, AssistantProperties properties,
            PlatformTransactionManager manager,
            @Autowired(required = false) AssistantMonitoringService monitoring) {
        this.store = store;
        this.access = access;
        this.properties = properties;
        this.tx = new TransactionTemplate(manager);
        this.workflowIndexTransaction = new TransactionTemplate(manager);
        this.workflowIndexTransaction.setTimeout(WORKFLOW_INDEX_TRANSACTION_TIMEOUT_SECONDS);
        this.monitoring = monitoring != null ? monitoring : AssistantMonitoringService.noop();
    }

    public Index enqueue(long documentId, boolean force) {
        return enqueue(documentId, force, "PUBLIC");
    }

    public Index enqueueSingle(long documentId, boolean force, boolean forceOcr) {
        if (forceOcr) {
            forceOcrDocIds.add(documentId);
        }
        return enqueue(documentId, force, "PUBLIC");
    }

    public boolean consumeForceOcr(long documentId) {
        return forceOcrDocIds.remove(documentId);
    }

    public boolean isForceOcrRequested(long documentId) {
        return forceOcrDocIds.contains(documentId);
    }

    public boolean isPaused() {
        return indexingPaused.get();
    }

    public void pauseIndexing() {
        indexingPaused.set(true);
        writeCheckpoint("PAUSED");
    }

    public void resumeIndexing() {
        indexingPaused.set(false);
        writeCheckpoint("RUNNING");
    }

    private void writeCheckpoint(String state) {
        try {
            if (CHECKPOINT_PATH.getParent() != null) {
                Files.createDirectories(CHECKPOINT_PATH.getParent());
            }
            String json = "{\"state\":\"" + state + "\",\"updatedAt\":\"" + Instant.now() + "\",\"pendingForceOcr\":"
                    + forceOcrDocIds.size() + "}\n";
            Files.writeString(CHECKPOINT_PATH, json, StandardCharsets.UTF_8);
        } catch (Exception ignored) {
            // Checkpoint persistence is best-effort and must never interrupt indexing control.
        }
    }

    public List<Long> findFailedOrMissingPublishedIds() {
        return store.query("""
                select d.id
                from documents d
                where d.status = 'PUBLISHED'
                  and not exists (
                      select 1 from assistant_indexes i
                      where i.document_id = d.id
                        and i.scope_type = 'PUBLIC'
                        and i.status = 'READY'
                        and i.chunk_count > 0
                        and i.algorithm like ?
                  )
                order by d.id
                """, (r, n) -> r.getLong("id"), ALGORITHM_PREFIX + "%");
    }

    public ReindexBatchResult enqueueMany(List<Long> docIds, boolean force, boolean forceOcr) {
        if (docIds == null || docIds.isEmpty()) {
            return new ReindexBatchResult(force ? "SELECTED_FORCE" : "SELECTED", 0, 0, 0, 0, algorithm(properties), List.of());
        }
        if (forceOcr) {
            forceOcrDocIds.addAll(docIds);
        }
        return enqueueBatch(force, docIds);
    }

    public ReindexBatchResult enqueueAllFailedOrMissing(boolean forceOcr) {
        List<Long> missingOrFailed = findFailedOrMissingPublishedIds();
        if (forceOcr) {
            forceOcrDocIds.addAll(missingOrFailed);
        }
        return enqueueBatch(true, missingOrFailed);
    }

    public void setEmbeddingService(EmbeddingService embeddingService) {
        this.embeddingService = embeddingService;
    }

    public String expectedEmbeddingModel() {
        if (embeddingService != null && embeddingService.activeModel() != null && !embeddingService.activeModel().isBlank()) {
            return embeddingService.activeModel();
        }
        return properties.getEmbeddingModel();
    }

    public int expectedEmbeddingDimensions() {
        if (embeddingService != null && embeddingService.activeDimensions() > 0) {
            return embeddingService.activeDimensions();
        }
        return properties.getEmbeddingDimensions();
    }

    public Index enqueueReview(long documentId) {
        return enqueue(documentId, false, "REVIEW_PRIVATE");
    }

    public void enqueueReviewAfterCommit(long documentId) {
        dispatchAfterCommit(documentId, false);
    }

    public void enqueuePublicationAfterCommit(long documentId) {
        dispatchAfterCommit(documentId, true);
    }

    private void dispatchAfterCommit(long documentId, boolean publication) {
        if (TransactionSynchronizationManager.isSynchronizationActive()
                && TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { dispatchWorkflowIndex(documentId, publication); }
            });
        } else {
            indexWorkflowInSeparateTransaction(documentId, publication);
        }
    }

    private void dispatchWorkflowIndex(long documentId, boolean publication) {
        try {
            // Use another thread so this task never waits for a connection while holding
            // the workflow transaction's connection in its afterCommit callback.
            workflowIndexExecutor.execute(() -> indexWorkflowInSeparateTransaction(documentId, publication));
        } catch (RejectedExecutionException rejected) {
            log.warn("Assistant workflow indexing queue unavailable documentId={} publication={}", documentId, publication);
        }
    }

    private void indexWorkflowInSeparateTransaction(long documentId, boolean publication) {
        try {
            workflowIndexTransaction.executeWithoutResult(transaction -> indexCurrentWorkflowState(documentId, publication));
        } catch (RuntimeException failure) {
            log.warn("Assistant workflow indexing failed documentId={} publication={} causeType={}",
                    documentId, publication, failure.getClass().getSimpleName());
        }
    }

    private void indexCurrentWorkflowState(long documentId, boolean publication) {
        var statuses = store.query("select status from documents where id=? for update",
                (row, index) -> row.getString("status"), documentId);
        if (statuses.isEmpty()) return;
        String status = statuses.getFirst();
        if (publication && "PUBLISHED".equals(status)) {
            invalidateReview(documentId);
            enqueue(documentId, false);
        } else if (!publication && REVIEWABLE_STATUSES.contains(status)) {
            enqueueReview(documentId);
        }
    }

    @PreDestroy
    void shutdownWorkflowIndexExecutor() {
        workflowIndexExecutor.shutdown();
    }

    public void invalidateReview(long documentId) {
        store.update(
                "update assistant_indexes set status='SUPERSEDED', claim_token=null where document_id=? and scope_type='REVIEW_PRIVATE' and status in ('READY','QUEUED')",
                documentId);
        pruneNonActiveSearchPayloads(documentId, "REVIEW_PRIVATE");
    }

    /**
     * Immediately supersedes PUBLIC search indexes when a published document leaves PUBLISHED status
     * (e.g. ARCHIVED or HIDDEN_FOR_REVIEW -> UNDER_REVIEW) and prunes their search payloads safely.
     */
    public void invalidatePublic(long documentId) {
        store.update(
                "update assistant_indexes set status='SUPERSEDED', claim_token=null where document_id=? and scope_type='PUBLIC' and status in ('READY','QUEUED')",
                documentId);
        pruneNonActiveSearchPayloads(documentId, "PUBLIC");
    }

    /**
     * FK-safe cleanup of search payloads (assistant_terms, assistant_chunk_embeddings, unreferenced chunks,
     * and obsolete FAILED/INDEX_FAILED rows) for non-active index generations of a document/scope.
     * Preserves any chunk referenced by assistant_sources and any index referenced by assistant_messages
     * or assistant_rubric_drafts so historical citations never break.
     */
    void pruneNonActiveSearchPayloads(long documentId, String scopeType) {
        List<String> staleIds = store.query(
                "select id from assistant_indexes where document_id=? and scope_type=? and status in ('SUPERSEDED','FAILED','INDEX_FAILED')",
                (r, n) -> r.getString("id"), documentId, scopeType);
        if (staleIds.isEmpty()) return;
        for (String idxId : staleIds) {
            store.update("delete from assistant_terms where index_id=?", idxId);
            store.update("delete from assistant_chunk_embeddings where index_id=?", idxId);
            store.update(
                    "delete from assistant_chunks where index_id=? and id not in (select chunk_id from assistant_sources where chunk_id is not null)",
                    idxId);
            long remainingChunks = store.count("select count(*) from assistant_chunks where index_id=?", idxId);
            if (remainingChunks == 0) {
                long msgRefs = store.count("select count(*) from assistant_messages where index_id=?", idxId);
                long rubricRefs = 0;
                try {
                    rubricRefs = store.count("select count(*) from assistant_rubric_drafts where index_id=?", idxId);
                } catch (RuntimeException ignored) {
                    // Fallback if rubric table is unavailable in minimal unit test setups
                }
                if (msgRefs == 0 && rubricRefs == 0) {
                    store.update(
                            "delete from assistant_indexes where id=? and status in ('SUPERSEDED','FAILED','INDEX_FAILED')",
                            idxId);
                }
            }
        }
    }

    private Index enqueue(long documentId, boolean force, String scope) {
        // Tạo hoặc tái sử dụng generation theo fingerprint. Tính thông tin tài
        // liệu/checksum trước
        // khi khóa dòng documents để không giữ row lock trong lúc đọc tệp từ ổ cứng.
        if (!properties.isEnabled())
            throw new AssistantFailure(503, "DISABLED", "Chatbot đang tắt.");
        var initialDoc = "REVIEW_PRIVATE".equals(scope) ? access.reviewDocument(documentId)
                : access.document(documentId);
        return tx.execute(status -> {
            var lockedRow = store.query("select file_path, status from documents where id=? for update",
                    (r, n) -> new String[] { r.getString("file_path"), r.getString("status") }, documentId);
            if (lockedRow.isEmpty())
                throw AssistantFailure.missing();
            var doc = Objects.equals(lockedRow.getFirst()[0], initialDoc.filePath())
                    ? initialDoc
                    : "REVIEW_PRIVATE".equals(scope) ? access.reviewDocument(documentId)
                            : access.document(documentId);
            String algorithm = "REVIEW_PRIVATE".equals(scope) ? "review-private-v1" : algorithm(properties);
            var existing = store.query(
                    "select * from assistant_indexes where document_id=? and fingerprint=? and algorithm=? and scope_type=? order by created_at desc limit 1",
                    AssistantStore.INDEX, documentId, doc.fingerprint(), algorithm, scope);
            if (!existing.isEmpty()) {
                var index = existing.getFirst();
                if (Set.of("QUEUED", "PROCESSING").contains(index.status())
                        || (!force && "READY".equals(index.status())))
                    return index;
            }
            String id = UUID.randomUUID().toString();
            store.update(
                    """
                            insert into assistant_indexes (id,document_id,version_id,fingerprint,file_path,file_name,version_number,
                            algorithm,scope_type,status,next_attempt_at,created_at) values (?,?,?,?,?,?,?,?,?,?,?,?)
                            """,
                    id, documentId, doc.versionId(), doc.fingerprint(), doc.filePath(), doc.fileName(),
                    doc.versionNumber(),
                    algorithm, scope, "QUEUED", LocalDateTime.now(), LocalDateTime.now());
            return store.index(id);
        });
    }

    public ReindexBatchResult reindexAll() {
        return enqueueBatch(true);
    }

    public ReindexBatchResult reindexStaleOrFailed() {
        return enqueueBatch(false);
    }

    private ReindexBatchResult enqueueBatch(boolean forceAll) {
        return enqueueBatch(forceAll, store.query("select id from documents where status='PUBLISHED' order by id",
                (r, n) -> r.getLong("id")));
    }

    public record ReindexTarget(long id, String fingerprint, String indexId, String indexStatus) {
    }

    String reindexConfiguration() {
        return algorithm(properties) + ":" + isHybridEmbeddingRequired();
    }

    public List<ReindexTarget> reindexTargets(String scope, Long targetId, boolean lock) {
        // Không khóa toàn bảng documents khi quét batch (targetId == null) để tránh
        // Lock Wait Timeout/Deadlock
        // với luồng xem/tải/cập nhật tài liệu. Chỉ khóa cục bộ khi thao tác trên một
        // tài liệu đơn lẻ.
        boolean lockSingleRow = lock && targetId != null;
        String query = targetId == null
                ? "select id from documents where status='PUBLISHED' order by id"
                : "select id from documents where status='PUBLISHED' and id=?";
        List<Long> ids = store.query(query + (lockSingleRow ? " for update" : ""), (r, n) -> r.getLong("id"),
                targetId == null ? new Object[0] : new Object[] { targetId });
        var targets = new ArrayList<ReindexTarget>();
        for (long id : ids) {
            DocumentInfo document;
            try {
                document = access.document(id);
            } catch (AssistantFailure unavailable) {
                if (targetId != null && !lock)
                    throw unavailable;
                continue;
            }
            var rows = store.query(
                    """
                            select * from assistant_indexes where scope_type='PUBLIC' and document_id=? and fingerprint=? and algorithm=?
                            order by created_at desc, id desc limit 1
                            """
                            + (lockSingleRow ? " for update" : ""),
                    AssistantStore.INDEX, id, document.fingerprint(), algorithm(properties));
            Index latest = rows.isEmpty() ? null : rows.getFirst();
            if (latest != null && (Set.of("QUEUED", "PROCESSING").contains(latest.status())
                    || ("STALE".equals(scope) && isUpToDateReadyIndex(latest, isHybridEmbeddingRequired()))))
                continue;
            targets.add(new ReindexTarget(id, document.fingerprint(), latest == null ? "" : latest.id(),
                    latest == null ? "NOT_INDEXED" : latest.status()));
        }
        return List.copyOf(targets);
    }

    ReindexBatchResult enqueueConfirmed(String scope, List<ReindexTarget> targets) {
        return enqueueBatch(!"STALE".equals(scope), targets.stream().map(ReindexTarget::id).toList());
    }

    private ReindexBatchResult enqueueBatch(boolean forceAll, List<Long> publishedIds) {
        if (!properties.isEnabled())
            throw new AssistantFailure(503, "DISABLED", "Chatbot đang tắt.");
        String algorithm = algorithm(properties);
        boolean hybridRequired = isHybridEmbeddingRequired();
        int enqueued = 0, alreadyActive = 0, skipped = 0;
        var queuedDocumentIds = new ArrayList<Long>();
        for (long docId : publishedIds) {
            DocumentInfo doc;
            try {
                doc = access.document(docId);
            } catch (AssistantFailure e) {
                skipped++;
                continue;
            }
            var latestList = store.query(
                    "select * from assistant_indexes where document_id=? and fingerprint=? and algorithm=? and scope_type='PUBLIC' order by created_at desc limit 1",
                    AssistantStore.INDEX, docId, doc.fingerprint(), algorithm);
            Index latest = latestList.isEmpty() ? null : latestList.getFirst();
            if (latest != null && Set.of("QUEUED", "PROCESSING").contains(latest.status())) {
                alreadyActive++;
                continue;
            }
            if (!forceAll && latest != null && isUpToDateReadyIndex(latest, hybridRequired)) {
                skipped++;
                continue;
            }
            Index job = enqueue(docId, true);
            if ("QUEUED".equals(job.status()) && (latest == null || !job.id().equals(latest.id()))) {
                enqueued++;
                queuedDocumentIds.add(docId);
            } else if (Set.of("QUEUED", "PROCESSING").contains(job.status())) {
                alreadyActive++;
            } else {
                skipped++;
            }
        }
        return new ReindexBatchResult(forceAll ? "ALL" : "STALE_OR_FAILED", publishedIds.size(), enqueued,
                alreadyActive,
                skipped, algorithm, List.copyOf(queuedDocumentIds));
    }

    public record CorpusSnapshot(IndexCorpusSummary summary, Map<String, Object> diagnostics) {}

    public IndexCorpusSummary corpusSummary() {
        return corpusSnapshot().summary();
    }

    /**
     * Read-only diagnostic breakdown explaining why published documents are flagged as stale/degraded
     * (e.g., partialContentReady large PDFs vs fingerprint mismatch vs missing/failed indexes).
     */
    public Map<String, Object> corpusDiagnostics() {
        return corpusSnapshot().diagnostics();
    }

    /**
     * Single-pass read-only corpus audit computing both {@link IndexCorpusSummary} and diagnostic breakdown
     * without duplicating per-document DB/fingerprint queries.
     */
    public CorpusSnapshot corpusSnapshot() {
        String algorithm = algorithm(properties);
        boolean hybridRequired = isHybridEmbeddingRequired();
        List<Long> publishedIds = store.query("select id from documents where status='PUBLISHED' order by id",
                (r, n) -> r.getLong("id"));
        long ready = 0, processing = 0, queued = 0, failed = 0, staleOrUnindexed = 0, hybridReady = 0,
                keywordFallback = 0;
        long partialContentReady = 0, emptyChunkReady = 0, fingerprintMismatch = 0,
                algorithmOrEmbeddingMismatch = 0, neverIndexed = 0, previousFailed = 0, accessError = 0;
        for (long docId : publishedIds) {
            DocumentInfo doc;
            try {
                doc = access.document(docId);
            } catch (AssistantFailure e) {
                staleOrUnindexed++;
                accessError++;
                continue;
            }
            if (hasProcessingIndex(docId)) {
                processing++;
                continue;
            }
            var latestList = store.query(
                    "select * from assistant_indexes where document_id=? and fingerprint=? and algorithm=? and scope_type='PUBLIC' order by created_at desc limit 1",
                    AssistantStore.INDEX, docId, doc.fingerprint(), algorithm);
            if (latestList.isEmpty()) {
                var legacyV4 = store.query(
                        "select * from assistant_indexes where document_id=? and fingerprint=? and scope_type='PUBLIC' and status='READY' and partial_content=false and chunk_count>0 and algorithm like ? order by created_at desc limit 1",
                        AssistantStore.INDEX, docId, doc.fingerprint(), ALGORITHM_PREFIX + "%");
                if (!legacyV4.isEmpty()) {
                    algorithmOrEmbeddingMismatch++;
                    if (hybridRequired) {
                        staleOrUnindexed++;
                        keywordFallback++;
                    } else {
                        ready++;
                        keywordFallback++;
                    }
                    continue;
                }
                var anyPublic = store.query(
                        "select * from assistant_indexes where document_id=? and scope_type='PUBLIC' order by created_at desc limit 1",
                        AssistantStore.INDEX, docId);
                if (anyPublic.isEmpty()) {
                    neverIndexed++;
                } else {
                    Index prev = anyPublic.getFirst();
                    if ("INDEX_FAILED".equals(prev.status()) || "FAILED".equals(prev.status())) {
                        previousFailed++;
                    } else if (!Objects.equals(prev.fingerprint(), doc.fingerprint())) {
                        fingerprintMismatch++;
                    } else {
                        algorithmOrEmbeddingMismatch++;
                    }
                }
                staleOrUnindexed++;
                continue;
            }
            Index latest = latestList.getFirst();
            switch (latest.status()) {
                case "READY" -> {
                    if (latest.partialContent() || latest.chunkCount() <= 0) {
                        staleOrUnindexed++;
                        if (latest.chunkCount() > 0 && latest.partialContent()) {
                            partialContentReady++;
                        } else {
                            emptyChunkReady++;
                        }
                    } else if (hasCompatibleEmbedding(latest)) {
                        ready++;
                        hybridReady++;
                    } else if (hybridRequired) {
                        staleOrUnindexed++;
                        keywordFallback++;
                        algorithmOrEmbeddingMismatch++;
                    } else {
                        ready++;
                        keywordFallback++;
                        algorithmOrEmbeddingMismatch++;
                    }
                }
                case "PROCESSING" -> processing++;
                case "QUEUED" -> queued++;
                case "INDEX_FAILED", "FAILED" -> failed++;
                default -> {
                    staleOrUnindexed++;
                    algorithmOrEmbeddingMismatch++;
                }
            }
        }
        String overall;
        if (publishedIds.isEmpty())
            overall = "EMPTY";
        else if (processing > 0 || queued > 0)
            overall = "PROCESSING";
        else if (failed > 0 || staleOrUnindexed > 0)
            overall = "DEGRADED";
        else
            overall = "READY";
        IndexCorpusSummary summary = new IndexCorpusSummary(overall, algorithm, publishedIds.size(), ready, processing,
                queued, failed, staleOrUnindexed, hybridReady, keywordFallback);
        Map<String, Object> diag = new LinkedHashMap<>();
        diag.put("publishedTotal", publishedIds.size());
        diag.put("fullReady", ready);
        diag.put("partialContentReady", partialContentReady);
        diag.put("emptyChunkReady", emptyChunkReady);
        diag.put("searchableReadyTotal", ready + partialContentReady);
        diag.put("fingerprintMismatch", fingerprintMismatch);
        diag.put("algorithmOrEmbeddingMismatch", algorithmOrEmbeddingMismatch);
        diag.put("neverIndexed", neverIndexed);
        diag.put("previousFailed", previousFailed);
        diag.put("failed", failed);
        diag.put("accessError", accessError);
        return new CorpusSnapshot(summary, diag);
    }

    public boolean hasProcessingIndex(long documentId) {
        return store.count(
                "select count(*) from assistant_indexes where document_id=? and scope_type='PUBLIC' and status='PROCESSING'",
                documentId) > 0;
    }

    public boolean isCurrentActive(Index index) {
        if (index == null || !"PUBLIC".equals(index.scopeType()) || !"READY".equals(index.status()))
            return false;
        String currentAlgorithm = algorithm(properties);
        boolean exactAlgo = currentAlgorithm.equals(index.algorithm());
        boolean legacyV4 = !exactAlgo && isV4TextIndex(index);
        if (!exactAlgo && !legacyV4)
            return false;
        if (!access.current(index))
            return false;
        if (hasProcessingIndex(index.documentId()))
            return false;
        if (exactAlgo) {
            var latest = store.query(
                    "select id from assistant_indexes where document_id=? and fingerprint=? and algorithm=? and scope_type='PUBLIC' and status='READY' order by created_at desc limit 1",
                    (r, n) -> r.getString("id"), index.documentId(), index.fingerprint(), currentAlgorithm);
            return !latest.isEmpty() && index.id().equals(latest.getFirst());
        }
        long hasCurrentReady = store.count(
                "select count(*) from assistant_indexes where document_id=? and fingerprint=? and algorithm=? and scope_type='PUBLIC' and status='READY'",
                index.documentId(), index.fingerprint(), currentAlgorithm);
        if (hasCurrentReady > 0)
            return false;
        var latestLegacy = store.query(
                "select id from assistant_indexes where document_id=? and fingerprint=? and scope_type='PUBLIC' and status='READY' and algorithm like ? order by created_at desc limit 1",
                (r, n) -> r.getString("id"), index.documentId(), index.fingerprint(), ALGORITHM_PREFIX + "%");
        return !latestLegacy.isEmpty() && index.id().equals(latestLegacy.getFirst());
    }

    public Index ready(long documentId) {
        var doc = access.document(documentId);
        if (hasProcessingIndex(documentId)) {
            throw new AssistantFailure(409, "INDEX_PROCESSING",
                    "Tài liệu đang được lập lại chỉ mục. Vui lòng thử lại sau.");
        }
        String currentAlgorithm = algorithm(properties);
        var latestList = store.query(
                "select * from assistant_indexes where document_id=? and fingerprint=? and algorithm=? and scope_type='PUBLIC' order by created_at desc limit 1",
                AssistantStore.INDEX, documentId, doc.fingerprint(), currentAlgorithm);
        if (latestList.isEmpty()) {
            throw new AssistantFailure(409, "INDEX_NOT_READY",
                    "Tài liệu chưa sẵn sàng. Hãy đợi xử lý hoặc nhờ quản trị viên lập lại chỉ mục.");
        }
        Index latest = latestList.getFirst();
        if ("READY".equals(latest.status()))
            return latest;
        if ("INDEX_FAILED".equals(latest.status()) || "FAILED".equals(latest.status())) {
            throw new AssistantFailure(409, "INDEX_FAILED",
                    "Chỉ mục tài liệu gặp lỗi. Quản trị viên cần lập lại chỉ mục.");
        }
        if ("QUEUED".equals(latest.status())) {
            var priorReady = store.query(
                    "select * from assistant_indexes where document_id=? and fingerprint=? and algorithm=? and scope_type='PUBLIC' and status='READY' order by created_at desc limit 1",
                    AssistantStore.INDEX, documentId, doc.fingerprint(), currentAlgorithm);
            if (!priorReady.isEmpty())
                return priorReady.getFirst();
        }
        throw new AssistantFailure(409, "INDEX_NOT_READY",
                "Tài liệu chưa sẵn sàng. Hãy đợi xử lý hoặc nhờ quản trị viên lập lại chỉ mục.");
    }

    public IndexStatus status(long documentId) {
        var doc = access.document(documentId);
        if (hasProcessingIndex(documentId)) {
            return new IndexStatus("PROCESSING", null, 0, false, "KEYWORD_FALLBACK");
        }
        var found = store.query(
                "select * from assistant_indexes where document_id=? and fingerprint=? and algorithm=? and scope_type='PUBLIC' order by created_at desc limit 1",
                AssistantStore.INDEX, documentId, doc.fingerprint(), algorithm(properties));
        if (found.isEmpty()) {
            var legacyV4 = store.query(
                    "select * from assistant_indexes where document_id=? and fingerprint=? and scope_type='PUBLIC' and status='READY' and partial_content=false and chunk_count>0 and algorithm like ? order by created_at desc limit 1",
                    AssistantStore.INDEX, documentId, doc.fingerprint(), ALGORITHM_PREFIX + "%");
            if (!legacyV4.isEmpty()) {
                Index legacy = legacyV4.getFirst();
                String code = isHybridEmbeddingRequired() ? "EMBEDDING_REINDEX_REQUIRED" : legacy.errorCode();
                return new IndexStatus(legacy.status(), code, legacy.chunkCount(), legacy.partialContent(),
                        "KEYWORD_FALLBACK");
            }
            return new IndexStatus("NOT_INDEXED", null, 0, false, "KEYWORD_FALLBACK");
        }
        Index i = found.getFirst();
        boolean compatible = hasCompatibleEmbedding(i);
        String retrieval = "READY".equals(i.status()) && compatible ? "HYBRID" : "KEYWORD_FALLBACK";
        String code = i.errorCode();
        if ("READY".equals(i.status()) && !compatible && isHybridEmbeddingRequired()
                && (code == null || code.isBlank())) {
            code = "EMBEDDING_REINDEX_REQUIRED";
        }
        return new IndexStatus(i.status(), code, i.chunkCount(), i.partialContent(), retrieval);
    }

    public Index claim() {
        if (indexingPaused.get()) {
            return null;
        }
        // Thu hồi lease hết hạn trước khi lấy job mới. Claim token phân biệt
        // worker hiện tại với worker cũ đã bị treo.
        Index claimed = tx.execute(status -> {
            LocalDateTime now = LocalDateTime.now();
            store.update(
                    "update assistant_indexes set status='INDEX_FAILED',error_code='JOB_EXPIRED',claim_token=null,finished_at=? where status='PROCESSING' and lease_until<? and attempts>=3",
                    now, now);
            var jobs = store.query("""
                    select * from assistant_indexes where (status='QUEUED' and next_attempt_at<=?)
                    or (status='PROCESSING' and lease_until<? and attempts<3) order by created_at limit 1 for update
                    """, AssistantStore.INDEX, now, now);
            if (jobs.isEmpty())
                return null;
            String token = UUID.randomUUID().toString(), id = jobs.getFirst().id();
            store.update(
                    "update assistant_indexes set status='PROCESSING',attempts=attempts+1,claim_token=?,lease_until=? where id=?",
                    token, now.plusSeconds(properties.getExtractionSeconds() + 60), id);
            return store.index(id);
        });
        if (claimed != null) {
            monitoring.recordIndex("PROCESSING", claimed.id(), claimed.documentId(), Instant.now(), null, 0, 0, "NONE");
        }
        return claimed;
    }

    public void complete(Index job, List<Chunk> chunks, boolean partial) {
        complete(job, chunks, partial, EmbeddingService.Outcome.fallback("EMBEDDING_NOT_ATTEMPTED"), Instant.now());
    }

    public void complete(Index job, List<Chunk> chunks, boolean partial, EmbeddingService.Outcome embeddings) {
        complete(job, chunks, partial, embeddings, Instant.now());
    }

    void complete(Index job, List<Chunk> chunks, boolean partial, EmbeddingService.Outcome embeddings,
            Instant startedAt) {
        // Tiền xử lý tokenization và chuẩn bị batch bên ngoài transaction để rút ngắn
        // tối đa thời gian giữ khóa DB.
        record TermRow(String term, String chunkId) {
        }
        record EmbeddingRow(String chunkId, byte[] vector) {
        }
        EmbeddingService.Outcome effectiveEmbeddings = embeddings != null ? embeddings
                : EmbeddingService.Outcome.fallback("EMBEDDING_NOT_ATTEMPTED");
        List<String> detectedLanguages = new ArrayList<>(chunks == null ? 0 : chunks.size());
        List<TermRow> termRows = new ArrayList<>();
        List<EmbeddingRow> embeddingRows = new ArrayList<>();
        if (chunks != null) {
            for (var c : chunks) {
                if (c == null) {
                    detectedLanguages.add("und");
                    continue;
                }
                String safeContent = c.content() == null ? "" : c.content();
                String safeSection = c.section() == null ? "" : c.section();
                detectedLanguages.add(TextLanguage.detect(safeContent));
                // A document can contain equivalent folded/prefix terms that
                // compare equal under the database collation. The inverted index
                // is idempotent, so ignore an already-present term instead of
                // rolling back the entire document generation.
                if (c.id() != null) {
                    for (String term : DocumentChunker.indexTerms(safeSection + " " + safeContent)) {
                        termRows.add(new TermRow(term, c.id()));
                    }
                    byte[] vector = effectiveEmbeddings.vectors().get(c.id());
                    if (vector != null)
                        embeddingRows.add(new EmbeddingRow(c.id(), vector));
                }
            }
        }
        // Chỉ worker còn claim token hợp lệ mới được ghi chunk và chuyển READY.
        // Kiểm tra current lần cuối để không đưa nội dung cũ vào phục vụ mới.
        boolean committed = Boolean.TRUE.equals(tx.execute(status -> {
            var claimed = store.query(
                    "select * from assistant_indexes where id=? and claim_token=? and status='PROCESSING' for update",
                    AssistantStore.INDEX, job.id(), job.claimToken());
            if (claimed.isEmpty())
                return false;
            access.requireCurrent(job);
            if ("REVIEW_PRIVATE".equals(job.scopeType()) && !access.reviewFileChecksumMatches(job.documentId()))
                throw new AssistantFailure(409, "CHECKSUM_MISMATCH", "Tệp tài liệu đã thay đổi.");
            validateChunksAndEmbeddings(job, chunks, effectiveEmbeddings);
            // Xóa sạch mọi bản ghi còn sót của chính generation này theo đúng thứ tự FK
            // (assistant_sources -> chunks).
            store.update(
                    "delete from assistant_sources where chunk_id in (select id from assistant_chunks where index_id=?)",
                    job.id());
            store.update("delete from assistant_chunk_embeddings where index_id=?", job.id());
            store.update("delete from assistant_terms where index_id=?", job.id());
            store.update("delete from assistant_chunks where index_id=?", job.id());
            String declaredLanguage = store.jdbc().queryForObject("select language_code from documents where id=?",
                    String.class, job.documentId());
            record ChunkRow(Chunk chunk, String resolvedLanguage) {
            }
            List<ChunkRow> chunkRows = new ArrayList<>(chunks.size());
            for (int i = 0; i < chunks.size(); i++) {
                chunkRows.add(
                        new ChunkRow(chunks.get(i), TextLanguage.resolve(detectedLanguages.get(i), declaredLanguage)));
            }
            store.jdbc().batchUpdate("""
                    insert into assistant_chunks (id,index_id,ordinal,page_number,section_label,content,language_code,
                    start_offset,end_offset,paragraph_number,table_index,start_line,end_line,location_type,text_hash,
                    page_width,page_height,highlight_boxes)
                    values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                    """, chunkRows, JDBC_BATCH_SIZE, (ps, row) -> {
                Chunk c = row.chunk();
                ps.setString(1, c.id());
                ps.setString(2, c.indexId());
                ps.setInt(3, c.ordinal());
                ps.setObject(4, c.pageNumber(), Types.INTEGER);
                ps.setString(5, c.section());
                ps.setString(6, c.content());
                ps.setString(7, row.resolvedLanguage());
                ps.setObject(8, c.startOffset(), Types.BIGINT);
                ps.setObject(9, c.endOffset(), Types.BIGINT);
                ps.setObject(10, c.paragraphNumber(), Types.INTEGER);
                ps.setObject(11, c.tableIndex(), Types.INTEGER);
                ps.setObject(12, c.startLine(), Types.INTEGER);
                ps.setObject(13, c.endLine(), Types.INTEGER);
                ps.setString(14, c.locationType());
                ps.setString(15, c.textHash());
                ps.setObject(16, c.pageWidth(), Types.DOUBLE);
                ps.setObject(17, c.pageHeight(), Types.DOUBLE);
                ps.setString(18, c.highlightBoxesJson());
            });
            if (!termRows.isEmpty()) {
                store.jdbc().batchUpdate("insert ignore into assistant_terms(index_id,term,chunk_id) values (?,?,?)",
                        termRows, JDBC_BATCH_SIZE, (ps, row) -> {
                            ps.setString(1, job.id());
                            ps.setString(2, row.term());
                            ps.setString(3, row.chunkId());
                        });
            }
            if (!embeddingRows.isEmpty()) {
                store.jdbc().batchUpdate(
                        "insert into assistant_chunk_embeddings(chunk_id,index_id,model,dimensions,vector_data) values (?,?,?,?,?)",
                        embeddingRows, JDBC_BATCH_SIZE, (ps, row) -> {
                            ps.setString(1, row.chunkId());
                            ps.setString(2, job.id());
                            ps.setString(3, effectiveEmbeddings.model());
                            ps.setInt(4, row.vector().length / Float.BYTES);
                            ps.setBytes(5, row.vector());
                        });
            }
            // Đánh dấu các generation READY trước đó là SUPERSEDED để không trộn chỉ mục cũ,
            // sau đó dọn an toàn payload tìm kiếm chết (terms, embeddings, chunks không còn trích dẫn).
            store.update(
                    "update assistant_indexes set status='SUPERSEDED' where document_id=? and scope_type=? and id<>? and status='READY'",
                    job.documentId(), job.scopeType(), job.id());
            store.update(
                    "update assistant_indexes set status='READY',chunk_count=?,partial_content=?,embedding_status=?,embedding_model=?,embedding_error_code=?,finished_at=?,claim_token=null,error_code=null where id=?",
                    chunks.size(), partial, effectiveEmbeddings.status(), effectiveEmbeddings.model(),
                    effectiveEmbeddings.errorCode(), LocalDateTime.now(), job.id());
            pruneNonActiveSearchPayloads(job.documentId(), job.scopeType());
            return true;
        }));
        if (committed) {
            monitoring.recordIndex("READY", job.id(), job.documentId(), startedAt, Instant.now(), chunks.size(), 0,
                    "NONE");
            if (aiResponseCache != null && "PUBLIC".equals(job.scopeType())) {
                try {
                    aiResponseCache.invalidateByDocumentId(job.documentId(), "DOCUMENT_REINDEXED");
                } catch (RuntimeException ignored) {
                    // Cache invalidation is best-effort and must never fail indexing completion
                }
            }
        }
    }

    public boolean isIncrementalIndexingEnabled() {
        return properties.isIncrementalIndexingEnabled();
    }

    /**
     * Incremental Indexing (Advanced RAG 5.0): loads reusable vectors from the latest READY generation
     * of the same document matching {@code (text_hash, model, dimensions)} so unchanged chunks are never
     * re-embedded when a document is updated.
     */
    public Map<String, byte[]> findReusableEmbeddings(long documentId, String model, int dimensions) {
        if (!properties.isIncrementalIndexingEnabled() || model == null || model.isBlank() || dimensions <= 0) {
            return Map.of();
        }
        try {
            var prior = store.query(
                    "select id from assistant_indexes where document_id=? and scope_type='PUBLIC' and status='READY' and embedding_status='READY' and embedding_model=? order by created_at desc limit 1",
                    (r, n) -> r.getString("id"), documentId, model);
            if (prior.isEmpty()) return Map.of();
            String priorIndexId = prior.getFirst();
            Map<String, byte[]> byHash = new HashMap<>();
            store.query("""
                    select c.text_hash, e.vector_data
                    from assistant_chunks c
                    join assistant_chunk_embeddings e on e.chunk_id=c.id and e.index_id=c.index_id
                    where c.index_id=? and e.model=? and e.dimensions=? and c.text_hash is not null
                    """, (r, n) -> {
                String hash = r.getString("text_hash");
                byte[] vec = r.getBytes("vector_data");
                if (hash != null && !hash.isBlank() && vec != null && vec.length == dimensions * Float.BYTES) {
                    byHash.putIfAbsent(hash, vec);
                }
                return null;
            }, priorIndexId, model, dimensions);
            return Map.copyOf(byHash);
        } catch (RuntimeException ex) {
            log.debug("Incremental embedding reuse lookup skipped for documentId={}: {}", documentId, ex.getClass().getSimpleName());
            return Map.of();
        }
    }

    public void validateChunksAndEmbeddings(Index job, List<Chunk> chunks, EmbeddingService.Outcome embeddings) {
        if (chunks == null || chunks.isEmpty()) {
            throw new AssistantFailure(409, "NO_CHUNKS", "Tài liệu không có đoạn văn bản hợp lệ để lập chỉ mục.");
        }
        var seenIds = new HashSet<String>(chunks.size());
        for (int i = 0; i < chunks.size(); i++) {
            Chunk c = chunks.get(i);
            if (c == null || c.id() == null || c.id().isBlank() || !seenIds.add(c.id())
                    || c.content() == null || c.content().isBlank()) {
                throw new AssistantFailure(409, "INVALID_CHUNK", "Dữ liệu đoạn văn bản không hợp lệ.");
            }
            if (!Objects.equals(job.id(), c.indexId())) {
                throw new AssistantFailure(409, "INVALID_CHUNK_INDEX", "Đoạn văn bản không khớp chỉ mục đang xử lý.");
            }
            if (c.ordinal() != i) {
                throw new AssistantFailure(409, "INVALID_CHUNK_ORDER", "Thứ tự đoạn văn bản không hợp lệ.");
            }
            if (c.locationType() == null || !DocumentChunker.VALID_LOCATION_TYPES.contains(c.locationType())) {
                throw new AssistantFailure(409, "INVALID_LOCATION_TYPE", "Loại vị trí trích dẫn không hợp lệ.");
            }
            if (c.startOffset() == null || c.endOffset() == null || c.startOffset() < 0
                    || c.endOffset() <= c.startOffset()
                    || (c.endOffset() - c.startOffset()) != c.content().length()) {
                throw new AssistantFailure(409, "INVALID_CHUNK_OFFSET", "Offset vị trí đoạn văn bản không hợp lệ.");
            }
            if (c.textHash() == null || !Objects.equals(c.textHash(), DocumentChunker.hash(c.content()))) {
                throw new AssistantFailure(409, "INVALID_CHUNK_HASH", "Mã kiểm tra nội dung đoạn văn bản không khớp.");
            }
            if (c.highlightBoxesJson() != null && !c.highlightBoxesJson().isBlank()) {
                var parsedBoxes = DocumentChunker.parseBoxes(c.highlightBoxesJson());
                if (parsedBoxes.isEmpty() || c.pageNumber() == null
                        || parsedBoxes.stream().anyMatch(b -> b.page() != c.pageNumber())) {
                    throw new AssistantFailure(409, "INVALID_HIGHLIGHT_BOXES", "Tọa độ highlight PDF không hợp lệ.");
                }
            }
        }
        boolean hybridRequired = isHybridEmbeddingRequired() && !"REVIEW_PRIVATE".equals(job.scopeType());
        boolean hasEmbeddings = embeddings != null
                && ("READY".equals(embeddings.status()) || !embeddings.vectors().isEmpty());
        if (hasEmbeddings) {
            String activeModel = expectedEmbeddingModel();
            int activeDims = expectedEmbeddingDimensions();
            boolean matchesActive = Objects.equals(embeddings.model(), activeModel);
            boolean matchesConfigured = Objects.equals(embeddings.model(), properties.getEmbeddingModel());
            if (!matchesActive && !matchesConfigured) {
                throw new AssistantFailure(409, "EMBEDDING_MODEL_MISMATCH",
                        "Model embedding không khớp cấu hình hiện hành.");
            }
            int expectedDims = matchesActive ? activeDims : properties.getEmbeddingDimensions();
            if (embeddings.vectors().size() != chunks.size()) {
                throw new AssistantFailure(409, "EMBEDDING_COUNT_MISMATCH",
                        "Số lượng vector embedding không khớp số đoạn văn bản.");
            }
            for (Chunk c : chunks) {
                try {
                    EmbeddingService.validateEncodedVector(embeddings.vectors().get(c.id()), expectedDims);
                } catch (EmbeddingProviderException e) {
                    throw new AssistantFailure(409, e.code, "Vector embedding không hợp lệ.");
                }
            }
        } else if (hybridRequired) {
            String code = AssistantMonitoringService.safeCode(embeddings == null ? null : embeddings.errorCode(),
                    "EMBEDDING_FAILED");
            throw new AssistantFailure(409, code, "Không thể tạo vector embedding hợp lệ cho toàn bộ đoạn văn bản.");
        }
    }

    public void fail(Index job, String code) {
        fail(job, code, Instant.now(), 0, 0);
    }

    void fail(Index job, String code, Instant startedAt, int succeededChunks, int failedChunks) {
        String safeCode = AssistantMonitoringService.safeCode(code, "UNKNOWN_ERROR");
        boolean retry = isRetryableError(safeCode) && job.attempts() < 3;
        String nextStatus = retry ? "QUEUED" : "INDEX_FAILED";
        long backoffSeconds = computeBackoffSeconds(job.attempts());
        int updated = store.update(
                "update assistant_indexes set status=?,error_code=?,next_attempt_at=?,finished_at=?,claim_token=null where id=? and claim_token=?",
                nextStatus, safeCode, LocalDateTime.now().plusSeconds(backoffSeconds),
                LocalDateTime.now(), job.id(), job.claimToken());
        if (updated > 0 && !retry) {
            String metricStatus = "NO_CHUNKS".equals(safeCode) ? "NO_CHUNKS" : "INDEX_FAILED";
            monitoring.recordIndex(metricStatus, job.id(), job.documentId(), startedAt, Instant.now(), succeededChunks,
                    failedChunks, safeCode);
        }
    }

    public static boolean isRetryableError(String code) {
        return code != null && RETRYABLE_ERROR_CODES.contains(code);
    }

    public static long computeBackoffSeconds(int attempt) {
        int clamped = Math.max(1, Math.min(attempt, 5));
        return (long) (15 * Math.pow(3, clamped - 1));
    }

    /**
     * Khi khóa OpenAI API đã được khắc phục/nạp lại hợp lệ, tự động đưa các chỉ mục
     * từng bị dừng do EMBEDDING_AUTH
     * trở lại hàng đợi QUEUED để lập chỉ mục hoàn chỉnh.
     */
    public int requeueAuthFailedIndexes() {
        return store.update("""
                update assistant_indexes
                set status='QUEUED', error_code=null, attempts=0, next_attempt_at=?, finished_at=null, claim_token=null
                where status in ('INDEX_FAILED','FAILED') and error_code='EMBEDDING_AUTH'
                """, LocalDateTime.now());
    }

    private boolean isHybridEmbeddingRequired() {
        return properties.isEmbeddingEnabled() && "HYBRID".equalsIgnoreCase(properties.getRetrievalMode());
    }

    private boolean isUpToDateReadyIndex(Index index, boolean hybridRequired) {
        if (!"READY".equals(index.status()) || index.partialContent() || index.chunkCount() <= 0)
            return false;
        if (!hybridRequired)
            return algorithm(properties).equals(index.algorithm());
        return hasCompatibleEmbedding(index);
    }

    /**
     * Xác minh vector của generation tương thích hoàn toàn với không gian embedding
     * OpenAI hiện hành:
     * cùng provider (mã hóa trong verified algorithm), cùng model, cùng số chiều và
     * đủ số vector cho mọi chunk.
     */
    public boolean hasCompatibleEmbedding(Index index) {
        if (index == null || !"READY".equals(index.status()) || index.partialContent() || index.chunkCount() <= 0)
            return false;
        if (!algorithm(properties).equals(index.algorithm()))
            return false;
        if (!"READY".equals(index.embeddingStatus()))
            return false;
        String activeModel = expectedEmbeddingModel();
        int activeDims = expectedEmbeddingDimensions();
        if (Objects.equals(index.embeddingModel(), activeModel)) {
            return store.count(
                    "select count(*) from assistant_chunk_embeddings where index_id=? and model=? and dimensions=?",
                    index.id(), activeModel, activeDims) == index.chunkCount();
        }
        if (Objects.equals(index.embeddingModel(), properties.getEmbeddingModel())) {
            return store.count(
                    "select count(*) from assistant_chunk_embeddings where index_id=? and model=? and dimensions=?",
                    index.id(), properties.getEmbeddingModel(), properties.getEmbeddingDimensions()) == index.chunkCount();
        }
        return false;
    }

    static boolean isV4TextIndex(Index index) {
        return index != null && index.algorithm() != null && index.algorithm().startsWith(ALGORITHM_PREFIX);
    }

    public static String retrievalMode(Index index) {
        return "READY".equals(index.embeddingStatus()) ? "HYBRID" : "KEYWORD_FALLBACK";
    }

    /**
     * Provider (openai), model and dimension are part of the generation identity,
     * so legacy or mismatched vectors require reindex.
     */
    public static String algorithm(AssistantProperties properties) {
        String identity = "openai:" + properties.getEmbeddingModel().strip().toLowerCase(Locale.ROOT) + ":"
                + properties.getEmbeddingDimensions();
        String digest = AssistantAccessPolicy.hash(identity).substring(0, 10);
        return VERIFIED_EMBEDDING_PREFIX + digest;
    }
}
