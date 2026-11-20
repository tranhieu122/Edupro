package com.hieu.edurepo.util;

import com.hieu.edurepo.exception.FileStorageException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Kiểm thử bộ tiện ích kiểm định tệp tin tải lên (File Validation Util Test).
 * <p>
 * Mục đích kiểm thử:
 * <ul>
 *   <li>Xác thực chữ ký nhị phân (Magic Bytes) phòng chống tấn công đổi đuôi file (MIME Spoofing).</li>
 *   <li>Kiểm tra cấu trúc tệp nén Office Open XML (DOCX) nhằm ngăn chặn mã độc nhúng và Zip Slip.</li>
 *   <li>Phát hiện các tên tệp nguy hiểm: Ký tự điều khiển Unicode RTL (\u202E), Path Traversal (../), và tên thiết bị hệ thống Windows (CON, PRN, AUX, NUL).</li>
 *   <li>Áp đặt ngưỡng kích thước tối đa và độ dài tên tệp hợp lệ.</li>
 * </ul>
 */
class FileValidationUtilTest {

    /**
     * Kiểm thử từ chối tệp văn bản thô giả mạo phần mở rộng PDF hoặc Word DOC/DOCX:
     * <ul>
     *   <li><b>Given:</b> Tệp tin văn bản thuần chứa nội dung "not a document" nhưng đặt tên có đuôi .pdf, .doc, .docx.</li>
     *   <li><b>When:</b> Gọi phương thức {@code FileValidationUtil.validateContent(file, extension)}.</li>
     *   <li><b>Then:</b> Ném ngoại lệ {@link FileStorageException} do chữ ký nhị phân (magic bytes) không khớp với đặc tả tài liệu.</li>
     * </ul>
     */
    // Test Case: UT11, UT61, ST11
    @Test
    @DisplayName("Từ chối tệp tin văn bản thuần giả mạo phần mở rộng PDF hoặc Word")
    void rejectsTextDisguisedAsPdfOrDoc() {
        for (String extension : new String[]{"pdf", "doc", "docx"}) {
            var file = new MockMultipartFile("file", "fake." + extension, "application/octet-stream", "not a document".getBytes());
            assertThrows(FileStorageException.class, () -> FileValidationUtil.validateContent(file, extension));
        }
    }

    /**
     * Kiểm thử nhận diện chính xác chữ ký hợp lệ của PDF và OLE Compound File (DOC):
     * <ul>
     *   <li><b>Given:</b> Tệp PDF chứa magic bytes {@code %PDF-1.7} và tệp Word DOC chứa header OLE {@code D0 CF 11 E0 A1 B1 1A E1}.</li>
     *   <li><b>When:</b> Gọi kiểm định nội dung với {@code validateContent}.</li>
     *   <li><b>Then:</b> Phương thức thực thi thành công không ném bất kỳ ngoại lệ nào.</li>
     * </ul>
     */
    // Test Case: UT09, UT12
    @Test
    @DisplayName("Chấp thuận tệp PDF và DOC có Magic Bytes và Header hợp lệ")
    void recognizesPdfAndOleContainerSignatures() {
        var pdf = new MockMultipartFile("file", "valid.pdf", "application/pdf", "%PDF-1.7 content".getBytes());
        var doc = new MockMultipartFile("file", "valid.doc", "application/msword",
                new byte[]{(byte)0xd0, (byte)0xcf, 0x11, (byte)0xe0, (byte)0xa1, (byte)0xb1, 0x1a, (byte)0xe1});
        org.junit.jupiter.api.Assertions.assertDoesNotThrow(() -> FileValidationUtil.validateContent(pdf, "pdf"));
        org.junit.jupiter.api.Assertions.assertDoesNotThrow(() -> FileValidationUtil.validateContent(doc, "doc"));
    }
    @Test
    @DisplayName("Chấp thuận TXT UTF-8 và từ chối dữ liệu nhị phân giả TXT")
    void validatesPlainTextContent() {
        var text=new MockMultipartFile("file","notes.txt","text/plain","Dòng một\nDòng hai".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var binary=new MockMultipartFile("file","binary.txt","text/plain",new byte[]{0,1,2,3});
        assertEquals("txt",FileValidationUtil.validateAndGetExtension(text));
        org.junit.jupiter.api.Assertions.assertDoesNotThrow(()->FileValidationUtil.validateContent(text,"txt"));
        assertThrows(FileStorageException.class,()->FileValidationUtil.validateContent(binary,"txt"));
    }

    /**
     * Kiểm thử kiểm tra cấu trúc lưu trữ nội bộ của tệp Microsoft Word (.docx):
     * <ul>
     *   <li><b>Given:</b> Tệp zip hợp lệ chứa {@code [Content_Types].xml} và {@code word/document.xml}, so sánh với tệp zip Excel.</li>
     *   <li><b>When:</b> Gọi {@code validateContent(file, "docx")}.</li>
     *   <li><b>Then:</b> Tệp Word chuẩn được chấp thuận, tệp zip không chứa cấu trúc Word bị từ chối với {@link FileStorageException}.</li>
     * </ul>
     */
    // Test Case: UT82
    @Test
    @DisplayName("Tệp DOCX phải chứa cấu trúc thư mục và XML đặc thù của Word")
    void wordArchiveRequiresWordDocumentAndContentTypes() throws Exception {
        var valid = wordArchive("[Content_Types].xml", "word/document.xml");
        var otherZip = wordArchive("[Content_Types].xml", "xl/workbook.xml");
        org.junit.jupiter.api.Assertions.assertDoesNotThrow(() -> FileValidationUtil.validateContent(valid, "docx"));
        assertThrows(FileStorageException.class, () -> FileValidationUtil.validateContent(otherZip, "docx"));
    }

    /**
     * Kiểm thử từ chối tệp vượt quá kích thước cho phép tại tầng tiện ích:
     * <ul>
     *   <li><b>Given:</b> Tệp Multipart có kích thước khai báo vượt quá 200MB (200MB + 1 byte).</li>
     *   <li><b>When:</b> Gọi {@code FileValidationUtil.validateAndGetExtension(oversized)}.</li>
     *   <li><b>Then:</b> Ném ngoại lệ {@link FileStorageException} báo lỗi dung lượng vượt quá giới hạn hệ thống.</li>
     * </ul>
     */
    // Test Case: IT94
    @Test
    @DisplayName("Từ chối tệp có dung lượng vượt ngưỡng giới hạn tối đa (>200MB)")
    void rejectsOversizedMultipartEvenOutsideHttpController() {
        var oversized = new MockMultipartFile("file", "large.pdf", "application/pdf", "%PDF-1.7".getBytes()) {
            @Override public long getSize() { return 200L * 1024 * 1024 + 1; }
        };
        assertThrows(FileStorageException.class, () -> FileValidationUtil.validateAndGetExtension(oversized));
    }

    private MockMultipartFile wordArchive(String... names) throws Exception {
        var bytes = new java.io.ByteArrayOutputStream();
        try (var zip = new java.util.zip.ZipOutputStream(bytes)) {
            for (String name : names) {
                zip.putNextEntry(new java.util.zip.ZipEntry(name));
                zip.write("<xml/>".getBytes()); zip.closeEntry();
            }
        }
        return new MockMultipartFile("file", "document.docx", "application/octet-stream", bytes.toByteArray());
    }

    /**
     * Kiểm thử trích xuất và chuẩn hóa phần mở rộng không phân biệt chữ hoa, chữ thường:
     * <ul>
     *   <li><b>Given:</b> Tệp tin có tên "document.PDF" viết hoa đuôi mở rộng.</li>
     *   <li><b>When:</b> Gọi {@code FileValidationUtil.validateAndGetExtension(file)}.</li>
     *   <li><b>Then:</b> Trả về chuỗi định dạng chữ thường chuẩn hóa "pdf".</li>
     * </ul>
     */
    // Test Case: UT83
    @Test
    @DisplayName("Chuẩn hóa định dạng phần mở rộng về chữ thường (document.PDF -> pdf)")
    void acceptsSupportedExtensionIgnoringCase() {
        MockMultipartFile file = new MockMultipartFile(
                "file", "document.PDF", "application/pdf", "content".getBytes());

        assertEquals("pdf", FileValidationUtil.validateAndGetExtension(file));
    }

    /**
     * Kiểm thử từ chối các tệp tin có dữ liệu rỗng, phần mở rộng không hỗ trợ hoặc tên quá dài:
     * <ul>
     *   <li><b>Given:</b> Tệp 0 byte, tệp thực thi độc hại (.exe) và tệp có tên vượt quá 255 ký tự.</li>
     *   <li><b>When:</b> Gọi kiểm định định dạng tệp với {@code validateAndGetExtension}.</li>
     *   <li><b>Then:</b> Tất cả các trường hợp bất thường đều ném ngoại lệ {@link FileStorageException}.</li>
     * </ul>
     */
    // Test Case: UT82
    @Test
    @DisplayName("Từ chối tệp tin rỗng (0 bytes), định dạng không hỗ trợ (.exe) hoặc tên quá dài")
    void rejectsEmptyUnsupportedAndOverlongFileNames() {
        MockMultipartFile empty = new MockMultipartFile(
                "file", "empty.pdf", "application/pdf", new byte[0]);
        MockMultipartFile unsupported = new MockMultipartFile(
                "file", "script.exe", "application/octet-stream", "content".getBytes());
        MockMultipartFile overlong = new MockMultipartFile(
                "file", "a".repeat(252) + ".pdf", "application/pdf", "content".getBytes());

        assertThrows(FileStorageException.class,
                () -> FileValidationUtil.validateAndGetExtension(empty));
        assertThrows(FileStorageException.class,
                () -> FileValidationUtil.validateAndGetExtension(unsupported));
        assertThrows(FileStorageException.class,
                () -> FileValidationUtil.validateAndGetExtension(overlong));
    }

    /**
     * Kiểm thử phòng chống tấn công điều hướng thư mục (Path Traversal Attack):
     * <ul>
     *   <li><b>Given:</b> Tên tệp tin chứa tiền tố điều hướng nguy hiểm "../document.pdf".</li>
     *   <li><b>When:</b> Gọi hàm kiểm định tệp tin {@code validateAndGetExtension}.</li>
     *   <li><b>Then:</b> Phát hiện chuỗi đường dẫn tương đối độc hại và ném ngoại lệ {@link FileStorageException}.</li>
     * </ul>
     */
    // Test Case: UT57
    @Test
    @DisplayName("Phát hiện và ngăn chặn tấn công Path Traversal (../)")
    void rejectsUnsafeOriginalFileName() {
        MockMultipartFile traversalName = new MockMultipartFile(
                "file", "../document.pdf", "application/pdf", "content".getBytes());

        assertThrows(FileStorageException.class,
                () -> FileValidationUtil.validateAndGetExtension(traversalName));
    }

    /**
     * Kiểm thử từ chối MIME không khớp, tên thiết bị Windows đặc biệt hoặc tấn công đảo ngược ký tự Unicode:
     * <ul>
     *   <li><b>Given:</b> MIME không khớp (file .pdf nhưng Content-Type image/png), tên thiết bị Windows ("CON.pdf"), hoặc ký tự BiDi RTLO (\u202E).</li>
     *   <li><b>When:</b> Gọi {@code FileValidationUtil.validateAndGetExtension}.</li>
     *   <li><b>Then:</b> Ném ngoại lệ {@link FileStorageException} bảo vệ hệ thống tệp và người dùng cuối.</li>
     * </ul>
     */
    // Test Case: UT82
    @Test
    @DisplayName("Từ chối MIME không khớp, tên thiết bị dành riêng của Windows (CON) hoặc ký tự BiDi RTLO")
    void rejectsMismatchedMimeAndDangerousWindowsOrBidiNames() {
        var wrongMime = new MockMultipartFile("file", "document.pdf", "image/png", "%PDF-1.7".getBytes());
        var reserved = new MockMultipartFile("file", "CON.pdf", "application/pdf", "%PDF-1.7".getBytes());
        var bidi = new MockMultipartFile("file", "safe\u202Efdp.exe.pdf", "application/pdf", "%PDF-1.7".getBytes());

        assertThrows(FileStorageException.class, () -> FileValidationUtil.validateAndGetExtension(wrongMime));
        assertThrows(FileStorageException.class, () -> FileValidationUtil.validateAndGetExtension(reserved));
        assertThrows(FileStorageException.class, () -> FileValidationUtil.validateAndGetExtension(bidi));
    }

    /**
     * Kiểm thử phát hiện tấn công Zip Slip thông qua đường dẫn điều hướng bên trong tệp nén Word:
     * <ul>
     *   <li><b>Given:</b> Tệp DOCX được cấu tạo chứa mục zip độc hại có tên "../payload.exe".</li>
     *   <li><b>When:</b> Gọi {@code FileValidationUtil.validateContent(suspicious, "docx")}.</li>
     *   <li><b>Then:</b> Ném {@link FileStorageException} nhằm ngăn chặn giải nén ghi đè lên các thư mục hệ thống.</li>
     * </ul>
     */
    // Test Case: UT82
    @Test
    @DisplayName("Phát hiện và từ chối tệp DOCX chứa phần tử Zip Slip điều hướng thư mục (../payload.exe)")
    void rejectsDocxWithTraversalEntry() throws Exception {
        var suspicious = wordArchive("[Content_Types].xml", "word/document.xml", "../payload.exe");
        assertThrows(FileStorageException.class, () -> FileValidationUtil.validateContent(suspicious, "docx"));
    }
}
