package com.hieu.edurepo.assistant.metadata;

import com.hieu.edurepo.assistant.dto.AssistantData.Chunk;
import com.hieu.edurepo.assistant.metadata.AiMetadataDtos.ChunkSelectionResult;
import com.hieu.edurepo.assistant.metadata.AiMetadataDtos.SampledChunk;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class RepresentativeChunkSelectorTest {

    private RepresentativeChunkSelector createSelector(int maxChunks, int tokenBudget) {
        AiMetadataProperties props = new AiMetadataProperties();
        props.setMaxChunks(maxChunks);
        props.setMaxTokenBudget(tokenBudget);
        props.setMaxChunkChars(1200);
        return new RepresentativeChunkSelector(props);
    }

    private Chunk makeChunk(int ordinal, int page, String section, String content) {
        return new Chunk("c-" + ordinal, "idx-1", ordinal, page, section, content);
    }

    @Test
    @DisplayName("PDF có 5 chunk: sử dụng toàn bộ 5 chunk hợp lệ")
    void pdfWith5ChunksUsesAllValidChunks() {
        RepresentativeChunkSelector selector = createSelector(20, 12000);
        List<Chunk> chunks = List.of(
                makeChunk(0, 1, "Trang 1", "Giáo trình Lập trình Web với PHP và MySQL. Tác giả: Nguyễn Văn An. Nhà xuất bản Giáo dục Việt Nam 2025."),
                makeChunk(1, 2, "Trang 2", "Mục lục và giới thiệu mục tiêu học phần lập trình ứng dụng web phía máy chủ bằng PHP 8 và cơ sở dữ liệu quan hệ."),
                makeChunk(2, 3, "Trang 3", "Chương 1 trình bày cú pháp cơ bản, biến, mảng, hàm, xử lý chuỗi và biểu thức chính quy trong PHP hiện đại."),
                makeChunk(3, 4, "Trang 4", "Ví dụ thực hành xây dựng ứng dụng quản lý sinh viên sử dụng PDO Prepared Statements để chống SQL Injection."),
                makeChunk(4, 5, "Trang 5", "Kết luận và tổng kết các nguyên tắc bảo mật, kiểm thử đơn vị và triển khai ứng dụng PHP lên môi trường sản xuất.")
        );

        ChunkSelectionResult res = selector.select(chunks, 5, false);
        assertEquals(5, res.extractedChunkCount());
        assertEquals(5, res.selectedChunkCount());
        assertEquals(5, res.chunks().size());
    }

    @Test
    @DisplayName("PDF có đúng 20 chunk: sử dụng toàn bộ 20 chunk hợp lệ")
    void pdfWithExactly20ChunksUsesAll20() {
        RepresentativeChunkSelector selector = createSelector(20, 20000);
        String[] topics = {
                "cú pháp biến và hằng số", "kiểu dữ liệu nguyên thủy", "cấu trúc rẽ nhánh điều kiện",
                "vòng lặp và bộ lặp iterator", "hàm ẩn danh closure", "mảng kết hợp và xử lý tập hợp",
                "biểu thức chính quy regex", "lập trình hướng đối tượng lớp", "kế thừa và đa hình interface",
                "trait và không gian tên namespace", "ngoại lệ và xử lý lỗi", "phiên làm việc session cookie",
                "biểu mẫu HTML và xác thực dữ liệu", "kết nối cơ sở dữ liệu PDO", "truy vấn tham số chống SQLi",
                "mã hóa mật khẩu Argon2 bcrypt", "giao diện lập trình RESTful JSON", "kiểm thử đơn vị PHPUnit",
                "quản lý gói phụ thuộc Composer", "triển khai hiệu năng OPcache Nginx"
        };
        List<Chunk> chunks = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            chunks.add(makeChunk(i, i + 1, "Trang " + (i + 1),
                    "Bài " + (i + 1) + " - Chuyên đề " + topics[i] + ": Trình bày lý thuyết, phân tích tình huống thực tế và bài tập vận dụng cho học phần " + topics[i] + "."));
        }

        ChunkSelectionResult res = selector.select(chunks, 20, false);
        assertEquals(20, res.extractedChunkCount());
        assertEquals(20, res.selectedChunkCount());
    }

    @Test
    @DisplayName("PDF có 250 chunk nhiều chương: chọn tối đa 20 chunk phân bố xuyên suốt, không tập trung 1 chương")
    void pdfWith250ChunksSamplesAcrossAllChaptersAndStripsBoilerplate() {
        RepresentativeChunkSelector selector = createSelector(20, 20000);
        List<Chunk> chunks = new ArrayList<>();
        String repeatedHeader = "TRUONG DAI HOC CONG NGHE - TAI LIEU NOI BO";
        String repeatedFooter = "Ban quyen thuoc bo mon Ky thuat Phan mem";
        String[] chapterDomains = {
                "Tổng quan hệ phân tán và mô hình truyền thông điệp RPC gRPC",
                "Đồng bộ đồng hồ vật lý Lamport vector clock sự kiện nhân quả",
                "Thuật toán đồng thuận Paxos Raft bầu cử nút lãnh đạo chịu lỗi",
                "Nhân bản dữ liệu nhất quán tuyến tính eventual consistency quorum",
                "Phân mảnh sharding băm nhất quán consistent hashing cân bằng tải",
                "Giao dịch phân tán two-phase commit saga choreography orchestration",
                "Hệ thống tệp phân tán HDFS lưu trữ đối tượng erasure coding",
                "Xử lý dòng sự kiện Kafka partition consumer group backpressure",
                "Giám sát phân tán OpenTelemetry tracing metrics logging cảnh báo",
                "Bảo mật zero-trust mTLS xác thực dịch vụ kiểm soát truy cập RBAC"
        };
        String[] subAspects = {
                "định nghĩa toán học", "sơ đồ trạng thái", "độ phức tạp tính toán", "kịch bản lỗi mạng",
                "đo lường độ trễ", "cấu hình cụm thực tế", "so sánh đánh đổi", "mô phỏng tải cao",
                "tối ưu bộ nhớ đệm", "khôi phục sau sự cố", "kiểm chứng bất biến", "chiến lược mở rộng ngang",
                "phân tích nút cổ chai", "bảo toàn thứ tự", "cơ chế phát hiện lỗi", "chính sách thử lại",
                "cắt mạch circuit breaker", "cô lập tài nguyên bulkhead", "kiểm toán nhật ký", "bài toán thực tế",
                "công cụ đo chuẩn", "thiết kế giao thức", "nén dữ liệu đường truyền", "quản lý phiên bản lược đồ",
                "tổng hợp câu hỏi ôn tập"
        };

        for (int i = 0; i < 250; i++) {
            int chapter = (i / 25) + 1;
            String domain = chapterDomains[(chapter - 1) % chapterDomains.length];
            String aspect = subAspects[i % subAspects.length];
            String body;
            if (i == 0) {
                body = "GIÁO TRÌNH KIẾN TRÚC PHẦN MỀM PHÂN TÁN. Tác giả: PGS.TS Trần Minh Khoa. Xuất bản lần thứ 2 tại Hà Nội.";
            } else if (i == 3) {
                body = "Mục lục và Lời nói đầu: Tài liệu trình bày mục tiêu học tập về microservices, event-driven, đồng thuận và khả năng chịu lỗi.";
            } else if (i == 248) {
                body = "Kết luận và Tổng kết: Hệ thống phân tán đòi hỏi cân bằng giữa tính nhất quán, độ sẵn sàng, khả năng phân vùng mạng và chi phí vận hành.";
            } else if (i % 30 == 12) {
                body = "Ví dụ thực nghiệm và phương pháp triển khai Chương " + chapter + " (" + domain + "): áp dụng " + aspect + " trên cụm sản xuất quy mô lớn với kịch bản kiểm thử #" + i + ".";
            } else {
                body = "Chương " + chapter + " Mục " + ((i % 25) + 1) + " - " + domain + ": Phân tích chuyên sâu về " + aspect + " cùng thông số kỹ thuật đặc thù mã #" + (i * 19 + 7) + ".";
            }
            String full = repeatedHeader + "\n" + body + "\n" + repeatedFooter + "\n" + (i + 1);
            chunks.add(makeChunk(i, i + 1, "Trang " + (i + 1), full));
        }
        // Chèn thêm chunk rỗng, chunk số trang, chunk trùng lặp
        chunks.add(makeChunk(250, 251, "Trang 251", "   "));
        chunks.add(makeChunk(251, 252, "Trang 252", "Page 252"));

        ChunkSelectionResult res = selector.select(chunks, 252, false);
        assertEquals(20, res.selectedChunkCount());

        // Kiểm tra phân bố xuyên suốt: phải có chunk ở phần đầu (<20), giữa (50..180) và cuối (>200)
        boolean hasHead = res.chunks().stream().anyMatch(c -> c.chunkIndex() < 20);
        boolean hasMiddle = res.chunks().stream().anyMatch(c -> c.chunkIndex() >= 50 && c.chunkIndex() <= 180);
        boolean hasTail = res.chunks().stream().anyMatch(c -> c.chunkIndex() >= 200);
        assertTrue(hasHead && hasMiddle && hasTail, "Chunks must span head, middle, and tail of a 250-chunk PDF");

        // Không tập trung vào 1 chương: phải đại diện ít nhất 6 chương khác nhau
        Set<Integer> chaptersCovered = res.chunks().stream()
                .map(c -> (c.chunkIndex() / 25) + 1)
                .collect(Collectors.toSet());
        assertTrue(chaptersCovered.size() >= 6, "Expected >= 6 distinct chapters, got " + chaptersCovered.size());

        // Header/footer lặp lại đã bị loại bỏ
        for (SampledChunk c : res.chunks()) {
            assertFalse(c.content().contains(repeatedHeader), "Repeated header should be stripped");
            assertFalse(c.content().contains(repeatedFooter), "Repeated footer should be stripped");
        }
    }

    @Test
    @DisplayName("Kiểm soát ngân sách token trước khi gửi API")
    void enforcesTokenBudgetLimit() {
        RepresentativeChunkSelector selector = createSelector(20, 400);
        List<Chunk> chunks = new ArrayList<>();
        for (int i = 0; i < 15; i++) {
            chunks.add(makeChunk(i, i + 1, "Trang " + (i + 1),
                    ("Nội dung học thuật chuyên sâu chương " + i + " về thuật toán tối ưu hóa tuyến tính và cấu trúc dữ liệu đồ thị. ").repeat(8)));
        }

        ChunkSelectionResult res = selector.select(chunks, 15, false);
        assertTrue(res.selectedChunkCount() < 15, "Token budget should cap selected chunks");
        assertTrue(res.estimatedInputTokens() <= 460, "Estimated tokens should stay within configured budget");
    }

    @Test
    @DisplayName("Cấu hình mặc định tối đa 10 chunk: kiểm thử 3, 10, 20 và 120 chunk kèm lọc rỗng/trùng lặp")
    void default10ChunkCapHandles3And10And20And120Chunks() {
        AiMetadataProperties defaultProps = new AiMetadataProperties();
        assertEquals(10, defaultProps.getMaxChunks(), "Default submission maxChunks must be 10");
        RepresentativeChunkSelector defaultSelector = new RepresentativeChunkSelector(defaultProps);

        // 1. 3 chunks -> keep all 3
        List<Chunk> three = List.of(
                makeChunk(0, 1, "Trang 1", "Giáo trình Nhập môn Trí tuệ Nhân tạo. Tác giả: TS. Lê Minh Tuấn. Xuất bản năm 2026."),
                makeChunk(1, 2, "Trang 2", "Chương 1 trình bày các thuật toán tìm kiếm heuristic A*, minimax và cắt tỉa alpha-beta trong trò chơi."),
                makeChunk(2, 3, "Trang 3", "Kết luận và tổng kết ứng dụng học máy có giám sát và mạng nơ-ron tích chập trong thị giác máy tính.")
        );
        ChunkSelectionResult res3 = defaultSelector.select(three, 3, false);
        assertEquals(3, res3.selectedChunkCount());

        // 2. 10 distinct chunks -> keep all 10
        String[] distinctTopics = {
                "cấu trúc dữ liệu cây nhị phân cân bằng AVL và Red-Black Tree",
                "giải thuật tìm đường ngắn nhất Dijkstra và Bellman-Ford trên đồ thị có trọng số",
                "quy hoạch động bài toán cái túi knapsack và dãy con chung dài nhất",
                "mạng máy tính giao thức TCP bắt tay ba bước và kiểm soát tắc nghẽn",
                "hệ điều hành lập lịch tiến trình CPU, semaphore và tránh bế tắc deadlock",
                "cơ sở dữ liệu quan hệ chuẩn hóa 3NF, BCNF và chỉ mục B-Tree",
                "bảo mật ứng dụng web chống SQL Injection, XSS và CSRF token",
                "kiến trúc microservices, message broker Kafka và mẫu Saga phân tán",
                "học máy có giám sát hồi quy logistic, cây quyết định và rừng ngẫu nhiên",
                "kiểm thử phần mềm tự động JUnit, Mockito và tích hợp liên tục CI/CD"
        };
        List<Chunk> ten = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            ten.add(makeChunk(i, i + 1, "Chương " + (i + 1),
                    "Bài " + (i + 1) + ": Phân tích chi tiết " + distinctTopics[i] + " cùng ví dụ minh họa và bài tập thực hành."));
        }
        ChunkSelectionResult res10 = defaultSelector.select(ten, 10, false);
        assertEquals(10, res10.selectedChunkCount());

        // 3. 20 distinct chunks -> capped at 10 and spans start, middle, end (not blindly first 10)
        String[] subAngles = {"lý thuyết nền tảng", "bài tập mở rộng", "tối ưu hiệu năng", "ứng dụng thực tế"};
        List<Chunk> twenty = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            String prefix = i == 0 ? "GIÁO TRÌNH KỸ THUẬT PHẦN MỀM. Tác giả: Nguyễn Văn B. "
                    : i == 1 ? "Mục lục và giới thiệu tổng quan học phần. "
                    : i == 19 ? "Kết luận và tổng kết toàn bộ khóa học. "
                    : "Chương " + i + " phần " + subAngles[i % subAngles.length] + ": ";
            twenty.add(makeChunk(i, i + 1, "Trang " + (i + 1),
                    prefix + distinctTopics[i % distinctTopics.length] + " — phân tích tình huống chuyên biệt #" + (i * 47 + 3) + "."));
        }
        ChunkSelectionResult res20 = defaultSelector.select(twenty, 20, false);
        assertEquals(10, res20.selectedChunkCount());
        assertTrue(res20.chunks().stream().anyMatch(c -> c.chunkIndex() >= 15),
                "20-chunk selection must include tail/conclusion chunks, not just first 10");

        // 4. 120 chunks + empty + duplicate -> capped at 10, zero empty/duplicate
        String[] extraDomains = {
                "điện toán đám mây Kubernetes container orchestration",
                "xử lý ngôn ngữ tự nhiên tokenization attention transformer",
                "thị giác máy tính tích chập ResNet phát hiện đối tượng YOLO",
                "kỹ thuật biên dịch phân tích từ vựng ngữ pháp AST",
                "toán rời rạc lý thuyết đồ thị tổ hợp và xác suất",
                "lập trình song song luồng thread pool lock-free",
                "thiết kế giao diện trải nghiệm người dùng accessibility WCAG",
                "phân tích dữ liệu lớn Apache Spark MapReduce Parquet",
                "mật mã học khóa công khai RSA chữ ký số TLS 1.3",
                "kiến trúc sạch Clean Architecture DDD CQRS Event Sourcing",
                "trí tuệ nhân tạo tạo sinh RAG vector embedding cosine",
                "quản lý chất lượng phần mềm Scrum Kanban đo lường DORA"
        };
        List<Chunk> large = new ArrayList<>();
        for (int i = 0; i < 120; i++) {
            String prefix = i == 0 ? "GIÁO TRÌNH KHOA HỌC MÁY TÍNH HIỆN ĐẠI. Tác giả: PGS.TS Phạm Anh. "
                    : i == 2 ? "Mục lục và mục tiêu học tập toàn khóa. "
                    : i == 119 ? "Kết luận và hướng phát triển nghiên cứu tương lai. "
                    : "Chương " + ((i / 10) + 1) + " mục " + (i % 10 + 1) + ": ";
            large.add(makeChunk(i, i + 1, "Trang " + (i + 1),
                    prefix + distinctTopics[i % distinctTopics.length] + " kết hợp " + extraDomains[(i / 10) % extraDomains.length]
                            + " theo góc nhìn " + subAngles[i % subAngles.length] + " (mã #" + (i * 59 + 11) + ")."));
        }
        large.add(makeChunk(120, 121, "Trang 121", "   "));
        large.add(makeChunk(121, 122, "Trang 122", "Page 122"));
        large.add(makeChunk(122, 123, "Trang 123", large.get(5).content())); // exact duplicate

        ChunkSelectionResult res120 = defaultSelector.select(large, 123, false);
        assertEquals(10, res120.selectedChunkCount());
        assertTrue(res120.chunks().stream().anyMatch(c -> c.chunkIndex() < 10));
        assertTrue(res120.chunks().stream().anyMatch(c -> c.chunkIndex() >= 40 && c.chunkIndex() <= 90));
        assertTrue(res120.chunks().stream().anyMatch(c -> c.chunkIndex() >= 100));
        assertTrue(res120.chunks().stream().noneMatch(c -> c.content().isBlank() || c.content().equals("Page 122")));
    }
}
