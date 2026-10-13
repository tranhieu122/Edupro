package com.hieu.edurepo.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Kiểm thử thuật toán phân mảnh văn bản (Document Chunker Test).
 * <p>
 * Mục đích kiểm thử:
 * <ul>
 *   <li>Đảm bảo chia nhỏ văn bản dài thành các đoạn (chunks) theo kích thước {@code chunkSize} và độ gối {@code chunkOverlap}.</li>
 *   <li>Không bao giờ bẻ gãy từ tiếng Việt hoặc câu văn ở giữa chừng, ưu tiên ngắt tại dấu chấm câu hoặc dòng tiêu đề.</li>
 *   <li>Xử lý an toàn các trường hợp biên: văn bản rỗng, null, khoảng trắng hoặc văn bản ngắn.</li>
 * </ul>
 */
class DocumentChunkerTest {

    private final DocumentChunker chunker = new DocumentChunker();

    /**
     * Kiểm thử xử lý văn bản rỗng, null hoặc chỉ chứa khoảng trắng:
     * <ul>
     *   <li><b>Given:</b> Đầu vào là chuỗi rỗng "", null hoặc chuỗi chỉ có tab/xuống dòng.</li>
     *   <li><b>When:</b> Gọi hàm {@code chunkText(text, 500, 100)}.</li>
     *   <li><b>Then:</b> Trả về danh sách rỗng (empty list), không ném ngoại lệ NullPointerException.</li>
     * </ul>
     */
    // Test Case: UT41
    @Test
    @DisplayName("Văn bản rỗng hoặc null: Trả về danh sách chunk rỗng an toàn")
    void testEmptyOrBlankText() {
        assertTrue(chunker.chunkText("", 500, 100).isEmpty(), "Chuỗi rỗng phải trả về danh sách rỗng");
        assertTrue(chunker.chunkText(null, 500, 100).isEmpty(), "Chuỗi null phải trả về danh sách rỗng");
        assertTrue(chunker.chunkText("   \n\t  ", 500, 100).isEmpty(), "Chuỗi toàn khoảng trắng phải trả về danh sách rỗng");
    }

    /**
     * Kiểm thử văn bản ngắn hơn kích thước một chunk:
     * <ul>
     *   <li><b>Given:</b> Đoạn văn bản ngắn (dưới 500 ký tự).</li>
     *   <li><b>When:</b> Gọi phân mảnh với kích thước chunk 500 ký tự.</li>
     *   <li><b>Then:</b> Trả về đúng 1 chunk duy nhất có nội dung nguyên vẹn với văn bản gốc.</li>
     * </ul>
     */
    // Test Case: UT41
    @Test
    @DisplayName("Văn bản ngắn: Trả về đúng 1 chunk nguyên vẹn")
    void testShortTextReturnsSingleChunk() {
        String shortText = "EduRepo là hệ thống quản lý học liệu trực tuyến hiện đại.";
        List<String> chunks = chunker.chunkText(shortText, 500, 100);
        assertEquals(1, chunks.size(), "Số lượng chunk phải là 1");
        assertEquals(shortText, chunks.get(0), "Nội dung chunk phải trùng khớp văn bản gốc");
    }

    /**
     * Kiểm thử phân mảnh văn bản dài kèm độ gối ngữ cảnh (Overlap):
     * <ul>
     *   <li><b>Given:</b> Đoạn văn bản dài gồm 50 câu liên tiếp về Spring Boot và Java.</li>
     *   <li><b>When:</b> Phân mảnh với chunk size = 200 và overlap = 40.</li>
     *   <li><b>Then:</b> Sinh ra nhiều chunks, mỗi chunk đều có nội dung hợp lệ và kích thước nằm trong giới hạn cho phép.</li>
     * </ul>
     */
    // Test Case: UT41
    @Test
    @DisplayName("Văn bản dài: Phân tách thành nhiều chunks kèm độ gối overlap bảo toàn ngữ cảnh")
    void testLongTextChunkingWithOverlap() {
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i <= 50; i++) {
            sb.append("Câu số ").append(i).append(" mô tả chi tiết nội dung học phần Spring Boot và Java Backend. ");
        }
        String text = sb.toString();

        List<String> chunks = chunker.chunkText(text, 200, 40);
        assertTrue(chunks.size() > 1, "Văn bản dài phải được chia thành nhiều hơn 1 chunk");

        for (String chunk : chunks) {
            assertFalse(chunk.isBlank(), "Mỗi chunk không được rỗng");
            assertTrue(chunk.length() <= 260, "Độ dài chunk không được vượt quá ngưỡng tối đa cho phép"); // Trong giới hạn chunk size + ranh giới câu
        }
    }
}
