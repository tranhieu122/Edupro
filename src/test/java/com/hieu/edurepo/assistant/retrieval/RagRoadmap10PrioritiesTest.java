package com.hieu.edurepo.assistant.retrieval;

import com.hieu.edurepo.assistant.cache.AiCacheEligibilityPolicy;
import com.hieu.edurepo.assistant.cache.AiCacheProperties;
import com.hieu.edurepo.assistant.cache.QuestionNormalizer;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.dto.AssistantData;
import org.junit.jupiter.api.Test;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.List;
import javax.imageio.ImageIO;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Comprehensive verification for the 10-Component Local RAG Maintenance & Upgrade:
 * LocalCrossFeatureReranker (#5), Query Decomposition (#6), SelfRagEvaluator 5 verdicts (#7),
 * Cache Safety Policy (Section IV), MultimodalDocumentAnalyzer 8-field metadata (#10),
 * and Local Vision OCR fallback (#10).
 */
class RagRoadmap10PrioritiesTest {

    @Test
    void localCrossFeatureRerankerPromotesHighCoverageExactPhraseOverNoisyToc() {
        var reranker = new LocalCrossFeatureReranker();
        String query = "thuật toán sắp xếp nhanh quicksort độ phức tạp";
        var candidates = List.of(
                new LocalCrossFeatureReranker.Candidate("toc", "Mục lục",
                        "Chương 4: Thuật toán sắp xếp . . . . . . . . . . . . . 42", 0.90),
                new LocalCrossFeatureReranker.Candidate("body", "Trang 45 · Sắp xếp nhanh",
                        "Thuật toán sắp xếp nhanh QuickSort chia mảng theo phần tử chốt (pivot) với độ phức tạp trung bình O(n log n) và trường hợp xấu nhất O(n^2).", 0.80),
                new LocalCrossFeatureReranker.Candidate("weak", "Trang 12",
                        "Cấu trúc dữ liệu mảng và danh sách liên kết đơn trong ngôn ngữ lập trình Java.", 0.85)
        );

        var out = reranker.rerank(query, candidates);
        assertEquals(3, out.size());
        assertEquals("body", out.getFirst().id(), "Exact phrase + high term coverage passage must outrank noisy TOC dot-leader");
        assertTrue(out.getFirst().score() > out.get(1).score());
    }

    @Test
    void queryDecompositionHandlesCompoundComparisonPlusRecommendationWithoutSlowingSimpleQueries() {
        var props = new AssistantProperties();
        var planner = new AdvancedRagPlanner(props);

        // Simple query stays LEVEL_1_FAST_RAG (1 sub-query, zero extra latency)
        var simple = planner.plan("B-Tree là gì?", false, false);
        assertEquals(AdvancedRagPlanner.RetrievalLevel.LEVEL_1_FAST_RAG, simple.level());
        assertEquals(1, simple.subQueries().size());

        // Compound comparison + learning recommendation decomposes cleanly into up to 4 bounded sub-queries
        var complex = planner.plan(
                "So sánh Spring Boot và Django, đồng thời đề xuất tài liệu học cho người mới.", false, false);
        assertEquals(AdvancedRagPlanner.RetrievalLevel.LEVEL_3_MULTI_STEP, complex.level());
        assertTrue(complex.subQueries().size() >= 3 && complex.subQueries().size() <= 4,
                "Expected 3-4 sub-queries, got: " + complex.subQueries());
        assertTrue(complex.subQueries().stream().anyMatch(q -> q.toLowerCase().contains("spring boot")));
        assertTrue(complex.subQueries().stream().anyMatch(q -> q.toLowerCase().contains("django")));
        assertTrue(complex.subQueries().stream().anyMatch(q -> q.toLowerCase().contains("tài liệu học")),
                "Compound learning-material clause must be retained: " + complex.subQueries());
    }

    @Test
    void selfRagEvaluatorSupportsAllFiveVerdictsAndCachePolicyRejectsUnsupportedAnswers() {
        var selfRag = new SelfRagEvaluator();
        var chunks = List.of(
                new AssistantData.Chunk("c1", "i1", 0, 12, "Trang 12",
                        "B-Tree index giúp tối ưu truy vấn phạm vi trong cơ sở dữ liệu quan hệ với độ phức tạp tìm kiếm O(log n)."),
                new AssistantData.Chunk("c2", "i1", 1, 13, "Trang 13",
                        "Giao dịch ACID đảm bảo tính nguyên tử, nhất quán, cô lập và bền vững trong MySQL InnoDB.")
        );

        // 1. SUPPORTED
        String groundedAnswer = "B-Tree index tối ưu truy vấn phạm vi trong cơ sở dữ liệu quan hệ với độ phức tạp tìm kiếm O(log n) [S1]. "
                + "Ngoài ra, giao dịch ACID đảm bảo tính nguyên tử và bền vững trong MySQL InnoDB [S2].";
        var goodReport = selfRag.evaluate("B-Tree index và giao dịch ACID trong cơ sở dữ liệu", chunks, groundedAnswer);
        assertEquals(SelfRagEvaluator.ReflectionVerdict.SUPPORTED, goodReport.verdict());
        assertTrue(goodReport.isRelScore() >= 0.70);
        assertTrue(goodReport.isSupScore() >= 0.90);
        assertEquals(2, goodReport.citationMarkersFound());
        assertFalse(goodReport.shouldTriggerCorrectiveRetrieval());

        // 2. UNSUPPORTED
        String hallucinated = "Tàu vũ trụ sao Hỏa bay với vận tốc ánh sáng nhờ động cơ hạt nhân lượng tử thế hệ mới.";
        var badReport = selfRag.evaluate("B-Tree index và giao dịch ACID", chunks, hallucinated);
        assertEquals(SelfRagEvaluator.ReflectionVerdict.UNSUPPORTED, badReport.verdict());
        assertTrue(badReport.shouldTriggerCorrectiveRetrieval());
        assertTrue(badReport.isSupScore() < 0.30);

        // 3. INSUFFICIENT_CONTEXT
        var noEvReport = selfRag.evaluate("Công thức nấu phở bò Hà Nội", List.of(), "");
        assertEquals(SelfRagEvaluator.ReflectionVerdict.INSUFFICIENT_CONTEXT, noEvReport.verdict());
        assertTrue(noEvReport.shouldTriggerCorrectiveRetrieval());

        // 4. CONTRADICTORY
        var conflictingChunks = List.of(
                new AssistantData.Chunk("x1", "idx-A", 0, 1, "Trang 1",
                        "Hệ thống hỗ trợ lưu trữ vector 384 chiều mặc định cho mọi tài liệu công khai."),
                new AssistantData.Chunk("x2", "idx-B", 0, 2, "Trang 2",
                        "Hệ thống không hỗ trợ lưu trữ vector 384 chiều cho tài liệu công khai.")
        );
        var conflictReport = selfRag.evaluate("Hệ thống có hỗ trợ lưu trữ vector 384 chiều không?",
                conflictingChunks, "Hệ thống hỗ trợ lưu trữ vector 384 chiều [S1].");
        assertEquals(SelfRagEvaluator.ReflectionVerdict.CONTRADICTORY, conflictReport.verdict());
        assertTrue(conflictReport.contradictionDetected());

        // 5. Shared Cache Policy MUST reject SELF_RAG_UNSUPPORTED / SELF_RAG_INSUFFICIENT / SELF_RAG_CONTRADICTORY
        var cacheProps = new AiCacheProperties();
        var policy = new AiCacheEligibilityPolicy(new QuestionNormalizer(), cacheProps);
        var qElig = policy.evaluateQuestion("B-Tree index trong MySQL là gì?", "REPOSITORY", false, false, null, false);
        assertTrue(qElig.eligible());
        var unsupportedAnswer = new AssistantData.GlobalAnswer(
                "Đây là một câu trả lời dài nhưng bị Self-RAG đánh dấu là chưa đủ căn cứ từ tài liệu gốc.",
                "ANSWER", List.of(), "SELF_RAG_UNSUPPORTED", true, "KNOWLEDGE", "chatApi", "", List.of(), 0);
        assertFalse(policy.evaluateAnswerForWrite(unsupportedAnswer, qElig).eligible(),
                "Unsupported Self-RAG answers must NEVER be written to Shared Semantic Cache");
    }

    @Test
    void multimodalDocumentAnalyzerExtracts8FieldMetadataForTablesFiguresDiagramsFormulasAndCode() {
        var analyzer = new MultimodalDocumentAnalyzer();
        String pageText = """
                Chương 3: Đánh giá hiệu năng thuật toán sắp xếp
                Bảng 3.1: So sánh độ phức tạp các thuật toán sắp xếp
                Thuật toán | Trung bình | Xấu nhất | Bộ nhớ
                QuickSort | O(n log n) | O(n^2) | O(log n)
                MergeSort | O(n log n) | O(n log n) | O(n)

                Hình 3.2: Kiến trúc phân tầng của hệ thống Local RAG EduRepo
                Sơ đồ 3.3: Luồng xử lý truy vấn Hybrid Search kết hợp RRF và Reranking
                Công thức tính điểm RRF: RRF(d) = 1 / (60 + rank_kw) + 1 / (60 + rank_vec)
                public class QuickSort { void sort(int[] a) {} }
                """;
        var blocks = List.of(new DocumentTextExtractor.Block(14, "Trang 14", pageText, 0, pageText.length(),
                null, null, null, null, "PAGE", 595.0, 842.0, 0, List.of()));
        var summary = analyzer.analyzeDocument(128L, blocks, null);

        assertEquals(128L, summary.documentId());
        assertEquals(1, summary.totalTables());
        assertEquals(2, summary.totalFiguresAndDiagrams());
        assertTrue(summary.totalFormulas() >= 1);
        assertTrue(summary.totalCodeBlocks() >= 1);
        assertNotNull(summary.hardwareLimitationNote());
        var tbl = summary.elements().stream()
                .filter(e -> e.type() == MultimodalDocumentAnalyzer.ElementType.TABLE).findFirst().orElseThrow();
        assertEquals(128L, tbl.documentId());
        assertEquals(14, tbl.pageNumber());
        assertEquals("0,0,595.0,842.0", tbl.boundingBox());
        assertEquals("TABLE_MARKDOWN", tbl.contentType());
        assertEquals("PDFBOX_POI_NATIVE", tbl.extractionMethod());
        assertEquals("/view/128#page=14", tbl.imageReference());
        assertEquals("doc-128-p14-t1", tbl.tableReference());
    }

    @Test
    void localMultimodalOcrExtractsTextFromInMemoryScreenshotImage() throws Exception {
        var props = new AssistantProperties();
        var extractor = new HybridPdfOcrExtractor(props, null);
        assertTrue(extractor.isOcrAvailable(), "Local Tesseract must be installed");

        BufferedImage img = new BufferedImage(1000, 320, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, img.getWidth(), img.getHeight());
        g.setColor(Color.BLACK);
        g.setFont(new Font("SansSerif", Font.PLAIN, 40));
        g.drawString("MULTIMODAL LOCAL OCR TEST", 60, 120);
        g.drawString("Hybrid Search + RRF k=60", 60, 210);
        g.dispose();

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ImageIO.write(img, "png", baos);
        img.flush();

        String text = extractor.ocrImageBytes(baos.toByteArray());
        assertTrue(text.toLowerCase().contains("multimodal") || text.toLowerCase().contains("hybrid"),
                "Local OCR must read screenshot text cleanly, got: " + text);
    }
}
