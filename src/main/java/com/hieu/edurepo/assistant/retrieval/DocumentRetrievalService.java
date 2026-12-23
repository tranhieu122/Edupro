package com.hieu.edurepo.assistant.retrieval;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.hieu.edurepo.assistant.security.AssistantAccessPolicy;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.assistant.model.TextLanguage;
import com.hieu.edurepo.assistant.python.PythonRerankingProvider;
import com.hieu.edurepo.assistant.security.ModelText;
import java.text.Normalizer;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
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
    private static final ExecutorService SUBQUERY_EXECUTOR = new ThreadPoolExecutor(
            2, 2, 30L, TimeUnit.SECONDS, new ArrayBlockingQueue<>(32),
            Thread.ofPlatform().daemon().name("rag5-subquery-", 0).factory(),
            new ThreadPoolExecutor.CallerRunsPolicy());
    private final AssistantStore store;
    private final AssistantAccessPolicy access;
    private final AssistantProperties properties;
    private final EmbeddingService embeddings;
    private final AssistantMonitoringService monitoring;
    private volatile AdvancedRagPlanner planner;
    private volatile ExtractiveContextCompressor compressor;
    private volatile RetrievalQualityGate qualityGate;
    private volatile PythonRerankingProvider pythonReranker;
    private final LocalCrossFeatureReranker javaLocalReranker = new LocalCrossFeatureReranker();
    private record ChunkVector(String chunkId, float[] vector) {}
    /**
     * Immutable per-(indexId, model, dimensions) lightweight vector cache (chunkId + float[] only, no chunk text).
     * Eliminates 50 full MySQL BLOB+TEXT joins per query, cutting hybrid retrieval from ~5.5s to <100ms.
     */
    private final Cache<String, List<ChunkVector>> indexVectorCache = Caffeine.newBuilder()
            .maximumSize(250)
            .expireAfterAccess(Duration.ofMinutes(30))
            .build();

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setPlanner(AdvancedRagPlanner planner) { this.planner = planner; }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setCompressor(ExtractiveContextCompressor compressor) { this.compressor = compressor; }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setQualityGate(RetrievalQualityGate qualityGate) { this.qualityGate = qualityGate; }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setPythonReranker(PythonRerankingProvider pythonReranker) { this.pythonReranker = pythonReranker; }

    private AdvancedRagPlanner effectivePlanner() {
        AdvancedRagPlanner p = this.planner;
        if (p == null) {
            p = new AdvancedRagPlanner(properties);
            this.planner = p;
        }
        return p;
    }

    private ExtractiveContextCompressor effectiveCompressor() {
        ExtractiveContextCompressor c = this.compressor;
        if (c == null) {
            c = new ExtractiveContextCompressor();
            this.compressor = c;
        }
        return c;
    }

    private RetrievalQualityGate effectiveQualityGate() {
        RetrievalQualityGate g = this.qualityGate;
        if (g == null) {
            g = new RetrievalQualityGate();
            this.qualityGate = g;
        }
        return g;
    }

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

    public record RagTraceMetadata(
            String retrievalLevel,
            int subQueriesCount,
            String evidenceStatus,
            int correctiveAttempts,
            boolean rrfUsed,
            String rerankerUsed,
            int compressionTokensSaved,
            int parentExpandedChunks,
            List<String> subQueries
    ) {
        public static RagTraceMetadata empty() {
            return new RagTraceMetadata("LEVEL_2_STANDARD_HYBRID", 1, "SUFFICIENT_EVIDENCE", 0, false, "NONE", 0, 0, List.of());
        }
    }

    public record Context(List<Chunk> chunks,String text,boolean partial,String retrievalMode,String recoveryBlockedReason,RagTraceMetadata trace) {
        public Context(List<Chunk> chunks,String text,boolean partial,String retrievalMode,String recoveryBlockedReason) {
            this(chunks,text,partial,retrievalMode,recoveryBlockedReason,RagTraceMetadata.empty());
        }
        public Context(List<Chunk> chunks,String text,boolean partial,String retrievalMode) {
            this(chunks,text,partial,retrievalMode,null,RagTraceMetadata.empty());
        }
        public Context(List<Chunk> chunks,String text,boolean partial) {
            this(chunks,text,partial,"KEYWORD_FALLBACK",null,RagTraceMetadata.empty());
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
        boolean adminReq = com.hieu.edurepo.assistant.provider.AssistantWorkflowBudget.isAdminRequest();
        var plan = effectivePlanner().plan(question, true, adminReq);
        String historyQuestion = isFollowUp(question) ? nullToEmpty(recentQuestion) : "";
        String lexicalQuestion = DocumentChunker.canonicalTopicQuery(plan.normalized().normalizedQuery());
        var queryVector=compatible?semanticQuery(plan.normalized().normalizedQuery()+" "+historyQuestion):Optional.<float[]>empty();
        String effectiveMode=compatible && queryVector.isPresent() ? "HYBRID" : "KEYWORD_FALLBACK";
        var ranked = rankWithSubQueries(List.of(index), plan, lexicalQuestion, historyQuestion, queryVector,
                compatible ? Set.of(index.id()) : Set.of(), Map.of(), deadlineNanos);
        boolean fallbackUsed = false;
        int correctiveAttempts = 0;
        boolean correctiveRecovered = false;
        if(ranked.isEmpty() && System.nanoTime() < deadlineNanos && properties.getFallbackAttempts() > 0) {
            var correction = correctSpelling(lexicalQuestion, index.id(), deadlineNanos);
            if (correction.isPresent() && System.nanoTime() < deadlineNanos) {
                var corrected = correction.get();
                ranked = rank(index, corrected.question(), historyQuestion, queryVector, compatible, false, corrected.terms(), plan);
            }
            if (ranked.isEmpty() && System.nanoTime() < deadlineNanos) {
                ranked = rank(index,lexicalQuestion,historyQuestion,queryVector,compatible,true,Set.of(), plan);
            }
            fallbackUsed = !ranked.isEmpty();
        }
        // Corrective RAG Quality Gate (strictly scoped to this document's index, 0 extra LLM calls)
        var assessment = effectiveQualityGate().assess(plan.normalized(), plan.subQueries(),
                ranked.stream().map(Ranked::chunk).toList(), ranked.isEmpty() ? 0.0 : ranked.getFirst().score());
        if (properties.isCorrectiveRetrievalEnabled() && assessment.shouldTriggerCorrective()
                && properties.getMaxCorrectiveAttempts() > 0 && System.nanoTime() < deadlineNanos) {
            correctiveAttempts++;
            List<Ranked> corrective = runScopedCorrectivePass(index, plan, assessment, historyQuestion, queryVector, compatible, deadlineNanos);
            if (!corrective.isEmpty()) {
                ranked = fuseRankedLists(List.of(ranked, corrective), plan.candidatePoolSize());
                var postAssessment = effectiveQualityGate().assess(plan.normalized(), plan.subQueries(),
                        ranked.stream().map(Ranked::chunk).toList(), ranked.isEmpty() ? 0.0 : ranked.getFirst().score());
                correctiveRecovered = postAssessment.status() == RetrievalQualityGate.EvidenceStatus.SUFFICIENT_EVIDENCE
                        || postAssessment.subQueryCoverage() > assessment.subQueryCoverage()
                        || ranked.size() > assessment.candidateCount();
                assessment = postAssessment;
            }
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
        long rerankStart = System.nanoTime();
        var rerankOutcome = applyLocalReranking(plan.normalized().normalizedQuery(), ranked, plan.targetChunks());
        long rerankMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - rerankStart);
        List<Chunk> orderedChunks = rerankOutcome.chunks();
        int parentExpanded = 0;
        if (plan.parentExpansionAllowed() && !orderedChunks.isEmpty() && orderedChunks.size() < plan.targetChunks()) {
            var expanded = expandParentSectionNeighbors(orderedChunks, Set.of(index.id()), plan.targetChunks());
            parentExpanded = Math.max(0, expanded.size() - orderedChunks.size());
            orderedChunks = expanded;
        }
        var built = buildAdvancedContext(orderedChunks, documentIds, index.partialContent() || ranked.size() < index.chunkCount(),
                effectiveMode, false, plan, assessment, correctiveAttempts, rerankOutcome.rerankerUsed(), parentExpanded, rerankOutcome.scoresByChunkId());
        long durationMs = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos);
        monitoring.recordRetrieval("DOCUMENT",effectiveMode,ranked.size(),built.chunks().size(),0,0,built.chunks().isEmpty(),durationMs);
        monitoring.recordRag5Execution("DOCUMENT", plan.level().name(), plan.subQueries().size(), ranked.size(),
                built.chunks().size(), assessment.status().name(), correctiveAttempts, correctiveRecovered,
                rerankOutcome.rerankerUsed(), rerankMs, built.trace().compressionTokensSaved(), durationMs);
        log.info("Assistant retrieval metrics: scope=DOCUMENT indexRef={} documentId={} configuredMode={} vectorCompatible={} effectiveMode={} strategy={} evidenceStatus={} candidatesFound={} chunksSelected={} contextChars={} estimatedTokens={} compressionSaved={} fallbackUsed={} durationMs={}",
                AssistantMonitoringService.safeId(index.id()), index.documentId(), properties.getRetrievalMode(), compatible, effectiveMode,
                plan.level(), assessment.status(), ranked.size(),
                built.chunks().size(), built.text().length(), AssistantProperties.estimateTokens(built.text()),
                built.trace().compressionTokensSaved(), fallbackUsed, durationMs);
        return built;
    }

    /** Tìm trên các generation READY hiện hành; dùng cho widget không có ô chọn tài liệu. */
    public Context retrieveAny(String question,String recentQuestion) {
        return retrieveAny(question, recentQuestion, Set.of());
    }

    public Context retrieveReferenced(String question, List<Long> ids) {
        if (ids == null || ids.isEmpty()) return new Context(List.of(), "", false, "REFERENCE_EMPTY");
        return retrieveAny(question, "", Set.copyOf(ids));
    }

    private Context retrieveAny(String question, String recentQuestion, Set<Long> referencedIds) {
        com.hieu.edurepo.assistant.provider.AssistantWorkflowBudget.checkActive();
        long startedNanos = System.nanoTime();
        long deadlineNanos = startedNanos + java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(properties.getRetrievalTimeoutMillis());
        boolean adminReq = com.hieu.edurepo.assistant.provider.AssistantWorkflowBudget.isAdminRequest();
        var plan = effectivePlanner().plan(question, false, adminReq);
        String lexicalQuestion = DocumentChunker.canonicalTopicQuery(plan.normalized().normalizedQuery());
        String historyQuestion = isFollowUp(question) ? nullToEmpty(recentQuestion) : "";
        var candidateResult = referencedIds.isEmpty() ? candidateIndexesWithStats(lexicalQuestion) : referencedIndexes(referencedIds);
        var current=new ArrayList<>(candidateResult.current());
        var documentIds = new HashMap<String, Long>();
        current.forEach(index -> documentIds.put(index.id(), index.documentId()));
        int staleRejected=candidateResult.staleRejected();
        // For Level 3 multi-step/multi-doc queries, also discover candidate indexes matching decomposed sub-queries
        if (referencedIds.isEmpty() && plan.subQueries().size() > 1 && System.nanoTime() < deadlineNanos) {
            Set<String> existingIdx = new HashSet<>(documentIds.keySet());
            for (String sq : plan.subQueries()) {
                if (System.nanoTime() >= deadlineNanos) break;
                var subCand = candidateIndexesWithStats(DocumentChunker.canonicalTopicQuery(sq));
                staleRejected += subCand.staleRejected();
                for (Index idx : subCand.current()) {
                    if (existingIdx.add(idx.id())) {
                        current.add(idx);
                        documentIds.put(idx.id(), idx.documentId());
                    }
                }
            }
        }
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
        Set<String> compatibleIndexIds = compatibleIndexIdsBatch(current);
        long compatibleCount = compatibleIndexIds.size();
        boolean anyCompatible=compatibleCount>0;
        var queryOutcome=anyCompatible && properties.isEmbeddingEnabled() && "HYBRID".equalsIgnoreCase(properties.getRetrievalMode())
            ?embeddings.queryWithOutcome((plan.normalized().normalizedQuery()+" "+historyQuestion).strip())
            :new EmbeddingService.QueryOutcome(Optional.empty(),null);
        var queryVector=queryOutcome.vector();
        String effectiveMode=anyCompatible && queryVector.isPresent() ? "HYBRID" : "KEYWORD_FALLBACK";
        Map<Long, DocumentMeta> preloadedMeta = loadDocumentMetaBatch(current);
        if (anyCompatible && queryVector.isPresent()) {
            warmIndexVectorCache(compatibleIndexIds);
        }
        List<Ranked> all = new ArrayList<>(rankWithSubQueries(current, plan, lexicalQuestion, historyQuestion, queryVector, compatibleIndexIds, preloadedMeta, deadlineNanos));
        boolean fallbackUsed = false;
        int correctiveAttempts = 0;
        boolean correctiveRecovered = false;
        if(all.isEmpty() && System.nanoTime() < deadlineNanos && properties.getFallbackAttempts() > 0) {
            var correction = correctSpelling(lexicalQuestion, null, deadlineNanos);
            if (correction.isPresent() && System.nanoTime() < deadlineNanos) {
                var corrected = correction.get();
                var correctedCandidates = referencedIds.isEmpty() ? candidateIndexesWithStats(corrected.question()) : referencedIndexes(referencedIds);
                staleRejected += correctedCandidates.staleRejected();
                for (Index index : correctedCandidates.current()) {
                    documentIds.put(index.id(), index.documentId());
                    if (System.nanoTime() >= deadlineNanos) break;
                    // Reuse the original embedding when available. Spelling recovery never calls OpenAI again.
                    boolean compatible = queryVector.isPresent()
                            && (compatibleIndexIds.contains(index.id()) || hasCompatibleEmbedding(index));
                    all.addAll(rank(index,corrected.question(),historyQuestion,queryVector,compatible,false,corrected.terms(), plan));
                }
            }
            if (all.isEmpty()) {
                for(Index index:current) {
                    if(System.nanoTime() > deadlineNanos) break;
                    all.addAll(rank(index,lexicalQuestion,historyQuestion,queryVector,compatibleIndexIds.contains(index.id()),true,Set.of(), plan));
                }
            }
            fallbackUsed = !all.isEmpty();
        }
        // Corrective RAG Quality Gate (bounded local corrective pass over authorized PUBLIC indexes, 0 extra LLM calls)
        List<Ranked> dedupedRanked = deduplicateRanked(all);
        var assessment = effectiveQualityGate().assess(plan.normalized(), plan.subQueries(),
                dedupedRanked.stream().map(Ranked::chunk).toList(), dedupedRanked.isEmpty() ? 0.0 : dedupedRanked.getFirst().score());
        if (referencedIds.isEmpty() && properties.isCorrectiveRetrievalEnabled() && assessment.shouldTriggerCorrective()
                && properties.getMaxCorrectiveAttempts() > 0 && System.nanoTime() < deadlineNanos) {
            int maxAttempts = properties.getMaxCorrectiveAttempts();
            for (int attempt = 0; attempt < maxAttempts && assessment.shouldTriggerCorrective() && System.nanoTime() < deadlineNanos; attempt++) {
                correctiveAttempts++;
                List<Ranked> recovered = runGlobalCorrectivePass(current, documentIds, compatibleIndexIds, plan, assessment, historyQuestion, queryVector, deadlineNanos);
                if (!recovered.isEmpty()) {
                    dedupedRanked = fuseRankedLists(List.of(dedupedRanked, recovered), plan.candidatePoolSize());
                    var post = effectiveQualityGate().assess(plan.normalized(), plan.subQueries(),
                            dedupedRanked.stream().map(Ranked::chunk).toList(), dedupedRanked.isEmpty() ? 0.0 : dedupedRanked.getFirst().score());
                    if (post.status() == RetrievalQualityGate.EvidenceStatus.SUFFICIENT_EVIDENCE
                            || post.subQueryCoverage() > assessment.subQueryCoverage()
                            || dedupedRanked.size() > assessment.candidateCount()) {
                        correctiveRecovered = true;
                    }
                    assessment = post;
                } else {
                    break;
                }
            }
        }
        int limit = fallbackUsed ? Math.min(topK(), properties.getMaxAdditionalSearchResults())
                : Math.min(AdvancedRagPlanner.HARD_MAX_CONTEXT_CHUNKS, Math.max(topK(), plan.targetChunks()));
        List<Ranked> topCandidates = dedupedRanked.stream().limit(Math.max(limit, Math.min(20, plan.candidatePoolSize()))).toList();
        long rerankStart = System.nanoTime();
        var rerankOutcome = applyLocalReranking(plan.normalized().normalizedQuery(), topCandidates, limit);
        long rerankMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - rerankStart);
        List<Chunk> selected = rerankOutcome.chunks();
        int parentExpanded = 0;
        if (plan.parentExpansionAllowed() && !selected.isEmpty() && selected.size() < plan.targetChunks()) {
            var expanded = expandParentSectionNeighbors(selected, documentIds.keySet(), plan.targetChunks());
            parentExpanded = Math.max(0, expanded.size() - selected.size());
            selected = expanded;
        }
        Context ctx = buildAdvancedContext(selected, documentIds, !current.isEmpty() || !selected.isEmpty(), effectiveMode, false,
                plan, assessment, correctiveAttempts, rerankOutcome.rerankerUsed(), parentExpanded, rerankOutcome.scoresByChunkId());
        long durationMs = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos);
        monitoring.recordRetrieval("GLOBAL",effectiveMode,dedupedRanked.size(),ctx.chunks().size(),0,staleRejected,ctx.chunks().isEmpty(),durationMs);
        monitoring.recordRag5Execution("GLOBAL", plan.level().name(), plan.subQueries().size(), dedupedRanked.size(),
                ctx.chunks().size(), assessment.status().name(), correctiveAttempts, correctiveRecovered,
                rerankOutcome.rerankerUsed(), rerankMs, ctx.trace().compressionTokensSaved(), durationMs);
        log.info("Assistant retrieval metrics: scope=GLOBAL configuredMode={} effectiveMode={} strategy={} evidenceStatus={} candidateIndexes={} compatibleIndexes={} staleRejected={} candidatesFound={} chunksSelected={} contextChars={} estimatedTokens={} compressionSaved={} fallbackUsed={} durationMs={}",
                properties.getRetrievalMode(), effectiveMode, plan.level(), assessment.status(), current.size(), compatibleCount,
                staleRejected, dedupedRanked.size(), ctx.chunks().size(), ctx.text().length(),
                AssistantProperties.estimateTokens(ctx.text()), ctx.trace().compressionTokensSaved(), fallbackUsed, durationMs);
        com.hieu.edurepo.assistant.provider.AssistantWorkflowBudget.checkActive();
        return new Context(ctx.chunks(),ctx.text(),ctx.partial(),ctx.retrievalMode(),queryOutcome.errorCode(),ctx.trace());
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

    private Set<String> compatibleIndexIdsBatch(List<Index> indexes) {
        if (indexes == null || indexes.isEmpty()) return Set.of();
        if (indexes.size() == 1) {
            return hasCompatibleEmbedding(indexes.getFirst()) ? Set.of(indexes.getFirst().id()) : Set.of();
        }
        String activeModel = embeddings.activeModel();
        int activeDims = embeddings.activeDimensions();
        String algo = AssistantIndexService.algorithm(properties);
        Map<String, Index> eligible = new LinkedHashMap<>();
        for (Index idx : indexes) {
            if (idx != null && "READY".equals(idx.status()) && idx.chunkCount() > 0
                    && algo.equals(idx.algorithm()) && "READY".equals(idx.embeddingStatus())
                    && Objects.equals(idx.embeddingModel(), activeModel)) {
                eligible.put(idx.id(), idx);
            }
        }
        if (eligible.isEmpty()) return Set.of();
        try {
            var named = store.named();
            if (named == null) throw new IllegalStateException("named template unavailable");
            Map<String, Long> counts = new HashMap<>(eligible.size() * 2);
            named.query("""
                    select index_id, count(*) as cnt from assistant_chunk_embeddings
                    where index_id in (:ids) and model=:model and dimensions=:dims
                    group by index_id
                    """,
                    Map.of("ids", List.copyOf(eligible.keySet()), "model", activeModel, "dims", activeDims),
                    rs -> {
                        counts.put(rs.getString("index_id"), rs.getLong("cnt"));
                    });
            Set<String> compatible = new HashSet<>(eligible.size());
            for (var entry : eligible.entrySet()) {
                if (counts.getOrDefault(entry.getKey(), 0L) == entry.getValue().chunkCount()) {
                    compatible.add(entry.getKey());
                }
            }
            return compatible;
        } catch (Exception ignored) {
            Set<String> fallback = new HashSet<>();
            for (Index idx : eligible.values()) {
                if (hasCompatibleEmbedding(idx)) fallback.add(idx.id());
            }
            return fallback;
        }
    }

    private Map<Long, DocumentMeta> loadDocumentMetaBatch(Collection<Index> indexes) {
        if (indexes == null || indexes.isEmpty()) return Map.of();
        Set<Long> docIds = new LinkedHashSet<>();
        for (Index idx : indexes) {
            if (idx != null) docIds.add(idx.documentId());
        }
        if (docIds.isEmpty()) return Map.of();
        try {
            var named = store.named();
            if (named == null) return Map.of();
            Map<Long, DocumentMeta> meta = new HashMap<>(docIds.size() * 2);
            named.query("""
                    select d.id, d.title, d.description, d.summary, d.keywords,
                           coalesce(c.name,''), coalesce(dp.name,''), d.language_code
                    from documents d
                    left join categories c on c.id=d.category_id
                    left join departments dp on dp.id=d.department_id
                    where d.id in (:ids)
                    """,
                    Map.of("ids", List.copyOf(docIds)),
                    rs -> {
                        meta.put(rs.getLong(1), new DocumentMeta(
                                rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                                rs.getString(6), rs.getString(7), rs.getString(8)));
                    });
            return meta;
        } catch (Exception ignored) {
            return Map.of();
        }
    }

    private String vectorCacheKey(String indexId, String model, int dims) {
        return indexId + "|" + model + "|" + dims;
    }

    private void warmIndexVectorCache(Set<String> compatibleIndexIds) {
        if (compatibleIndexIds == null || compatibleIndexIds.isEmpty()) return;
        String activeModel = embeddings.activeModel();
        int activeDims = embeddings.activeDimensions();
        List<String> missing = new ArrayList<>();
        for (String idxId : compatibleIndexIds) {
            if (indexVectorCache.getIfPresent(vectorCacheKey(idxId, activeModel, activeDims)) == null) {
                missing.add(idxId);
            }
        }
        if (missing.isEmpty()) return;
        try {
            var named = store.named();
            if (named == null) return;
            Map<String, List<ChunkVector>> grouped = new HashMap<>(missing.size() * 2);
            for (String idxId : missing) grouped.put(idxId, new ArrayList<>());
            named.query("""
                    select index_id, chunk_id, vector_data from assistant_chunk_embeddings
                    where index_id in (:ids) and model=:model and dimensions=:dims
                    """,
                    Map.of("ids", missing, "model", activeModel, "dims", activeDims),
                    rs -> {
                        String idxId = rs.getString("index_id");
                        byte[] raw = rs.getBytes("vector_data");
                        if (idxId != null && raw != null && raw.length > 0) {
                            grouped.computeIfAbsent(idxId, k -> new ArrayList<>())
                                    .add(new ChunkVector(rs.getString("chunk_id"), EmbeddingService.decode(raw)));
                        }
                    });
            for (var entry : grouped.entrySet()) {
                indexVectorCache.put(vectorCacheKey(entry.getKey(), activeModel, activeDims), List.copyOf(entry.getValue()));
            }
        } catch (Exception ignored) {
            // Fall back to per-index query if mocked store does not support batched named query
        }
    }

    private List<ChunkVector> loadIndexVectors(String indexId) {
        String activeModel = embeddings.activeModel();
        int activeDims = embeddings.activeDimensions();
        String key = vectorCacheKey(indexId, activeModel, activeDims);
        List<ChunkVector> cached = indexVectorCache.getIfPresent(key);
        if (cached != null) return cached;
        var rows = store.query("""
                select chunk_id, vector_data from assistant_chunk_embeddings
                where index_id=? and model=? and dimensions=?
                """,
                (r, n) -> new ChunkVector(r.getString("chunk_id"), EmbeddingService.decode(r.getBytes("vector_data"))),
                indexId, activeModel, activeDims);
        List<ChunkVector> immutable = List.copyOf(rows);
        if (!immutable.isEmpty()) {
            indexVectorCache.put(key, immutable);
        }
        return immutable;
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

    private CandidateIndexes referencedIndexes(Set<Long> ids) {
        var current = new ArrayList<Index>();
        int rejected = 0;
        for (Long id : ids) {
            var candidates = store.query("select i.* from assistant_indexes i where i.document_id=? and i.scope_type='PUBLIC' and i.status='READY' and i.chunk_count>0 and not exists (select 1 from assistant_indexes p where p.document_id=i.document_id and p.scope_type='PUBLIC' and p.status='PROCESSING') order by i.created_at desc limit 1", AssistantStore.INDEX, id);
            if (candidates.isEmpty()) continue;
            Index index = candidates.getFirst();
            if (access.current(index)) current.add(index); else rejected++;
        }
        return new CandidateIndexes(List.copyOf(current), rejected);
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
        if (found.size() <= 1) {
            for(Index index:found.values()) {
                if(access.current(index)) current.add(index);
                else staleRejected++;
            }
        } else {
            Set<String> validIds = access.currentIndexIds(found.values());
            if (validIds == null || (validIds.isEmpty() && !found.isEmpty() && access.current(found.values().iterator().next()))) {
                for (Index index : found.values()) {
                    if (access.current(index)) current.add(index);
                    else staleRejected++;
                }
            } else {
                for (Index index : found.values()) {
                    if (validIds.contains(index.id())) current.add(index);
                    else staleRejected++;
                }
            }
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
        return rank(index, question, recentQuestion, queryVector, compatible, relaxedFallback, requiredTerms, null);
    }

    private List<Ranked> rank(Index index,String question,String recentQuestion,Optional<float[]> queryVector,
                              boolean compatible,boolean relaxedFallback,Set<String> requiredTerms,
                              AdvancedRagPlanner.RetrievalPlan plan) {
        return rank(index, question, recentQuestion, queryVector, compatible, relaxedFallback, requiredTerms, plan, Map.of());
    }

    private List<Ranked> rank(Index index,String question,String recentQuestion,Optional<float[]> queryVector,
                              boolean compatible,boolean relaxedFallback,Set<String> requiredTerms,
                              AdvancedRagPlanner.RetrievalPlan plan, Map<Long, DocumentMeta> preloadedMeta) {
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
        DocumentMeta metadata = preloadedMeta != null ? preloadedMeta.get(index.documentId()) : null;
        if (metadata == null) {
            metadata = store.query("select d.title,d.description,d.summary,d.keywords,coalesce(c.name,''),coalesce(dp.name,''),d.language_code from documents d left join categories c on c.id=d.category_id left join departments dp on dp.id=d.department_id where d.id=?",
                (r,n)->new DocumentMeta(r.getString(1),r.getString(2),r.getString(3),r.getString(4),r.getString(5),r.getString(6),r.getString(7)), index.documentId())
                .stream().findFirst().orElse(new DocumentMeta("","","","","","","und"));
        }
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
            float[] qVec = queryVector.get();
            List<ChunkVector> cachedVectors = loadIndexVectors(index.id());
            if (!cachedVectors.isEmpty()) {
                record ScoredId(String chunkId, double score) {}
                List<ScoredId> topIds = cachedVectors.stream()
                        .map(v -> new ScoredId(v.chunkId(), Math.max(0.0, EmbeddingService.cosine(qVec, v.vector()))))
                        .filter(s -> s.score() > 0.0)
                        .sorted(Comparator.comparingDouble(ScoredId::score).reversed())
                        .limit(24)
                        .toList();
                List<String> missingChunkIds = new ArrayList<>();
                for (ScoredId s : topIds) {
                    if (!lexical.containsKey(s.chunkId())) missingChunkIds.add(s.chunkId());
                }
                Map<String, Chunk> fetchedById = new HashMap<>(missingChunkIds.size() * 2);
                if (!missingChunkIds.isEmpty()) {
                    store.named().query("select * from assistant_chunks where index_id=:index and id in (:ids)",
                            Map.of("index", index.id(), "ids", missingChunkIds),
                            AssistantStore.CHUNK)
                            .forEach(c -> fetchedById.put(c.id(), c));
                }
                for (ScoredId s : topIds) {
                    Chunk ch = lexical.containsKey(s.chunkId()) ? lexical.get(s.chunkId()).chunk() : fetchedById.get(s.chunkId());
                    if (ch != null) semantic.put(ch.id(), new Ranked(ch, 0, s.score(), 0, 0, 0, 0));
                }
            }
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
        // Optional RRF score map when both lexical and semantic candidate lists are present
        Map<String, Double> rrfBoostByChunkId = Map.of();
        if (properties.isRrfEnabled() && !lexical.isEmpty() && !semantic.isEmpty()) {
            List<Chunk> lexList = lexical.values().stream().map(Ranked::chunk).toList();
            List<Chunk> semList = semantic.values().stream().map(Ranked::chunk).toList();
            var fused = HybridRetrievalFusion.reciprocalRankFusion(lexList, semList, properties.getRrfK());
            double maxRrf = fused.isEmpty() ? 1.0 : Math.max(1e-9, fused.getFirst().rrfScore());
            Map<String, Double> tmp = new HashMap<>(fused.size());
            for (var fc : fused) {
                tmp.put(fc.chunk().id(), fc.rrfScore() / maxRrf);
            }
            rrfBoostByChunkId = tmp;
        }
        double effectiveKwWeight = plan != null ? plan.lexicalWeight() : properties.getKeywordWeight();
        double effectiveSemWeight = plan != null ? plan.semanticWeight() : properties.getSemanticWeight();
        Set<String> techIds = plan != null && plan.normalized() != null
                ? plan.normalized().technicalIdentifiers() : Set.of();

        for(String id:ids) {
            Ranked l=lexical.get(id),s=semantic.get(id);Chunk chunk=l!=null?l.chunk():s.chunk();
            if(navigationChunk(chunk.content())) continue;
            if(!requiredTerms.isEmpty() && !DocumentChunker.terms(chunk.content()).containsAll(requiredTerms)) continue;
            double lexicalScore=l==null?0:l.lexical(),semanticScore=s==null?0:s.semantic();
            String content = fold(chunk.content());
            double contentScore = Math.max(keywordScore(normalizedQuestion, queryWords, content),
                bilingualOverlapScore(bilingualWords, queryWords.size(), content));
            double retrievalScore = combineRetrievalScores(lexicalScore,semanticScore,
                effectiveKwWeight,effectiveSemWeight);
            double rrfNorm = rrfBoostByChunkId.getOrDefault(id, 0.0);
            if (rrfNorm > 0.0) {
                retrievalScore = unitScore(0.75 * retrievalScore + 0.25 * rrfNorm);
            }
            double techIdBonus = 0.0;
            if (!techIds.isEmpty()) {
                String rawLower = chunk.content().toLowerCase(Locale.ROOT);
                long idHits = techIds.stream().filter(t -> rawLower.contains(t.toLowerCase(Locale.ROOT))).count();
                if (idHits > 0) techIdBonus = Math.min(0.14, 0.08 + 0.03 * idHits);
            }
            double finalScore = calculateFinalScore(retrievalScore, titleScore, contentScore, metadataScore)
                + deterministicRerankBonus(question,normalizedQuestion,chunk.section(),content)
                + techIdBonus;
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
            // A large candidate must not prevent smaller evidence from filling the remaining budget.
            if(text.length()+addition.length()>maxContextChars) continue;
            if(AssistantProperties.estimateTokens(text.toString() + addition) > maxTokenBudget
                    && (strictTokens || !selected.isEmpty())) continue;

            selected.add(chunk);documents.add(chunk.indexId());text.append(addition);
        }
        log.debug("Assistant final context chunks={} totalChars={} estimatedTokens={} mode={} duplicateChunksRemoved={}", selected.size(),
            text.length(), AssistantProperties.estimateTokens(text.toString()), retrievalMode, duplicates);
        return new Context(List.copyOf(selected),text.toString(),partial || selected.size()<candidates.size(),retrievalMode);
    }

    private record RerankOutcome(List<Chunk> chunks, String rerankerUsed, Map<String, Double> scoresByChunkId) {}

    private List<Ranked> rankWithSubQueries(
            List<Index> indexes,
            AdvancedRagPlanner.RetrievalPlan plan,
            String primaryLexicalQuestion,
            String historyQuestion,
            Optional<float[]> primaryVector,
            Set<String> compatibleIndexIds,
            Map<Long, DocumentMeta> preloadedMeta,
            long deadlineNanos
    ) {
        if (indexes == null || indexes.isEmpty()) return List.of();
        List<String> subQueries = plan.subQueries();
        if (subQueries == null || subQueries.size() <= 1 || !properties.isQueryDecompositionEnabled()) {
            List<Ranked> all = new ArrayList<>();
            for (Index index : indexes) {
                if (System.nanoTime() > deadlineNanos && !all.isEmpty()) break;
                all.addAll(rank(index, primaryLexicalQuestion, historyQuestion, primaryVector,
                        compatibleIndexIds.contains(index.id()), false, Set.of(), plan, preloadedMeta));
            }
            return deduplicateRanked(all);
        }

        // Bounded parallel sub-query retrieval (max 2 worker threads, bounded by deadline, 0 extra LLM calls)
        List<Callable<List<Ranked>>> tasks = new ArrayList<>(subQueries.size());
        for (int i = 0; i < subQueries.size(); i++) {
            final String sq = DocumentChunker.canonicalTopicQuery(subQueries.get(i));
            final boolean isPrimary = i == 0;
            tasks.add(() -> {
                List<Ranked> subRanked = new ArrayList<>();
                // Reuse primary embedding or local zero-cost query embedding if compatible
                Optional<float[]> vec = isPrimary ? primaryVector
                        : (!compatibleIndexIds.isEmpty() && "LOCAL".equalsIgnoreCase(embeddings.activeProviderType())
                        ? semanticQuery(sq) : primaryVector);
                for (Index index : indexes) {
                    if (System.nanoTime() > deadlineNanos && !subRanked.isEmpty()) break;
                    subRanked.addAll(rank(index, sq, historyQuestion, vec,
                            compatibleIndexIds.contains(index.id()), false, Set.of(), plan, preloadedMeta));
                }
                return deduplicateRanked(subRanked);
            });
        }

        List<List<Ranked>> perSubQuery = new ArrayList<>();
        try {
            long remainingMs = Math.max(200L, TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime()));
            List<Future<List<Ranked>>> futures = SUBQUERY_EXECUTOR.invokeAll(tasks, remainingMs, TimeUnit.MILLISECONDS);
            for (Future<List<Ranked>> f : futures) {
                if (f.isDone() && !f.isCancelled()) {
                    try {
                        List<Ranked> r = f.get();
                        if (r != null && !r.isEmpty()) perSubQuery.add(r);
                    } catch (ExecutionException ignored) {}
                }
            }
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }

        if (perSubQuery.isEmpty()) {
            List<Ranked> fallback = new ArrayList<>();
            for (Index index : indexes) {
                if (System.nanoTime() > deadlineNanos && !fallback.isEmpty()) break;
                fallback.addAll(rank(index, primaryLexicalQuestion, historyQuestion, primaryVector,
                        compatibleIndexIds.contains(index.id()), false, Set.of(), plan, preloadedMeta));
            }
            return deduplicateRanked(fallback);
        }
        return fuseRankedLists(perSubQuery, plan.candidatePoolSize());
    }

    private List<Ranked> runScopedCorrectivePass(
            Index index,
            AdvancedRagPlanner.RetrievalPlan plan,
            RetrievalQualityGate.Assessment assessment,
            String historyQuestion,
            Optional<float[]> queryVector,
            boolean compatible,
            long deadlineNanos
    ) {
        List<Ranked> recovered = new ArrayList<>();
        // 1. Retrieve explicitly missing sub-queries on THIS document index only
        for (String missing : assessment.missingSubQueries()) {
            if (System.nanoTime() >= deadlineNanos) break;
            String cq = DocumentChunker.canonicalTopicQuery(missing);
            recovered.addAll(rank(index, cq, historyQuestion, queryVector, compatible, false, Set.of(), plan));
            if (recovered.isEmpty() && System.nanoTime() < deadlineNanos) {
                recovered.addAll(rank(index, cq, historyQuestion, queryVector, compatible, true, Set.of(), plan));
            }
        }
        // 2. If still weak/empty, try relaxed bilingual + lexical boosted pass strictly on THIS index
        if (recovered.isEmpty() && System.nanoTime() < deadlineNanos) {
            String expanded = String.join(" ", DocumentChunker.expandBilingualTopicTerms(plan.normalized().normalizedQuery()));
            if (!expanded.isBlank()) {
                recovered.addAll(rank(index, expanded, historyQuestion, queryVector, compatible, true, Set.of(), plan));
            }
        }
        return deduplicateRanked(recovered);
    }

    private List<Ranked> runGlobalCorrectivePass(
            List<Index> currentIndexes,
            Map<String, Long> documentIds,
            Set<String> compatibleIndexIds,
            AdvancedRagPlanner.RetrievalPlan plan,
            RetrievalQualityGate.Assessment assessment,
            String historyQuestion,
            Optional<float[]> queryVector,
            long deadlineNanos
    ) {
        List<Ranked> recovered = new ArrayList<>();
        List<String> probes = !assessment.missingSubQueries().isEmpty()
                ? assessment.missingSubQueries()
                : List.of(String.join(" ", DocumentChunker.expandBilingualTopicTerms(plan.normalized().normalizedQuery())));
        for (String probe : probes) {
            if (probe == null || probe.isBlank() || System.nanoTime() >= deadlineNanos) continue;
            String cq = DocumentChunker.canonicalTopicQuery(probe);
            var extraIdx = candidateIndexesWithStats(cq).current();
            List<Index> pool = new ArrayList<>(extraIdx);
            Set<String> seen = new HashSet<>();
            pool.forEach(idx -> {
                seen.add(idx.id());
                documentIds.putIfAbsent(idx.id(), idx.documentId());
            });
            for (Index idx : currentIndexes) {
                if (seen.add(idx.id())) pool.add(idx);
            }
            for (Index idx : pool) {
                if (System.nanoTime() >= deadlineNanos) break;
                boolean compat = queryVector.isPresent()
                        && (compatibleIndexIds.contains(idx.id()) || hasCompatibleEmbedding(idx));
                var hits = rank(idx, cq, historyQuestion, queryVector, compat, false, Set.of(), plan);
                if (hits.isEmpty() && System.nanoTime() < deadlineNanos) {
                    hits = rank(idx, cq, historyQuestion, queryVector, compat, true, Set.of(), plan);
                }
                recovered.addAll(hits);
            }
        }
        return deduplicateRanked(recovered);
    }

    private List<Ranked> deduplicateRanked(List<Ranked> list) {
        if (list == null || list.isEmpty()) return List.of();
        return list.stream()
                .collect(java.util.stream.Collectors.toMap(
                        r -> r.chunk().id(), r -> r, (a, b) -> a.score() >= b.score() ? a : b, LinkedHashMap::new))
                .values().stream()
                .sorted(Comparator.comparingDouble(Ranked::score).reversed()
                        .thenComparing(r -> r.chunk().id()))
                .toList();
    }

    private List<Ranked> fuseRankedLists(List<List<Ranked>> lists, int maxCandidates) {
        Map<String, Ranked> bestById = new LinkedHashMap<>();
        List<List<Chunk>> chunkLists = new ArrayList<>(lists.size());
        for (List<Ranked> l : lists) {
            if (l == null || l.isEmpty()) continue;
            List<Chunk> cl = new ArrayList<>(l.size());
            for (Ranked r : l) {
                cl.add(r.chunk());
                bestById.merge(r.chunk().id(), r, (a, b) -> a.score() >= b.score() ? a : b);
            }
            chunkLists.add(cl);
        }
        if (chunkLists.isEmpty()) return List.of();
        if (!properties.isRrfEnabled() || chunkLists.size() == 1) {
            return bestById.values().stream()
                    .sorted(Comparator.comparingDouble(Ranked::score).reversed()
                            .thenComparing(r -> r.chunk().id()))
                    .limit(Math.max(1, maxCandidates))
                    .toList();
        }
        var fused = HybridRetrievalFusion.reciprocalRankFusionMulti(chunkLists, properties.getRrfK());
        double maxRrf = fused.isEmpty() ? 1.0 : Math.max(1e-9, fused.getFirst().rrfScore());
        List<Ranked> out = new ArrayList<>(Math.min(maxCandidates, fused.size()));
        for (var fc : fused) {
            Ranked base = bestById.get(fc.chunk().id());
            if (base == null) continue;
            double blended = 0.65 * base.score() + 0.35 * (fc.rrfScore() / maxRrf);
            out.add(new Ranked(base.chunk(), base.lexical(), base.semantic(), blended,
                    base.titleKeyword(), base.contentKeyword(), base.metadataScore()));
        }
        out.sort(Comparator.comparingDouble(Ranked::score).reversed().thenComparing(r -> r.chunk().id()));
        return out.stream().limit(Math.max(1, maxCandidates)).toList();
    }

    private RerankOutcome applyLocalReranking(String question, List<Ranked> candidates, int targetTopK) {
        if (candidates == null || candidates.isEmpty()) {
            return new RerankOutcome(List.of(), "NONE", Map.of());
        }
        Map<String, Double> scores = new LinkedHashMap<>();
        for (Ranked r : candidates) scores.put(r.chunk().id(), r.score());
        List<Chunk> baseOrder = candidates.stream().map(Ranked::chunk).toList();
        if (!properties.isLocalRerankingEnabled() || candidates.size() <= 1) {
            return new RerankOutcome(baseOrder, "NONE", scores);
        }

        // Optional Python Local Reranker when enabled & healthy (seamless fallback to Java deterministic order)
        PythonRerankingProvider py = this.pythonReranker;
        if (py != null && py.available()) {
            try {
                List<PythonRerankingProvider.Candidate> pyCands = candidates.stream().limit(20)
                        .map(r -> new PythonRerankingProvider.Candidate(
                                r.chunk().id(), r.chunk().section(),
                                truncateChunkContent(r.chunk().content(), 1200), r.score()))
                        .toList();
                var reranked = py.rerank(question, pyCands, Math.min(AdvancedRagPlanner.HARD_MAX_CONTEXT_CHUNKS, Math.max(targetTopK, 10)));
                if (reranked.isPresent() && !reranked.get().isEmpty()) {
                    Map<String, Chunk> byId = new HashMap<>();
                    for (Ranked r : candidates) byId.put(r.chunk().id(), r.chunk());
                    List<Chunk> ordered = new ArrayList<>();
                    Map<String, Double> pyScores = new LinkedHashMap<>();
                    for (var item : reranked.get()) {
                        Chunk c = byId.get(item.chunkId());
                        if (c != null) {
                            ordered.add(c);
                            pyScores.put(c.id(), item.score());
                        }
                    }
                    if (!ordered.isEmpty()) {
                        return new RerankOutcome(ordered, "PYTHON_LOCAL", pyScores);
                    }
                }
            } catch (Exception ex) {
                log.debug("Python local reranker degraded to Java deterministic reranker: {}", ex.getClass().getSimpleName());
            }
        }
        // Upgrade: Multi-Signal Java Local Cross-Feature Reranker (100% offline, < 2ms, 0 LLM cost)
        // Protected with bounded exception fallback to base Hybrid+RRF order if anything fails.
        try {
            List<LocalCrossFeatureReranker.Candidate> localCands = candidates.stream().limit(24)
                    .map(r -> new LocalCrossFeatureReranker.Candidate(
                            r.chunk().id(),
                            r.chunk().section(),
                            r.chunk().content(),
                            r.score()))
                    .toList();
            var reranked = javaLocalReranker.rerank(question, localCands);
            if (!reranked.isEmpty()) {
                Map<String, Chunk> byId = new HashMap<>();
                for (Ranked r : candidates) byId.put(r.chunk().id(), r.chunk());
                List<Chunk> ordered = new ArrayList<>(candidates.size());
                Map<String, Double> localScores = new LinkedHashMap<>();
                Set<String> seen = new HashSet<>();
                for (var item : reranked) {
                    Chunk c = byId.get(item.id());
                    if (c != null && seen.add(c.id())) {
                        ordered.add(c);
                        localScores.put(c.id(), item.score());
                    }
                }
                for (Ranked r : candidates) {
                    if (seen.add(r.chunk().id())) {
                        ordered.add(r.chunk());
                        localScores.put(r.chunk().id(), r.score());
                    }
                }
                return new RerankOutcome(ordered, "JAVA_LOCAL_CROSS_FEATURE", localScores);
            }
        } catch (RuntimeException ex) {
            log.warn("Java local cross-feature reranker fell back to Hybrid+RRF order: {}", ex.getClass().getSimpleName());
        }
        return new RerankOutcome(baseOrder, "HYBRID_FALLBACK", scores);
    }

    /**
     * Parent-Child / Adjacent-Section Context Expansion (Hierarchical Retrieval without duplicating storage).
     * Pulls at most 1 adjacent sibling chunk (ordinal + 1) sharing the exact same authorized {@code index_id}
     * and non-blank {@code section_label} when room remains within {@code targetChunks} (always <= 10).
     */
    private List<Chunk> expandParentSectionNeighbors(List<Chunk> ranked, Set<String> allowedIndexIds, int targetChunks) {
        int cap = Math.min(AdvancedRagPlanner.HARD_MAX_CONTEXT_CHUNKS, Math.max(1, targetChunks));
        if (ranked == null || ranked.isEmpty() || ranked.size() >= cap || allowedIndexIds == null || allowedIndexIds.isEmpty()) {
            return ranked == null ? List.of() : ranked;
        }
        List<Chunk> result = new ArrayList<>(ranked);
        Set<String> presentIds = new HashSet<>();
        Set<String> presentHashes = new HashSet<>();
        for (Chunk c : ranked) {
            if (c != null && c.id() != null) presentIds.add(c.id());
            if (c != null && c.textHash() != null && !c.textHash().isBlank()) presentHashes.add(c.textHash());
        }

        int expandLimit = Math.min(2, cap - result.size());
        int expanded = 0;
        for (int i = 0; i < Math.min(2, ranked.size()) && expanded < expandLimit; i++) {
            Chunk seed = ranked.get(i);
            if (seed == null || seed.indexId() == null || !allowedIndexIds.contains(seed.indexId())) continue;
            try {
                // True Parent-Child Window Expansion: pull adjacent sibling chunks (ordinal - 1, ordinal + 1)
                // within the same authorized index — matching either same section OR contiguous page boundary (|page diff| <= 1)
                var neighbors = store.query(
                        """
                        select * from assistant_chunks
                        where index_id=? and ordinal in (?,?)
                          and (
                              (section_label is not null and section_label = ?)
                              or (? is not null and page_number is not null and abs(page_number - ?) <= 1)
                          )
                        order by ordinal asc
                        limit 2
                        """,
                        AssistantStore.CHUNK,
                        seed.indexId(),
                        Math.max(0, seed.ordinal() - 1),
                        seed.ordinal() + 1,
                        seed.section() == null ? "" : seed.section(),
                        seed.pageNumber(),
                        seed.pageNumber() == null ? -999 : seed.pageNumber());
                for (Chunk neighbor : neighbors) {
                    if (expanded >= expandLimit || result.size() >= cap) break;
                    if (neighbor == null || neighbor.id() == null || !presentIds.add(neighbor.id())) continue;
                    if (neighbor.content() == null || neighbor.content().isBlank() || navigationChunk(neighbor.content())) continue;
                    String h = neighbor.textHash() != null && !neighbor.textHash().isBlank()
                            ? neighbor.textHash() : DocumentChunker.hash(neighbor.content().strip());
                    if (!presentHashes.add(h)) continue;
                    result.add(neighbor);
                    expanded++;
                }
            } catch (RuntimeException ignored) {
                // Non-critical enrichment; never fail primary retrieval
            }
        }
        return result;
    }

    private Context buildAdvancedContext(
            List<Chunk> candidates,
            Map<String, Long> documentIds,
            boolean partial,
            String retrievalMode,
            boolean strictTokens,
            AdvancedRagPlanner.RetrievalPlan plan,
            RetrievalQualityGate.Assessment assessment,
            int correctiveAttempts,
            String rerankerUsed,
            int parentExpandedChunks,
            Map<String, Double> scoresByChunkId
    ) {
        var selected = new ArrayList<Chunk>();
        var text = new StringBuilder();
        var documents = new LinkedHashSet<String>();
        var seenChunkIds = new HashSet<String>();
        var seenContentHashes = new HashSet<String>();
        int duplicates = 0;
        int totalTokensSaved = 0;

        boolean admin = com.hieu.edurepo.assistant.provider.AssistantWorkflowBudget.isAdminRequest();
        int configuredMax = Math.min(AdvancedRagPlanner.HARD_MAX_CONTEXT_CHUNKS,
                Math.min(topK(), Math.max(1, admin ? 8 : properties.getMaxChunksPerAnswer())));
        int maxChunks = properties.isAdaptiveRetrievalEnabled()
                ? Math.min(AdvancedRagPlanner.HARD_MAX_CONTEXT_CHUNKS,
                    Math.min(Math.max(topK(), plan.targetChunks()),
                            properties.getMaxChunksPerAnswer() < 5 ? configuredMax : plan.targetChunks()))
                : configuredMax;
        int maxChunkChars = maxExcerptChars();
        int maxContextChars = Math.max(100, admin ? 24000 : properties.getMaxContextChars());
        int maxTokenBudget = Math.max(50, admin ? properties.getAdminMaxContextTokensBudget()
                : properties.getMaxContextTokensBudget());
        int maxDocs = plan.multiDocumentExpected()
                ? Math.max(properties.getMaxRetrievalDocuments(), 4)
                : Math.max(1, properties.getMaxRetrievalDocuments());

        List<Chunk> deduped = HybridRetrievalFusion.deduplicate(candidates, HybridRetrievalFusion.DEFAULT_DEDUP_JACCARD_THRESHOLD);
        List<Chunk> diverse = (deduped.size() > maxChunks)
                ? HybridRetrievalFusion.selectMmrDiverse(deduped, scoresByChunkId, maxChunks * 2,
                        Math.max(1, plan.maxChunksPerDocument()), 0.72)
                : deduped;

        ExtractiveContextCompressor comp = properties.isContextCompressionEnabled() ? effectiveCompressor() : null;
        for (Chunk chunk : diverse) {
            if (chunk == null || chunk.id() == null || chunk.content() == null || chunk.content().isBlank()) continue;
            if (selected.size() >= maxChunks) break;
            Long documentId = documentIds.get(chunk.indexId());
            if (documentId == null) continue;
            if (!chunk.content().equals(ModelText.redact(chunk.content()))
                    || (chunk.section() != null && !chunk.section().equals(ModelText.redact(chunk.section())))) continue;
            if (!seenChunkIds.add(chunk.id())) { duplicates++; continue; }
            String contentHash = chunk.textHash() != null && !chunk.textHash().isBlank()
                    ? chunk.textHash() : DocumentChunker.hash(chunk.content().strip());
            if (!seenContentHashes.add(contentHash)) { duplicates++; continue; }
            if (!documents.contains(chunk.indexId()) && documents.size() >= maxDocs) continue;

            String excerptForPrompt;
            if (comp != null && !strictTokens) {
                var cr = comp.compress(chunk.content(), plan.normalized().normalizedQuery(),
                        plan.subQueries(), plan.normalized().technicalIdentifiers(), maxChunkChars);
                excerptForPrompt = cr.compressedText();
                totalTokensSaved += cr.tokensSaved();
            } else {
                excerptForPrompt = truncateChunkContent(chunk.content(), maxChunkChars);
            }

            String snippet = ModelText.sanitizeDocumentExcerpt(excerptForPrompt);
            String sectionHeader = chunk.section() != null ? ModelText.sanitizeDocumentExcerpt(chunk.section()) : "";
            Map<String, Object> sourceEntry = new LinkedHashMap<>();
            sourceEntry.put("citation", "[S" + (selected.size() + 1) + "]");
            sourceEntry.put("documentId", documentId);
            sourceEntry.put("indexId", chunk.indexId());
            sourceEntry.put("chunkId", chunk.id());
            sourceEntry.put("section", sectionHeader);
            sourceEntry.put("text", snippet);
            if (assessment != null && assessment.status() == RetrievalQualityGate.EvidenceStatus.CONFLICTING_EVIDENCE) {
                sourceEntry.put("evidenceNote", "CONFLICTING_EVIDENCE_CHECK_REQUIRED");
            }
            String addition = SOURCE_JSON.writeValueAsString(sourceEntry) + "\n";
            if (text.length() + addition.length() > maxContextChars) break;
            if (AssistantProperties.estimateTokens(text.toString() + addition) > maxTokenBudget
                    && (strictTokens || !selected.isEmpty())) break;

            selected.add(chunk);
            documents.add(chunk.indexId());
            text.append(addition);
        }

        RagTraceMetadata trace = new RagTraceMetadata(
                plan.level().name(),
                plan.subQueries().size(),
                assessment != null ? assessment.status().name() : "SUFFICIENT_EVIDENCE",
                correctiveAttempts,
                properties.isRrfEnabled(),
                rerankerUsed,
                totalTokensSaved,
                parentExpandedChunks,
                plan.subQueries()
        );
        log.debug("Assistant final context chunks={} totalChars={} estimatedTokens={} compressionSaved={} mode={} duplicateChunksRemoved={}",
                selected.size(), text.length(), AssistantProperties.estimateTokens(text.toString()),
                totalTokensSaved, retrievalMode, duplicates);
        return new Context(List.copyOf(selected), text.toString(), partial || selected.size() < candidates.size(),
                retrievalMode, null, trace);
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
        return com.hieu.edurepo.assistant.service.ConversationalQueryResolver.refersToHistory(question)
                || q.matches("(?s).*(đó|đây|này|trên|vừa nêu|tiếp tục|còn|ví dụ thêm|giải thích thêm).*" );
    }
}
