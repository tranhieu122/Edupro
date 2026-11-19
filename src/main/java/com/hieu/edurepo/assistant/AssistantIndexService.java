package com.hieu.edurepo.assistant;

import java.time.LocalDateTime;
import java.util.*;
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
    static final String ALGORITHM="hybrid-v1";
    private final AssistantStore store;
    private final AssistantAccessPolicy access;
    private final AssistantProperties properties;
    private final TransactionTemplate tx;
    public AssistantIndexService(AssistantStore store,AssistantAccessPolicy access,AssistantProperties properties,PlatformTransactionManager manager) {
        this.store=store;this.access=access;this.properties=properties;this.tx=new TransactionTemplate(manager);
    }
    public Index enqueue(long documentId,boolean force) {
        // Tạo hoặc tái sử dụng generation theo fingerprint. Việc khóa document
        // làm cho hai request publish/reindex đồng thời không tạo job mơ hồ.
        if(!properties.isEnabled()) throw new AssistantFailure(503,"DISABLED","Chatbot đang tắt.");
        return tx.execute(status->{
            store.jdbc().queryForObject("select id from documents where id=? for update",Long.class,documentId);
            var doc=access.document(documentId);
            var existing=store.query("select * from assistant_indexes where document_id=? and fingerprint=? and algorithm=? order by created_at desc limit 1",
                AssistantStore.INDEX,documentId,doc.fingerprint(),ALGORITHM);
            if(!existing.isEmpty()) {
                var index=existing.getFirst();
                if(Set.of("QUEUED","PROCESSING").contains(index.status()) || (!force && "READY".equals(index.status()))) return index;
            }
            String id=UUID.randomUUID().toString();
            store.update("""
                insert into assistant_indexes (id,document_id,version_id,fingerprint,file_path,file_name,version_number,
                algorithm,status,next_attempt_at,created_at) values (?,?,?,?,?,?,?,?,?,?,?)
                """,id,documentId,doc.versionId(),doc.fingerprint(),doc.filePath(),doc.fileName(),doc.versionNumber(),
                ALGORITHM,"QUEUED",LocalDateTime.now(),LocalDateTime.now());
            return store.index(id);
        });
    }
    public Index ready(long documentId) {
        var doc=access.document(documentId);
        var ready=store.query("select * from assistant_indexes where document_id=? and fingerprint=? and algorithm=? and status='READY' order by created_at desc limit 1",
            AssistantStore.INDEX,documentId,doc.fingerprint(),ALGORITHM);
        if(ready.isEmpty()) throw new AssistantFailure(409,"INDEX_NOT_READY","Tài liệu chưa sẵn sàng. Hãy đợi xử lý hoặc nhờ quản trị viên lập lại chỉ mục.");
        return ready.getFirst();
    }
    public IndexStatus status(long documentId) {
        var doc=access.document(documentId);
        var found=store.query("select * from assistant_indexes where document_id=? and fingerprint=? and algorithm=? order by created_at desc limit 1",
            AssistantStore.INDEX,documentId,doc.fingerprint(),ALGORITHM);
        if(found.isEmpty()) return new IndexStatus("NOT_INDEXED",null,0,false,"KEYWORD_FALLBACK");
        Index i=found.getFirst();
        return new IndexStatus(i.status(),i.errorCode(),i.chunkCount(),i.partialContent(),retrievalMode(i));
    }
    Index claim() {
        // Thu hồi lease hết hạn trước khi lấy job mới. Claim token phân biệt
        // worker hiện tại với worker cũ đã bị treo.
        return tx.execute(status->{
            LocalDateTime now=LocalDateTime.now();
            store.update("update assistant_indexes set status='FAILED',error_code='JOB_EXPIRED',claim_token=null,finished_at=? where status='PROCESSING' and lease_until<? and attempts>=3",now,now);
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
    }
    void complete(Index job,List<Chunk> chunks,boolean partial) {
        complete(job,chunks,partial,EmbeddingService.Outcome.fallback("EMBEDDING_NOT_ATTEMPTED"));
    }
    void complete(Index job,List<Chunk> chunks,boolean partial,EmbeddingService.Outcome embeddings) {
        // Chỉ worker còn claim token hợp lệ mới được ghi chunk và chuyển READY.
        // Kiểm tra current lần cuối để không đưa nội dung cũ vào phục vụ mới.
        tx.executeWithoutResult(status->{
            var claimed=store.query("select * from assistant_indexes where id=? and claim_token=? and status='PROCESSING' for update",
                AssistantStore.INDEX,job.id(),job.claimToken());
            if(claimed.isEmpty()) return;
            access.requireCurrent(job);
            String declaredLanguage = store.jdbc().queryForObject("select language_code from documents where id=?", String.class, job.documentId());
            for(var c:chunks) {
                store.update("insert into assistant_chunks (id,index_id,ordinal,page_number,section_label,content,language_code) values (?,?,?,?,?,?,?)",
                    c.id(),c.indexId(),c.ordinal(),c.pageNumber(),c.section(),c.content(),TextLanguage.resolve(TextLanguage.detect(c.content()),declaredLanguage));
                for(String term:DocumentChunker.indexTerms(c.section()+" "+c.content()))
                    store.update("insert into assistant_terms(index_id,term,chunk_id) values (?,?,?)",job.id(),term,c.id());
                byte[] vector=embeddings.vectors().get(c.id());
                if(vector!=null) store.update("insert into assistant_chunk_embeddings(chunk_id,index_id,model,dimensions,vector_data) values (?,?,?,?,?)",
                    c.id(),job.id(),embeddings.model(),vector.length/Float.BYTES,vector);
            }
            store.update("update assistant_indexes set status='READY',chunk_count=?,partial_content=?,embedding_status=?,embedding_model=?,embedding_error_code=?,finished_at=?,claim_token=null,error_code=null where id=?",
                chunks.size(),partial,embeddings.status(),embeddings.model(),embeddings.errorCode(),LocalDateTime.now(),job.id());
        });
    }
    void fail(Index job,String code) {
        boolean retry=Set.of("EXTRACTION_TIMEOUT","FILE_UNAVAILABLE","EXTRACTION_INTERRUPTED").contains(code) && job.attempts()<3;
        store.update("update assistant_indexes set status=?,error_code=?,next_attempt_at=?,finished_at=?,claim_token=null where id=? and claim_token=?",
            retry?"QUEUED":"FAILED",code,LocalDateTime.now().plusSeconds(10L*job.attempts()),LocalDateTime.now(),job.id(),job.claimToken());
    }
    static String retrievalMode(Index index) {return "READY".equals(index.embeddingStatus())?"HYBRID":"KEYWORD_FALLBACK";}
}
