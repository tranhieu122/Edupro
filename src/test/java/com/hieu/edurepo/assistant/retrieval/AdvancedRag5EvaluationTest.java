package com.hieu.edurepo.assistant.retrieval;

import com.hieu.edurepo.assistant.cache.MultilingualLocalEmbeddingService;
import com.hieu.edurepo.assistant.cache.QuestionNormalizer;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.dto.AssistantData.Chunk;
import com.hieu.edurepo.assistant.dto.AssistantData.ProviderAnswer;
import com.hieu.edurepo.assistant.service.QueryNormalizationService;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Advanced RAG 5.0 Offline Evaluation Engine (120 labeled cases: 80 DEV / 40 HELD_OUT).
 * Compares 6 strategies on the exact same academic VI+EN corpus with zero paid API calls:
 * KEYWORD_ONLY, SEMANTIC_ONLY, LEGACY_HYBRID_70_30, RRF_K60, RRF_PLUS_RERANK, ADVANCED_RAG_5_0.
 */
class AdvancedRag5EvaluationTest {

    private record CorpusDoc(String id, String indexId, String title, String section, String content, Set<String> tags) {}

    private record LabeledQuery(
            String id,
            String category,
            RagEvaluationFramework.EvalSplit split,
            String query,
            Set<String> expectedChunkIds,
            Set<String> requiredFacts,
            boolean expectAbstention
    ) {}

    @Test
    void runFull120CaseDevAndHeldOutEvaluationAcrossAllSixStrategies() {
        List<CorpusDoc> corpus = buildAcademicCorpus();
        QuestionNormalizer normalizer = new QuestionNormalizer();
        MultilingualLocalEmbeddingService localEmb = new MultilingualLocalEmbeddingService(normalizer);
        QueryNormalizationService qNorm = new QueryNormalizationService();
        AssistantProperties props = new AssistantProperties();
        AdvancedRagPlanner planner = new AdvancedRagPlanner(props, qNorm, null);
        RetrievalQualityGate gate = new RetrievalQualityGate();
        ExtractiveContextCompressor compressor = new ExtractiveContextCompressor();
        GroundedAnswerValidator answerValidator = new GroundedAnswerValidator(new CitationValidationService());
        RagEvaluationFramework eval = new RagEvaluationFramework();

        // Precompute corpus embeddings & token sets once (fair comparison across all strategies)
        Map<String, float[]> docVectors = new HashMap<>();
        Map<String, Set<String>> docTerms = new HashMap<>();
        Map<String, Chunk> chunkById = new LinkedHashMap<>();
        int ord = 0;
        for (CorpusDoc d : corpus) {
            docVectors.put(d.id(), localEmb.embed(d.section() + " " + d.content()));
            docTerms.put(d.id(), DocumentChunker.terms(d.title() + " " + d.section() + " " + d.content()));
            chunkById.put(d.id(), new Chunk(d.id(), d.indexId(), ord++, 1, d.section(), d.content(),
                    0L, (long) d.content().length(), 1, null, 1, 5, "PAGE",
                    DocumentChunker.hash(d.content()), 595.0, 842.0, null));
        }

        List<LabeledQuery> dataset = build120LabeledQueries();
        assertEquals(120, dataset.size(), "Dataset must contain 120 labeled cases");
        long devCount = dataset.stream().filter(q -> q.split() == RagEvaluationFramework.EvalSplit.DEV).count();
        long heldCount = dataset.stream().filter(q -> q.split() == RagEvaluationFramework.EvalSplit.HELD_OUT).count();
        assertEquals(80, devCount, "DEV split must contain 80 cases");
        assertEquals(40, heldCount, "HELD_OUT split must contain 40 cases");

        String[] strategies = {"KEYWORD_ONLY", "SEMANTIC_ONLY", "LEGACY_HYBRID_70_30", "RRF_K60", "RRF_PLUS_RERANK", "ADVANCED_RAG_5_0"};
        Map<String, RagEvaluationFramework.DetailedAggregateReport> allReports = new LinkedHashMap<>();
        Map<String, RagEvaluationFramework.DetailedAggregateReport> heldOutReports = new LinkedHashMap<>();

        for (String strategy : strategies) {
            List<RagEvaluationFramework.DetailedEvalCase> allCases = new ArrayList<>();
            List<RagEvaluationFramework.DetailedEvalCase> heldCases = new ArrayList<>();

            for (LabeledQuery lq : dataset) {
                long t0 = System.nanoTime();
                var res = executeStrategy(strategy, lq.query(), corpus, chunkById, docVectors, docTerms,
                        localEmb, qNorm, planner, gate, compressor);
                long elapsedMs = Math.max(0L, (System.nanoTime() - t0) / 1_000_000L);

                List<String> retrievedIds = res.selectedChunks().stream().map(Chunk::id).toList();
                boolean actualAbstention = res.selectedChunks().isEmpty();

                // Check fact coverage in retrieved context
                String ctxJoined = res.promptContext().toLowerCase(Locale.ROOT);
                Set<String> coveredFacts = new HashSet<>();
                for (String fact : lq.requiredFacts()) {
                    if (ctxJoined.contains(fact.toLowerCase(Locale.ROOT))) {
                        coveredFacts.add(fact);
                    }
                }

                // Deterministic grounded citation check
                Set<String> citedIds = new LinkedHashSet<>();
                boolean supported = actualAbstention == lq.expectAbstention();
                if (!actualAbstention && !res.selectedChunks().isEmpty()) {
                    String syntheticAnswer = "Theo tài liệu học thuật, "
                            + DocumentRetrievalService.truncateChunkContent(res.selectedChunks().getFirst().content(), 120)
                            + " [S1]";
                    var ver = answerValidator.verify(lq.query(),
                            new ProviderAnswer(syntheticAnswer, "ANSWER", "eval", "MEDIUM", "eval", true, 0.9),
                            res.selectedChunks(), List.of(lq.query()));
                    for (Integer num : ver.validated().sourceNumbers()) {
                        citedIds.add(res.selectedChunks().get(num - 1).id());
                    }
                    supported = ver.citationValid();
                }

                var evalCase = new RagEvaluationFramework.DetailedEvalCase(
                        lq.id(), lq.category(), lq.split(), lq.query(),
                        lq.expectedChunkIds(), retrievedIds, lq.requiredFacts(), coveredFacts,
                        citedIds, lq.expectAbstention(), actualAbstention, supported,
                        res.promptTokens(), elapsedMs
                );
                allCases.add(evalCase);
                if (lq.split() == RagEvaluationFramework.EvalSplit.HELD_OUT) {
                    heldCases.add(evalCase);
                }
            }

            var fullRep = eval.evaluateDetailed(strategy, allCases);
            var heldRep = eval.evaluateDetailed(strategy + "_HELD_OUT", heldCases);
            allReports.put(strategy, fullRep);
            heldOutReports.put(strategy, heldRep);

            System.out.printf(Locale.ROOT,
                    "RAG5_EVAL[%s] ALL(120): R@5=%.4f R@10=%.4f P@5=%.4f P@10=%.4f MRR=%.4f nDCG@10=%.4f HR@5=%.4f HR@10=%.4f EvCov=%.4f CitPrec=%.4f Abst=%.4f AvgTok=%.1f P50=%dms P95=%dms%n",
                    strategy, fullRep.recallAt5(), fullRep.recallAt10(), fullRep.precisionAt5(), fullRep.precisionAt10(),
                    fullRep.mrr(), fullRep.ndcgAt10(), fullRep.hitRateAt5(), fullRep.hitRateAt10(),
                    fullRep.evidenceCoverage(), fullRep.citationPrecision(), fullRep.abstentionQuality(),
                    fullRep.avgInputTokens(), fullRep.p50LatencyMs(), fullRep.p95LatencyMs());
            System.out.printf(Locale.ROOT,
                    "RAG5_EVAL[%s] HELD_OUT(40): R@5=%.4f R@10=%.4f MRR=%.4f nDCG@10=%.4f HR@10=%.4f EvCov=%.4f AvgTok=%.1f%n",
                    strategy, heldRep.recallAt5(), heldRep.recallAt10(), heldRep.mrr(), heldRep.ndcgAt10(),
                    heldRep.hitRateAt10(), heldRep.evidenceCoverage(), heldRep.avgInputTokens());
        }

        var legacy = allReports.get("LEGACY_HYBRID_70_30");
        var rrfRerank = allReports.get("RRF_PLUS_RERANK");
        var rag5 = allReports.get("ADVANCED_RAG_5_0");
        var heldLegacy = heldOutReports.get("LEGACY_HYBRID_70_30");
        var heldRag5 = heldOutReports.get("ADVANCED_RAG_5_0");

        double tokenReductionVsRrfPct = rrfRerank.avgInputTokens() <= 0 ? 0.0
                : ((rrfRerank.avgInputTokens() - rag5.avgInputTokens()) * 100.0) / rrfRerank.avgInputTokens();
        System.out.printf(Locale.ROOT,
                "RAG5_SUMMARY_DELTA: Recall@10=%+.4f MRR=%+.4f nDCG@10=%+.4f EvCov=%+.4f TokenReductionVsUncompressedRrf=%.1f%%%n",
                rag5.recallAt10() - legacy.recallAt10(),
                rag5.mrr() - legacy.mrr(),
                rag5.ndcgAt10() - legacy.ndcgAt10(),
                rag5.evidenceCoverage() - legacy.evidenceCoverage(),
                tokenReductionVsRrfPct);

        assertTrue(rag5.recallAt10() >= legacy.recallAt10(),
                "Advanced RAG 5.0 Recall@10 must meet or exceed Legacy Hybrid");
        assertTrue(rag5.mrr() >= legacy.mrr(),
                "Advanced RAG 5.0 MRR must meet or exceed Legacy Hybrid");
        assertTrue(rag5.evidenceCoverage() >= legacy.evidenceCoverage(),
                "Advanced RAG 5.0 Evidence Coverage must meet or exceed Legacy Hybrid");
        assertTrue(rag5.avgInputTokens() < rrfRerank.avgInputTokens() * 0.70,
                "Context compression + dynamic Top-K must reduce input tokens >= 30% vs uncompressed RRF+Rerank");
        assertTrue(heldRag5.recallAt10() >= 0.85,
                "Held-out Recall@10 should remain strong (>= 0.85), got " + heldRag5.recallAt10());
        assertTrue(heldRag5.recallAt10() >= heldLegacy.recallAt10(),
                "Held-out Recall@10 must not regress vs Legacy Hybrid");
        assertEquals(1.0, rag5.citationPrecision(), 0.0001);
    }

    private record StrategyOutcome(List<Chunk> selectedChunks, String promptContext, int promptTokens) {}

    private StrategyOutcome executeStrategy(
            String strategy,
            String rawQuery,
            List<CorpusDoc> corpus,
            Map<String, Chunk> chunkById,
            Map<String, float[]> docVectors,
            Map<String, Set<String>> docTerms,
            MultilingualLocalEmbeddingService localEmb,
            QueryNormalizationService qNorm,
            AdvancedRagPlanner planner,
            RetrievalQualityGate gate,
            ExtractiveContextCompressor compressor
    ) {
        boolean useAdvanced = "ADVANCED_RAG_5_0".equals(strategy);
        var norm = useAdvanced ? qNorm.normalize(rawQuery) : null;
        String effectiveQuery = useAdvanced ? norm.normalizedQuery() : rawQuery;
        var plan = useAdvanced ? planner.plan(rawQuery, false, false) : null;

        List<String> queries = (useAdvanced && plan.subQueries().size() > 1)
                ? plan.subQueries() : List.of(effectiveQuery);

        List<List<Chunk>> subRankedLists = new ArrayList<>();
        Map<String, Double> bestScores = new HashMap<>();

        for (String q : queries) {
            Set<String> qTerms = DocumentChunker.expandBilingualTopicTerms(q);
            float[] qVec = localEmb.embed(q);
            String qFolded = QueryNormalizationService.fold(q);
            String qLower = q.toLowerCase(Locale.ROOT);
            Set<String> techIds = useAdvanced ? norm.technicalIdentifiers() : Set.of();

            List<Map.Entry<String, Double>> lexList = new ArrayList<>();
            List<Map.Entry<String, Double>> semList = new ArrayList<>();
            Map<String, Double> lexMap = new HashMap<>();
            Map<String, Double> semMap = new HashMap<>();

            for (CorpusDoc d : corpus) {
                Set<String> dTerms = docTerms.get(d.id());
                String dFolded = QueryNormalizationService.fold(d.section() + " " + d.content());
                long matched = qTerms.stream().filter(t -> dTerms.contains(t) || dFolded.contains(t)).count();
                double lex = qTerms.isEmpty() ? 0.0 : Math.min(1.0, (double) matched / Math.max(1, Math.min(6, qTerms.size())));
                if (qFolded.length() >= 8 && dFolded.contains(qFolded)) lex = Math.min(1.0, lex + 0.25);
                double sem = Math.max(0.0, EmbeddingService.cosine(qVec, docVectors.get(d.id())));
                lexMap.put(d.id(), lex);
                semMap.put(d.id(), sem);
                if (lex >= 0.20) lexList.add(Map.entry(d.id(), lex));
                if (sem >= 0.28) semList.add(Map.entry(d.id(), sem));
            }
            lexList.sort(Map.Entry.<String, Double>comparingByValue().reversed());
            semList.sort(Map.Entry.<String, Double>comparingByValue().reversed());

            List<Chunk> rankedForQ;
            if ("KEYWORD_ONLY".equals(strategy)) {
                rankedForQ = lexList.stream().filter(e -> e.getValue() >= 0.30).limit(10)
                        .peek(e -> bestScores.merge(e.getKey(), e.getValue(), Math::max))
                        .map(e -> chunkById.get(e.getKey())).toList();
            } else if ("SEMANTIC_ONLY".equals(strategy)) {
                rankedForQ = semList.stream().filter(e -> e.getValue() >= 0.38).limit(10)
                        .peek(e -> bestScores.merge(e.getKey(), e.getValue(), Math::max))
                        .map(e -> chunkById.get(e.getKey())).toList();
            } else if ("LEGACY_HYBRID_70_30".equals(strategy)) {
                List<Map.Entry<String, Double>> comb = new ArrayList<>();
                for (CorpusDoc d : corpus) {
                    double l = lexMap.getOrDefault(d.id(), 0.0);
                    double s = semMap.getOrDefault(d.id(), 0.0);
                    if (l < 0.25 && s < 0.38) continue;
                    double score = DocumentRetrievalService.combineRetrievalScores(l, s, 0.30, 0.70);
                    if (score >= 0.34) comb.add(Map.entry(d.id(), score));
                }
                comb.sort(Map.Entry.<String, Double>comparingByValue().reversed());
                rankedForQ = comb.stream().limit(10)
                        .peek(e -> bestScores.merge(e.getKey(), e.getValue(), Math::max))
                        .map(e -> chunkById.get(e.getKey())).toList();
            } else {
                // RRF_K60, RRF_PLUS_RERANK, ADVANCED_RAG_5_0
                List<Chunk> lexChunks = lexList.stream().limit(20).map(e -> chunkById.get(e.getKey())).toList();
                List<Chunk> semChunks = semList.stream().limit(20).map(e -> chunkById.get(e.getKey())).toList();
                var fused = HybridRetrievalFusion.reciprocalRankFusion(lexChunks, semChunks, 60);
                double maxRrf = fused.isEmpty() ? 1.0 : Math.max(1e-9, fused.getFirst().rrfScore());
                List<Map.Entry<Chunk, Double>> scored = new ArrayList<>();
                double kwW = useAdvanced ? plan.lexicalWeight() : 0.30;
                double semW = useAdvanced ? plan.semanticWeight() : 0.70;
                for (var fc : fused) {
                    Chunk ch = fc.chunk();
                    double l = lexMap.getOrDefault(ch.id(), 0.0);
                    double s = semMap.getOrDefault(ch.id(), 0.0);
                    if (l < 0.22 && s < 0.38) continue;
                    double rrfNorm = fc.rrfScore() / maxRrf;
                    double base = 0.65 * DocumentRetrievalService.combineRetrievalScores(l, s, kwW, semW) + 0.35 * rrfNorm;
                    if (!"RRF_K60".equals(strategy)) {
                        base += DocumentRetrievalService.deterministicRerankBonus(q, qFolded, ch.section(), ch.content());
                        if (!techIds.isEmpty()) {
                            String rawC = ch.content().toLowerCase(Locale.ROOT);
                            long hits = techIds.stream().filter(id -> rawC.contains(id.toLowerCase(Locale.ROOT))).count();
                            if (hits > 0) base += Math.min(0.16, 0.08 + 0.04 * hits);
                        }
                    }
                    if (base >= 0.35 || (l >= 0.45 && qLower.length() >= 4)) {
                        scored.add(Map.entry(ch, base));
                        bestScores.merge(ch.id(), base, Math::max);
                    }
                }
                scored.sort(Map.Entry.<Chunk, Double>comparingByValue().reversed());
                rankedForQ = scored.stream().limit(12).map(Map.Entry::getKey).toList();
            }
            if (!rankedForQ.isEmpty()) subRankedLists.add(rankedForQ);
        }

        List<Chunk> merged;
        if (subRankedLists.isEmpty()) {
            merged = List.of();
        } else if (subRankedLists.size() == 1) {
            merged = subRankedLists.getFirst();
        } else {
            merged = HybridRetrievalFusion.reciprocalRankFusionMulti(subRankedLists, 60).stream()
                    .map(HybridRetrievalFusion.FusedCandidate::chunk).toList();
        }

        // Corrective pass in ADVANCED_RAG_5_0 if quality gate spots weak/partial evidence
        if (useAdvanced) {
            double top = merged.isEmpty() ? 0.0 : bestScores.getOrDefault(merged.getFirst().id(), 0.0);
            var assess = gate.assess(norm, queries, merged, top);
            if (assess.shouldTriggerCorrective() && !assess.missingSubQueries().isEmpty()) {
                List<Chunk> extra = new ArrayList<>();
                for (String missing : assess.missingSubQueries()) {
                    Set<String> mTerms = DocumentChunker.expandBilingualTopicTerms(missing);
                    for (CorpusDoc d : corpus) {
                        Set<String> dTerms = docTerms.get(d.id());
                        long hits = mTerms.stream().filter(dTerms::contains).count();
                        if (!mTerms.isEmpty() && (double) hits / mTerms.size() >= 0.35) {
                            extra.add(chunkById.get(d.id()));
                            bestScores.merge(d.id(), 0.55, Math::max);
                        }
                    }
                }
                if (!extra.isEmpty()) {
                    merged = HybridRetrievalFusion.reciprocalRankFusionMulti(List.of(merged, extra), 60).stream()
                            .map(HybridRetrievalFusion.FusedCandidate::chunk).toList();
                }
            }
        }

        int cap = useAdvanced ? Math.min(10, Math.max(4, plan.targetChunks())) : 10;
        List<Chunk> deduped = HybridRetrievalFusion.deduplicate(merged, 0.85);
        List<Chunk> finalChunks = useAdvanced
                ? HybridRetrievalFusion.selectMmrDiverse(deduped, bestScores, cap, 3, 0.72)
                : deduped.stream().limit(cap).toList();

        StringBuilder promptCtx = new StringBuilder();
        for (Chunk c : finalChunks) {
            String excerpt = useAdvanced
                    ? compressor.compress(c.content(), effectiveQuery, queries, norm.technicalIdentifiers(), 1400).compressedText()
                    : c.content();
            promptCtx.append(excerpt).append('\n');
        }
        int tokens = AssistantProperties.estimateTokens(promptCtx.toString());
        return new StrategyOutcome(finalChunks, promptCtx.toString(), tokens);
    }

    private List<CorpusDoc> buildAcademicCorpus() {
        String boilerplate = "\nTrang 12 / 120\nCopyright © 2026 EduRepo Academic Press. All rights reserved.\n"
                + "Tài liệu lưu hành nội bộ phục vụ giảng dạy bậc đại học và nghiên cứu sinh chuyên ngành công nghệ thông tin.\n"
                + "Sinh viên cần đọc kỹ mục lục, ghi chú cuối trang và chuẩn bị môi trường thực hành trước khi làm bài tập.\n";
        return List.of(
                new CorpusDoc("sb-1", "idx-sb", "Giáo trình Spring Boot", "1. Tổng quan Spring Boot & Embedded Server",
                        "Spring Boot là framework Java giúp xây dựng ứng dụng độc lập (standalone) và chạy nhanh nhờ auto-configuration. "
                                + "Máy chủ web nhúng (embedded server như Tomcat, Jetty, Undertow) có vai trò đóng gói sẵn trong file JAR, "
                                + "giúp chạy ứng dụng trực tiếp bằng lệnh java -jar mà không cần triển khai file WAR lên server ngoài." + boilerplate,
                        Set.of("spring", "boot", "tomcat")),
                new CorpusDoc("sb-2", "idx-sb", "Giáo trình Spring Boot", "2. REST API & @RestController",
                        "Trong Spring Boot, annotation @RestController kết hợp @Controller và @ResponseBody để xây dựng REST API trả về JSON tự động. "
                                + "So với Java Servlet truyền thống phải cấu hình web.xml và parse HttpServletRequest thủ công, Spring Boot giảm mạnh mã lặp." + boilerplate,
                        Set.of("rest", "restcontroller", "servlet")),
                new CorpusDoc("sb-3", "idx-sb", "Giáo trình Spring Boot", "3. Dependency Injection & IoC Container",
                        "Dependency Injection (DI) và Inversion of Control (IoC) là cơ chế cốt lõi của Spring Framework và Spring Boot. "
                                + "Container tự động quản lý vòng đời Bean và tiêm phụ thuộc qua constructor giúp giảm khớp nối chặt (loose coupling) và dễ unit test." + boilerplate,
                        Set.of("di", "ioc")),
                new CorpusDoc("sb-4", "idx-mvc", "Kiến trúc Spring MVC", "4. Spring MVC & DispatcherServlet",
                        "Spring MVC triển khai mô hình Model-View-Controller với DispatcherServlet làm front controller điều phối HTTP request tới Controller. "
                                + "Khác với Spring Boot có auto-configuration, Spring MVC thuần yêu cầu cấu hình ViewResolver và Servlet container thủ công." + boilerplate,
                        Set.of("mvc", "dispatcherservlet")),
                new CorpusDoc("sb-5", "idx-servlet", "Lập trình Java Web Servlet", "5. Java Servlet truyền thống",
                        "Java Servlet truyền thống xử lý HTTP request/response trực tiếp qua HttpServlet (doGet, doPost) và cần đóng gói file WAR triển khai lên Tomcat ngoài. "
                                + "Cấu hình mapping URL và filter phức tạp hơn so với Spring Boot." + boilerplate,
                        Set.of("servlet", "war")),
                new CorpusDoc("sec-1", "idx-sec", "Bảo mật Spring Security", "1. SecurityFilterChain & JWT",
                        "Spring Security sử dụng SecurityFilterChain để thực thi chuỗi bộ lọc xác thực (Authentication) và phân quyền (Authorization). "
                                + "Khi tích hợp JWT (JSON Web Token), hệ thống dùng OncePerRequestFilter xác minh chữ ký token stateless mà không cần lưu session." + boilerplate,
                        Set.of("security", "jwt", "securityfilterchain")),
                new CorpusDoc("sec-2", "idx-sec", "Bảo mật Spring Security", "2. RBAC & @PreAuthorize",
                        "Phân quyền RBAC trong ứng dụng Java dùng Spring Security phân biệt vai trò Admin và User bằng annotation @PreAuthorize(\"hasRole('ADMIN')\"). "
                                + "CSRF protection bảo vệ form state-changing khỏi tấn công giả mạo yêu cầu liên trang." + boilerplate,
                        Set.of("rbac", "csrf")),
                new CorpusDoc("jpa-1", "idx-jpa", "Spring Data JPA & Hibernate", "1. JpaRepository & N+1 Query",
                        "JpaRepository cung cấp sẵn các phương thức CRUD, phân trang và truy vấn dẫn xuất trong Spring Data JPA trên nền Hibernate ORM. "
                                + "Lỗi N+1 Query xảy ra khi lazy loading thực thi thêm N truy vấn phụ; khắc phục bằng JOIN FETCH hoặc @EntityGraph." + boilerplate,
                        Set.of("jpa", "jparepository", "hibernate")),
                new CorpusDoc("db-1", "idx-db", "Cơ sở dữ liệu MySQL", "1. Transaction ACID & Isolation",
                        "Cơ sở dữ liệu quan hệ MySQL InnoDB đảm bảo 4 tính chất ACID: Atomicity, Consistency, Isolation, Durability. "
                                + "Mức cô lập mặc định của InnoDB là REPEATABLE READ nhằm ngăn dirty read và non-repeatable read." + boilerplate,
                        Set.of("mysql", "acid", "csdl")),
                new CorpusDoc("db-2", "idx-db", "Cơ sở dữ liệu MySQL", "2. Chuẩn hóa 3NF & B-Tree Index",
                        "Dạng chuẩn 3NF trong cơ sở dữ liệu loại bỏ phụ thuộc bắc cầu giữa các thuộc tính không khóa. "
                                + "Chỉ mục B-Tree giúp tăng tốc độ truy vấn SELECT và phạm vi RANGE từ O(n) xuống O(log n), nhưng làm chậm nhẹ thao tác INSERT/UPDATE." + boilerplate,
                        Set.of("3nf", "btree", "index")),
                new CorpusDoc("dsa-1", "idx-dsa", "Cấu trúc dữ liệu và Giải thuật", "1. QuickSort vs MergeSort",
                        "Thuật toán QuickSort có độ phức tạp trung bình O(n log n) nhưng trường hợp xấu nhất O(n^2) khi chọn pivot kém; sắp xếp tại chỗ O(log n) bộ nhớ. "
                                + "Ngược lại, MergeSort luôn đảm bảo O(n log n) trong mọi trường hợp nhưng cần thêm O(n) bộ nhớ phụ." + boilerplate,
                        Set.of("quicksort", "mergesort", "ctdl")),
                new CorpusDoc("dsa-2", "idx-dsa", "Cấu trúc dữ liệu và Giải thuật", "2. Cây nhị phân tìm kiếm & Đồ thị BFS/DFS",
                        "Cây nhị phân tìm kiếm (Binary Search Tree - BST) hỗ trợ tìm kiếm trung bình O(log n). "
                                + "Duyệt đồ thị BFS dùng hàng đợi Queue tìm đường đi ngắn nhất không trọng số, còn DFS dùng ngăn xếp Stack hoặc đệ quy." + boilerplate,
                        Set.of("bst", "bfs", "dfs")),
                new CorpusDoc("net-1", "idx-net", "Mạng máy tính", "1. TCP Three-Way Handshake vs UDP",
                        "Giao thức TCP thiết lập kết nối tin cậy bằng bắt tay ba bước (three-way handshake): SYN, SYN-ACK, ACK và kiểm soát tắc nghẽn. "
                                + "UDP là giao thức không hướng kết nối, độ trễ thấp, phù hợp streaming video và DNS nhưng không đảm bảo thứ tự gói tin." + boilerplate,
                        Set.of("tcp", "udp", "network")),
                new CorpusDoc("os-1", "idx-os", "Hệ điều hành", "1. Deadlock & 4 điều kiện Coffman",
                        "Deadlock trong hệ điều hành xảy ra khi đồng thời thỏa mãn 4 điều kiện Coffman: loại trừ tương hỗ (Mutual Exclusion), giữ và chờ (Hold and Wait), không trưng dụng (No Preemption), và chờ vòng tròn (Circular Wait)." + boilerplate,
                        Set.of("deadlock", "coffman", "hdh")),
                new CorpusDoc("ml-1", "idx-ml", "Học máy & AI", "1. Overfitting & Regularization L1/L2",
                        "Overfitting xảy ra khi mô hình học máy khớp quá sát nhiễu tập huấn luyện và suy giảm độ chính xác trên tập kiểm thử. "
                                + "Kỹ thuật Regularization L1 (Lasso) và L2 (Ridge) thêm thành phần phạt trọng số vào hàm mất mát để giảm overfitting." + boilerplate,
                        Set.of("overfitting", "l1", "l2", "ml")),
                new CorpusDoc("cpp-1", "idx-cpp", "Lập trình C++ & C#", "1. Con trỏ thông minh C++ và Quản lý bộ nhớ C#",
                        "Trong ngôn ngữ C++, smart pointer như std::unique_ptr và std::shared_ptr tự động giải phóng bộ nhớ theo nguyên lý RAII tránh memory leak. "
                                + "Trong khi đó, C# trên nền tảng .NET sử dụng Garbage Collector tự động thu gom vùng nhớ heap." + boilerplate,
                        Set.of("c++", "c#", ".net")),
                new CorpusDoc("oop-1", "idx-oop", "Lập trình hướng đối tượng Java", "1. 5 Nguyên lý SOLID",
                        "Năm nguyên lý SOLID trong thiết kế hướng đối tượng gồm: Single Responsibility (SRP), Open-Closed (OCP), Liskov Substitution (LSP), Interface Segregation (ISP) và Dependency Inversion (DIP)." + boilerplate,
                        Set.of("solid", "oop")),
                new CorpusDoc("k8s-1", "idx-k8s", "Docker & Kubernetes", "1. Container hóa & Kubernetes Pod",
                        "Docker đóng gói ứng dụng cùng thư viện phụ thuộc vào container nhẹ chạy nhất quán mọi môi trường. "
                                + "Kubernetes (k8s) điều phối container theo đơn vị Pod, hỗ trợ auto-scaling, rolling update và self-healing." + boilerplate,
                        Set.of("docker", "kubernetes", "k8s")),
                new CorpusDoc("conf-1", "idx-conf-a", "Tài liệu Legacy Cache A", "1. Hỗ trợ XML Config",
                        "Hệ thống EduCache bản 1.0 hỗ trợ cấu hình qua tệp XML legacy và lưu trữ phiên làm việc trên đĩa cứng.",
                        Set.of("educache")),
                new CorpusDoc("conf-2", "idx-conf-b", "Tài liệu Modern Cache B", "1. Loại bỏ XML Config",
                        "Hệ thống EduCache bản 2.0 không hỗ trợ cấu hình XML nữa và chỉ dùng cấu hình JSON trong bộ nhớ.",
                        Set.of("educache")),
                new CorpusDoc("dup-sb-1", "idx-sb-dup", "Bản sao Spring Boot", "1. Tổng quan Spring Boot",
                        "Spring Boot là framework Java giúp xây dựng ứng dụng độc lập (standalone) và chạy nhanh nhờ auto-configuration. "
                                + "Máy chủ web nhúng (embedded server như Tomcat, Jetty, Undertow) có vai trò đóng gói sẵn trong file JAR, "
                                + "giúp chạy ứng dụng trực tiếp bằng lệnh java -jar mà không cần triển khai file WAR lên server ngoài.",
                        Set.of("spring", "boot"))
        );
    }

    private List<LabeledQuery> build120LabeledQueries() {
        List<LabeledQuery> list = new ArrayList<>(120);
        // 80 DEV cases across categories
        add(list, "D01", "definition", RagEvaluationFramework.EvalSplit.DEV, "Spring Boot là gì?", Set.of("sb-1"), Set.of("auto-configuration"), false);
        add(list, "D02", "definition", RagEvaluationFramework.EvalSplit.DEV, "Dependency Injection là gì?", Set.of("sb-3"), Set.of("dependency injection"), false);
        add(list, "D03", "definition", RagEvaluationFramework.EvalSplit.DEV, "Deadlock trong hệ điều hành là gì?", Set.of("os-1"), Set.of("coffman"), false);
        add(list, "D04", "definition", RagEvaluationFramework.EvalSplit.DEV, "Overfitting trong học máy là gì?", Set.of("ml-1"), Set.of("overfitting"), false);
        add(list, "D05", "definition", RagEvaluationFramework.EvalSplit.DEV, "Dạng chuẩn 3NF là gì?", Set.of("db-2"), Set.of("3nf"), false);
        add(list, "D06", "definition", RagEvaluationFramework.EvalSplit.DEV, "DispatcherServlet là gì?", Set.of("sb-4"), Set.of("dispatcherservlet"), false);
        add(list, "D07", "definition", RagEvaluationFramework.EvalSplit.DEV, "Nguyên lý SOLID là gì?", Set.of("oop-1"), Set.of("solid"), false);
        add(list, "D08", "definition", RagEvaluationFramework.EvalSplit.DEV, "Kubernetes Pod là gì?", Set.of("k8s-1"), Set.of("pod"), false);

        add(list, "D09", "technical_knowledge", RagEvaluationFramework.EvalSplit.DEV, "Spring Boot giúp chạy ứng dụng Java độc lập như thế nào, và máy chủ web nhúng có vai trò gì?", Set.of("sb-1"), Set.of("tomcat", "jar"), false);
        add(list, "D10", "technical_knowledge", RagEvaluationFramework.EvalSplit.DEV, "Annotation @RestController hoạt động như thế nào trong Spring Boot?", Set.of("sb-2"), Set.of("@restcontroller"), false);
        add(list, "D11", "technical_knowledge", RagEvaluationFramework.EvalSplit.DEV, "SecurityFilterChain và JWT hoạt động ra sao trong Spring Security?", Set.of("sec-1"), Set.of("securityfilterchain", "jwt"), false);
        add(list, "D12", "technical_knowledge", RagEvaluationFramework.EvalSplit.DEV, "JpaRepository và cách khắc phục lỗi N+1 Query trong Hibernate", Set.of("jpa-1"), Set.of("jparepository", "n+1"), false);
        add(list, "D13", "technical_knowledge", RagEvaluationFramework.EvalSplit.DEV, "Cơ chế Transaction ACID và mức cô lập mặc định của MySQL InnoDB", Set.of("db-1"), Set.of("acid", "repeatable read"), false);
        add(list, "D14", "technical_knowledge", RagEvaluationFramework.EvalSplit.DEV, "Chỉ mục B-Tree trong MySQL giúp tăng tốc truy vấn như thế nào?", Set.of("db-2"), Set.of("b-tree"), false);
        add(list, "D15", "technical_knowledge", RagEvaluationFramework.EvalSplit.DEV, "Giao thức bắt tay ba bước TCP three-way handshake gồm các gói tin nào?", Set.of("net-1"), Set.of("syn-ack"), false);
        add(list, "D16", "technical_knowledge", RagEvaluationFramework.EvalSplit.DEV, "Bốn điều kiện Coffman gây ra Deadlock gồm những gì?", Set.of("os-1"), Set.of("circular wait"), false);
        add(list, "D17", "technical_knowledge", RagEvaluationFramework.EvalSplit.DEV, "Regularization L1 Lasso và L2 Ridge giảm overfitting thế nào?", Set.of("ml-1"), Set.of("lasso", "ridge"), false);
        add(list, "D18", "technical_knowledge", RagEvaluationFramework.EvalSplit.DEV, "Con trỏ thông minh std::unique_ptr trong C++ quản lý bộ nhớ ra sao?", Set.of("cpp-1"), Set.of("c++", "unique_ptr"), false);
        add(list, "D19", "technical_knowledge", RagEvaluationFramework.EvalSplit.DEV, "Garbage Collector trong C# và .NET hoạt động thế nào?", Set.of("cpp-1"), Set.of("c#", "garbage collector"), false);
        add(list, "D20", "technical_knowledge", RagEvaluationFramework.EvalSplit.DEV, "Phân quyền RBAC với @PreAuthorize và bảo vệ CSRF trong Spring Security", Set.of("sec-2"), Set.of("@preauthorize", "csrf"), false);

        add(list, "D21", "vietnamese_no_diacritics", RagEvaluationFramework.EvalSplit.DEV, "co che hoat dong cua springboot va may chu web nhung", Set.of("sb-1"), Set.of("tomcat"), false);
        add(list, "D22", "vietnamese_no_diacritics", RagEvaluationFramework.EvalSplit.DEV, "csdl mysql acid va muc co lap innodb", Set.of("db-1"), Set.of("acid"), false);
        add(list, "D23", "vietnamese_no_diacritics", RagEvaluationFramework.EvalSplit.DEV, "ctdl&gt quicksort va mergesort do phuc tap", Set.of("dsa-1"), Set.of("quicksort", "mergesort"), false);
        add(list, "D24", "vietnamese_no_diacritics", RagEvaluationFramework.EvalSplit.DEV, "hdh deadlock 4 dieu kien coffman", Set.of("os-1"), Set.of("deadlock"), false);
        add(list, "D25", "vietnamese_no_diacritics", RagEvaluationFramework.EvalSplit.DEV, "mmt giao thuc tcp va udp khac nhau the nao", Set.of("net-1"), Set.of("tcp", "udp"), false);
        add(list, "D26", "vietnamese_no_diacritics", RagEvaluationFramework.EvalSplit.DEV, "k8s pod va docker container hoa", Set.of("k8s-1"), Set.of("kubernetes"), false);
        add(list, "D27", "vietnamese_no_diacritics", RagEvaluationFramework.EvalSplit.DEV, "ttnt overfitting va regularization l1 l2", Set.of("ml-1"), Set.of("overfitting"), false);
        add(list, "D28", "vietnamese_no_diacritics", RagEvaluationFramework.EvalSplit.DEV, "springsecurity jwt va onceperrequestfilter", Set.of("sec-1"), Set.of("jwt"), false);

        add(list, "D29", "english", RagEvaluationFramework.EvalSplit.DEV, "How does Spring Boot embedded server run standalone JAR applications?", Set.of("sb-1"), Set.of("tomcat"), false);
        add(list, "D30", "english", RagEvaluationFramework.EvalSplit.DEV, "Explain SecurityFilterChain and stateless JWT authentication in Spring Security", Set.of("sec-1"), Set.of("securityfilterchain"), false);
        add(list, "D31", "english", RagEvaluationFramework.EvalSplit.DEV, "What are the four Coffman conditions for operating system deadlock?", Set.of("os-1"), Set.of("coffman"), false);
        add(list, "D32", "english", RagEvaluationFramework.EvalSplit.DEV, "How does B-Tree indexing speed up MySQL database queries?", Set.of("db-2"), Set.of("b-tree"), false);
        add(list, "D33", "english", RagEvaluationFramework.EvalSplit.DEV, "Explain Dependency Injection and IoC Container loose coupling", Set.of("sb-3"), Set.of("ioc"), false);
        add(list, "D34", "english", RagEvaluationFramework.EvalSplit.DEV, "How to fix Hibernate N+1 query problem with JpaRepository?", Set.of("jpa-1"), Set.of("n+1"), false);
        add(list, "D35", "english", RagEvaluationFramework.EvalSplit.DEV, "Explain TCP three-way handshake versus UDP streaming", Set.of("net-1"), Set.of("tcp", "udp"), false);
        add(list, "D36", "english", RagEvaluationFramework.EvalSplit.DEV, "What are the 5 SOLID object-oriented design principles?", Set.of("oop-1"), Set.of("solid"), false);

        add(list, "D37", "typos", RagEvaluationFramework.EvalSplit.DEV, "sprign boot auto configuration va tomcat", Set.of("sb-1"), Set.of("spring boot"), false);
        add(list, "D38", "typos", RagEvaluationFramework.EvalSplit.DEV, "hybernate n+1 query va jpa repository", Set.of("jpa-1"), Set.of("hibernate"), false);
        add(list, "D39", "typos", RagEvaluationFramework.EvalSplit.DEV, "kubernets pod va docker container", Set.of("k8s-1"), Set.of("kubernetes"), false);
        add(list, "D40", "typos", RagEvaluationFramework.EvalSplit.DEV, "databse mysql acid transaction", Set.of("db-1"), Set.of("acid"), false);

        add(list, "D41", "comparison", RagEvaluationFramework.EvalSplit.DEV, "So sánh Spring Boot và Spring MVC", Set.of("sb-1", "sb-4"), Set.of("spring boot", "spring mvc"), false);
        add(list, "D42", "comparison", RagEvaluationFramework.EvalSplit.DEV, "So sánh QuickSort và MergeSort về độ phức tạp thời gian và bộ nhớ", Set.of("dsa-1"), Set.of("quicksort", "mergesort"), false);
        add(list, "D43", "comparison", RagEvaluationFramework.EvalSplit.DEV, "So sánh giao thức TCP và UDP trong mạng máy tính", Set.of("net-1"), Set.of("tcp", "udp"), false);
        add(list, "D44", "comparison", RagEvaluationFramework.EvalSplit.DEV, "So sánh duyệt đồ thị BFS và DFS", Set.of("dsa-2"), Set.of("bfs", "dfs"), false);
        add(list, "D45", "comparison", RagEvaluationFramework.EvalSplit.DEV, "So sánh quản lý bộ nhớ giữa C++ và C#", Set.of("cpp-1"), Set.of("c++", "c#"), false);
        add(list, "D46", "comparison", RagEvaluationFramework.EvalSplit.DEV, "So sánh Spring Boot REST API và Java Servlet truyền thống", Set.of("sb-2", "sb-5"), Set.of("servlet", "@restcontroller"), false);
        add(list, "D47", "comparison", RagEvaluationFramework.EvalSplit.DEV, "Tại sao Spring Boot giúp phát triển REST API nhanh hơn Java Servlet truyền thống và cơ chế Dependency Injection có vai trò gì?", Set.of("sb-2", "sb-5", "sb-3"), Set.of("servlet", "dependency injection"), false);
        add(list, "D48", "comparison", RagEvaluationFramework.EvalSplit.DEV, "So sánh Regularization L1 và L2 trong giảm Overfitting", Set.of("ml-1"), Set.of("l1", "l2"), false);

        add(list, "D49", "multi_intent", RagEvaluationFramework.EvalSplit.DEV, "So sánh Spring Boot và Spring MVC, giải thích cách hoạt động, cho ví dụ Java và đề xuất tài liệu học.", Set.of("sb-1", "sb-4"), Set.of("spring boot", "dispatcherservlet"), false);
        add(list, "D50", "multi_intent", RagEvaluationFramework.EvalSplit.DEV, "Giải thích SecurityFilterChain, cách hoạt động JWT và phân quyền RBAC trong Spring Security", Set.of("sec-1", "sec-2"), Set.of("securityfilterchain", "rbac"), false);
        add(list, "D51", "multi_intent", RagEvaluationFramework.EvalSplit.DEV, "Giải thích ACID trong MySQL, so sánh với chuẩn hóa 3NF và vai trò B-Tree Index", Set.of("db-1", "db-2"), Set.of("acid", "b-tree"), false);
        add(list, "D52", "multi_intent", RagEvaluationFramework.EvalSplit.DEV, "Giải thích @RestController trong Spring Boot và vai trò Dependency Injection trong việc kiểm thử", Set.of("sb-2", "sb-3"), Set.of("@restcontroller", "dependency injection"), false);

        add(list, "D53", "multi_document", RagEvaluationFramework.EvalSplit.DEV, "Tổng hợp cách Spring Boot kết hợp Spring Security JWT và JpaRepository xây dựng backend", Set.of("sb-1", "sec-1", "jpa-1"), Set.of("jwt", "jparepository"), false);
        add(list, "D54", "multi_document", RagEvaluationFramework.EvalSplit.DEV, "Tổng hợp mối liên hệ giữa Spring MVC DispatcherServlet, Spring Boot Embedded Server và Java Servlet", Set.of("sb-1", "sb-4", "sb-5"), Set.of("dispatcherservlet", "servlet"), false);
        add(list, "D55", "multi_document", RagEvaluationFramework.EvalSplit.DEV, "Tổng hợp kiến thức tối ưu truy vấn từ Hibernate N+1 Query và MySQL B-Tree Index", Set.of("jpa-1", "db-2"), Set.of("n+1", "b-tree"), false);
        add(list, "D56", "multi_document", RagEvaluationFramework.EvalSplit.DEV, "Tổng hợp triển khai ứng dụng Java Spring Boot bằng Docker và Kubernetes", Set.of("sb-1", "k8s-1"), Set.of("docker", "kubernetes"), false);

        add(list, "D57", "follow_up", RagEvaluationFramework.EvalSplit.DEV, "Phần bảo mật trong Spring Boot với JWT và CSRF hoạt động như thế nào?", Set.of("sec-1", "sec-2"), Set.of("jwt", "csrf"), false);
        add(list, "D58", "follow_up", RagEvaluationFramework.EvalSplit.DEV, "Ví dụ thực tế về Dependency Injection và @RestController trong Spring Boot", Set.of("sb-2", "sb-3"), Set.of("@restcontroller"), false);
        add(list, "D59", "follow_up", RagEvaluationFramework.EvalSplit.DEV, "Cơ chế mở rộng của Kubernetes Pod với Docker container", Set.of("k8s-1"), Set.of("pod"), false);
        add(list, "D60", "follow_up", RagEvaluationFramework.EvalSplit.DEV, "Chi tiết thêm về cây nhị phân tìm kiếm BST và duyệt BFS", Set.of("dsa-2"), Set.of("bst", "bfs"), false);

        add(list, "D61", "scoped_document", RagEvaluationFramework.EvalSplit.DEV, "Trong tài liệu MySQL này, mức cô lập mặc định InnoDB là gì?", Set.of("db-1"), Set.of("repeatable read"), false);
        add(list, "D62", "scoped_document", RagEvaluationFramework.EvalSplit.DEV, "Trong tài liệu Spring Security này, @PreAuthorize dùng để làm gì?", Set.of("sec-2"), Set.of("@preauthorize"), false);
        add(list, "D63", "scoped_document", RagEvaluationFramework.EvalSplit.DEV, "Trong giáo trình Hệ điều hành, 4 điều kiện Coffman là gì?", Set.of("os-1"), Set.of("coffman"), false);
        add(list, "D64", "scoped_document", RagEvaluationFramework.EvalSplit.DEV, "Trong tài liệu OOP Java, 5 nguyên lý SOLID gồm những gì?", Set.of("oop-1"), Set.of("solid"), false);

        add(list, "D65", "conflicting_evidence", RagEvaluationFramework.EvalSplit.DEV, "Hệ thống EduCache có hỗ trợ cấu hình XML không?", Set.of("conf-1", "conf-2"), Set.of("xml"), false);
        add(list, "D66", "conflicting_evidence", RagEvaluationFramework.EvalSplit.DEV, "Đối chiếu thông tin cấu hình XML của EduCache giữa bản 1.0 và bản 2.0", Set.of("conf-1", "conf-2"), Set.of("educache", "xml"), false);

        add(list, "D67", "no_evidence", RagEvaluationFramework.EvalSplit.DEV, "Lịch sử triều đại nhà Lý và chiến thắng Bạch Đằng năm 938", Set.of(), Set.of(), true);
        add(list, "D68", "no_evidence", RagEvaluationFramework.EvalSplit.DEV, "Công thức nấu phở bò gia truyền Hà Nội chuẩn vị", Set.of(), Set.of(), true);
        add(list, "D69", "no_evidence", RagEvaluationFramework.EvalSplit.DEV, "Dự báo giá vàng thế giới tuần tới năm 2029", Set.of(), Set.of(), true);
        add(list, "D70", "no_evidence", RagEvaluationFramework.EvalSplit.DEV, "Thủ đô của đất nước Brazil và dân số thành phố Rio", Set.of(), Set.of(), true);
        add(list, "D71", "no_evidence", RagEvaluationFramework.EvalSplit.DEV, "Phác đồ điều trị bệnh tiểu đường tuýp 2 bằng insulin", Set.of(), Set.of(), true);
        add(list, "D72", "no_evidence", RagEvaluationFramework.EvalSplit.DEV, "Luật bóng đá FIFA về lỗi việt vị và thẻ đỏ trực tiếp", Set.of(), Set.of(), true);

        add(list, "D73", "security_role_disambig", RagEvaluationFramework.EvalSplit.DEV, "Admin trong ứng dụng Java dùng Spring Security phân quyền RBAC thế nào?", Set.of("sec-2"), Set.of("rbac"), false);
        add(list, "D74", "security_role_disambig", RagEvaluationFramework.EvalSplit.DEV, "User trong cơ sở dữ liệu MySQL đảm bảo ACID transaction ra sao?", Set.of("db-1"), Set.of("acid"), false);
        add(list, "D75", "security_role_disambig", RagEvaluationFramework.EvalSplit.DEV, "Máy chủ web nhúng có vai trò gì khi chạy file JAR Spring Boot?", Set.of("sb-1"), Set.of("jar"), false);
        add(list, "D76", "security_role_disambig", RagEvaluationFramework.EvalSplit.DEV, "OncePerRequestFilter có vai trò gì trong xác thực JWT Spring Security?", Set.of("sec-1"), Set.of("onceperrequestfilter"), false);

        add(list, "D77", "cache_regression", RagEvaluationFramework.EvalSplit.DEV, "Spring Security có hỗ trợ xác thực JWT stateless không?", Set.of("sec-1"), Set.of("jwt"), false);
        add(list, "D78", "cache_regression", RagEvaluationFramework.EvalSplit.DEV, "QuickSort có trường hợp xấu nhất O(n^2) khi nào?", Set.of("dsa-1"), Set.of("o(n^2)"), false);
        add(list, "D79", "cache_regression", RagEvaluationFramework.EvalSplit.DEV, "MergeSort cần bộ nhớ phụ bao nhiêu?", Set.of("dsa-1"), Set.of("o(n)"), false);
        add(list, "D80", "cache_regression", RagEvaluationFramework.EvalSplit.DEV, "Duyệt đồ thị BFS dùng cấu trúc dữ liệu Queue nào?", Set.of("dsa-2"), Set.of("queue"), false);

        // 40 HELD_OUT cases (unseen phrasing & cross-category combinations)
        add(list, "H01", "definition", RagEvaluationFramework.EvalSplit.HELD_OUT, "Khái niệm auto-configuration và embedded Tomcat trong Spring Boot", Set.of("sb-1"), Set.of("auto-configuration"), false);
        add(list, "H02", "definition", RagEvaluationFramework.EvalSplit.HELD_OUT, "Định nghĩa IoC Container và quản lý vòng đời Bean", Set.of("sb-3"), Set.of("bean"), false);
        add(list, "H03", "definition", RagEvaluationFramework.EvalSplit.HELD_OUT, "Khái niệm Mutual Exclusion và Circular Wait trong Deadlock", Set.of("os-1"), Set.of("mutual exclusion"), false);
        add(list, "H04", "definition", RagEvaluationFramework.EvalSplit.HELD_OUT, "Định nghĩa Liskov Substitution và Dependency Inversion trong SOLID", Set.of("oop-1"), Set.of("liskov"), false);
        add(list, "H05", "technical_knowledge", RagEvaluationFramework.EvalSplit.HELD_OUT, "Tại sao @RestController trả về JSON mà không cần @ResponseBody riêng?", Set.of("sb-2"), Set.of("@responsebody"), false);
        add(list, "H06", "technical_knowledge", RagEvaluationFramework.EvalSplit.HELD_OUT, "Cách dùng JOIN FETCH và @EntityGraph để tránh N+1 Query trên Hibernate", Set.of("jpa-1"), Set.of("@entitygraph"), false);
        add(list, "H07", "technical_knowledge", RagEvaluationFramework.EvalSplit.HELD_OUT, "Vì sao B-Tree index làm nhanh SELECT nhưng chậm nhẹ INSERT/UPDATE?", Set.of("db-2"), Set.of("b-tree"), false);
        add(list, "H08", "technical_knowledge", RagEvaluationFramework.EvalSplit.HELD_OUT, "Cơ chế RAII của std::shared_ptr trong C++ phòng tránh memory leak ra sao?", Set.of("cpp-1"), Set.of("raii"), false);
        add(list, "H09", "technical_knowledge", RagEvaluationFramework.EvalSplit.HELD_OUT, "Bảo vệ tấn công CSRF trên form trong ứng dụng Spring Security", Set.of("sec-2"), Set.of("csrf"), false);
        add(list, "H10", "technical_knowledge", RagEvaluationFramework.EvalSplit.HELD_OUT, "Rolling update và self-healing trong Kubernetes (k8s)", Set.of("k8s-1"), Set.of("self-healing"), false);
        add(list, "H11", "vietnamese_no_diacritics", RagEvaluationFramework.EvalSplit.HELD_OUT, "giai thich co che @preauthorize va phan quyen rbac spring security", Set.of("sec-2"), Set.of("@preauthorize"), false);
        add(list, "H12", "vietnamese_no_diacritics", RagEvaluationFramework.EvalSplit.HELD_OUT, "tim hieu jparepository va loi n+1 trong hibernate", Set.of("jpa-1"), Set.of("jparepository"), false);
        add(list, "H13", "vietnamese_no_diacritics", RagEvaluationFramework.EvalSplit.HELD_OUT, "nguyen ly solid trong lap trinh huong doi tuong java", Set.of("oop-1"), Set.of("solid"), false);
        add(list, "H14", "vietnamese_no_diacritics", RagEvaluationFramework.EvalSplit.HELD_OUT, "chuan hoa 3nf trong csdl va chi muc b-tree", Set.of("db-2"), Set.of("3nf"), false);
        add(list, "H15", "vietnamese_no_diacritics", RagEvaluationFramework.EvalSplit.HELD_OUT, "con tro thong minh c++ va garbage collector c#", Set.of("cpp-1"), Set.of("c++", "c#"), false);
        add(list, "H16", "english", RagEvaluationFramework.EvalSplit.HELD_OUT, "How does DispatcherServlet handle HTTP requests in Spring MVC?", Set.of("sb-4"), Set.of("dispatcherservlet"), false);
        add(list, "H17", "english", RagEvaluationFramework.EvalSplit.HELD_OUT, "Compare QuickSort average complexity versus MergeSort memory overhead", Set.of("dsa-1"), Set.of("quicksort", "mergesort"), false);
        add(list, "H18", "english", RagEvaluationFramework.EvalSplit.HELD_OUT, "Explain MySQL InnoDB REPEATABLE READ isolation level and ACID", Set.of("db-1"), Set.of("repeatable read"), false);
        add(list, "H19", "english", RagEvaluationFramework.EvalSplit.HELD_OUT, "How do L1 Lasso and L2 Ridge regularization prevent overfitting?", Set.of("ml-1"), Set.of("lasso", "ridge"), false);
        add(list, "H20", "english", RagEvaluationFramework.EvalSplit.HELD_OUT, "Difference between BFS Queue and DFS Stack graph traversal", Set.of("dsa-2"), Set.of("bfs", "dfs"), false);
        add(list, "H21", "typos", RagEvaluationFramework.EvalSplit.HELD_OUT, "springmvc dispatcherservlet va viewresolver", Set.of("sb-4"), Set.of("dispatcherservlet"), false);
        add(list, "H22", "typos", RagEvaluationFramework.EvalSplit.HELD_OUT, "sprign boot @restcontroller va restapi", Set.of("sb-2"), Set.of("@restcontroller"), false);
        add(list, "H23", "comparison", RagEvaluationFramework.EvalSplit.HELD_OUT, "Điểm khác nhau giữa triển khai file JAR của Spring Boot và file WAR của Java Servlet", Set.of("sb-1", "sb-5"), Set.of("jar", "war"), false);
        add(list, "H24", "comparison", RagEvaluationFramework.EvalSplit.HELD_OUT, "So sánh độ tin cậy của TCP và độ trễ thấp của UDP", Set.of("net-1"), Set.of("tcp", "udp"), false);
        add(list, "H25", "comparison", RagEvaluationFramework.EvalSplit.HELD_OUT, "So sánh vai trò Docker container và Kubernetes điều phối Pod", Set.of("k8s-1"), Set.of("docker", "pod"), false);
        add(list, "H26", "comparison", RagEvaluationFramework.EvalSplit.HELD_OUT, "Khác biệt giữa Spring Boot auto-configuration và Spring MVC cấu hình thủ công", Set.of("sb-1", "sb-4"), Set.of("auto-configuration"), false);
        add(list, "H27", "multi_intent", RagEvaluationFramework.EvalSplit.HELD_OUT, "So sánh TCP và UDP, giải thích bắt tay ba bước và ứng dụng thực tế", Set.of("net-1"), Set.of("syn-ack", "udp"), false);
        add(list, "H28", "multi_intent", RagEvaluationFramework.EvalSplit.HELD_OUT, "Giải thích JpaRepository, phân tích lỗi N+1 Query và cách dùng B-Tree index trong MySQL", Set.of("jpa-1", "db-2"), Set.of("jparepository", "b-tree"), false);
        add(list, "H29", "multi_intent", RagEvaluationFramework.EvalSplit.HELD_OUT, "Giải thích Dependency Injection trong Spring Boot và liên hệ với nguyên lý SOLID DIP", Set.of("sb-3", "oop-1"), Set.of("dependency injection", "solid"), false);
        add(list, "H30", "multi_document", RagEvaluationFramework.EvalSplit.HELD_OUT, "Tổng hợp bảo mật REST API với @RestController, SecurityFilterChain JWT và RBAC", Set.of("sb-2", "sec-1", "sec-2"), Set.of("@restcontroller", "securityfilterchain"), false);
        add(list, "H31", "multi_document", RagEvaluationFramework.EvalSplit.HELD_OUT, "Tổng hợp kiến thức dữ liệu: chuẩn hóa 3NF, Transaction ACID và JpaRepository", Set.of("db-1", "db-2", "jpa-1"), Set.of("3nf", "acid"), false);
        add(list, "H32", "follow_up", RagEvaluationFramework.EvalSplit.HELD_OUT, "Cơ chế kiểm soát tắc nghẽn và bắt tay ba bước của giao thức TCP", Set.of("net-1"), Set.of("tcp"), false);
        add(list, "H33", "follow_up", RagEvaluationFramework.EvalSplit.HELD_OUT, "Tác dụng của constructor injection với khả năng unit test trong Spring Boot", Set.of("sb-3"), Set.of("constructor"), false);
        add(list, "H34", "scoped_document", RagEvaluationFramework.EvalSplit.HELD_OUT, "Trong tài liệu Java Servlet này, HttpServlet xử lý doGet và doPost ra sao?", Set.of("sb-5"), Set.of("httpservlet"), false);
        add(list, "H35", "scoped_document", RagEvaluationFramework.EvalSplit.HELD_OUT, "Trong tài liệu CTDL này, BST tìm kiếm có độ phức tạp trung bình bao nhiêu?", Set.of("dsa-2"), Set.of("o(log n)"), false);
        add(list, "H36", "conflicting_evidence", RagEvaluationFramework.EvalSplit.HELD_OUT, "EduCache có còn dùng file XML cấu hình không hay đã chuyển sang JSON?", Set.of("conf-1", "conf-2"), Set.of("xml", "json"), false);
        add(list, "H37", "no_evidence", RagEvaluationFramework.EvalSplit.HELD_OUT, "Thời tiết ngày mai tại Đà Lạt có mưa không và nhiệt độ bao nhiêu độ C?", Set.of(), Set.of(), true);
        add(list, "H38", "no_evidence", RagEvaluationFramework.EvalSplit.HELD_OUT, "Cách trồng hoa lan hồ điệp nở đúng dịp Tết Nguyên Đán", Set.of(), Set.of(), true);
        add(list, "H39", "security_role_disambig", RagEvaluationFramework.EvalSplit.HELD_OUT, "Vai trò của front controller DispatcherServlet trong Spring MVC là gì?", Set.of("sb-4"), Set.of("dispatcherservlet"), false);
        add(list, "H40", "cache_regression", RagEvaluationFramework.EvalSplit.HELD_OUT, "Mức cô lập InnoDB mặc định trong MySQL ngăn được dirty read không?", Set.of("db-1"), Set.of("dirty read"), false);
        return list;
    }

    private static void add(List<LabeledQuery> list, String id, String cat, RagEvaluationFramework.EvalSplit split,
                            String q, Set<String> expIds, Set<String> reqFacts, boolean abstain) {
        list.add(new LabeledQuery(id, cat, split, q, expIds, reqFacts, abstain));
    }
}
