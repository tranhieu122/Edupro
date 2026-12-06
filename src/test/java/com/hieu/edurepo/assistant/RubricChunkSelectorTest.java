package com.hieu.edurepo.assistant;

import com.hieu.edurepo.assistant.rubric.RubricChunkSelector;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.dto.AssistantData.Chunk;
import com.hieu.edurepo.assistant.dto.AssistantData.Index;
import com.hieu.edurepo.assistant.dto.RubricReviewDtos.SampledChunk;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RubricChunkSelectorTest {

    private final RubricChunkSelector selector = new RubricChunkSelector();

    @Test
    void defaultRubricSampleCoversFifteenDistinctUsableChunks() {
        AssistantProperties props = new AssistantProperties();
        Index index = new Index("idx-15", 101L, 11L, "fp-15", "doc.pdf", "doc.pdf", 1,
                "READY", 1, null, null, 18, false, "READY", "text-embedding-3-small", null, "algo");
        List<Chunk> chunks = new ArrayList<>();
        for (int i = 0; i < 18; i++) {
            chunks.add(chunk("sample-" + i, "idx-15", i, i + 1, "Chương " + i,
                    "Nội dung học thuật phần " + i + " giải thích chi tiết các khái niệm, ví dụ thực hành và "
                            + "phương pháp kiểm chứng riêng cho chương này trong tài liệu học tập."));
        }

        var result = selector.select(index, chunks, props);

        assertEquals(15, props.getRubricMaxChunks());
        assertEquals(15, result.chunks().size());
        assertTrue(result.coverage().sampledChars() <= props.getRubricMaxTotalContextChars());
    }

    @Test
    void selectsChunksSpreadAcrossDocumentAndFiltersNoiseAndDuplicates() {
        AssistantProperties props = new AssistantProperties();
        props.setRubricMaxChunks(7);
        props.setRubricMaxCharsPerChunk(900);
        props.setRubricMaxTotalContextChars(8000);
        props.setRubricMinChunkChars(80);

        Index index = new Index("idx-1", 101L, 11L, "fp-1", "doc.pdf", "doc.pdf", 1,
                "READY", 1, null, null, 20, false, "READY", "text-embedding-3-small", null, "algo");

        String repeatedHeader = "TRƯỜNG ĐẠI HỌC CÔNG NGHỆ - GIÁO TRÌNH LƯU HÀNH NỘI BỘ";
        List<Chunk> chunks = new ArrayList<>();

        // Chunk 0: Mục lục -> phải bị lọc bỏ
        chunks.add(chunk("c-toc", "idx-1", 0, 1, "Mục lục",
                "Mục lục\nChương 1 Giới thiệu ........ 3\nChương 2 Kiến trúc ........ 12\nChương 3 Thực hành ........ 25\nChương 4 Kết luận ........ 40"));
        // Chunk 1: Quá ngắn -> phải bị lọc bỏ
        chunks.add(chunk("c-short", "idx-1", 1, 2, "Bìa", "Trang 2\n" + repeatedHeader + "\nNgắn"));
        // Chunk 2: Mở đầu / mục tiêu
        chunks.add(chunk("c-intro", "idx-1", 2, 3, "Chương 1: Giới thiệu",
                repeatedHeader + "\nMục tiêu học tập của giáo trình này là giúp sinh viên nắm vững kiến trúc Spring Boot, cách tổ chức tầng dịch vụ, bảo mật xác thực và kiểm thử tự động trong dự án thực tế."));
        // Chunk 3..17: Nội dung trải dài toàn tài liệu, xen kẽ trùng lặp, ví dụ/bài tập và hướng dẫn học tập
        for (int i = 3; i <= 17; i++) {
            String text;
            if (i == 6) {
                text = repeatedHeader + "\nVí dụ thực hành và bài tập chương 2: Xây dựng REST API phân trang với Spring Data JPA, viết test kiểm thử với MockMvc và đối chiếu truy vấn SQL tham số hóa.";
            } else if (i == 11) {
                text = repeatedHeader + "\nHướng dẫn học tập và các bước thực hiện kiểm thử hiệu năng: sinh viên cần đọc kỹ mục tiêu chương, đối chiếu bảng tổng hợp chỉ số và tự kiểm tra theo checklist cuối bài.";
            } else if (i == 5) {
                // Trùng lặp với chunk 4 -> phải bị lọc bỏ
                text = repeatedHeader + "\nNội dung chuyên môn phần 4 trình bày chi tiết cơ chế quản lý giao dịch, cách tách biệt DTO với entity và giảm truy vấn N+1 trong hệ thống quản trị kho học liệu số.";
            } else {
                text = repeatedHeader + "\nNội dung chuyên môn phần " + i
                        + " trình bày chi tiết cơ chế quản lý giao dịch, cách tách biệt DTO với entity và giảm truy vấn N+1 trong hệ thống quản trị kho học liệu số.";
            }
            chunks.add(chunk("c-" + i, "idx-1", i, i + 1, "Chương " + ((i / 4) + 1), text));
        }
        // Chunk 18: Kết luận / tài liệu tham khảo
        chunks.add(chunk("c-end", "idx-1", 18, 19, "Kết luận và Tài liệu tham khảo",
                repeatedHeader + "\nKết luận tổng kết các nguyên lý cốt lõi của hệ thống phân tán và danh mục tài liệu tham khảo chuẩn học thuật về Spring Framework, MySQL indexing và thiết kế API an toàn."));
        // Chunk 19: Thuộc index khác -> phải bị bỏ qua tuyệt đối
        chunks.add(chunk("c-foreign", "idx-other", 19, 20, "Tài liệu khác",
                "Đây là chunk thuộc một chỉ mục tài liệu khác hoàn toàn và không bao giờ được phép đưa vào mẫu phân tích rubric."));

        RubricChunkSelector.SelectionResult result = selector.select(index, chunks, props);
        List<SampledChunk> sampled = result.chunks();

        assertFalse(sampled.isEmpty());
        assertTrue(sampled.size() <= 7, "Không vượt quá rubricMaxChunks");
        assertTrue(result.coverage().sampledChars() <= 8000, "Không vượt quá tổng ngữ cảnh");

        List<String> ids = sampled.stream().map(SampledChunk::chunkId).toList();
        assertFalse(ids.contains("c-toc"), "Phải loại bỏ mục lục");
        assertFalse(ids.contains("c-short"), "Phải loại bỏ chunk quá ngắn");
        assertFalse(ids.contains("c-foreign"), "Không được lấy chunk từ index khác");
        assertTrue(ids.contains("c-intro"), "Ưu tiên đoạn mở đầu/mục tiêu");
        assertTrue(ids.contains("c-6"), "Ưu tiên đoạn ví dụ/bài tập");
        assertTrue(ids.contains("c-11"), "Ưu tiên đoạn hướng dẫn học tập");
        assertTrue(ids.contains("c-end"), "Ưu tiên đoạn kết luận/tham khảo ở cuối tài liệu");

        // Xác nhận trải đều toàn tài liệu (ordinal thấp ở đầu, có đoạn giữa, và ordinal cao ở cuối)
        int minOrdinal = sampled.stream().mapToInt(SampledChunk::ordinal).min().orElse(-1);
        int maxOrdinal = sampled.stream().mapToInt(SampledChunk::ordinal).max().orElse(-1);
        assertTrue(minOrdinal <= 3, "Phải có chunk vùng đầu tài liệu");
        assertTrue(maxOrdinal >= 15, "Phải có chunk vùng cuối tài liệu, không chỉ lấy 5 chunk đầu");
        assertTrue(sampled.stream().anyMatch(c -> c.ordinal() >= 7 && c.ordinal() <= 14), "Phải có chunk vùng giữa tài liệu");

        // Xác nhận metadata đầy đủ & header lặp đã bị gỡ
        for (SampledChunk sc : sampled) {
            assertEquals("idx-1", sc.indexId());
            assertEquals(101L, sc.documentId());
            assertEquals(11L, sc.versionId());
            assertTrue(sc.contentSent().length() <= 900);
            assertFalse(sc.contentSent().contains(repeatedHeader), "Header lặp nhiều lần phải được loại bỏ");
        }
    }

    private static Chunk chunk(String id, String indexId, int ordinal, Integer page, String section, String content) {
        return new Chunk(id, indexId, ordinal, page, section, content);
    }
}
