package com.hieu.edurepo.service;

import com.hieu.edurepo.config.RagProperties;
import com.hieu.edurepo.dto.DocumentSection;
import com.hieu.edurepo.dto.ExtractedPage;
import com.hieu.edurepo.dto.RagSearchResult;
import com.hieu.edurepo.dto.RagSource;
import com.hieu.edurepo.dto.StructuredChunk;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.DocumentChunk;
import com.hieu.edurepo.enums.PageSourceType;
import com.hieu.edurepo.service.impl.SectionDetectionServiceImpl;
import com.hieu.edurepo.service.impl.TextCleaningServiceImpl;
import com.hieu.edurepo.service.impl.TextExtractionServiceImpl;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Bộ kiểm thử toàn diện 10 kịch bản cho đường ống nạp và xử lý học liệu nâng cao (Document Ingestion Pipeline Test).
 * <p>
 * Mục đích kiểm thử:
 * <ul>
 *   <li>Trích xuất văn bản từ tệp PDF nhiều tầng (Text Layer vs. OCR Tesseract cho tài liệu scan).</li>
 *   <li>Nhận diện phân cấp chương mục (Section/Subsection Detection) và gán số trang chính xác cho từng đoạn chunk.</li>
 *   <li>Làm sạch văn bản thông minh (Text Cleaning): Khử bỏ Header/Footer lặp lại, nối từ bị ngắt dòng có gạch nối (Hyphenation).</li>
 *   <li>Bảo toàn nguyên vẹn 100% tiếng Việt chuẩn Unicode NFC, cấu trúc bảng biểu (Tables) và thụt lề khối mã nguồn (Code Blocks).</li>
 *   <li>Đảm bảo tính tương thích tuyệt đối với bộ tạo ngữ cảnh ContextBuilder và liên kết trích dẫn (Hover Citations).</li>
 * </ul>
 */
class DocumentIngestionPipelineTest {

    private RagProperties ragProperties;
    private TextCleaningService cleaningService;
    private SectionDetectionService sectionService;
    private DocumentChunker chunker;
    private OcrService mockOcrService;
    private TextExtractionService extractionService;

    @BeforeEach
    void setUp() {
        ragProperties = new RagProperties();
        ragProperties.setMinPageTextLength(40);
        ragProperties.setOcrEnabled(true);
        ragProperties.setChunkSize(300);
        ragProperties.setChunkOverlap(50);
        ragProperties.setCleanHyphenation(true);
        ragProperties.setPreserveCodeBlocks(true);

        cleaningService = new TextCleaningServiceImpl(ragProperties);
        sectionService = new SectionDetectionServiceImpl();
        chunker = new DocumentChunker();
        mockOcrService = mock(OcrService.class);
        extractionService = new TextExtractionServiceImpl(ragProperties, mockOcrService, cleaningService);
    }

    // Helper tạo PDF dạng byte[] cho testing
    private byte[] createSamplePdf(String... pageTexts) throws IOException {
        try (PDDocument doc = new PDDocument()) {
            for (String text : pageTexts) {
                PDPage page = new PDPage();
                doc.addPage(page);
                if (text != null && !text.isBlank()) {
                    try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                        cs.beginText();
                        cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD), 12);
                        cs.newLineAtOffset(50, 700);
                        // PDFBox Standard 14 font hỗ trợ ASCII
                        cs.showText(text);
                        cs.endText();
                    }
                }
            }
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            doc.save(baos);
            return baos.toByteArray();
        }
    }

    /**
     * Kiểm thử trích xuất văn bản từ tầng Text Layer của PDF thông thường:
     * <ul>
     *   <li><b>Given:</b> Tệp PDF chứa 1 trang văn bản về kiến trúc Spring Security trên tầng text.</li>
     *   <li><b>When:</b> Gọi {@code extractionService.extractPages(stream, "sample.pdf")}.</li>
     *   <li><b>Then:</b> Trả về trang có kiểu {@code TEXT_LAYER}, bảo toàn số trang 1 và không cần gọi đến dịch vụ OCR.</li>
     * </ul>
     */
    // Test Case: UT151
    @Test
    @DisplayName("Test 1: PDF text thông thường - Trích xuất text layer và bảo toàn số trang")
    void test1_NormalTextPdfExtraction() throws IOException {
        String page1Text = "Spring Security architecture and authentication mechanism on EduRepo platform.";
        byte[] pdfBytes = createSamplePdf(page1Text);

        List<ExtractedPage> pages = extractionService.extractPages(new ByteArrayInputStream(pdfBytes), "sample.pdf");

        assertEquals(1, pages.size());
        ExtractedPage p1 = pages.get(0);
        assertEquals(1, p1.getPageNumber());
        assertEquals(PageSourceType.TEXT_LAYER, p1.getSourceType());
        assertFalse(p1.isScanned());
        assertTrue(p1.getText().contains("Spring Security"));
        verifyNoInteractions(mockOcrService);
    }

    /**
     * Kiểm thử tự động kích hoạt nhận dạng quang học OCR khi phát hiện trang scan hoặc văn bản quá ngắn:
     * <ul>
     *   <li><b>Given:</b> Tệp PDF scan chứa chuỗi văn bản rất ngắn ("Short" &lt; 40 ký tự).</li>
     *   <li><b>When:</b> Trích xuất văn bản với dịch vụ trích xuất.</li>
     *   <li><b>Then:</b> Hệ thống nhận diện đây là trang scan, tự động kích hoạt {@code mockOcrService.extractText()} và trả về kết quả kiểu {@code OCR}.</li>
     * </ul>
     */
    // Test Case: UT156
    @Test
    @DisplayName("Test 2: PDF scan / text quá ít - Tự động phát hiện và kích hoạt nhánh OCR")
    void test2_ScannedPdfDetectionAndOcrTriggered() throws IOException {
        byte[] pdfBytes = createSamplePdf("Short"); // chỉ 5 ký tự < 40

        when(mockOcrService.isAvailable()).thenReturn(true);
        when(mockOcrService.extractText(any(BufferedImage.class)))
                .thenReturn("Noi dung duoc nhan dang thanh cong qua cong nghe quang hoc OCR Tesseract.");

        List<ExtractedPage> pages = extractionService.extractPages(new ByteArrayInputStream(pdfBytes), "scanned.pdf");

        assertEquals(1, pages.size());
        ExtractedPage p1 = pages.get(0);
        assertEquals(1, p1.getPageNumber());
        assertEquals(PageSourceType.OCR, p1.getSourceType());
        assertTrue(p1.isScanned());
        assertTrue(p1.getText().contains("OCR Tesseract"));
        verify(mockOcrService).extractText(any(BufferedImage.class));
    }

    /**
     * Kiểm thử phân tích cấu trúc tài liệu nhiều Section và bảo toàn tiêu đề chương mục:
     * <ul>
     *   <li><b>Given:</b> Văn bản chứa các đề mục phân cấp ("1. Tong quan", "1.1 Muc tieu", "2. Kien truc").</li>
     *   <li><b>When:</b> Phát hiện chương mục qua {@code sectionService.detectSections} và phân mảnh thành các {@link StructuredChunk}.</li>
     *   <li><b>Then:</b> Nhận diện chính xác 3 phân đoạn và các chunk sinh ra lưu giữ đúng tiêu đề chương tương ứng.</li>
     * </ul>
     */
    // Test Case: ST27
    @Test
    @DisplayName("Test 3: PDF nhiều Section - Nhận diện phân cấp chương mục và giữ metadata")
    void test3_MultipleSectionsMetadataPreserved() {
        String sampleText = """
                1. Tong quan he thong
                He thong EduRepo giup quan ly hoc lieu noi sinh dai hoc.
                1.1 Muc tieu du an
                Ho tro tra cuu kien thuc va hoi dap AI chinh xac.
                2. Kien truc ky thuat
                Su dung Spring Boot va MySQL Vector Store.
                """;

        List<ExtractedPage> pages = List.of(new ExtractedPage(1, sampleText, PageSourceType.TEXT_LAYER, false));
        List<DocumentSection> sections = sectionService.detectSections(pages, "Tai lieu");

        assertEquals(3, sections.size());

        // Section 1
        assertEquals("1. Tong quan he thong", sections.get(0).getSectionTitle());
        assertNull(sections.get(0).getSubsectionTitle());
        assertTrue(sections.get(0).getContent().contains("EduRepo giup quan ly"));

        // Subsection 1.1
        assertEquals("1. Tong quan he thong", sections.get(1).getSectionTitle());
        assertEquals("1.1 Muc tieu du an", sections.get(1).getSubsectionTitle());
        assertTrue(sections.get(1).getContent().contains("Ho tro tra cuu"));

        // Section 2
        assertEquals("2. Kien truc ky thuat", sections.get(2).getSectionTitle());

        // Chunking with sections
        List<StructuredChunk> chunks = chunker.chunkSections(sections, 300, 50);
        assertFalse(chunks.isEmpty());
        assertEquals("1. Tong quan he thong", chunks.get(0).getSectionTitle());
    }

    /**
     * Kiểm thử bảo toàn phạm vi trang (startPage và endPage) xuyên suốt quá trình phân đoạn:
     * <ul>
     *   <li><b>Given:</b> Tài liệu gồm 3 trang nội dung trải dài qua 2 chương.</li>
     *   <li><b>When:</b> Phát hiện section và phân mảnh thành structured chunks.</li>
     *   <li><b>Then:</b> Chương 1 ghi nhận startPage=1, endPage=2; Chương 2 ghi nhận startPage=3, endPage=3; mỗi chunk đều có số trang rõ ràng.</li>
     * </ul>
     */
    // Test Case: UT72
    @Test
    @DisplayName("Test 4: PDF nhiều trang - Bảo toàn startPage và endPage cho từng chunk")
    void test4_MultiplePagesPreserved() {
        List<ExtractedPage> pages = List.of(
                new ExtractedPage(1, "1. Chuong 1\nNoi dung mo dau trang 1.", PageSourceType.TEXT_LAYER, false),
                new ExtractedPage(2, "Noi dung tiep theo trang 2 cua chuong 1.", PageSourceType.TEXT_LAYER, false),
                new ExtractedPage(3, "2. Chuong 2\nNoi dung chuong 2 tai trang 3.", PageSourceType.TEXT_LAYER, false)
        );

        List<DocumentSection> sections = sectionService.detectSections(pages, "Giao trinh");
        List<StructuredChunk> chunks = chunker.chunkSections(sections, 300, 50);
        assertEquals(2, sections.size());
        assertEquals(1, sections.get(0).getStartPage());
        assertEquals(2, sections.get(0).getEndPage());

        assertEquals(3, sections.get(1).getStartPage());
        assertEquals(3, sections.get(1).getEndPage());

        for (StructuredChunk chunk : chunks) {
            assertNotNull(chunk.getStartPage());
            assertNotNull(chunk.getEndPage());
            assertTrue(chunk.getStartPage() >= 1 && chunk.getStartPage() <= 3);
        }
    }

    /**
     * Kiểm thử tự động nhận diện và loại bỏ tiêu đề đầu trang và chân trang lặp lại (Header/Footer):
     * <ul>
     *   <li><b>Given:</b> 4 trang văn bản đều chứa dòng header "TRUONG DAI HOC EDU..." và footer "Trang X / 4".</li>
     *   <li><b>When:</b> Làm sạch văn bản với {@code cleaningService.cleanPages(pages)}.</li>
     *   <li><b>Then:</b> Header và Footer lặp lại bị loại bỏ hoàn toàn; nội dung đặc thù của từng trang được giữ nguyên vẹn.</li>
     * </ul>
     */
    // Test Case: UT161
    @Test
    @DisplayName("Test 5: PDF có Header/Footer lặp lại - Tự động phát hiện và loại bỏ an toàn")
    void test5_RepeatedHeaderFooterHandled() {
        String repeatedHeader = "TRUONG DAI HOC EDU - TAI LIEU LUU HANH NOI BO";
        List<ExtractedPage> pages = new ArrayList<>();
        for (int i = 1; i <= 4; i++) {
            String content = repeatedHeader + "\n\nNoi dung rieng biet cua trang so " + i + ".\n\nTrang " + i + " / 4";
            pages.add(new ExtractedPage(i, content, PageSourceType.TEXT_LAYER, false));
        }

        List<ExtractedPage> cleaned = cleaningService.cleanPages(pages);

        for (ExtractedPage cp : cleaned) {
            assertFalse(cp.getText().contains(repeatedHeader), "Header lặp lại phải bị loại bỏ");
            assertFalse(cp.getText().contains("Trang " + cp.getPageNumber() + " / 4"), "Footer số trang phải bị loại bỏ");
            assertTrue(cp.getText().contains("Noi dung rieng biet cua trang so " + cp.getPageNumber()), "Nội dung thực tế phải được giữ nguyên");
        }
    }

    /**
     * Kiểm thử chuẩn hóa tiếng Việt Unicode dạng dựng sẵn (NFC) bảo toàn toàn bộ dấu thanh:
     * <ul>
     *   <li><b>Given:</b> Đoạn văn bản tiếng Việt chứa các từ có dấu phức tạp ("kho học liệu nội sinh", "nghiên cứu khoa học").</li>
     *   <li><b>When:</b> Làm sạch và chuẩn hóa văn bản.</li>
     *   <li><b>Then:</b> Bảo toàn 100% ký tự Unicode tiếng Việt chính xác, không bị lỗi font hay mất dấu thanh.</li>
     * </ul>
     */
    // Test Case: UT158
    @Test
    @DisplayName("Test 6: PDF Tiếng Việt có dấu - Chuẩn hóa NFC và bảo toàn 100% ký tự Unicode")
    void test6_VietnameseUnicodePreserved() {
        String vietnameseText = "Hệ thống quản lý kho học liệu nội sinh EduRepo hỗ trợ tìm kiếm ngữ nghĩa, trích xuất tài liệu nghiên cứu khoa học.";
        String cleaned = cleaningService.cleanText(vietnameseText);

        assertEquals(vietnameseText, cleaned);
        assertTrue(cleaned.contains("kho học liệu nội sinh"));
        assertTrue(cleaned.contains("nghiên cứu khoa học"));
    }

    /**
     * Kiểm thử bảo toàn cấu trúc bảng biểu Markdown (Tables) không bị vỡ định dạng:
     * <ul>
     *   <li><b>Given:</b> Bảng dữ liệu danh sách môn học có các ký tự gạch đứng phân cách cột (|).</li>
     *   <li><b>When:</b> Tiến hành làm sạch văn bản qua {@code cleanText}.</li>
     *   <li><b>Then:</b> Cấu trúc các dòng và cột của bảng được giữ nguyên trạng.</li>
     * </ul>
     */
    // Test Case: UT72
    @Test
    @DisplayName("Test 7: Bảng biểu dạng Table - Không làm biến dạng cấu trúc")
    void test7_TableStructurePreserved() {
        String tableText = """
                | Mã môn | Tên học phần | Tín chỉ |
                | IT101  | Lập trình Java | 3 |
                | IT202  | Cơ sở dữ liệu | 4 |
                """;

        String cleaned = cleaningService.cleanText(tableText);
        assertTrue(cleaned.contains("| Mã môn | Tên học phần | Tín chỉ |"));
        assertTrue(cleaned.contains("| IT101  | Lập trình Java | 3 |"));
    }

    /**
     * Kiểm thử bảo toàn khoảng cách thụt lề và ký tự cú pháp của khối mã nguồn (Code Blocks):
     * <ul>
     *   <li><b>Given:</b> Khối mã Java chứa các annotation (@Bean) và thụt đầu dòng 4 khoảng trắng.</li>
     *   <li><b>When:</b> Chạy qua bộ làm sạch văn bản.</li>
     *   <li><b>Then:</b> Giữ nguyên khoảng trắng thụt lề, dấu ngoặc nhọn và cấu trúc mã nguồn.</li>
     * </ul>
     */
    // Test Case: UT72
    @Test
    @DisplayName("Test 8: Khối mã nguồn Code - Bảo toàn thụt lề và ký tự cú pháp")
    void test8_CodeIndentationPreserved() {
        String codeText = """
                public class SecurityConfig {
                    @Bean
                    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
                        return http.build();
                    }
                }
                """;

        String cleaned = cleaningService.cleanText(codeText);
        assertTrue(cleaned.contains("    @Bean"));
        assertTrue(cleaned.contains("    public SecurityFilterChain filterChain"));
        assertTrue(cleaned.contains("return http.build();"));
    }

    /**
     * Kiểm thử nối từ bị ngắt dòng có gạch nối và phân đoạn không cắt giữa câu:
     * <ul>
     *   <li><b>Given:</b> Từ "Secu-\nrity" bị ngắt ở mép dòng và từ ghép "machine-learning".</li>
     *   <li><b>When:</b> Sửa lỗi ngắt dòng và phân mảnh văn bản.</li>
     *   <li><b>Then:</b> Nối liền thành "Security", giữ nguyên từ ghép "machine-learning" và không cắt cụt từ lửng lơ cuối chunk.</li>
     * </ul>
     */
    // Test Case: UT25
    @Test
    @DisplayName("Test 9: Ranh giới Chunk - Nối từ ngắt dòng (Hyphenation) và không cắt giữa câu")
    void test9_ChunkBoundaryAndHyphenation() {
        // Kiểm tra nối từ gạch nối cuối dòng: Secu-\nrity -> Security
        String brokenWord = "Spring Secu-\nrity la framework bao mat manh me nhat trong he sinh thai Java.";
        String repaired = cleaningService.repairHyphenation(brokenWord);
        assertTrue(repaired.contains("Spring Security la framework"));

        // Kiểm tra bảo toàn từ ghép có gạch nối không xuống dòng: machine-learning
        String compoundWord = "Chung toi ung dung machine-learning va kien truc TCP/IP de toi uu hoa.";
        String cleanedCompound = cleaningService.cleanText(compoundWord);
        assertTrue(cleanedCompound.contains("machine-learning"));
        assertTrue(cleanedCompound.contains("TCP/IP"));

        // Kiểm tra chia chunk không cắt giữa chừng câu
        String paragraph = "Cau thu nhat gioi thieu EduRepo. Cau thu hai mo ta tinh nang tim kiem RAG. Cau thu ba huong dan su dung chatbot.";
        List<DocumentSection> sec = List.of(new DocumentSection("Muc 1", null, paragraph, 1, 1));
        List<StructuredChunk> chunks = chunker.chunkSections(sec, 80, 20);

        for (StructuredChunk c : chunks) {
            String txt = c.getContent();
            // Đảm bảo không bị cắt cụt lửng ở giữa một từ
            assertFalse(txt.endsWith("gioi th") || txt.endsWith("mo t"));
        }
    }

    /**
     * Kiểm thử tính tương thích RAG hiện tại với ContextBuilder, Citation và Hover Preview:
     * <ul>
     *   <li><b>Given:</b> Chunk tài liệu có metadata trang (page=5) và phân mục ("3.1 Authentication").</li>
     *   <li><b>When:</b> Xây dựng ngữ cảnh RAG bằng {@link ContextBuilder}.</li>
     *   <li><b>Then:</b> Prompt sinh ra chứa thông tin phân mục, danh sách nguồn RagSource chứa đúng URL có tham số page=5 và chunkId=101 để hỗ trợ mở xem trực tiếp.</li>
     * </ul>
     */
    // Test Case: UT42
    @Test
    @DisplayName("Test 10: Tương thích RAG hiện tại - ContextBuilder, Citation và Hover Preview")
    void test10_ExistingRagCompatibility() {
        Document doc = new Document();
        doc.setId(42L);
        doc.setTitle("Giao trinh Spring Boot");

        DocumentChunk chunk = new DocumentChunk(doc, 0, "Authentication la co che xac thuc danh tinh nguoi dung bang username va password.", null, 25);
        chunk.setId(101L);
        chunk.setPageNumber(5);
        chunk.setSectionTitle("3. Spring Security");
        chunk.setSubsectionTitle("3.1 Authentication");

        RagSearchResult searchResult = new RagSearchResult(doc, chunk, 0.88);

        ContextBuilder contextBuilder = new ContextBuilder(ragProperties);
        ContextBuilder.BuiltContext context = contextBuilder.buildContext("Authentication la gi?", List.of(searchResult));

        assertNotNull(context);
        assertTrue(context.userPrompt().contains("[Document 1]"));
        assertTrue(context.userPrompt().contains("3. Spring Security"));
        assertTrue(context.userPrompt().contains("3.1 Authentication"));

        List<RagSource> sources = context.sources();
        assertEquals(1, sources.size());
        RagSource s = sources.get(0);
        assertEquals(1, s.sourceId());
        assertEquals(42L, s.documentId());
        assertEquals(101L, s.chunkId());
        assertEquals(5, s.pageNumber());
        assertEquals("3. Spring Security", s.sectionTitle());
        assertTrue(s.detailUrl().startsWith("/repository/42"));
        assertTrue(s.detailUrl().contains("page=5"));
        assertTrue(s.detailUrl().contains("chunkId=101"));
        assertFalse(s.snippet().isBlank());
    }
}
