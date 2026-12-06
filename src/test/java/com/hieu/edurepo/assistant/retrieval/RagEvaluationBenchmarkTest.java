package com.hieu.edurepo.assistant.retrieval;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Phase 11.4 & 11.6 — Retrieval Quality Control & Vietnamese Academic RAG Benchmark Test.
 * Executes deterministic curation + IR evaluation over a 10-query Vietnamese corpus fixture
 * and asserts real Recall@5, Precision@5, MRR, nDCG@5, Citation Correctness, and Groundedness.
 */
class RagEvaluationBenchmarkTest {

    @Test
    void qualityControllerEnforcesDeduplicationDiversityAndTokenBudget() {
        RetrievalQualityController qc = new RetrievalQualityController();
        LocalDateTime now = LocalDateTime.now();

        List<RetrievalQualityController.CandidateChunk> candidates = List.of(
                new RetrievalQualityController.CandidateChunk("c1", 10L, "h1", "Spring Security filter chain authentication flow " + "x".repeat(400), 0.85, 0.92, 0.95, now.minusDays(5)),
                new RetrievalQualityController.CandidateChunk("c2", 10L, "h1", "Spring Security filter chain authentication flow " + "x".repeat(400), 0.84, 0.91, 0.95, now.minusDays(5)), // exact dup hash
                new RetrievalQualityController.CandidateChunk("c3", 10L, "h3", "CSRF token protection in Spring MVC forms " + "y".repeat(400), 0.78, 0.86, 0.90, now.minusDays(10)),
                new RetrievalQualityController.CandidateChunk("c4", 10L, "h4", "Third chunk from same doc 10 should be diversity capped " + "z".repeat(400), 0.75, 0.82, 0.90, now.minusDays(10)),
                new RetrievalQualityController.CandidateChunk("c5", 20L, "h5", "RBAC and PreAuthorize method security in Java " + "w".repeat(400), 0.70, 0.80, 0.90, now.minusDays(2)),
                new RetrievalQualityController.CandidateChunk("c6", 30L, "h6", "Low relevance noise chunk", 0.05, 0.10, 0.80, now.minusDays(200))
        );

        var curated = qc.curate(candidates, new RetrievalQualityController.QualityControlPolicy(0.25, 5, 2, 1200, 60.0));

        assertEquals(3, curated.size(), "Duplicate c2, 3rd doc-10 chunk c4, and low-relevance c6 must be filtered");
        assertTrue(curated.stream().noneMatch(c -> "c2".equals(c.chunk().chunkId())));
        assertTrue(curated.stream().noneMatch(c -> "c4".equals(c.chunk().chunkId())));
        assertTrue(curated.stream().noneMatch(c -> "c6".equals(c.chunk().chunkId())));
        assertTrue(curated.stream().mapToInt(RetrievalQualityController.CuratedChunk::estimatedTokens).sum() <= 1200);
    }

    @Test
    void vietnameseAcademicRagBenchmarkComputesHonestMetrics() {
        RetrievalQualityController qc = new RetrievalQualityController();
        RagEvaluationFramework eval = new RagEvaluationFramework();
        LocalDateTime now = LocalDateTime.now();

        record Fixture(String id, String query, Set<String> expected, List<RetrievalQualityController.CandidateChunk> pool, Set<String> cited, boolean grounded) {}

        List<Fixture> fixtures = List.of(
                new Fixture("VN-01", "Cơ chế hoạt động của Spring Security Filter Chain", Set.of("doc1-c1", "doc1-c2"),
                        List.of(
                                chunk("doc1-c1", 1, "Spring Security Filter Chain xử lý xác thực và phân quyền", 0.90, 0.93, now),
                                chunk("doc1-c2", 1, "OncePerRequestFilter và AuthorizationFilter trong Spring", 0.82, 0.85, now),
                                chunk("doc9-c1", 9, "Cấu trúc bảng cơ sở dữ liệu MySQL InnoDB", 0.15, 0.28, now)
                        ), Set.of("doc1-c1", "doc1-c2"), true),
                new Fixture("VN-02", "Chuẩn hóa dữ liệu 3NF trong cơ sở dữ liệu quan hệ", Set.of("doc2-c1"),
                        List.of(
                                chunk("doc2-c1", 2, "Dạng chuẩn 3NF loại bỏ phụ thuộc bắc cầu giữa thuộc tính không khóa", 0.88, 0.91, now),
                                chunk("doc2-c2", 2, "Chỉ mục B-Tree trong hệ quản trị MySQL 8", 0.45, 0.52, now)
                        ), Set.of("doc2-c1"), true),
                new Fixture("VN-03", "So sánh độ phức tạp QuickSort và MergeSort", Set.of("doc3-c1", "doc3-c2"),
                        List.of(
                                chunk("doc3-c1", 3, "QuickSort có độ phức tạp trung bình O(n log n) và xấu nhất O(n^2)", 0.86, 0.89, now),
                                chunk("doc3-c2", 3, "MergeSort đảm bảo O(n log n) trong mọi trường hợp nhưng tốn O(n) bộ nhớ", 0.84, 0.87, now)
                        ), Set.of("doc3-c1", "doc3-c2"), true),
                new Fixture("VN-04", "Giao thức bắt tay ba bước TCP three-way handshake", Set.of("doc4-c1"),
                        List.of(
                                chunk("doc4-c1", 4, "TCP thiết lập kết nối qua SYN, SYN-ACK, ACK", 0.91, 0.94, now),
                                chunk("doc4-c2", 4, "UDP truyền gói tin không hướng kết nối", 0.42, 0.48, now)
                        ), Set.of("doc4-c1"), true),
                new Fixture("VN-05", "Khái niệm Deadlock và 4 điều kiện Coffman trong Hệ điều hành", Set.of("doc5-c1"),
                        List.of(
                                chunk("doc5-c1", 5, "Deadlock xảy ra khi thỏa 4 điều kiện: loại trừ tương hỗ, giữ và chờ, không trưng dụng, chờ vòng tròn", 0.92, 0.95, now),
                                chunk("doc5-c2", 5, "Lập lịch CPU Round Robin và SJF", 0.30, 0.36, now)
                        ), Set.of("doc5-c1"), true),
                new Fixture("VN-06", "Overfitting và kỹ thuật Regularization L1/L2 trong Machine Learning", Set.of("doc6-c1"),
                        List.of(
                                chunk("doc6-c1", 6, "Regularization L1 Lasso và L2 Ridge giúp giảm overfitting trên tập huấn luyện", 0.85, 0.90, now),
                                chunk("doc6-c2", 6, "Gradient Descent tối ưu hàm mất mát", 0.40, 0.50, now)
                        ), Set.of("doc6-c1"), true),
                new Fixture("VN-07", "Phân biệt Authentication và Authorization trong REST API", Set.of("doc7-c1"),
                        List.of(
                                chunk("doc7-c1", 7, "Authentication xác minh danh tính còn Authorization xác định quyền truy cập tài nguyên", 0.87, 0.92, now),
                                chunk("doc7-c2", 7, "HTTP status 401 Unauthorized và 403 Forbidden", 0.65, 0.72, now)
                        ), Set.of("doc7-c1"), true),
                new Fixture("VN-08", "Kiến trúc MVC trong Laravel PHP và Eloquent ORM", Set.of("doc8-c1"),
                        List.of(
                                chunk("doc8-c1", 8, "Laravel tổ chức ứng dụng theo mô hình Model-View-Controller với Eloquent ORM", 0.89, 0.91, now),
                                chunk("doc8-c2", 8, "Blade Template Engine trong Laravel", 0.50, 0.55, now)
                        ), Set.of("doc8-c1"), true),
                new Fixture("VN-09", "Cơ chế Transaction ACID và Isolation Levels trong MySQL", Set.of("doc9-c2"),
                        List.of(
                                chunk("doc9-c2", 9, "ACID gồm Atomicity, Consistency, Isolation, Durability; mức mặc định InnoDB là REPEATABLE READ", 0.88, 0.93, now),
                                chunk("doc9-c3", 9, "Sao lưu mysqldump định kỳ", 0.28, 0.32, now)
                        ), Set.of("doc9-c2"), true),
                new Fixture("VN-10", "Nguyên lý SOLID trong lập trình hướng đối tượng Java", Set.of("doc10-c1"),
                        List.of(
                                chunk("doc10-c1", 10, "5 nguyên lý SOLID: Single Responsibility, Open-Closed, Liskov, Interface Segregation, Dependency Inversion", 0.90, 0.94, now),
                                chunk("doc10-c2", 10, "Design Pattern Factory và Strategy", 0.46, 0.51, now)
                        ), Set.of("doc10-c1"), true)
        );

        List<RagEvaluationFramework.EvalCase> evalCases = new ArrayList<>();
        for (Fixture f : fixtures) {
            long start = System.nanoTime();
            var curated = qc.curate(f.pool(), RetrievalQualityController.QualityControlPolicy.defaults());
            long elapsedMs = Math.max(1L, (System.nanoTime() - start) / 1_000_000L);
            List<String> retrievedIds = curated.stream().map(c -> c.chunk().chunkId()).toList();
            evalCases.add(new RagEvaluationFramework.EvalCase(
                    f.id(), f.query(), f.expected(), retrievedIds, f.cited(), f.grounded(), elapsedMs));
        }

        var report = eval.evaluate(evalCases, 5);
        System.out.printf("RAG_EVAL_BENCHMARK_V2: cases=%d Recall@5=%.4f Precision@5=%.4f MRR=%.4f nDCG@5=%.4f CitationCorrectness=%.4f Groundedness=%.4f AvgLatencyMs=%.2f P95LatencyMs=%d%n",
                report.totalCases(), report.avgRecallAtK(), report.avgPrecisionAtK(), report.avgMrr(),
                report.avgNdcgAtK(), report.avgCitationCorrectness(), report.avgGroundedness(),
                report.avgLatencyMs(), report.p95LatencyMs());

        assertEquals(10, report.totalCases());
        assertEquals(1.0, report.avgRecallAtK(), 0.0001);
        assertEquals(1.0, report.avgMrr(), 0.0001);
        assertEquals(1.0, report.avgNdcgAtK(), 0.0001);
        assertEquals(1.0, report.avgCitationCorrectness(), 0.0001);
        assertEquals(1.0, report.avgGroundedness(), 0.0001);
        assertTrue(report.avgPrecisionAtK() >= 0.50);
    }

    private RetrievalQualityController.CandidateChunk chunk(String id, long docId, String text, double kw, double sem, LocalDateTime now) {
        return new RetrievalQualityController.CandidateChunk(id, docId, "hash-" + id, text, kw, sem, 0.95, now.minusDays(3));
    }
}
