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
    public DocumentRetrievalService(AssistantStore store,AssistantAccessPolicy access,AssistantProperties properties,EmbeddingService embeddings){
        this.store=store;this.access=access;this.properties=properties;this.embeddings=embeddings;
    }
    public record Context(List<Chunk> chunks,String text,boolean partial) {}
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
        access.requireCurrent(index);
        if(isSummary(question)) return context(store.query("select * from assistant_chunks where index_id=? order by ordinal limit ?",
            AssistantStore.CHUNK,index.id(),topK()),index.partialContent() || index.chunkCount()>topK());
        var queryVector="READY".equals(index.embeddingStatus())?semanticQuery(question+(isFollowUp(question)?" "+recentQuestion:"")):Optional.<float[]>empty();
        var ranked=rank(index,question,recentQuestion,queryVector);
        return context(ranked.stream().map(Ranked::chunk).toList(),index.partialContent() || ranked.size()<index.chunkCount());
    }

    /** Tìm trên các generation READY hiện hành; dùng cho widget không có ô chọn tài liệu. */
    public Context retrieveAny(String question,String recentQuestion) {
        var current=candidateIndexes(question);
        if(current.isEmpty()) return new Context(List.of(),"",false);
        if(isSummary(question)) {
            var chunks=new ArrayList<Chunk>();
            for(Index index:current) {
                chunks.addAll(store.query("select * from assistant_chunks where index_id=? order by ordinal limit 2",AssistantStore.CHUNK,index.id()));
                if(chunks.size()>=topK()) break;
            }
            return context(chunks.stream().limit(topK()).toList(),true);
        }
        var queryVector=current.stream().anyMatch(i->"READY".equals(i.embeddingStatus()))
            ?semanticQuery(question+(isFollowUp(question)?" "+recentQuestion:"")):Optional.<float[]>empty();
        var all=new ArrayList<Ranked>();
        for(Index index:current) all.addAll(rank(index,question,recentQuestion,queryVector));
        var selected=all.stream().collect(java.util.stream.Collectors.toMap(r->r.chunk().id(),r->r,(a,b)->a.score()>=b.score()?a:b))
            .values().stream().sorted(Comparator.comparingDouble(Ranked::score).reversed()
                .thenComparing(r->r.chunk().id())).limit(topK()).map(Ranked::chunk).toList();
        return context(selected,true);
    }

    List<Index> candidateIndexes(String question) {
        var found=new LinkedHashMap<String,Index>();

        // Start with indexes that contain the actual query terms. The old implementation
        // only inspected the 40 most recently finished indexes, so an older, correctly
        // indexed Spring Boot document was invisible to global chat.
        var candidateTerms=DocumentChunker.queryTerms(String.join(" ",DocumentChunker.topicTerms(question)))
            .stream().limit(64).toList();
        if(!candidateTerms.isEmpty()) {
            store.named().query("""
                select distinct i.* from assistant_terms t
                join assistant_indexes i on i.id=t.index_id
                join documents d on d.id=i.document_id
                where i.algorithm=:algorithm and i.status='READY' and d.status='PUBLISHED'
                  and t.term in (:terms)
                order by i.finished_at desc limit 100
                """,Map.of("algorithm",AssistantIndexService.ALGORITHM,"terms",candidateTerms),AssistantStore.INDEX)
                .forEach(index->found.putIfAbsent(index.id(),index));
        }

        // Keep a bounded recent set for semantic-only matches and summary questions.
        store.query("""
            select i.* from assistant_indexes i join documents d on d.id=i.document_id
            where i.algorithm=? and i.status='READY' and d.status='PUBLISHED'
            order by i.finished_at desc limit 40
            """,AssistantStore.INDEX,AssistantIndexService.ALGORITHM)
            .forEach(index->found.putIfAbsent(index.id(),index));
        var current=new ArrayList<Index>();
        for(Index index:found.values()) if(access.current(index)) current.add(index);
        return List.copyOf(current);
    }

    public String runtimeMode(){return embeddings.mode();}

    private List<Ranked> rank(Index index,String question,String recentQuestion,Optional<float[]> queryVector) {
        Set<String> queryWords=DocumentChunker.topicTerms(question);
        var words=new LinkedHashSet<>(DocumentChunker.queryTerms(String.join(" ",queryWords)));
        if (isFollowUp(question)) words.addAll(DocumentChunker.queryTerms(String.join(" ",DocumentChunker.topicTerms(recentQuestion))));
        var bounded=words.stream().limit(64).toList();
        log.info("Assistant retrieval queryTerms={} lexicalTerms={} index={}",queryWords,bounded,index.id());
        log.info("Assistant retrieval questionLanguage={} embeddingModel={} documentId={}",
            TextLanguage.detect(question), index.embeddingModel(), index.documentId());
        DocumentMeta metadata = store.query("select d.title,d.description,d.summary,d.keywords,coalesce(c.name,''),coalesce(dp.name,''),d.language_code from documents d left join categories c on c.id=d.category_id left join departments dp on dp.id=d.department_id where d.id=?",
            (r,n)->new DocumentMeta(r.getString(1),r.getString(2),r.getString(3),r.getString(4),r.getString(5),r.getString(6),r.getString(7)), index.documentId())
            .stream().findFirst().orElse(new DocumentMeta("","","","","","","und"));
        log.info("Assistant documentId={} documentLanguage={}",index.documentId(),metadata.language());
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
        boolean compatible="READY".equals(index.embeddingStatus()) && Objects.equals(index.embeddingModel(),properties.getEmbeddingModel());
        if(compatible && queryVector.isPresent()) {
            var vectors=store.query("""
                select c.*,e.vector_data from assistant_chunk_embeddings e join assistant_chunks c on c.id=e.chunk_id
                where e.index_id=? and c.index_id=?
                """,(r,n)->new VectorChunk(AssistantStore.CHUNK.mapRow(r,n),EmbeddingService.decode(r.getBytes("vector_data"))),index.id(),index.id());
            vectors.stream().map(v->new Ranked(v.chunk(),0,Math.max(0,EmbeddingService.cosine(queryVector.get(),v.vector())),0,0,0,0))
                .sorted(Comparator.comparingDouble(Ranked::semantic).reversed()).limit(24)
                .forEach(row->semantic.put(row.chunk().id(),row));
        }
        log.info("Assistant retrieval candidates index={} lexical={} semantic={}",index.id(),lexical.size(),semantic.size());
        if(!lexical.isEmpty() || !semantic.isEmpty()) log.info("Assistant candidates index={} lexicalScores={} semanticScores={}",index.id(),
            lexical.values().stream().map(r->r.chunk().id()+":"+r.lexical()).toList(),
            semantic.values().stream().map(r->r.chunk().id()+":"+r.semantic()).toList());
        var ids=new LinkedHashSet<String>();ids.addAll(lexical.keySet());ids.addAll(semantic.keySet());
        var result=new ArrayList<Ranked>();
        for(String id:ids) {
            Ranked l=lexical.get(id),s=semantic.get(id);Chunk chunk=l!=null?l.chunk():s.chunk();
            if(navigationChunk(chunk.content())) continue;
            double lexicalScore=l==null?0:l.lexical(),semanticScore=s==null?0:s.semantic();
            String content = fold(chunk.content());
            double titleScore = keywordScore(normalizedQuestion, queryWords, fold(metadata.title()));
            double contentScore = keywordScore(normalizedQuestion, queryWords, content);
            double metadataScore = keywordScore(normalizedQuestion, queryWords,
                fold(String.join(" ", nullToEmpty(metadata.keywords()), nullToEmpty(metadata.description()), nullToEmpty(metadata.summary()),
                    nullToEmpty(metadata.category()), nullToEmpty(metadata.department()))));
            double retrievalScore = combineRetrievalScores(lexicalScore,semanticScore,
                properties.getKeywordWeight(),properties.getSemanticWeight());
            double finalScore = calculateFinalScore(retrievalScore, titleScore, contentScore, metadataScore)
                + explanationBonus(question,normalizedQuestion,content);
            boolean explicitEvidence = contentScore > 0;
            boolean strongTitleMatch = titleScore >= 0.80;
            // minSimilarityScore is a cosine threshold, not a threshold for the
            // weighted final score. Applying the 0.40 ranking weight here required
            // cosine >= .875 at the default .35 threshold and discarded valid matches.
            boolean semanticEvidence = semanticScore >= properties.getMinSimilarityScore();
            if ((phraseQuery && !semanticEvidence && (!explicitEvidence || !hasEnoughContentEvidence(queryWords.size(), contentScore)))
                || (finalScore < properties.getMinSimilarityScore() && !strongTitleMatch)) continue;
            result.add(new Ranked(chunk,lexicalScore,semanticScore,finalScore,titleScore,contentScore,metadataScore));
        }
        result.sort(Comparator.comparingDouble(Ranked::score).reversed().thenComparing(r->r.chunk().ordinal()));
        var limited=result.stream().limit(topK()).toList();
        if(!limited.isEmpty()) log.info("Assistant selected scores index={} chunks={}",index.id(),limited.stream()
            .map(r->Map.of("id",r.chunk().id(),"semantic",r.semantic(),"keyword",r.lexical(),
                "title",r.titleKeyword(),"content",r.contentKeyword(),"metadata",r.metadataScore(),"final",r.score())).toList());
        if(log.isDebugEnabled()) log.debug("Assistant retrieval index={} mode={} lexicalCandidates={} semanticCandidates={} selected={}",
            index.id(),compatible&&queryVector.isPresent()?"HYBRID":"KEYWORD_FALLBACK",lexical.size(),semantic.size(),limited.size());
        for (Ranked row : limited) {
            log.debug("Assistant rerank documentId={} chunkId={} vectorScore={} keywordScore={} titleKeywordScore={} contentKeywordScore={} metadataScore={} finalScore={}",
                index.documentId(), row.chunk().id(), row.semantic(), row.lexical(), row.titleKeyword(), row.contentKeyword(), row.metadataScore(), row.score());
        }
        return limited;
    }
    private Optional<float[]> semanticQuery(String query) {
        if(!"HYBRID".equalsIgnoreCase(properties.getRetrievalMode())) return Optional.empty();
        return embeddings.query(query.strip());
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
    private Context context(List<Chunk> candidates,boolean partial) {
        var selected=new ArrayList<Chunk>();var text=new StringBuilder();
        var documents=new LinkedHashSet<String>();
        for(Chunk chunk:candidates) {
            if(!documents.contains(chunk.indexId()) && documents.size()>=Math.max(1,properties.getMaxRetrievalDocuments())) continue;
            String addition="\n[S"+(selected.size()+1)+"] "+chunk.section()+"\n"+chunk.content()+"\n";
            if(text.length()+addition.length()>properties.getMaxContextChars()) break;
            selected.add(chunk);documents.add(chunk.indexId());text.append(addition);
        }
        log.info("Assistant final context chunks={}", selected.stream().map(c -> Map.of(
            "chunkId", c.id(), "indexId", c.indexId(), "language", TextLanguage.detect(c.content()),
            "page", c.pageNumber() == null ? "none" : c.pageNumber())).toList());
        return new Context(List.copyOf(selected),text.toString(),partial || selected.size()<candidates.size());
    }
    private int topK(){return Math.max(1,Math.min(20,properties.getTopK()));}
    private static boolean isSummary(String question){return question.toLowerCase(Locale.ROOT).matches("(?s).*(tóm tắt|tổng quan|ôn tập).*");}
    private static boolean isFollowUp(String question) {
        String q = question == null ? "" : question.toLowerCase(Locale.ROOT);
        return q.matches("(?s).*(đó|đây|này|trên|vừa nêu|tiếp tục|còn|ví dụ thêm|giải thích thêm).*" );
    }
}
