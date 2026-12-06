package com.hieu.edurepo.assistant.retrieval;

import com.hieu.edurepo.assistant.security.AssistantAccessPolicy;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.assistant.model.TextLanguage;
import com.hieu.edurepo.assistant.security.ModelText;
import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;
import org.slf4j.*;
import org.springframework.stereotype.Service;
import static com.hieu.edurepo.assistant.dto.AssistantData.*;

/** Hybrid retrieval: inverted terms + cosine similarity, luôn scope theo index hợp lệ. */
@Service
public class DocumentRetrievalService {
    private static final Logger log=LoggerFactory.getLogger(DocumentRetrievalService.class);
    private static final Pattern DIACRITICS = Pattern.compile("\\p{M}+");
    private static final Pattern EXPLANATION_QUESTION = Pattern.compile(
            "(?s).*(giai thich|khai niem|thuat ngu|dinh nghia|la gi|what is|explain|define).*");
    private static final Pattern EXPLANATION_VERB = Pattern.compile(
            "(?s)^.{0,8}\\b(is|are|helps|provides|allows|enables|means|refers|la|giup|cung cap)\\b.*");
    private static final Pattern PROCEDURE_QUESTION = Pattern.compile(
            "(?s).*(cach|lam the nao|huong dan|quy trinh|cac buoc|how to|steps?|procedure).*" );
    private static final Pattern PROCEDURE_EVIDENCE = Pattern.compile(
            "(?s).*(\\bbuoc\\s*(?:1|mot)\\b|\\bstep\\s*(?:1|one)\\b|dau tien|tiep theo|sau do|"
                    + "\\bfirst\\b|\\bnext\\b|\\bthen\\b|\\bfinally\\b).*" );
    private static final Pattern COMPARISON_QUESTION = Pattern.compile(
            "(?s).*(so sanh|khac nhau|giong nhau|uu nhuoc diem|compare|comparison|difference|different|"
                    + "versus|\\bvs\\b).*" );
    private static final Pattern COMPARISON_EVIDENCE = Pattern.compile(
            "(?s).*(khac|giong|trong khi|nguoc lai|uu diem|nhuoc diem|whereas|while|unlike|"
                    + "advantage|disadvantage|difference|similar).*" );
    private static final Pattern DOT_LEADER_CHUNK = Pattern.compile("(?s).*(?:\\.\\s*){8,}.*");
    private static final tools.jackson.databind.ObjectMapper SOURCE_JSON = tools.jackson.databind.json.JsonMapper.builder().build();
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
    public record Context(List<Chunk> chunks,String text,boolean partial,String retrievalMode,String recoveryBlockedReason) {
        public Context(List<Chunk> chunks,String text,boolean partial,String retrievalMode) {
            this(chunks,text,partial,retrievalMode,null);
        }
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
        return 0.40 * unitScore(vectorScore) + 0.30 * unitScore(titleKeywordScore)
            + 0.20 * unitScore(contentKeywordScore) + 0.10 * unitScore(metadataScore);
    }

    public static double combineRetrievalScores(double lexicalScore,double semanticScore,
                                         double keywordWeight,double semanticWeight) {
        double lexical=unitScore(lexicalScore),semanticSignal=unitScore(semanticScore);
        if(lexical<=0) return semanticSignal;
        if(semanticSignal<=0) return lexical;
        double keyword=nonNegativeFinite(keywordWeight),semantic=nonNegativeFinite(semanticWeight);
        double total=keyword+semantic;
        if(total<=0) return Math.max(lexical,semanticSignal);
        return unitScore((keyword*lexical+semantic*semanticSignal)/total);
    }

    public static boolean hasEnoughContentEvidence(int queryTermCount, double contentScore) {
        return queryTermCount < 2 || contentScore + 1e-9 >= Math.min(1.0, 2.0 / queryTermCount);
    }
    public static double normalizeLexical(double rawScore, int exactTermCount) {
        if(!Double.isFinite(rawScore) || rawScore<=0) return 0;
        return Math.min(1.0,rawScore / Math.max(1.0,3.0*exactTermCount));
    }
    public static double explanationBonus(String question, String topic, String content) {
        String normalizedQuestion=fold(question), normalizedContent=fold(content);
        if(topic.isBlank() || !EXPLANATION_QUESTION.matcher(normalizedQuestion).matches()) return 0;
        int at=normalizedContent.indexOf(topic);
        while(at>=0) {
            String following=normalizedContent.substring(at+topic.length(),Math.min(normalizedContent.length(),at+topic.length()+32));
            if(EXPLANATION_VERB.matcher(following).matches()) return .18;
            at=normalizedContent.indexOf(topic,at+topic.length());
        }
        return normalizedContent.contains("introducing "+topic) ? .10 : 0;
    }
    public static double taskIntentBonus(String question,String content) {
        if(question==null || content==null || question.isBlank() || content.isBlank()) return 0;
        String normalizedQuestion=fold(question),normalizedContent=fold(content);
        if(PROCEDURE_QUESTION.matcher(normalizedQuestion).matches()
                && PROCEDURE_EVIDENCE.matcher(normalizedContent).matches()) return .12;
        if(COMPARISON_QUESTION.matcher(normalizedQuestion).matches()
                && COMPARISON_EVIDENCE.matcher(normalizedContent).matches()) return .12;
        return 0;
    }
    public static double exactPhraseBonus(String topic,String content) {
        if(topic==null || content==null || topic.isBlank() || content.isBlank()) return 0;
        var terms=DocumentChunker.topicTerms(fold(topic));
        if(terms.size()<2) return 0;
        String phrase=String.join(" ",terms),normalizedContent=fold(content);
        if(normalizedContent.contains(phrase)) return .08;
        int first=Integer.MAX_VALUE,last=-1;
        for(String term:terms) {
            int at=normalizedContent.indexOf(term);
            if(at<0) return 0;
            first=Math.min(first,at);last=Math.max(last,at+term.length());
        }
        return last-first<=160 ? .04 : 0;
    }
    public static double sectionHeadingBonus(String topic,String section) {
        if(topic==null || section==null || topic.isBlank() || section.isBlank()) return 0;
        var queryTerms=DocumentChunker.topicTerms(fold(topic));
        if(queryTerms.isEmpty()) return 0;
        var sectionTerms=DocumentChunker.terms(fold(section));
        long matched=queryTerms.stream().filter(sectionTerms::contains).count();
        double coverage=(double)matched/queryTerms.size();
        return coverage>=0.50 ? .08*coverage : 0;
    }
    public static double deterministicRerankBonus(String question,String topic,String section,String content) {
        double intent=Math.max(explanationBonus(question,topic,content),taskIntentBonus(question,content));
        return Math.min(.24,intent+exactPhraseBonus(topic,content)+sectionHeadingBonus(topic,section));
    }
    private static double unitScore(double value) {
        if(!Double.isFinite(value) || value<=0) return 0;
        return Math.min(1.0,value);
    }
    private static double nonNegativeFinite(double value) {
        return Double.isFinite(value) && value>0 ? value : 0;
    }
    private static boolean navigationChunk(String content) {
        String lower=content.toLowerCase(Locale.ROOT);
        return lower.contains("table of contents") || DOT_LEADER_CHUNK.matcher(lower).matches();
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
        var documentIds = Map.of(index.id(), index.documentId());
        if(isSummary(question)) {
            var summaryChunks=store.query("select * from assistant_chunks where index_id=? order by ordinal limit ?",
                AssistantStore.CHUNK,index.id(),topK());
            Context ctx=context(summaryChunks,documentIds,index.partialContent() || index.chunkCount()>topK(),"KEYWORD_FALLBACK");
            long durationMs = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos);
            monitoring.recordRetrieval("DOCUMENT","KEYWORD_FALLBACK",summaryChunks.size(),
                ctx.chunks().size(),0,0,ctx.chunks().isEmpty(),durationMs);
            return ctx;
        }
        boolean compatible=hasCompatibleEmbedding(index);
        String historyQuestion = isFollowUp(question) ? nullToEmpty(recentQuestion) : "";
        String lexicalQuestion = DocumentChunker.canonicalTopicQuery(question);
        var queryVector=compatible?semanticQuery(question+" "+historyQuestion):Optional.<float[]>empty();
        String effectiveMode=compatible && queryVector.isPresent() ? "HYBRID" : "KEYWORD_FALLBACK";
        var ranked=rank(index,lexicalQuestion,historyQuestion,queryVector,compatible,false,Set.of());
        boolean fallbackUsed = false;
        if(ranked.isEmpty() && System.nanoTime() < deadlineNanos && properties.getFallbackAttempts() > 0) {
            var correction = correctSpelling(lexicalQuestion, index.id(), deadlineNanos);
            if (correction.isPresent() && System.nanoTime() < deadlineNanos) {
                var corrected = correction.get();
                ranked = rank(index, corrected.question(), historyQuestion, queryVector, compatible, false, corrected.terms());
            }
            if (ranked.isEmpty() && System.nanoTime() < deadlineNanos) {
                ranked = rank(index,lexicalQuestion,historyQuestion,queryVector,compatible,true,Set.of());
            }
            fallbackUsed = !ranked.isEmpty();
        }
        if(ranked.isEmpty() && isCrossLanguageDocumentQuery(index, question)) {
            // Chỉ fallback lấy các đoạn đầu đại diện khi câu hỏi và tài liệu KHÁC ngôn ngữ
            // (ví dụ hỏi tiếng Việt trên tài liệu tiếng Anh khi chưa có embedding/từ khóa trùng trực tiếp).
            var fallbackChunks = store.query("select * from assistant_chunks where index_id=? order by ordinal limit ?",
                AssistantStore.CHUNK, index.id(), Math.min(topK(), 5));
            if(!fallbackChunks.isEmpty()) {
                fallbackUsed = true;
                Context ctx = context(fallbackChunks, documentIds, index.partialContent() || index.chunkCount() > fallbackChunks.size(), effectiveMode);
                long durationMs = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos);
                monitoring.recordRetrieval("DOCUMENT", effectiveMode, fallbackChunks.size(), ctx.chunks().size(), 0, 0, ctx.chunks().isEmpty(), durationMs);
                return ctx;
            }
        }
        Context ctx = context(ranked.stream().map(Ranked::chunk).toList(),documentIds,index.partialContent() || ranked.size()<index.chunkCount(),effectiveMode);
        long durationMs = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos);
        monitoring.recordRetrieval("DOCUMENT",effectiveMode,ranked.size(),ctx.chunks().size(),0,0,ctx.chunks().isEmpty(),durationMs);
        log.info("Assistant retrieval metrics: scope=DOCUMENT indexRef={} documentId={} configuredMode={} vectorCompatible={} effectiveMode={} candidatesFound={} chunksSelected={} contextChars={} estimatedTokens={} fallbackUsed={} durationMs={}",
                AssistantMonitoringService.safeId(index.id()), index.documentId(), properties.getRetrievalMode(), compatible, effectiveMode, ranked.size(),
                ctx.chunks().size(), ctx.text().length(), AssistantProperties.estimateTokens(ctx.text()), fallbackUsed, durationMs);
        return ctx;
    }

    /** Tìm trên các generation READY hiện hành; dùng cho widget không có ô chọn tài liệu. */
    public Context retrieveAny(String question,String recentQuestion) {
        com.hieu.edurepo.assistant.provider.AssistantWorkflowBudget.checkActive();
        long startedNanos = System.nanoTime();
        long deadlineNanos = startedNanos + java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(properties.getRetrievalTimeoutMillis());
        String lexicalQuestion = DocumentChunker.canonicalTopicQuery(question);
        String historyQuestion = isFollowUp(question) ? nullToEmpty(recentQuestion) : "";
        var candidateResult=candidateIndexesWithStats(lexicalQuestion);
        var current=candidateResult.current();
        var documentIds = new HashMap<String, Long>();
        current.forEach(index -> documentIds.put(index.id(), index.documentId()));
        int staleRejected=candidateResult.staleRejected();
        boolean summary = isSummary(question);
        if(current.isEmpty() && (summary || properties.getFallbackAttempts() == 0)) {
            long durationMs = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos);
            monitoring.recordRetrieval("GLOBAL",runtimeMode(),0,0,0,staleRejected,true,durationMs);
            return new Context(List.of(),"",false);
        }
        if(summary) {
            var chunks=new ArrayList<Chunk>();
            for(Index index:current) {
                chunks.addAll(store.query("select * from assistant_chunks where index_id=? order by ordinal limit 2",AssistantStore.CHUNK,index.id()));
                if(chunks.size()>=topK()) break;
            }
            Context ctx=context(chunks.stream().limit(topK()).toList(),documentIds,true,"KEYWORD_FALLBACK");
            long durationMs = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos);
            monitoring.recordRetrieval("GLOBAL","KEYWORD_FALLBACK",chunks.size(),ctx.chunks().size(),0,staleRejected,ctx.chunks().isEmpty(),durationMs);
            return ctx;
        }
        Set<String> compatibleIndexIds = new HashSet<>();
        for (Index index : current) {
            if (hasCompatibleEmbedding(index)) {
                compatibleIndexIds.add(index.id());
            }
        }
        long compatibleCount = compatibleIndexIds.size();
        boolean anyCompatible=compatibleCount>0;
        var queryOutcome=anyCompatible && properties.isEmbeddingEnabled() && "HYBRID".equalsIgnoreCase(properties.getRetrievalMode())
            ?embeddings.queryWithOutcome((question+" "+historyQuestion).strip())
            :new EmbeddingService.QueryOutcome(Optional.empty(),null);
        var queryVector=queryOutcome.vector();
        String effectiveMode=anyCompatible && queryVector.isPresent() ? "HYBRID" : "KEYWORD_FALLBACK";
        var all=new ArrayList<Ranked>();
        for(Index index:current) {
            if(System.nanoTime() > deadlineNanos && !all.isEmpty()) {
                log.warn("Assistant global retrieval reached timeout budget ({} ms), returning partial candidates", properties.getRetrievalTimeoutMillis());
                break;
            }
            all.addAll(rank(index,lexicalQuestion,historyQuestion,queryVector,compatibleIndexIds.contains(index.id()),false,Set.of()));
        }
        boolean fallbackUsed = false;
        if(all.isEmpty() && System.nanoTime() < deadlineNanos && properties.getFallbackAttempts() > 0) {
            var correction = correctSpelling(lexicalQuestion, null, deadlineNanos);
            if (correction.isPresent() && System.nanoTime() < deadlineNanos) {
                var corrected = correction.get();
                var correctedCandidates = candidateIndexesWithStats(corrected.question());
                staleRejected += correctedCandidates.staleRejected();
                for (Index index : correctedCandidates.current()) {
                    documentIds.put(index.id(), index.documentId());
                    if (System.nanoTime() >= deadlineNanos) break;
                    // Reuse the original embedding when available. Spelling recovery never calls OpenAI again.
                    boolean compatible = queryVector.isPresent()
                            && (compatibleIndexIds.contains(index.id()) || hasCompatibleEmbedding(index));
                    all.addAll(rank(index,corrected.question(),historyQuestion,queryVector,compatible,false,corrected.terms()));
                }
            }
            if (all.isEmpty()) {
                for(Index index:current) {
                    if(System.nanoTime() > deadlineNanos) break;
                    all.addAll(rank(index,lexicalQuestion,historyQuestion,queryVector,compatibleIndexIds.contains(index.id()),true,Set.of()));
                }
            }
            fallbackUsed = !all.isEmpty();
        }
        int limit = fallbackUsed ? Math.min(topK(), properties.getMaxAdditionalSearchResults()) : topK();
        var selected=all.stream().collect(java.util.stream.Collectors.toMap(r->r.chunk().id(),r->r,(a,b)->a.score()>=b.score()?a:b))
            .values().stream().sorted(Comparator.comparingDouble(Ranked::score).reversed()
                .thenComparing(r->r.chunk().id())).limit(limit).map(Ranked::chunk).toList();
        Context ctx = context(selected,documentIds,!current.isEmpty() || !selected.isEmpty(),effectiveMode);
        long durationMs = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos);
        monitoring.recordRetrieval("GLOBAL",effectiveMode,all.size(),ctx.chunks().size(),0,staleRejected,ctx.chunks().isEmpty(),durationMs);
        log.info("Assistant retrieval metrics: scope=GLOBAL configuredMode={} effectiveMode={} candidateIndexes={} compatibleIndexes={} staleRejected={} candidatesFound={} chunksSelected={} contextChars={} estimatedTokens={} fallbackUsed={} durationMs={}",
                properties.getRetrievalMode(), effectiveMode, current.size(), compatibleCount, staleRejected, all.size(), ctx.chunks().size(), ctx.text().length(),
                AssistantProperties.estimateTokens(ctx.text()), fallbackUsed, durationMs);
        com.hieu.edurepo.assistant.provider.AssistantWorkflowBudget.checkActive();
        return new Context(ctx.chunks(),ctx.text(),ctx.partial(),ctx.retrievalMode(),queryOutcome.errorCode());
    }

    /** Recheck public/current eligibility immediately before any evidence is sent to generation. */
    public Context revalidateGlobal(Context selected) {
        com.hieu.edurepo.assistant.provider.AssistantWorkflowBudget.checkActive();
        var documentIds = new HashMap<String, Long>();
        for (Chunk chunk : selected.chunks()) {
            if (documentIds.containsKey(chunk.indexId())) continue;
            Index index = store.index(chunk.indexId());
            if (!"PUBLIC".equals(index.scopeType())) throw AssistantFailure.missing();
            requireEligible(index);
            access.requireCurrent(index);
            documentIds.put(index.id(), index.documentId());
        }
        return context(selected.chunks(),documentIds,selected.partial(),selected.retrievalMode(),true);
    }

    public boolean hasCompatibleEmbedding(Index index) {
        String activeModel = embeddings.activeModel();
        int activeDims = embeddings.activeDimensions();
        return index!=null
            && "READY".equals(index.status())
            && index.chunkCount()>0
            && AssistantIndexService.algorithm(properties).equals(index.algorithm())
            && "READY".equals(index.embeddingStatus())
            && Objects.equals(index.embeddingModel(), activeModel)
            && store.count("select count(*) from assistant_chunk_embeddings where index_id=? and model=? and dimensions=?",
                index.id(), activeModel, activeDims)==index.chunkCount();
    }

    public List<Index> candidateIndexes(String question) {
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

    private Optional<RetrievalQuerySpelling.Correction> correctSpelling(String question, String indexId, long deadline) {
        return RetrievalQuerySpelling.correct(fold(question), variants -> {
            if (System.nanoTime() >= deadline) return Set.of();
            if (indexId != null) {
                return Set.copyOf(store.named().queryForList("""
                        select distinct term from assistant_terms
                        where index_id=:index and term in (:terms) limit 2
                        """,Map.of("index",indexId,"terms",variants),String.class));
            }
            return Set.copyOf(store.named().queryForList("""
                    select distinct t.term from assistant_terms t
                    join assistant_indexes i on i.id=t.index_id
                    join documents d on d.id=i.document_id
                    where t.term in (:terms) and i.scope_type='PUBLIC' and i.status='READY'
                      and i.chunk_count>0 and d.status='PUBLISHED'
                      and (i.algorithm=:algorithm or i.algorithm like :v4Pattern)
                      and not exists (select 1 from assistant_indexes p where p.document_id=i.document_id
                          and p.scope_type='PUBLIC' and p.status='PROCESSING')
                    limit 2
                    """,Map.of("terms",variants,"algorithm",AssistantIndexService.algorithm(properties),
                    "v4Pattern",AssistantIndexService.ALGORITHM_PREFIX+"%"),String.class));
        });
    }

    private List<Ranked> rank(Index index,String question,String recentQuestion,Optional<float[]> queryVector,
                              boolean compatible,boolean relaxedFallback,Set<String> requiredTerms) {
        Set<String> queryWords=DocumentChunker.topicTerms(question);
        Set<String> bilingualWords=DocumentChunker.expandBilingualTopicTerms(question);
        var words=new LinkedHashSet<>(DocumentChunker.queryTerms(String.join(" ",bilingualWords)));
        if (!recentQuestion.isBlank()) words.addAll(DocumentChunker.queryTerms(String.join(" ",DocumentChunker.expandBilingualTopicTerms(recentQuestion))));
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
        var identifierTerms = queryWords.stream()
                .filter(term -> term.chars().anyMatch(Character::isDigit) && term.chars().anyMatch(Character::isLetter))
                .collect(java.util.stream.Collectors.toSet());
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
        if(compatible && queryVector.isPresent()) {
            var vectors=store.query("""
                select c.*,e.vector_data from assistant_chunk_embeddings e join assistant_chunks c on c.id=e.chunk_id
                where e.index_id=? and c.index_id=? and e.model=? and e.dimensions=?
                """,(r,n)->new VectorChunk(AssistantStore.CHUNK.mapRow(r,n),EmbeddingService.decode(r.getBytes("vector_data"))),
                index.id(),index.id(),embeddings.activeModel(),embeddings.activeDimensions());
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
        String foldedTitle = fold(metadata.title());
        String foldedMeta = fold(String.join(" ", nullToEmpty(metadata.keywords()), nullToEmpty(metadata.description()), nullToEmpty(metadata.summary()),
            nullToEmpty(metadata.category()), nullToEmpty(metadata.department())));
        double titleScore = Math.max(keywordScore(normalizedQuestion, queryWords, foldedTitle),
            bilingualOverlapScore(bilingualWords, queryWords.size(), foldedTitle));
        double metadataScore = Math.max(keywordScore(normalizedQuestion, queryWords, foldedMeta),
            bilingualOverlapScore(bilingualWords, queryWords.size(), foldedMeta));
        for(String id:ids) {
            Ranked l=lexical.get(id),s=semantic.get(id);Chunk chunk=l!=null?l.chunk():s.chunk();
            if(navigationChunk(chunk.content())) continue;
            if(!requiredTerms.isEmpty() && !DocumentChunker.terms(chunk.content()).containsAll(requiredTerms)) continue;
            double lexicalScore=l==null?0:l.lexical(),semanticScore=s==null?0:s.semantic();
            String content = fold(chunk.content());
            double contentScore = Math.max(keywordScore(normalizedQuestion, queryWords, content),
                bilingualOverlapScore(bilingualWords, queryWords.size(), content));
            double retrievalScore = combineRetrievalScores(lexicalScore,semanticScore,
                properties.getKeywordWeight(),properties.getSemanticWeight());
            double finalScore = calculateFinalScore(retrievalScore, titleScore, contentScore, metadataScore)
                + deterministicRerankBonus(question,normalizedQuestion,chunk.section(),content);
            boolean lexicalEvidence = contentScore > 0 && hasEnoughContentEvidence(queryWords.size(), contentScore);
            // In lexical fallback, retain an exact identifier supported by other words in the excerpt
            // the provider will actually receive. A match past the truncation boundary cannot support a citation.
            if (queryVector.isEmpty() && lexicalEvidence && !identifierTerms.isEmpty()) {
                var visibleTerms = DocumentChunker.terms(truncateChunkContent(chunk.content(), maxExcerptChars()));
                if (!Collections.disjoint(identifierTerms, visibleTerms)
                        && queryWords.stream().filter(visibleTerms::contains).limit(2).count() == 2) {
                    finalScore = Math.max(finalScore, lexicalScore);
                }
            }
            boolean strongTitleMatch = titleScore >= 0.80;
            boolean semanticEvidence = semanticScore >= effectiveThreshold;
            boolean strongSemanticMatch = semanticScore >= Math.max(0.55, properties.getMinSimilarityScore());
            // A keyword in the title or partial overlap in the body should not suppress a valid vector-only match.
            if (semanticEvidence && !lexicalEvidence) {
                finalScore = Math.max(finalScore, semanticScore);
            }
            if (relaxedFallback) {
                // Controlled 2nd-pass fallback: requires at least 50% topic term overlap in content + lexical match,
                // never matches unrelated questions where contentScore is 0.
                if (contentScore < 0.50 || lexicalScore < 0.30 || finalScore < effectiveThreshold) continue;
            } else {
                if ((phraseQuery && !semanticEvidence && !lexicalEvidence)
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
        return DIACRITICS.matcher(
                Normalizer.normalize(nullToEmpty(value).toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                        .replace('đ', 'd'))
                .replaceAll("");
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
    private Context context(List<Chunk> candidates, Map<String, Long> documentIds, boolean partial, String retrievalMode) {
        return context(candidates,documentIds,partial,retrievalMode,false);
    }
    private Context context(List<Chunk> candidates, Map<String, Long> documentIds, boolean partial, String retrievalMode, boolean strictTokens) {
        var selected=new ArrayList<Chunk>();var text=new StringBuilder();
        var documents=new LinkedHashSet<String>();
        var seenChunkIds=new HashSet<String>();
        var seenContentHashes=new HashSet<String>();
        int duplicates = 0;
        boolean admin = com.hieu.edurepo.assistant.provider.AssistantWorkflowBudget.isAdminRequest();
        int maxChunks = Math.min(topK(), Math.max(1, admin ? 8 : properties.getMaxChunksPerAnswer()));
        int maxChunkChars = maxExcerptChars();
        int maxContextChars = Math.max(100, admin ? 24000 : properties.getMaxContextChars());
        int maxTokenBudget = Math.max(50, admin ? properties.getAdminMaxContextTokensBudget()
                : properties.getMaxContextTokensBudget());

        List<Chunk> dedupedCandidates = HybridRetrievalFusion.deduplicate(candidates, HybridRetrievalFusion.DEFAULT_DEDUP_JACCARD_THRESHOLD);
        for(Chunk chunk:dedupedCandidates) {
            if(chunk == null || chunk.id() == null || chunk.content() == null || chunk.content().isBlank()) continue;
            if(selected.size() >= maxChunks) break;
            Long documentId = documentIds.get(chunk.indexId());
            if (documentId == null) continue;
            // A citation carries the original excerpt. Omit credential-bearing chunks before selection.
            if (!chunk.content().equals(ModelText.redact(chunk.content()))
                    || (chunk.section() != null && !chunk.section().equals(ModelText.redact(chunk.section())))) continue;
            if(!seenChunkIds.add(chunk.id())) { duplicates++; continue; }
            String contentHash = chunk.textHash() != null && !chunk.textHash().isBlank()
                    ? chunk.textHash() : DocumentChunker.hash(chunk.content().strip());
            if(!seenContentHashes.add(contentHash)) { duplicates++; continue; }
            if(!documents.contains(chunk.indexId()) && documents.size()>=Math.max(1,properties.getMaxRetrievalDocuments())) continue;

            String snippet = ModelText.sanitizeDocumentExcerpt(truncateChunkContent(chunk.content(), maxChunkChars));
            String sectionHeader = chunk.section() != null ? ModelText.sanitizeDocumentExcerpt(chunk.section()) : "";
            // Each source occupies one JSON line. Embedded newlines remain inside its text field.
            String addition = SOURCE_JSON.writeValueAsString(Map.of("citation", "[S" + (selected.size()+1) + "]",
                    "documentId", documentId, "indexId", chunk.indexId(), "chunkId", chunk.id(), "section", sectionHeader, "text", snippet)) + "\n";
            if(text.length()+addition.length()>maxContextChars) break;
            if(AssistantProperties.estimateTokens(text.toString() + addition) > maxTokenBudget
                    && (strictTokens || !selected.isEmpty())) break;

            selected.add(chunk);documents.add(chunk.indexId());text.append(addition);
        }
        log.debug("Assistant final context chunks={} totalChars={} estimatedTokens={} mode={} duplicateChunksRemoved={}", selected.size(),
            text.length(), AssistantProperties.estimateTokens(text.toString()), retrievalMode, duplicates);
        return new Context(List.copyOf(selected),text.toString(),partial || selected.size()<candidates.size(),retrievalMode);
    }
    private int maxExcerptChars() {
        return Math.max(120, com.hieu.edurepo.assistant.provider.AssistantWorkflowBudget.isAdminRequest()
                ? 2400 : properties.getMaxChunkCharsSent());
    }

    public static String truncateChunkContent(String content, int maxChars) {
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
