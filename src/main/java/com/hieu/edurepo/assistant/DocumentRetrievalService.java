package com.hieu.edurepo.assistant;

import java.util.*;
import org.slf4j.*;
import org.springframework.stereotype.Service;
import static com.hieu.edurepo.assistant.AssistantData.*;

/** Hybrid retrieval: inverted terms + cosine similarity, luôn scope theo index hợp lệ. */
@Service
public class DocumentRetrievalService {
    private static final Logger log=LoggerFactory.getLogger(DocumentRetrievalService.class);
    private final AssistantStore store;
    private final AssistantAccessPolicy access;
    private final AssistantProperties properties;
    private final EmbeddingService embeddings;
    private final AssistantMonitoringService monitoring;

    public DocumentRetrievalService(AssistantStore store,AssistantAccessPolicy access,AssistantProperties properties,EmbeddingService embeddings){
        this(store,access,properties,embeddings,AssistantMonitoringService.noop());
    }

    @org.springframework.beans.factory.annotation.Autowired
    public DocumentRetrievalService(AssistantStore store,AssistantAccessPolicy access,AssistantProperties properties,
                                    EmbeddingService embeddings,
                                    @org.springframework.beans.factory.annotation.Autowired(required = false) AssistantMonitoringService monitoring){
        this.store=store;this.access=access;this.properties=properties;this.embeddings=embeddings;
        this.monitoring=monitoring!=null?monitoring:AssistantMonitoringService.noop();
    }
    public record Context(List<Chunk> chunks,String text,boolean partial,String retrievalMode) {
        public Context(List<Chunk> chunks,String text,boolean partial) {
            this(chunks,text,partial,"KEYWORD_FALLBACK");
        }
    }
    private record CandidateIndexes(List<Index> current,int staleRejected) {}
    private record Ranked(Chunk chunk,double lexical,double semantic,double score,
                          double titleKeyword,double contentKeyword,double metadataScore) {}
    private record DocumentMeta(String title,String description,String summary,String keywords,String category,String department,String language) {}
    private record VectorChunk(Chunk chunk,float[] vector) {}

    /** Public deterministic scoring contract used by retrieval tests and diagnostics. */
    public static double calculateFinalScore(double vectorScore, double titleKeywordScore,
                                             double contentKeywordScore, double metadataScore) {
        return 0.40 * vectorScore + 0.30 * titleKeywordScore
            + 0.20 * contentKeywordScore + 0.10 * metadataScore;
    }

    static double combineRetrievalScores(double lexicalScore,double semanticScore,
                                         double keywordWeight,double semanticWeight) {
        if(lexicalScore<=0) return Math.max(0,semanticScore);
        if(semanticScore<=0) return Math.max(0,lexicalScore);
        double keyword=Math.max(0,keywordWeight),semantic=Math.max(0,semanticWeight);
        double total=keyword+semantic;
        if(total<=0) return Math.max(lexicalScore,semanticScore);
        return (keyword*lexicalScore+semantic*semanticScore)/total;
    }

    static boolean hasEnoughContentEvidence(int queryTermCount, double contentScore) {
        return queryTermCount < 2 || contentScore + 1e-9 >= Math.min(1.0, 2.0 / queryTermCount);
    }
    static double normalizeLexical(double rawScore, int exactTermCount) {
        return Math.min(1.0,rawScore / Math.max(1.0,3.0*exactTermCount));
    }
    static double explanationBonus(String question, String topic, String content) {
        String normalizedQuestion=fold(question), normalizedContent=fold(content);
        if(topic.isBlank() || !normalizedQuestion.matches("(?s).*(giai thich|khai niem|thuat ngu|dinh nghia|la gi|what is|explain|define).*")) return 0;
        int at=normalizedContent.indexOf(topic);
        while(at>=0) {
            String following=normalizedContent.substring(at+topic.length(),Math.min(normalizedContent.length(),at+topic.length()+32));
            if(following.matches("(?s)^.{0,8}\\b(is|are|helps|provides|allows|enables|means|refers|la|giup|cung cap)\\b.*")) return .18;
            at=normalizedContent.indexOf(topic,at+topic.length());
        }
        return normalizedContent.contains("introducing "+topic) ? .10 : 0;
    }
    private static boolean navigationChunk(String content) {
        String lower=content.toLowerCase(Locale.ROOT);
        return lower.contains("table of contents") || lower.matches("(?s).*(?:\\.\\s*){8,}.*");
    }

    public Context retrieve(Index index,String question,String recentQuestion) {
        long startedNanos = System.nanoTime();
        long deadlineNanos = startedNanos + java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(properties.getRetrievalTimeoutMillis());
        try {
            access.requireCurrent(index);
        } catch(AssistantFailure e) {
            long durationMs = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos);
            monitoring.recordRetrieval("DOCUMENT",runtimeMode(),0,0,0,1,true,durationMs);
            throw e;
        }
        try {
            requireEligible(index);
        } catch(AssistantFailure e) {
            long durationMs = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos);
            monitoring.recordRetrieval("DOCUMENT",runtimeMode(),0,0,0,1,true,durationMs);
            throw e;
        }
        if(isSummary(question)) {
            var summaryChunks=store.query("select * from assistant_chunks where index_id=? order by ordinal limit ?",
                AssistantStore.CHUNK,index.id(),topK());
            Context ctx=context(summaryChunks,index.partialContent() || index.chunkCount()>topK(),"KEYWORD_FALLBACK");
            long durationMs = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos);
            monitoring.recordRetrieval("DOCUMENT","KEYWORD_FALLBACK",summaryChunks.size(),
                ctx.chunks().size(),0,0,ctx.chunks().isEmpty(),durationMs);
            return ctx;
        }
        boolean compatible=hasCompatibleEmbedding(index);
        var queryVector=compatible?semanticQuery(question+(isFollowUp(question)?" "+recentQuestion:"")):Optional.<float[]>empty();
        String effectiveMode=compatible && queryVector.isPresent() ? "HYBRID" : "KEYWORD_FALLBACK";
        var ranked=rank(index,question,recentQuestion,queryVector,false);
        boolean fallbackUsed = false;
        if(ranked.isEmpty() && System.nanoTime() < deadlineNanos && properties.getFallbackAttempts() > 0) {
            ranked = rank(index,question,recentQuestion,queryVector,true);
            fallbackUsed = !ranked.isEmpty();
        }
        if(ranked.isEmpty() && isCrossLanguageDocumentQuery(index, question)) {
            // Chỉ fallback lấy các đoạn đầu đại diện khi câu hỏi và tài liệu KHÁC ngôn ngữ
            // (ví dụ hỏi tiếng Việt trên tài liệu tiếng Anh khi chưa có embedding/từ khóa trùng trực tiếp).
            var fallbackChunks = store.query("select * from assistant_chunks where index_id=? order by ordinal limit ?",
                AssistantStore.CHUNK, index.id(), Math.min(topK(), 5));
            if(!fallbackChunks.isEmpty()) {
                fallbackUsed = true;
                Context ctx = context(fallbackChunks, index.partialContent() || index.chunkCount() > fallbackChunks.size(), effectiveMode);
                long durationMs = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos);
                monitoring.recordRetrieval("DOCUMENT", effectiveMode, fallbackChunks.size(), ctx.chunks().size(), 0, 0, ctx.chunks().isEmpty(), durationMs);
                return ctx;
            }
        }
        Context ctx = context(ranked.stream().map(Ranked::chunk).toList(),index.partialContent() || ranked.size()<index.chunkCount(),effectiveMode);
        long durationMs = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos);
        monitoring.recordRetrieval("DOCUMENT",effectiveMode,ranked.size(),ctx.chunks().size(),0,0,ctx.chunks().isEmpty(),durationMs);
        log.info("Assistant retrieval metrics: scope=DOCUMENT indexRef={} documentId={} configuredMode={} vectorCompatible={} effectiveMode={} candidatesFound={} chunksSelected={} contextChars={} estimatedTokens={} fallbackUsed={} durationMs={}",
                AssistantMonitoringService.safeId(index.id()), index.documentId(), properties.getRetrievalMode(), compatible, effectiveMode, ranked.size(),
                ctx.chunks().size(), ctx.text().length(), AssistantProperties.estimateTokens(ctx.text()), fallbackUsed, durationMs);
        return ctx;
    }

    /** Tìm trên các generation READY hiện hành; dùng cho widget không có ô chọn tài liệu. */
    public Context retrieveAny(String question,String recentQuestion) {
        long startedNanos = System.nanoTime();
        long deadlineNanos = startedNanos + java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(properties.getRetrievalTimeoutMillis());
        var candidateResult=candidateIndexesWithStats(question);
        var current=candidateResult.current();
        int staleRejected=candidateResult.staleRejected();
        if(current.isEmpty()) {
            long durationMs = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos);
            monitoring.recordRetrieval("GLOBAL",runtimeMode(),0,0,0,staleRejected,true,durationMs);
            return new Context(List.of(),"",false);
        }
        if(isSummary(question)) {
            var chunks=new ArrayList<Chunk>();
            for(Index index:current) {
                chunks.addAll(store.query("select * from assistant_chunks where index_id=? order by ordinal limit 2",AssistantStore.CHUNK,index.id()));
                if(chunks.size()>=topK()) break;
            }
            Context ctx=context(chunks.stream().limit(topK()).toList(),true,"KEYWORD_FALLBACK");
            long durationMs = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos);
            monitoring.recordRetrieval("GLOBAL","KEYWORD_FALLBACK",chunks.size(),ctx.chunks().size(),0,staleRejected,ctx.chunks().isEmpty(),durationMs);
            return ctx;
        }
        long compatibleCount=current.stream().filter(this::hasCompatibleEmbedding).count();
        boolean anyCompatible=compatibleCount>0;
        var queryVector=anyCompatible
            ?semanticQuery(question+(isFollowUp(question)?" "+recentQuestion:"")):Optional.<float[]>empty();
        String effectiveMode=anyCompatible && queryVector.isPresent() ? "HYBRID" : "KEYWORD_FALLBACK";
        var all=new ArrayList<Ranked>();
        for(Index index:current) {
            if(System.nanoTime() > deadlineNanos && !all.isEmpty()) {
                log.warn("Assistant global retrieval reached timeout budget ({} ms), returning partial candidates", properties.getRetrievalTimeoutMillis());
                break;
            }
            all.addAll(rank(index,question,recentQuestion,queryVector,false));
        }
        boolean fallbackUsed = false;
        if(all.isEmpty() && System.nanoTime() < deadlineNanos && properties.getFallbackAttempts() > 0) {
            for(Index index:current) {
                if(System.nanoTime() > deadlineNanos) break;
                all.addAll(rank(index,question,recentQuestion,queryVector,true));
            }
            fallbackUsed = !all.isEmpty();
        }
        int limit = fallbackUsed ? Math.min(topK(), properties.getMaxAdditionalSearchResults()) : topK();
        var selected=all.stream().collect(java.util.stream.Collectors.toMap(r->r.chunk().id(),r->r,(a,b)->a.score()>=b.score()?a:b))
            .values().stream().sorted(Comparator.comparingDouble(Ranked::score).reversed()
                .thenComparing(r->r.chunk().id())).limit(limit).map(Ranked::chunk).toList();
        Context ctx = context(selected,true,effectiveMode);
        long durationMs = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos);
        monitoring.recordRetrieval("GLOBAL",effectiveMode,all.size(),ctx.chunks().size(),0,staleRejected,ctx.chunks().isEmpty(),durationMs);
        log.info("Assistant retrieval metrics: scope=GLOBAL configuredMode={} effectiveMode={} candidateIndexes={} compatibleIndexes={} staleRejected={} candidatesFound={} chunksSelected={} contextChars={} estimatedTokens={} fallbackUsed={} durationMs={}",
                properties.getRetrievalMode(), effectiveMode, current.size(), compatibleCount, staleRejected, all.size(), ctx.chunks().size(), ctx.text().length(),
                AssistantProperties.estimateTokens(ctx.text()), fallbackUsed, durationMs);
        return ctx;
    }

    boolean hasCompatibleEmbedding(Index index) {
        return index!=null
            && "READY".equals(index.status())
            && index.chunkCount()>0
            && AssistantIndexService.algorithm(properties).equals(index.algorithm())
            && "READY".equals(index.embeddingStatus())
            && Objects.equals(index.embeddingModel(), properties.getEmbeddingModel())
            && store.count("select count(*) from assistant_chunk_embeddings where index_id=? and model=? and dimensions=?",
                index.id(),properties.getEmbeddingModel(),properties.getEmbeddingDimensions())==index.chunkCount();
    }

    List<Index> candidateIndexes(String question) {
        return candidateIndexesWithStats(question).current();
    }

    private CandidateIndexes candidateIndexesWithStats(String question) {
        var found=new LinkedHashMap<String,Index>();
        var byDocument=new LinkedHashMap<Long,Index>();

        String currentAlgorithm=AssistantIndexService.algorithm(properties);
        String v4Pattern=AssistantIndexService.ALGORITHM_PREFIX+"%";

        // Start with indexes that match the highest number of distinct query terms (including bilingual expansions).
        // Ranking by matched distinct terms avoids filling the candidate window with unrelated recent documents
        // that only match a single generic syllable, and allows large textbooks (partial_content=true) to be found.
        var candidateTerms=DocumentChunker.queryTerms(String.join(" ",DocumentChunker.expandBilingualTopicTerms(question)))
            .stream().limit(64).toList();
        if(!candidateTerms.isEmpty()) {
            store.named().query("""
                select i.* from assistant_indexes i
                join documents d on d.id=i.document_id
                join (
                    select index_id, count(distinct term) as matched_terms, count(distinct chunk_id) as matched_chunks
                    from assistant_terms
                    where term in (:terms)
                    group by index_id
                ) m on m.index_id=i.id
                where (i.algorithm=:algorithm or i.algorithm like :v4Pattern)
                  and i.scope_type='PUBLIC' and i.status='READY' and i.chunk_count>0 and d.status='PUBLISHED'
                  and not exists (select 1 from assistant_indexes p where p.document_id=i.document_id and p.scope_type='PUBLIC' and p.status='PROCESSING')
                order by m.matched_terms desc,
                         case when i.algorithm=:algorithm then 0 else 1 end,
                         m.matched_chunks desc,
                         i.finished_at desc
                limit 30
                """,Map.of("algorithm",currentAlgorithm,"v4Pattern",v4Pattern,"terms",candidateTerms),AssistantStore.INDEX)
                .forEach(index->{
                    if(byDocument.putIfAbsent(index.documentId(),index)==null) found.putIfAbsent(index.id(),index);
                });
        }

        // Keep a bounded recent set for semantic-only matches and summary questions.
        store.query("""
            select i.* from assistant_indexes i join documents d on d.id=i.document_id
            where (i.algorithm=? or i.algorithm like ?) and i.scope_type='PUBLIC' and i.status='READY' and i.chunk_count>0 and d.status='PUBLISHED'
              and not exists (select 1 from assistant_indexes p where p.document_id=i.document_id and p.scope_type='PUBLIC' and p.status='PROCESSING')
            order by case when i.algorithm=? then 0 else 1 end, i.finished_at desc limit 20
            """,AssistantStore.INDEX,currentAlgorithm,v4Pattern,currentAlgorithm)
            .forEach(index->{
                if(byDocument.putIfAbsent(index.documentId(),index)==null) found.putIfAbsent(index.id(),index);
            });
        var current=new ArrayList<Index>();
        int staleRejected=0;
        for(Index index:found.values()) {
            if(access.current(index)) current.add(index);
            else staleRejected++;
        }
        return new CandidateIndexes(List.copyOf(current),staleRejected);
    }

    public String runtimeMode(){return embeddings.mode();}

    private List<Ranked> rank(Index index,String question,String recentQuestion,Optional<float[]> queryVector,boolean relaxedFallback) {
        Set<String> queryWords=DocumentChunker.topicTerms(question);
        Set<String> bilingualWords=DocumentChunker.expandBilingualTopicTerms(question);
        var words=new LinkedHashSet<>(DocumentChunker.queryTerms(String.join(" ",bilingualWords)));
        if (isFollowUp(question)) words.addAll(DocumentChunker.queryTerms(String.join(" ",DocumentChunker.expandBilingualTopicTerms(recentQuestion))));
        var bounded=words.stream().limit(64).toList();
        if (relaxedFallback && queryWords.size() < 2 && bilingualWords.size() < 2) {
            return List.of();
        }
        log.debug("Assistant retrieval terms: queryTermCount={} lexicalTermCount={} indexRef={} relaxedFallback={}",
                queryWords.size(), bounded.size(), AssistantMonitoringService.safeId(index.id()), relaxedFallback);
        log.debug("Assistant retrieval language: questionLanguage={} embeddingModel={} documentId={}",
            TextLanguage.detect(question), index.embeddingModel(), index.documentId());
        DocumentMeta metadata = store.query("select d.title,d.description,d.summary,d.keywords,coalesce(c.name,''),coalesce(dp.name,''),d.language_code from documents d left join categories c on c.id=d.category_id left join departments dp on dp.id=d.department_id where d.id=?",
            (r,n)->new DocumentMeta(r.getString(1),r.getString(2),r.getString(3),r.getString(4),r.getString(5),r.getString(6),r.getString(7)), index.documentId())
            .stream().findFirst().orElse(new DocumentMeta("","","","","","","und"));
        log.debug("Assistant documentId={} documentLanguage={}",index.documentId(),metadata.language());
        String normalizedQuestion = String.join(" ",queryWords);
        boolean phraseQuery = queryWords.size() >= 2;
        var lexical=new LinkedHashMap<String,Ranked>();
        if(!bounded.isEmpty()) {
            var rows=store.named().query("""
                select c.*,t.score as lexical_score from assistant_chunks c join
                (select chunk_id,sum(case when term like '~%' then 1 else 3 end) as score
                 from assistant_terms where index_id=:index and term in (:terms)
                 group by chunk_id) t on c.id=t.chunk_id
                where c.index_id=:index order by t.score desc,c.ordinal limit 128
                """,Map.of("index",index.id(),"terms",bounded),(r,n)->{
                    Chunk c=AssistantStore.CHUNK.mapRow(r,n);double score=r.getDouble("lexical_score");
                    var sectionTerms=DocumentChunker.terms(c.section());
                    if(sectionTerms.stream().anyMatch(words::contains)) score+=2;
                    return new Ranked(c,score,0,0,0,0,0);
                });
            for(Ranked row:rows) lexical.put(row.chunk().id(),new Ranked(row.chunk(),
                normalizeLexical(row.lexical(),queryWords.size()),0,0,0,0,0));
        }
        var semantic=new LinkedHashMap<String,Ranked>();
        boolean compatible=hasCompatibleEmbedding(index);
        if(compatible && queryVector.isPresent()) {
            var vectors=store.query("""
                select c.*,e.vector_data from assistant_chunk_embeddings e join assistant_chunks c on c.id=e.chunk_id
                where e.index_id=? and c.index_id=? and e.model=? and e.dimensions=?
                """,(r,n)->new VectorChunk(AssistantStore.CHUNK.mapRow(r,n),EmbeddingService.decode(r.getBytes("vector_data"))),
                index.id(),index.id(),properties.getEmbeddingModel(),properties.getEmbeddingDimensions());
            vectors.stream().map(v->new Ranked(v.chunk(),0,Math.max(0,EmbeddingService.cosine(queryVector.get(),v.vector())),0,0,0,0))
                .sorted(Comparator.comparingDouble(Ranked::semantic).reversed()).limit(24)
                .forEach(row->semantic.put(row.chunk().id(),row));
        }
        log.debug("Assistant retrieval candidates indexRef={} lexical={} semantic={}",
                AssistantMonitoringService.safeId(index.id()), lexical.size(), semantic.size());
        var ids=new LinkedHashSet<String>();ids.addAll(lexical.keySet());ids.addAll(semantic.keySet());
        var result=new ArrayList<Ranked>();
        double effectiveThreshold = relaxedFallback
                ? Math.max(0.22, properties.getMinSimilarityScore() * 0.70)
                : properties.getMinSimilarityScore();
        for(String id:ids) {
            Ranked l=lexical.get(id),s=semantic.get(id);Chunk chunk=l!=null?l.chunk():s.chunk();
            if(navigationChunk(chunk.content())) continue;
            double lexicalScore=l==null?0:l.lexical(),semanticScore=s==null?0:s.semantic();
            String content = fold(chunk.content());
            String foldedTitle = fold(metadata.title());
            String foldedMeta = fold(String.join(" ", nullToEmpty(metadata.keywords()), nullToEmpty(metadata.description()), nullToEmpty(metadata.summary()),
                nullToEmpty(metadata.category()), nullToEmpty(metadata.department())));
            double titleScore = Math.max(keywordScore(normalizedQuestion, queryWords, foldedTitle),
                bilingualOverlapScore(bilingualWords, queryWords.size(), foldedTitle));
            double contentScore = Math.max(keywordScore(normalizedQuestion, queryWords, content),
                bilingualOverlapScore(bilingualWords, queryWords.size(), content));
            double metadataScore = Math.max(keywordScore(normalizedQuestion, queryWords, foldedMeta),
                bilingualOverlapScore(bilingualWords, queryWords.size(), foldedMeta));
            double retrievalScore = combineRetrievalScores(lexicalScore,semanticScore,
                properties.getKeywordWeight(),properties.getSemanticWeight());
            double finalScore = calculateFinalScore(retrievalScore, titleScore, contentScore, metadataScore)
                + explanationBonus(question,normalizedQuestion,content);
            boolean explicitEvidence = contentScore > 0;
            boolean strongTitleMatch = titleScore >= 0.80;
            boolean semanticEvidence = semanticScore >= effectiveThreshold;
            boolean strongSemanticMatch = semanticScore >= Math.max(0.55, properties.getMinSimilarityScore());
            // Khi câu hỏi và tài liệu khác ngôn ngữ (ví dụ hỏi tiếng Việt trên tài liệu tiếng Anh),
            // nếu semanticScore đã đạt ngưỡng minSimilarityScore thì không để hệ số 0.40 của từ khóa cùng ngôn ngữ loại bỏ chunk.
            if (semanticEvidence && !explicitEvidence && titleScore == 0) {
                finalScore = Math.max(finalScore, semanticScore);
            }
            if (relaxedFallback) {
                // Controlled 2nd-pass fallback: requires at least 50% topic term overlap in content + lexical match,
                // never matches unrelated questions where contentScore is 0.
                if (contentScore < 0.50 || lexicalScore < 0.30 || finalScore < effectiveThreshold) continue;
            } else {
                if ((phraseQuery && !semanticEvidence && (!explicitEvidence || !hasEnoughContentEvidence(queryWords.size(), contentScore)))
                    || (finalScore < properties.getMinSimilarityScore() && !strongTitleMatch && !strongSemanticMatch)) continue;
            }
            result.add(new Ranked(chunk,lexicalScore,semanticScore,finalScore,titleScore,contentScore,metadataScore));
        }
        result.sort(Comparator.comparingDouble(Ranked::score).reversed().thenComparing(r->r.chunk().ordinal()));
        int maxResults = relaxedFallback ? Math.min(topK(), properties.getMaxAdditionalSearchResults()) : topK();
        var limited=result.stream().limit(maxResults).toList();
        if(log.isDebugEnabled()) {
            log.debug("Assistant retrieval indexRef={} mode={} lexicalCandidates={} semanticCandidates={} selected={}",
                AssistantMonitoringService.safeId(index.id()),compatible&&queryVector.isPresent()?"HYBRID":"KEYWORD_FALLBACK",
                lexical.size(),semantic.size(),limited.size());
            for (Ranked row : limited) {
                log.debug("Assistant rerank documentId={} chunkRef={} vectorScore={} keywordScore={} titleKeywordScore={} contentKeywordScore={} metadataScore={} finalScore={}",
                    index.documentId(), AssistantMonitoringService.safeId(row.chunk().id()), row.semantic(), row.lexical(),
                    row.titleKeyword(), row.contentKeyword(), row.metadataScore(), row.score());
            }
        }
        return limited;
    }
    private boolean isCrossLanguageDocumentQuery(Index index, String question) {
        String qLang = TextLanguage.detect(question);
        String docLang = store.query("select language_code from documents where id=?",
                (r, n) -> r.getString(1), index.documentId()).stream().findFirst().orElse("und");
        if (docLang == null || docLang.isBlank() || "und".equalsIgnoreCase(docLang)) {
            docLang = store.query("select language_code from assistant_chunks where index_id=? limit 1",
                    (r, n) -> r.getString(1), index.id()).stream().findFirst().orElse("und");
        }
        return qLang != null && !qLang.equals("und")
                && docLang != null && !docLang.equals("und")
                && !qLang.equalsIgnoreCase(docLang);
    }

    private Optional<float[]> semanticQuery(String query) {
        if(!"HYBRID".equalsIgnoreCase(properties.getRetrievalMode())) return Optional.empty();
        return embeddings.query(query.strip());
    }
    private void requireEligible(Index index) {
        String currentAlgorithm=AssistantIndexService.algorithm(properties);
        long eligible=store.count("""
            select count(*) from assistant_indexes i
            where i.id=? and i.scope_type='PUBLIC' and i.status='READY' and i.chunk_count>0 and i.algorithm=?
              and not exists (select 1 from assistant_indexes p where p.document_id=i.document_id and p.scope_type='PUBLIC' and p.status='PROCESSING')
              and not exists (select 1 from assistant_indexes newer where newer.document_id=i.document_id and newer.status='READY' and newer.algorithm=i.algorithm and newer.created_at>i.created_at)
            """, index.id(), currentAlgorithm);
        if(eligible!=1 && AssistantIndexService.isV4TextIndex(index) && !currentAlgorithm.equals(index.algorithm())) {
            eligible=store.count("""
                select count(*) from assistant_indexes i
                where i.id=? and i.scope_type='PUBLIC' and i.status='READY' and i.chunk_count>0 and i.algorithm like ?
                  and not exists (select 1 from assistant_indexes p where p.document_id=i.document_id and p.scope_type='PUBLIC' and p.status='PROCESSING')
                  and not exists (select 1 from assistant_indexes cur where cur.document_id=i.document_id and cur.scope_type='PUBLIC' and cur.status='READY' and cur.algorithm=?)
                  and not exists (select 1 from assistant_indexes newer where newer.document_id=i.document_id and newer.scope_type='PUBLIC' and newer.status='READY' and newer.algorithm like ? and newer.created_at>i.created_at)
                """, index.id(), AssistantIndexService.ALGORITHM_PREFIX+"%", currentAlgorithm, AssistantIndexService.ALGORITHM_PREFIX+"%");
        }
        if(eligible!=1) throw new AssistantFailure(409,"INDEX_REINDEX_REQUIRED",
            "Chỉ mục không còn phù hợp hoặc đang được cập nhật. Hãy lập lại chỉ mục tài liệu.");
    }
    private static String nullToEmpty(String value) { return value == null ? "" : value; }
    private static String fold(String value) {
        return java.text.Normalizer.normalize(nullToEmpty(value).toLowerCase(Locale.ROOT), java.text.Normalizer.Form.NFD)
            .replace('đ','d').replaceAll("\\p{M}+", "");
    }
    private static double keywordScore(String phrase, Set<String> words, String haystack) {
        if (haystack.isBlank() || words.isEmpty()) return 0;
        String normalizedPhrase = phrase.strip();
        boolean exactPhrase = normalizedPhrase.contains(" ") && haystack.contains(normalizedPhrase);
        long matched = words.stream().filter(haystack::contains).count();
        double score = (double) matched / words.size();
        if (exactPhrase) score = 1.0;
        return Math.min(1.0, score);
    }
    private static double bilingualOverlapScore(Set<String> expandedWords, int baseWordCount, String haystack) {
        if (haystack.isBlank() || expandedWords == null || expandedWords.isEmpty()) return 0;
        long matched = expandedWords.stream().filter(w -> w.length() >= 3 && haystack.contains(w)).count();
        if (matched == 0) return 0;
        int denominator = Math.max(1, baseWordCount);
        return Math.min(1.0, (double) matched / denominator);
    }
    private Context context(List<Chunk> candidates,boolean partial,String retrievalMode) {
        var selected=new ArrayList<Chunk>();var text=new StringBuilder();
        var documents=new LinkedHashSet<String>();
        var seenChunkIds=new HashSet<String>();
        var seenContentHashes=new HashSet<String>();
        int maxChunks = Math.min(topK(), Math.max(1, properties.getMaxChunksPerAnswer()));
        int maxChunkChars = Math.max(120, properties.getMaxChunkCharsSent());
        int maxContextChars = Math.max(100, properties.getMaxContextChars());
        int maxTokenBudget = Math.max(50, properties.getMaxContextTokensBudget());

        for(Chunk chunk:candidates) {
            if(chunk == null || chunk.id() == null || chunk.content() == null || chunk.content().isBlank()) continue;
            if(selected.size() >= maxChunks) break;
            if(!seenChunkIds.add(chunk.id())) continue;
            String contentHash = chunk.textHash() != null && !chunk.textHash().isBlank()
                    ? chunk.textHash() : DocumentChunker.hash(chunk.content().strip());
            if(!seenContentHashes.add(contentHash)) continue;
            if(!documents.contains(chunk.indexId()) && documents.size()>=Math.max(1,properties.getMaxRetrievalDocuments())) continue;

            String snippet = truncateChunkContent(chunk.content(), maxChunkChars);
            String sectionHeader = chunk.section() != null ? chunk.section() : "";
            String addition="\n[S"+(selected.size()+1)+"] "+sectionHeader+"\n"+snippet+"\n";
            if(text.length()+addition.length()>maxContextChars) break;
            if(AssistantProperties.estimateTokens(text.toString() + addition) > maxTokenBudget && !selected.isEmpty()) break;

            selected.add(chunk);documents.add(chunk.indexId());text.append(addition);
        }
        log.debug("Assistant final context chunks={} totalChars={} estimatedTokens={} mode={}", selected.size(),
            text.length(), AssistantProperties.estimateTokens(text.toString()), retrievalMode);
        return new Context(List.copyOf(selected),text.toString(),partial || selected.size()<candidates.size(),retrievalMode);
    }
    static String truncateChunkContent(String content, int maxChars) {
        if (content == null) return "";
        if (content.length() <= maxChars) return content;
        int cut = content.lastIndexOf(' ', maxChars);
        if (cut < maxChars * 2 / 3) cut = maxChars;
        return content.substring(0, cut).stripTrailing() + " ...";
    }
    private int topK(){return Math.max(1,Math.min(20,properties.getTopK()));}
    private static boolean isSummary(String question){
        String q = fold(question);
        return q.matches("(?s).*(tom tat|tong quan|on tap|noi ve gi|noi dung chinh|dich tai lieu|dich noi dung|lap dan y|summarize|overview).*");
    }
    private static boolean isFollowUp(String question) {
        String q = question == null ? "" : question.toLowerCase(Locale.ROOT);
        return q.matches("(?s).*(đó|đây|này|trên|vừa nêu|tiếp tục|còn|ví dụ thêm|giải thích thêm).*" );
    }
}
