package com.hieu.edurepo.assistant;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import static com.hieu.edurepo.assistant.AssistantData.*;

/**
 * Quản lý generation index và durable job xử lý tài liệu.
 * Job có trạng thái, attempts, lease và claim token để phục hồi sau restart
 * và tránh hai worker xử lý trùng cùng một generation.
 */
@Service
public class AssistantIndexService {
    static final String ALGORITHM_PREFIX="hybrid-v4-pdfbox-openai-";
    static final String VERIFIED_EMBEDDING_PREFIX=ALGORITHM_PREFIX+"emb-";
    private final AssistantStore store;
    private final AssistantAccessPolicy access;
    private final AssistantProperties properties;
    private final TransactionTemplate tx;
    private final AssistantMonitoringService monitoring;

    public AssistantIndexService(AssistantStore store,AssistantAccessPolicy access,AssistantProperties properties,PlatformTransactionManager manager) {
        this(store,access,properties,manager,AssistantMonitoringService.noop());
    }

    @Autowired
    public AssistantIndexService(AssistantStore store,AssistantAccessPolicy access,AssistantProperties properties,
                                 PlatformTransactionManager manager,
                                 @Autowired(required = false) AssistantMonitoringService monitoring) {
        this.store=store;this.access=access;this.properties=properties;this.tx=new TransactionTemplate(manager);
        this.monitoring=monitoring!=null?monitoring:AssistantMonitoringService.noop();
    }

    public Index enqueue(long documentId,boolean force) {
        return enqueue(documentId,force,"PUBLIC");
    }
    public Index enqueueReview(long documentId) {
        return enqueue(documentId,false,"REVIEW_PRIVATE");
    }
    public void invalidateReview(long documentId) {
        store.update("update assistant_indexes set status='SUPERSEDED' where document_id=? and scope_type='REVIEW_PRIVATE' and status='READY'",documentId);
    }
    private Index enqueue(long documentId,boolean force,String scope) {
        // Tạo hoặc tái sử dụng generation theo fingerprint. Việc khóa document
        // làm cho hai request publish/reindex đồng thời không tạo job mơ hồ.
        if(!properties.isEnabled()) throw new AssistantFailure(503,"DISABLED","Chatbot đang tắt.");
        return tx.execute(status->{
            store.jdbc().queryForObject("select id from documents where id=? for update",Long.class,documentId);
            var doc="REVIEW_PRIVATE".equals(scope)?access.reviewDocument(documentId):access.document(documentId);
            String algorithm="REVIEW_PRIVATE".equals(scope)?"review-private-v1":algorithm(properties);
            var existing=store.query("select * from assistant_indexes where document_id=? and fingerprint=? and algorithm=? and scope_type=? order by created_at desc limit 1",
                AssistantStore.INDEX,documentId,doc.fingerprint(),algorithm,scope);
            if(!existing.isEmpty()) {
                var index=existing.getFirst();
                if(Set.of("QUEUED","PROCESSING").contains(index.status()) || (!force && "READY".equals(index.status()))) return index;
            }
            String id=UUID.randomUUID().toString();
            store.update("""
                insert into assistant_indexes (id,document_id,version_id,fingerprint,file_path,file_name,version_number,
                algorithm,scope_type,status,next_attempt_at,created_at) values (?,?,?,?,?,?,?,?,?,?,?,?)
                """,id,documentId,doc.versionId(),doc.fingerprint(),doc.filePath(),doc.fileName(),doc.versionNumber(),
                algorithm,scope,"QUEUED",LocalDateTime.now(),LocalDateTime.now());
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
                (r,n)->r.getLong("id")));
    }

    record ReindexTarget(long id, String fingerprint, String indexId, String indexStatus) {}

    String reindexConfiguration() {
        return algorithm(properties) + ":" + isHybridEmbeddingRequired();
    }

    List<ReindexTarget> reindexTargets(String scope, Long targetId, boolean lock) {
        String query = targetId == null
                ? "select id from documents where status='PUBLISHED' order by id"
                : "select id from documents where status='PUBLISHED' and id=?";
        List<Long> ids = store.query(query + (lock ? " for update" : ""), (r,n)->r.getLong("id"),
                targetId == null ? new Object[0] : new Object[]{targetId});
        var targets = new ArrayList<ReindexTarget>();
        for (long id : ids) {
            DocumentInfo document;
            try {
                document = access.document(id);
            } catch (AssistantFailure unavailable) {
                if (targetId != null && !lock) throw unavailable;
                continue;
            }
            var rows = store.query("""
                select * from assistant_indexes where scope_type='PUBLIC' and document_id=? and fingerprint=? and algorithm=?
                order by created_at desc, id desc limit 1
                """ + (lock ? " for update" : ""), AssistantStore.INDEX, id, document.fingerprint(), algorithm(properties));
            Index latest = rows.isEmpty() ? null : rows.getFirst();
            if (latest != null && (Set.of("QUEUED","PROCESSING").contains(latest.status())
                    || ("STALE".equals(scope) && isUpToDateReadyIndex(latest, isHybridEmbeddingRequired())))) continue;
            targets.add(new ReindexTarget(id, document.fingerprint(), latest == null ? "" : latest.id(),
                    latest == null ? "NOT_INDEXED" : latest.status()));
        }
        return List.copyOf(targets);
    }

    ReindexBatchResult enqueueConfirmed(String scope, List<ReindexTarget> targets) {
        return enqueueBatch(!"STALE".equals(scope), targets.stream().map(ReindexTarget::id).toList());
    }

    private ReindexBatchResult enqueueBatch(boolean forceAll, List<Long> publishedIds) {
        if(!properties.isEnabled()) throw new AssistantFailure(503,"DISABLED","Chatbot đang tắt.");
        String algorithm=algorithm(properties);
        boolean hybridRequired=isHybridEmbeddingRequired();
        int enqueued=0,alreadyActive=0,skipped=0;
        var queuedDocumentIds=new ArrayList<Long>();
        for(long docId:publishedIds) {
            DocumentInfo doc;
            try {
                doc=access.document(docId);
            } catch(AssistantFailure e) {
                skipped++;
                continue;
            }
            var latestList=store.query("select * from assistant_indexes where document_id=? and fingerprint=? and algorithm=? and scope_type='PUBLIC' order by created_at desc limit 1",
                AssistantStore.INDEX,docId,doc.fingerprint(),algorithm);
            Index latest=latestList.isEmpty()?null:latestList.getFirst();
            if(latest!=null && Set.of("QUEUED","PROCESSING").contains(latest.status())) {
                alreadyActive++;
                continue;
            }
            if(!forceAll && latest!=null && isUpToDateReadyIndex(latest,hybridRequired)) {
                skipped++;
                continue;
            }
            Index job=enqueue(docId,true);
            if("QUEUED".equals(job.status()) && (latest==null || !job.id().equals(latest.id()))) {
                enqueued++;
                queuedDocumentIds.add(docId);
            } else if(Set.of("QUEUED","PROCESSING").contains(job.status())) {
                alreadyActive++;
            } else {
                skipped++;
            }
        }
        return new ReindexBatchResult(forceAll?"ALL":"STALE_OR_FAILED",publishedIds.size(),enqueued,alreadyActive,
            skipped,algorithm,List.copyOf(queuedDocumentIds));
    }

    public IndexCorpusSummary corpusSummary() {
        String algorithm=algorithm(properties);
        boolean hybridRequired=isHybridEmbeddingRequired();
        List<Long> publishedIds=store.query("select id from documents where status='PUBLISHED' order by id",
            (r,n)->r.getLong("id"));
        long ready=0,processing=0,queued=0,failed=0,staleOrUnindexed=0,hybridReady=0,keywordFallback=0;
        for(long docId:publishedIds) {
            DocumentInfo doc;
            try {
                doc=access.document(docId);
            } catch(AssistantFailure e) {
                staleOrUnindexed++;
                continue;
            }
            if(hasProcessingIndex(docId)) {
                processing++;
                continue;
            }
            var latestList=store.query("select * from assistant_indexes where document_id=? and fingerprint=? and algorithm=? and scope_type='PUBLIC' order by created_at desc limit 1",
                AssistantStore.INDEX,docId,doc.fingerprint(),algorithm);
            if(latestList.isEmpty()) {
                var legacyV4=store.query("select * from assistant_indexes where document_id=? and fingerprint=? and scope_type='PUBLIC' and status='READY' and partial_content=false and chunk_count>0 and algorithm like ? order by created_at desc limit 1",
                    AssistantStore.INDEX,docId,doc.fingerprint(),ALGORITHM_PREFIX+"%");
                if(!legacyV4.isEmpty()) {
                    if(hybridRequired) {
                        staleOrUnindexed++;
                        keywordFallback++;
                    } else {
                        ready++;
                        keywordFallback++;
                    }
                    continue;
                }
                staleOrUnindexed++;
                continue;
            }
            Index latest=latestList.getFirst();
            switch(latest.status()) {
                case "READY" -> {
                    if(latest.partialContent() || latest.chunkCount()<=0) {
                        staleOrUnindexed++;
                    } else if(hasCompatibleEmbedding(latest)) {
                        ready++;
                        hybridReady++;
                    } else if(hybridRequired) {
                        staleOrUnindexed++;
                        keywordFallback++;
                    } else {
                        ready++;
                        keywordFallback++;
                    }
                }
                case "PROCESSING" -> processing++;
                case "QUEUED" -> queued++;
                case "INDEX_FAILED","FAILED" -> failed++;
                default -> staleOrUnindexed++;
            }
        }
        String overall;
        if(publishedIds.isEmpty()) overall="EMPTY";
        else if(processing>0 || queued>0) overall="PROCESSING";
        else if(failed>0 || staleOrUnindexed>0) overall="DEGRADED";
        else overall="READY";
        return new IndexCorpusSummary(overall,algorithm,publishedIds.size(),ready,processing,queued,failed,
            staleOrUnindexed,hybridReady,keywordFallback);
    }

    public boolean hasProcessingIndex(long documentId) {
        return store.count("select count(*) from assistant_indexes where document_id=? and scope_type='PUBLIC' and status='PROCESSING'",documentId)>0;
    }

    public boolean isCurrentActive(Index index) {
        if(index==null || !"PUBLIC".equals(index.scopeType()) || !"READY".equals(index.status())) return false;
        String currentAlgorithm=algorithm(properties);
        boolean exactAlgo=currentAlgorithm.equals(index.algorithm());
        boolean legacyV4=!exactAlgo && isV4TextIndex(index);
        if(!exactAlgo && !legacyV4) return false;
        if(!access.current(index)) return false;
        if(hasProcessingIndex(index.documentId())) return false;
        if(exactAlgo) {
            var latest=store.query("select id from assistant_indexes where document_id=? and fingerprint=? and algorithm=? and scope_type='PUBLIC' and status='READY' order by created_at desc limit 1",
                (r,n)->r.getString("id"),index.documentId(),index.fingerprint(),currentAlgorithm);
            return !latest.isEmpty() && index.id().equals(latest.getFirst());
        }
        long hasCurrentReady=store.count("select count(*) from assistant_indexes where document_id=? and fingerprint=? and algorithm=? and scope_type='PUBLIC' and status='READY'",
            index.documentId(),index.fingerprint(),currentAlgorithm);
        if(hasCurrentReady>0) return false;
        var latestLegacy=store.query("select id from assistant_indexes where document_id=? and fingerprint=? and scope_type='PUBLIC' and status='READY' and algorithm like ? order by created_at desc limit 1",
            (r,n)->r.getString("id"),index.documentId(),index.fingerprint(),ALGORITHM_PREFIX+"%");
        return !latestLegacy.isEmpty() && index.id().equals(latestLegacy.getFirst());
    }

    public Index ready(long documentId) {
        var doc=access.document(documentId);
        if(hasProcessingIndex(documentId)) {
            throw new AssistantFailure(409,"INDEX_PROCESSING","Tài liệu đang được lập lại chỉ mục. Vui lòng thử lại sau.");
        }
        String currentAlgorithm=algorithm(properties);
        var latestList=store.query("select * from assistant_indexes where document_id=? and fingerprint=? and algorithm=? and scope_type='PUBLIC' order by created_at desc limit 1",
            AssistantStore.INDEX,documentId,doc.fingerprint(),currentAlgorithm);
        if(latestList.isEmpty()) {
            throw new AssistantFailure(409,"INDEX_NOT_READY","Tài liệu chưa sẵn sàng. Hãy đợi xử lý hoặc nhờ quản trị viên lập lại chỉ mục.");
        }
        Index latest=latestList.getFirst();
        if("READY".equals(latest.status())) return latest;
        if("INDEX_FAILED".equals(latest.status()) || "FAILED".equals(latest.status())) {
            throw new AssistantFailure(409,"INDEX_FAILED","Chỉ mục tài liệu gặp lỗi. Quản trị viên cần lập lại chỉ mục.");
        }
        if("QUEUED".equals(latest.status())) {
            var priorReady=store.query("select * from assistant_indexes where document_id=? and fingerprint=? and algorithm=? and scope_type='PUBLIC' and status='READY' order by created_at desc limit 1",
                AssistantStore.INDEX,documentId,doc.fingerprint(),currentAlgorithm);
            if(!priorReady.isEmpty()) return priorReady.getFirst();
        }
        throw new AssistantFailure(409,"INDEX_NOT_READY","Tài liệu chưa sẵn sàng. Hãy đợi xử lý hoặc nhờ quản trị viên lập lại chỉ mục.");
    }

    public IndexStatus status(long documentId) {
        var doc=access.document(documentId);
        if(hasProcessingIndex(documentId)) {
            return new IndexStatus("PROCESSING",null,0,false,"KEYWORD_FALLBACK");
        }
        var found=store.query("select * from assistant_indexes where document_id=? and fingerprint=? and algorithm=? and scope_type='PUBLIC' order by created_at desc limit 1",
            AssistantStore.INDEX,documentId,doc.fingerprint(),algorithm(properties));
        if(found.isEmpty()) {
            var legacyV4=store.query("select * from assistant_indexes where document_id=? and fingerprint=? and scope_type='PUBLIC' and status='READY' and partial_content=false and chunk_count>0 and algorithm like ? order by created_at desc limit 1",
                AssistantStore.INDEX,documentId,doc.fingerprint(),ALGORITHM_PREFIX+"%");
            if(!legacyV4.isEmpty()) {
                Index legacy=legacyV4.getFirst();
                String code=isHybridEmbeddingRequired()?"EMBEDDING_REINDEX_REQUIRED":legacy.errorCode();
                return new IndexStatus(legacy.status(),code,legacy.chunkCount(),legacy.partialContent(),"KEYWORD_FALLBACK");
            }
            return new IndexStatus("NOT_INDEXED",null,0,false,"KEYWORD_FALLBACK");
        }
        Index i=found.getFirst();
        boolean compatible=hasCompatibleEmbedding(i);
        String retrieval="READY".equals(i.status()) && compatible ? "HYBRID" : "KEYWORD_FALLBACK";
        String code=i.errorCode();
        if("READY".equals(i.status()) && !compatible && isHybridEmbeddingRequired() && (code==null || code.isBlank())) {
            code="EMBEDDING_REINDEX_REQUIRED";
        }
        return new IndexStatus(i.status(),code,i.chunkCount(),i.partialContent(),retrieval);
    }

    Index claim() {
        // Thu hồi lease hết hạn trước khi lấy job mới. Claim token phân biệt
        // worker hiện tại với worker cũ đã bị treo.
        Index claimed=tx.execute(status->{
            LocalDateTime now=LocalDateTime.now();
            store.update("update assistant_indexes set status='INDEX_FAILED',error_code='JOB_EXPIRED',claim_token=null,finished_at=? where status='PROCESSING' and lease_until<? and attempts>=3",now,now);
            var jobs=store.query("""
                select * from assistant_indexes where (status='QUEUED' and next_attempt_at<=?)
                or (status='PROCESSING' and lease_until<? and attempts<3) order by created_at limit 1 for update
                """,AssistantStore.INDEX,now,now);
            if(jobs.isEmpty()) return null;
            String token=UUID.randomUUID().toString(), id=jobs.getFirst().id();
            store.update("update assistant_indexes set status='PROCESSING',attempts=attempts+1,claim_token=?,lease_until=? where id=?",
                token,now.plusSeconds(properties.getExtractionSeconds()+60),id);
            return store.index(id);
        });
        if(claimed!=null) {
            monitoring.recordIndex("PROCESSING",claimed.id(),claimed.documentId(),Instant.now(),null,0,0,"NONE");
        }
        return claimed;
    }

    void complete(Index job,List<Chunk> chunks,boolean partial) {
        complete(job,chunks,partial,EmbeddingService.Outcome.fallback("EMBEDDING_NOT_ATTEMPTED"),Instant.now());
    }

    void complete(Index job,List<Chunk> chunks,boolean partial,EmbeddingService.Outcome embeddings) {
        complete(job,chunks,partial,embeddings,Instant.now());
    }

    void complete(Index job,List<Chunk> chunks,boolean partial,EmbeddingService.Outcome embeddings,Instant startedAt) {
        // Chỉ worker còn claim token hợp lệ mới được ghi chunk và chuyển READY.
        // Kiểm tra current lần cuối để không đưa nội dung cũ vào phục vụ mới.
        boolean committed=Boolean.TRUE.equals(tx.execute(status->{
            var claimed=store.query("select * from assistant_indexes where id=? and claim_token=? and status='PROCESSING' for update",
                AssistantStore.INDEX,job.id(),job.claimToken());
            if(claimed.isEmpty()) return false;
            access.requireCurrent(job);
            if ("REVIEW_PRIVATE".equals(job.scopeType()) && !access.reviewFileChecksumMatches(job.documentId()))
                throw new AssistantFailure(409,"CHECKSUM_MISMATCH","Tệp tài liệu đã thay đổi.");
            EmbeddingService.Outcome effectiveEmbeddings=embeddings!=null?embeddings:EmbeddingService.Outcome.fallback("EMBEDDING_NOT_ATTEMPTED");
            validateChunksAndEmbeddings(job,chunks,effectiveEmbeddings);
            // Xóa sạch mọi bản ghi còn sót của chính generation này trước khi ghi mới để không trộn chunk.
            store.update("delete from assistant_chunk_embeddings where index_id=?",job.id());
            store.update("delete from assistant_terms where index_id=?",job.id());
            store.update("delete from assistant_chunks where index_id=?",job.id());
            String declaredLanguage = store.jdbc().queryForObject("select language_code from documents where id=?", String.class, job.documentId());
            for(var c:chunks) {
                store.update("""
                    insert into assistant_chunks (id,index_id,ordinal,page_number,section_label,content,language_code,
                    start_offset,end_offset,paragraph_number,table_index,start_line,end_line,location_type,text_hash,
                    page_width,page_height,highlight_boxes)
                    values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                    """,c.id(),c.indexId(),c.ordinal(),c.pageNumber(),c.section(),c.content(),
                    TextLanguage.resolve(TextLanguage.detect(c.content()),declaredLanguage),c.startOffset(),c.endOffset(),
                    c.paragraphNumber(),c.tableIndex(),c.startLine(),c.endLine(),c.locationType(),c.textHash(),
                    c.pageWidth(),c.pageHeight(),c.highlightBoxesJson());
                // A document can contain equivalent folded/prefix terms that
                // compare equal under the database collation. The inverted index
                // is idempotent, so ignore an already-present term instead of
                // rolling back the entire document generation.
                for(String term:DocumentChunker.indexTerms(c.section()+" "+c.content()))
                    store.update("insert ignore into assistant_terms(index_id,term,chunk_id) values (?,?,?)",job.id(),term,c.id());
                byte[] vector=effectiveEmbeddings.vectors().get(c.id());
                if(vector!=null) store.update("insert into assistant_chunk_embeddings(chunk_id,index_id,model,dimensions,vector_data) values (?,?,?,?,?)",
                    c.id(),job.id(),effectiveEmbeddings.model(),vector.length/Float.BYTES,vector);
            }
            // Không xóa dữ liệu cũ, chỉ đánh dấu các generation READY trước đó là SUPERSEDED
            // để không bao giờ trộn hoặc phục vụ nhầm chỉ mục cũ.
            store.update("update assistant_indexes set status='SUPERSEDED' where document_id=? and scope_type=? and id<>? and status='READY'",
                job.documentId(),job.scopeType(),job.id());
            store.update("update assistant_indexes set status='READY',chunk_count=?,partial_content=?,embedding_status=?,embedding_model=?,embedding_error_code=?,finished_at=?,claim_token=null,error_code=null where id=?",
                chunks.size(),partial,effectiveEmbeddings.status(),effectiveEmbeddings.model(),effectiveEmbeddings.errorCode(),LocalDateTime.now(),job.id());
            return true;
        }));
        if(committed) {
            monitoring.recordIndex("READY",job.id(),job.documentId(),startedAt,Instant.now(),chunks.size(),0,"NONE");
        }
    }

    void validateChunksAndEmbeddings(Index job,List<Chunk> chunks,EmbeddingService.Outcome embeddings) {
        if(chunks==null || chunks.isEmpty()) {
            throw new AssistantFailure(409,"NO_CHUNKS","Tài liệu không có đoạn văn bản hợp lệ để lập chỉ mục.");
        }
        var seenIds=new HashSet<String>(chunks.size());
        for(int i=0;i<chunks.size();i++) {
            Chunk c=chunks.get(i);
            if(c==null || c.id()==null || c.id().isBlank() || !seenIds.add(c.id())
                    || c.content()==null || c.content().isBlank()) {
                throw new AssistantFailure(409,"INVALID_CHUNK","Dữ liệu đoạn văn bản không hợp lệ.");
            }
            if(!Objects.equals(job.id(),c.indexId())) {
                throw new AssistantFailure(409,"INVALID_CHUNK_INDEX","Đoạn văn bản không khớp chỉ mục đang xử lý.");
            }
            if(c.ordinal()!=i) {
                throw new AssistantFailure(409,"INVALID_CHUNK_ORDER","Thứ tự đoạn văn bản không hợp lệ.");
            }
            if(c.locationType()==null || !DocumentChunker.VALID_LOCATION_TYPES.contains(c.locationType())) {
                throw new AssistantFailure(409,"INVALID_LOCATION_TYPE","Loại vị trí trích dẫn không hợp lệ.");
            }
            if(c.startOffset()==null || c.endOffset()==null || c.startOffset()<0
                    || c.endOffset()<=c.startOffset()
                    || (c.endOffset()-c.startOffset())!=c.content().length()) {
                throw new AssistantFailure(409,"INVALID_CHUNK_OFFSET","Offset vị trí đoạn văn bản không hợp lệ.");
            }
            if(c.textHash()==null || !Objects.equals(c.textHash(),DocumentChunker.hash(c.content()))) {
                throw new AssistantFailure(409,"INVALID_CHUNK_HASH","Mã kiểm tra nội dung đoạn văn bản không khớp.");
            }
            if(c.highlightBoxesJson()!=null && !c.highlightBoxesJson().isBlank()) {
                var parsedBoxes=DocumentChunker.parseBoxes(c.highlightBoxesJson());
                if(parsedBoxes.isEmpty() || c.pageNumber()==null
                        || parsedBoxes.stream().anyMatch(b->b.page()!=c.pageNumber())) {
                    throw new AssistantFailure(409,"INVALID_HIGHLIGHT_BOXES","Tọa độ highlight PDF không hợp lệ.");
                }
            }
        }
        boolean hybridRequired=isHybridEmbeddingRequired() && !"REVIEW_PRIVATE".equals(job.scopeType());
        boolean hasEmbeddings=embeddings!=null && ("READY".equals(embeddings.status()) || !embeddings.vectors().isEmpty());
        if(hasEmbeddings) {
            if(!Objects.equals(embeddings.model(),properties.getEmbeddingModel())) {
                throw new AssistantFailure(409,"EMBEDDING_MODEL_MISMATCH","Model embedding không khớp cấu hình hiện hành.");
            }
            if(embeddings.vectors().size()!=chunks.size()) {
                throw new AssistantFailure(409,"EMBEDDING_COUNT_MISMATCH","Số lượng vector embedding không khớp số đoạn văn bản.");
            }
            for(Chunk c:chunks) {
                try {
                    EmbeddingService.validateEncodedVector(embeddings.vectors().get(c.id()),properties.getEmbeddingDimensions());
                } catch(EmbeddingProviderException e) {
                    throw new AssistantFailure(409,e.code,"Vector embedding không hợp lệ.");
                }
            }
        } else if(hybridRequired) {
            String code=AssistantMonitoringService.safeCode(embeddings==null?null:embeddings.errorCode(),"EMBEDDING_FAILED");
            throw new AssistantFailure(409,code,"Không thể tạo vector embedding hợp lệ cho toàn bộ đoạn văn bản.");
        }
    }

    void fail(Index job,String code) {
        fail(job,code,Instant.now(),0,0);
    }

    void fail(Index job,String code,Instant startedAt,int succeededChunks,int failedChunks) {
        String safeCode=AssistantMonitoringService.safeCode(code,"INDEX_FAILED");
        boolean retry=Set.of("EXTRACTION_TIMEOUT","FILE_UNAVAILABLE","EXTRACTION_INTERRUPTED").contains(safeCode) && job.attempts()<3;
        String nextStatus=retry?"QUEUED":"INDEX_FAILED";
        int updated=store.update("update assistant_indexes set status=?,error_code=?,next_attempt_at=?,finished_at=?,claim_token=null where id=? and claim_token=?",
            nextStatus,safeCode,LocalDateTime.now().plusSeconds(10L*Math.max(1,job.attempts())),LocalDateTime.now(),job.id(),job.claimToken());
        if(updated>0 && !retry) {
            String metricStatus="NO_CHUNKS".equals(safeCode)?"NO_CHUNKS":"INDEX_FAILED";
            monitoring.recordIndex(metricStatus,job.id(),job.documentId(),startedAt,Instant.now(),succeededChunks,failedChunks,safeCode);
        }
    }

    private boolean isHybridEmbeddingRequired() {
        return properties.isEmbeddingEnabled() && "HYBRID".equalsIgnoreCase(properties.getRetrievalMode());
    }

    private boolean isUpToDateReadyIndex(Index index,boolean hybridRequired) {
        if(!"READY".equals(index.status()) || index.partialContent() || index.chunkCount()<=0) return false;
        if(!hybridRequired) return algorithm(properties).equals(index.algorithm());
        return hasCompatibleEmbedding(index);
    }

    /**
     * Xác minh vector của generation tương thích hoàn toàn với không gian embedding OpenAI hiện hành:
     * cùng provider (mã hóa trong verified algorithm), cùng model, cùng số chiều và đủ số vector cho mọi chunk.
     */
    public boolean hasCompatibleEmbedding(Index index) {
        if(index==null || !"READY".equals(index.status()) || index.partialContent() || index.chunkCount()<=0) return false;
        if(!algorithm(properties).equals(index.algorithm())) return false;
        if(!"READY".equals(index.embeddingStatus())) return false;
        if(!Objects.equals(index.embeddingModel(),properties.getEmbeddingModel())) return false;
        return store.count("select count(*) from assistant_chunk_embeddings where index_id=? and model=? and dimensions=?",
            index.id(),properties.getEmbeddingModel(),properties.getEmbeddingDimensions())==index.chunkCount();
    }

    static boolean isV4TextIndex(Index index) {
        return index!=null && index.algorithm()!=null && index.algorithm().startsWith(ALGORITHM_PREFIX);
    }

    static String retrievalMode(Index index) {return "READY".equals(index.embeddingStatus())?"HYBRID":"KEYWORD_FALLBACK";}
    /** Provider (openai), model and dimension are part of the generation identity, so legacy or mismatched vectors require reindex. */
    static String algorithm(AssistantProperties properties) {
        String identity="openai:"+properties.getEmbeddingModel().strip().toLowerCase(Locale.ROOT)+":"+properties.getEmbeddingDimensions();
        String digest=AssistantAccessPolicy.hash(identity).substring(0,10);
        return VERIFIED_EMBEDDING_PREFIX+digest;
    }
}
