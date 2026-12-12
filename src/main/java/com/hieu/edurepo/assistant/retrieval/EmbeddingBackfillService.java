package com.hieu.edurepo.assistant.retrieval;

import com.hieu.edurepo.assistant.cache.AiResponseCacheService;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.dto.AssistantData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Hardened Local Embedding Backfill Service (Priority #1).
 * <ul>
 *   <li>Only backfills genuinely missing or mismatched chunk embeddings (never overwrites valid vectors).</li>
 *   <li>Supports persistent checkpointing ({@code artifacts/backfill-checkpoint.json}), pause/resume,
 *       bounded retry (max 3 attempts with exponential backoff), and restart recovery.</li>
 *   <li>Provides {@link #verifyIntegrity()} checking chunkId / indexId / documentId / model / dimensions consistency.</li>
 *   <li>Invalidates stale shared cache entries for updated documents.</li>
 * </ul>
 */
@Service
public class EmbeddingBackfillService {

    private static final Logger log = LoggerFactory.getLogger(EmbeddingBackfillService.class);
    private static final int JDBC_BATCH_SIZE = 500;
    private static final int MAX_RETRIES_PER_INDEX = 3;
    private static final Path CHECKPOINT_FILE = Path.of("artifacts", "backfill-checkpoint.json");

    public record BackfillStatus(
            String activeModel,
            int activeDimensions,
            long totalReadyDocs,
            long compatibleReadyDocs,
            long missingOrMismatchedDocs,
            long totalReadyChunks,
            long compatibleChunks,
            long missingOrMismatchedChunks,
            double coveragePercent,
            boolean paused,
            Map<String, Long> chunksByModel
    ) {}

    public record IntegrityAudit(
            boolean healthy,
            String activeModel,
            int activeDimensions,
            long totalReadyDocs,
            long totalReadyChunks,
            long validLocalEmbeddings,
            long missingEmbeddings,
            long orphanEmbeddings,
            long mismatchedGenerationEmbeddings,
            long duplicateEmbeddingChunkIds,
            double coveragePercent,
            String checkedAt
    ) {}

    public record BackfillResult(
            String activeModel,
            int activeDimensions,
            int processedIndexes,
            int succeededIndexes,
            int skippedValidIndexes,
            int failedIndexes,
            long vectorsUpserted,
            long durationMs,
            double coverageBeforePercent,
            double coverageAfterPercent,
            boolean stoppedByPause,
            String completedAt
    ) {}

    private final AssistantStore store;
    private final EmbeddingService embeddingService;
    private final AssistantProperties properties;
    private final TransactionTemplate tx;
    private final AtomicBoolean paused = new AtomicBoolean(false);
    @Autowired(required = false)
    private AiResponseCacheService aiResponseCache;

    @Autowired
    public EmbeddingBackfillService(
            AssistantStore store,
            EmbeddingService embeddingService,
            AssistantProperties properties,
            PlatformTransactionManager txManager
    ) {
        this.store = store;
        this.embeddingService = embeddingService;
        this.properties = properties;
        this.tx = new TransactionTemplate(txManager);
    }

    public boolean isPaused() {
        return paused.get();
    }

    public void pauseBackfill() {
        paused.set(true);
        saveCheckpoint("PAUSED", null, 0, 0);
    }

    public void resumeBackfill() {
        paused.set(false);
        saveCheckpoint("RUNNING", null, 0, 0);
    }

    public BackfillStatus getStatus() {
        String activeModel = embeddingService.activeModel();
        int activeDims = embeddingService.activeDimensions();
        String currentAlgo = AssistantIndexService.algorithm(properties);

        long totalReadyDocs = store.count("""
                select count(distinct i.document_id)
                from assistant_indexes i
                join documents d on d.id = i.document_id
                where d.status='PUBLISHED' and i.scope_type='PUBLIC' and i.status='READY' and i.chunk_count > 0
                """);
        long compatibleDocs = store.count("""
                select count(distinct i.document_id)
                from assistant_indexes i
                join documents d on d.id = i.document_id
                where d.status='PUBLISHED' and i.scope_type='PUBLIC' and i.status='READY' and i.chunk_count > 0
                  and i.algorithm=? and i.embedding_status='READY' and i.embedding_model=?
                  and (select count(*) from assistant_chunk_embeddings e
                       where e.index_id = i.id and e.model=? and e.dimensions=?) = i.chunk_count
                """, currentAlgo, activeModel, activeModel, activeDims);
        long totalReadyChunks = store.count("""
                select count(*)
                from assistant_chunks c
                join assistant_indexes i on i.id = c.index_id
                join documents d on d.id = i.document_id
                where d.status='PUBLISHED' and i.scope_type='PUBLIC' and i.status='READY'
                """);
        long compatibleChunks = store.count("""
                select count(*)
                from assistant_chunk_embeddings e
                join assistant_indexes i on i.id = e.index_id
                join documents d on d.id = i.document_id
                where d.status='PUBLISHED' and i.scope_type='PUBLIC' and i.status='READY'
                  and e.model=? and e.dimensions=?
                """, activeModel, activeDims);

        Map<String, Long> byModel = new LinkedHashMap<>();
        store.query("""
                select coalesce(e.model, 'MISSING_NONE') as emb_model, count(*) as cnt
                from assistant_chunks c
                join assistant_indexes i on i.id = c.index_id
                join documents d on d.id = i.document_id
                left join assistant_chunk_embeddings e on e.chunk_id = c.id and e.index_id = c.index_id
                where d.status='PUBLISHED' and i.scope_type='PUBLIC' and i.status='READY'
                group by coalesce(e.model, 'MISSING_NONE')
                order by cnt desc
                """, (r, n) -> {
            byModel.put(r.getString("emb_model"), r.getLong("cnt"));
            return null;
        });

        double pct = totalReadyChunks > 0
                ? Math.round((compatibleChunks * 10000.0) / totalReadyChunks) / 100.0
                : 100.0;
        return new BackfillStatus(
                activeModel,
                activeDims,
                totalReadyDocs,
                compatibleDocs,
                Math.max(0, totalReadyDocs - compatibleDocs),
                totalReadyChunks,
                compatibleChunks,
                Math.max(0, totalReadyChunks - compatibleChunks),
                pct,
                paused.get(),
                byModel
        );
    }

    /**
     * Full referential and model/dimension integrity audit across READY generations.
     */
    public IntegrityAudit verifyIntegrity() {
        String activeModel = embeddingService.activeModel();
        int activeDims = embeddingService.activeDimensions();

        long totalReadyDocs = store.count("""
                select count(distinct i.document_id) from assistant_indexes i
                join documents d on d.id = i.document_id
                where d.status='PUBLISHED' and i.scope_type='PUBLIC' and i.status='READY' and i.chunk_count > 0
                """);
        long totalReadyChunks = store.count("""
                select count(*) from assistant_chunks c
                join assistant_indexes i on i.id = c.index_id
                join documents d on d.id = i.document_id
                where d.status='PUBLISHED' and i.scope_type='PUBLIC' and i.status='READY'
                """);
        long validLocal = store.count("""
                select count(*) from assistant_chunk_embeddings e
                join assistant_chunks c on c.id = e.chunk_id and c.index_id = e.index_id
                join assistant_indexes i on i.id = c.index_id
                join documents d on d.id = i.document_id
                where d.status='PUBLISHED' and i.scope_type='PUBLIC' and i.status='READY'
                  and e.model=? and e.dimensions=?
                """, activeModel, activeDims);
        long missing = store.count("""
                select count(*) from assistant_chunks c
                join assistant_indexes i on i.id = c.index_id
                join documents d on d.id = i.document_id
                left join assistant_chunk_embeddings e on e.chunk_id = c.id and e.index_id = c.index_id
                where d.status='PUBLISHED' and i.scope_type='PUBLIC' and i.status='READY'
                  and (e.chunk_id is null or e.model <> ? or e.dimensions <> ?)
                """, activeModel, activeDims);
        long orphans = store.count("""
                select count(*) from assistant_chunk_embeddings e
                left join assistant_chunks c on c.id = e.chunk_id
                where c.id is null
                """);
        long mismatchedGen = store.count("""
                select count(*) from assistant_chunk_embeddings e
                join assistant_chunks c on c.id = e.chunk_id
                where e.index_id <> c.index_id
                """);
        long dupEmb = store.count("""
                select count(*) from (
                    select chunk_id from assistant_chunk_embeddings group by chunk_id having count(*) > 1
                ) t
                """);

        double pct = totalReadyChunks > 0
                ? Math.round((validLocal * 10000.0) / totalReadyChunks) / 100.0
                : 100.0;
        boolean healthy = missing == 0 && orphans == 0 && mismatchedGen == 0 && dupEmb == 0 && validLocal == totalReadyChunks;
        return new IntegrityAudit(
                healthy, activeModel, activeDims, totalReadyDocs, totalReadyChunks, validLocal,
                missing, orphans, mismatchedGen, dupEmb, pct, Instant.now().toString()
        );
    }

    /**
     * Backfills ONLY missing or mismatched chunk vectors across READY PUBLISHED documents.
     * Already-valid local vectors are NEVER overwritten. Respects pause/resume and writes checkpoints.
     */
    public BackfillResult backfillAllMissingOrMismatched(int maxIndexes) {
        long started = System.currentTimeMillis();
        BackfillStatus before = getStatus();
        String activeModel = embeddingService.activeModel();
        int activeDims = embeddingService.activeDimensions();
        String currentAlgo = AssistantIndexService.algorithm(properties);

        record TargetIdx(String indexId, long documentId) {}
        List<TargetIdx> targets = store.query("""
                select i.id, i.document_id
                from assistant_indexes i
                join documents d on d.id = i.document_id
                where d.status='PUBLISHED' and i.scope_type='PUBLIC' and i.status='READY' and i.chunk_count > 0
                  and (
                      i.embedding_model is null
                      or i.embedding_model <> ?
                      or i.embedding_status <> 'READY'
                      or i.algorithm <> ?
                      or (select count(*) from assistant_chunk_embeddings e
                          where e.index_id = i.id and e.model=? and e.dimensions=?) < i.chunk_count
                  )
                order by i.document_id asc
                """, (r, n) -> new TargetIdx(r.getString("id"), r.getLong("document_id")),
                activeModel, currentAlgo, activeModel, activeDims);

        int skippedValid = (int) Math.max(0, before.totalReadyDocs() - targets.size());
        if (maxIndexes > 0 && targets.size() > maxIndexes) {
            targets = targets.subList(0, maxIndexes);
        }

        int succeeded = 0;
        int failed = 0;
        long totalVectors = 0;
        boolean stoppedByPause = false;

        for (TargetIdx t : targets) {
            if (paused.get() || Thread.currentThread().isInterrupted()) {
                stoppedByPause = true;
                saveCheckpoint("PAUSED", t.indexId(), succeeded, totalVectors);
                break;
            }
            boolean ok = false;
            for (int attempt = 1; attempt <= MAX_RETRIES_PER_INDEX; attempt++) {
                try {
                    int upserted = backfillMissingChunksInIndex(t.indexId(), activeModel, activeDims, currentAlgo);
                    succeeded++;
                    totalVectors += upserted;
                    if (upserted > 0 && aiResponseCache != null) {
                        try {
                            aiResponseCache.invalidateByDocumentId(t.documentId(), "EMBEDDING_BACKFILLED");
                        } catch (RuntimeException ignored) {}
                    }
                    ok = true;
                    saveCheckpoint("RUNNING", t.indexId(), succeeded, totalVectors);
                    break;
                } catch (Exception ex) {
                    log.warn("Embedding backfill attempt {}/{} failed for indexRef={}: {}",
                            attempt, MAX_RETRIES_PER_INDEX,
                            AssistantMonitoringService.safeId(t.indexId()), ex.getClass().getSimpleName());
                    if (attempt < MAX_RETRIES_PER_INDEX) {
                        try { Thread.sleep(250L * attempt); } catch (InterruptedException ie) {
                            Thread.currentThread().interrupt();
                            break;
                        }
                    }
                }
            }
            if (!ok) failed++;
        }

        if (!stoppedByPause) {
            saveCheckpoint("COMPLETED", null, succeeded, totalVectors);
        }

        BackfillStatus after = getStatus();
        long elapsed = System.currentTimeMillis() - started;
        log.info("Embedding backfill completed: model={} dims={} processed={} ok={} skippedValid={} fail={} vectors={} coverage={}%->{}% durationMs={}",
                activeModel, activeDims, targets.size(), succeeded, skippedValid, failed, totalVectors,
                before.coveragePercent(), after.coveragePercent(), elapsed);

        return new BackfillResult(
                activeModel,
                activeDims,
                targets.size(),
                succeeded,
                skippedValid,
                failed,
                totalVectors,
                elapsed,
                before.coveragePercent(),
                after.coveragePercent(),
                stoppedByPause,
                Instant.now().toString()
        );
    }

    /**
     * Only embeds chunks that do NOT already have a valid (activeModel, activeDims) vector.
     */
    private int backfillMissingChunksInIndex(String indexId, String activeModel, int activeDims, String currentAlgo) {
        List<AssistantData.Chunk> missingChunks = store.query("""
                select c.*
                from assistant_chunks c
                left join assistant_chunk_embeddings e
                  on e.chunk_id = c.id and e.index_id = c.index_id and e.model = ? and e.dimensions = ?
                where c.index_id = ? and e.chunk_id is null
                order by c.ordinal asc
                """, AssistantStore.CHUNK, activeModel, activeDims, indexId);

        record VecEntry(String chunkId, byte[] vec) {}
        List<VecEntry> entries = new ArrayList<>(missingChunks.size());

        if (!missingChunks.isEmpty()) {
            EmbeddingService.Outcome outcome = embeddingService.documents(missingChunks);
            if (!"READY".equals(outcome.status()) || outcome.vectors().size() != missingChunks.size()) {
                throw new IllegalStateException("Embedding failed for index " + indexId + ": " + outcome.errorCode());
            }
            for (var c : missingChunks) {
                byte[] v = outcome.vectors().get(c.id());
                if (v == null || v.length != activeDims * Float.BYTES) {
                    throw new IllegalStateException("Invalid vector size for chunk " + c.id());
                }
                entries.add(new VecEntry(c.id(), v));
            }
        }

        tx.executeWithoutResult(status -> {
            if (!entries.isEmpty()) {
                store.jdbc().batchUpdate("""
                        insert into assistant_chunk_embeddings (chunk_id, index_id, model, dimensions, vector_data)
                        values (?,?,?,?,?)
                        on duplicate key update
                            model = values(model),
                            dimensions = values(dimensions),
                            vector_data = values(vector_data)
                        """, entries, JDBC_BATCH_SIZE, (ps, row) -> {
                    ps.setString(1, row.chunkId());
                    ps.setString(2, indexId);
                    ps.setString(3, activeModel);
                    ps.setInt(4, activeDims);
                    ps.setBytes(5, row.vec());
                });
            }
            store.update("""
                    update assistant_indexes
                    set embedding_status='READY',
                        embedding_model=?,
                        embedding_error_code=null,
                        algorithm=?
                    where id=? and status='READY'
                    """, activeModel, currentAlgo, indexId);
        });
        return entries.size();
    }

    private void saveCheckpoint(String state, String lastIndexId, int completedCount, long vectorsUpserted) {
        try {
            if (CHECKPOINT_FILE.getParent() != null) {
                Files.createDirectories(CHECKPOINT_FILE.getParent());
            }
            String json = "{\"state\":\"" + state + "\",\"lastIndexRef\":\""
                    + AssistantMonitoringService.safeId(lastIndexId)
                    + "\",\"completedIndexes\":" + completedCount
                    + ",\"vectorsUpserted\":" + vectorsUpserted
                    + ",\"updatedAt\":\"" + Instant.now() + "\"}\n";
            Files.writeString(CHECKPOINT_FILE, json, StandardCharsets.UTF_8);
        } catch (Exception ignored) {}
    }
}
