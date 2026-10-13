package com.hieu.edurepo.repository;

import com.hieu.edurepo.entity.Category;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.DocumentStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Kiểm thử kho truy vấn học liệu phục vụ Trợ lý AI (Document Assistant Repository Test).
 * <p>
 * Mục đích kiểm thử:
 * <ul>
 *   <li>Tìm kiếm tài liệu không phân biệt chữ hoa, chữ thường trên tiêu đề, mô tả và từ khóa.</li>
 *   <li>Bảo mật dữ liệu xuất bản: Tuyệt đối không trả về tài liệu nháp (DRAFT) hoặc chưa công bố (APPROVED/SUBMITTED).</li>
 *   <li>Ưu tiên xếp hạng mức độ liên quan (Relevance Ranking): Trùng khớp trên tiêu đề (Title) được ưu tiên hơn trùng khớp trên mô tả (Description).</li>
 *   <li>Tìm kiếm có cấu trúc: Hỗ trợ lọc đa điều kiện theo chủ đề, tác giả, năm xuất bản và mã ngôn ngữ.</li>
 * </ul>
 */
@DataJpaTest
class DocumentAssistantRepositoryTest {

    @Autowired
    private DocumentAssistantRepository repository;

    @Autowired
    private TestEntityManager entityManager;

    /**
     * Kiểm thử tìm kiếm tài liệu công khai theo tiêu đề không phân biệt chữ hoa, chữ thường:
     * <ul>
     *   <li><b>Given:</b> Tài liệu "Giáo trình Java căn bản" được lưu trong cơ sở dữ liệu với trạng thái PUBLISHED.</li>
     *   <li><b>When:</b> Tìm kiếm với từ khóa viết hoa "JAVA".</li>
     *   <li><b>Then:</b> Trả về chính xác tài liệu "Giáo trình Java căn bản".</li>
     * </ul>
     */
    // Test Case: ST26
    @Test
    @DisplayName("Tìm kiếm tài liệu đã xuất bản theo tiêu đề không phân biệt chữ hoa, chữ thường")
    void findsPublishedDocumentByTitleWithoutCaseSensitivity() {
        persistDocument("Giáo trình Java căn bản", "Lập trình nhập môn", "oop", DocumentStatus.PUBLISHED,
                null, null);

        Page<Document> result = search("JAVA", 5);

        assertThat(result.getContent()).extracting(Document::getTitle)
                .containsExactly("Giáo trình Java căn bản");
    }

    /**
     * Kiểm thử tìm kiếm toàn diện theo mô tả, từ khóa, tên danh mục và tên tác giả:
     * <ul>
     *   <li><b>Given:</b> Tài liệu thuộc danh mục "Công nghệ phần mềm", tác giả "Nguyễn Minh An", mô tả "nhiều tầng" và từ khóa "spring".</li>
     *   <li><b>When:</b> Lần lượt tìm kiếm theo từng trường thông tin trên.</li>
     *   <li><b>Then:</b> Tất cả các truy vấn đều tìm thấy chính xác tài liệu này.</li>
     * </ul>
     */
    // Test Case: ST17
    @Test
    @DisplayName("Tìm kiếm đa trường: Khớp nội dung theo mô tả, từ khóa, danh mục hoặc tác giả")
    void findsByDescriptionKeywordsCategoryAndAuthor() {
        Category category = new Category();
        category.setName("Công nghệ phần mềm");
        category = entityManager.persist(category);
        User creator = new User();
        creator.setUsername("lecturer@edurepo.test");
        creator.setEmail("lecturer@edurepo.test");
        creator.setPassword("test-only");
        creator.setFullName("Nguyễn Minh An");
        creator = entityManager.persist(creator);

        persistDocument("Kiến trúc ứng dụng", "Thiết kế hệ thống nhiều tầng", "spring, patterns",
                DocumentStatus.PUBLISHED, category, creator);

        assertThat(search("nhiều tầng", 5).getContent()).hasSize(1);
        assertThat(search("spring", 5).getContent()).hasSize(1);
        assertThat(search("Công nghệ phần mềm", 5).getContent()).hasSize(1);
        assertThat(search("Nguyễn Minh An", 5).getContent()).hasSize(1);
    }

    /**
     * Kiểm thử bảo mật: Tuyệt đối không bao giờ trả về tài liệu chưa được xuất bản:
     * <ul>
     *   <li><b>Given:</b> Tài liệu "Tài liệu nội bộ Java" có trạng thái {@code APPROVED} (chưa chuyển sang PUBLISHED).</li>
     *   <li><b>When:</b> Tìm kiếm với từ khóa "Java".</li>
     *   <li><b>Then:</b> Kết quả tìm kiếm trả về danh sách rỗng (empty).</li>
     * </ul>
     */
    // Test Case: UT190
    @Test
    @DisplayName("Bảo mật tài liệu: Tuyệt đối không bao giờ trả về tài liệu chưa xuất bản (APPROVED/DRAFT)")
    void neverReturnsUnpublishedDocuments() {
        persistDocument("Tài liệu nội bộ Java", "Không được công khai", "java", DocumentStatus.APPROVED,
                null, null);

        assertThat(search("Java", 5).getContent()).isEmpty();
    }

    /**
     * Kiểm thử tập hợp ứng viên tìm kiếm mờ (Fuzzy Candidate Pool) chỉ chứa tài liệu đã công bố:
     * <ul>
     *   <li><b>Given:</b> Hai tài liệu: "Java công khai" (PUBLISHED) và "Java nội bộ" (APPROVED).</li>
     *   <li><b>When:</b> Gọi lấy ứng viên {@code findPublishedCandidates}.</li>
     *   <li><b>Then:</b> Chỉ duy nhất tài liệu "Java công khai" xuất hiện trong danh sách ứng viên.</li>
     * </ul>
     */
    // Test Case: UT74
    @Test
    @DisplayName("Tập hợp ứng viên đối sánh mờ chỉ chứa tài liệu đã công bố (PUBLISHED)")
    void fuzzyCandidatePoolContainsOnlyPublishedDocuments() {
        persistDocument("Java công khai", "Mô tả", "java", DocumentStatus.PUBLISHED, null, null);
        persistDocument("Java nội bộ", "Mô tả", "java", DocumentStatus.APPROVED, null, null);
        entityManager.flush();
        entityManager.clear();

        List<Document> candidates = repository.findPublishedCandidates(PageRequest.of(0, 20));

        assertThat(candidates).extracting(Document::getTitle).containsExactly("Java công khai");
    }

    /**
     * Kiểm thử từ khóa không tồn tại trả về kết quả rỗng an toàn:
     * <ul>
     *   <li><b>Given:</b> Kho tài liệu chứa các bài về cơ sở dữ liệu và SQL.</li>
     *   <li><b>When:</b> Tìm kiếm từ khóa không liên quan "không tồn tại".</li>
     *   <li><b>Then:</b> Kết quả trả về trang rỗng không có phần tử nào.</li>
     * </ul>
     */
    // Test Case: UT74
    @Test
    @DisplayName("Từ khóa không tồn tại trả về kết quả rỗng an toàn")
    void returnsNoResultForUnknownKeyword() {
        persistDocument("Cơ sở dữ liệu", "SQL cơ bản", "mysql", DocumentStatus.PUBLISHED, null, null);

        assertThat(search("không tồn tại", 5).getContent()).isEmpty();
    }

    /**
     * Kiểm thử giới hạn phân trang: Một phản hồi của Trợ lý AI chỉ lấy tối đa 5 tài liệu:
     * <ul>
     *   <li><b>Given:</b> 7 tài liệu về Java được xuất bản trong hệ thống.</li>
     *   <li><b>When:</b> Tìm kiếm với kích thước trang là 5.</li>
     *   <li><b>Then:</b> Trang đầu tiên chứa đúng 5 tài liệu, cờ {@code hasNext()} là true và tổng số là 7.</li>
     * </ul>
     */
    // Test Case: UT74
    @Test
    @DisplayName("Phân trang kết quả: Giới hạn tối đa 5 tài liệu cho mỗi câu trả lời của Trợ lý AI")
    void limitsOneAssistantResponseToFiveDocuments() {
        for (int index = 1; index <= 7; index++) {
            persistDocument("Java số " + index, "Mô tả", "java", DocumentStatus.PUBLISHED, null, null);
        }

        Page<Document> result = search("Java", 5);

        assertThat(result.getContent()).hasSize(5);
        assertThat(result.hasNext()).isTrue();
        assertThat(result.getTotalElements()).isEqualTo(7);
    }

    /**
     * Kiểm thử tìm kiếm có cấu trúc hỗ trợ kết hợp lọc theo chủ đề, tác giả và năm:
     * <ul>
     *   <li><b>Given:</b> Tài liệu "Giáo trình SQL" thuộc chủ đề "Cơ sở dữ liệu", tác giả "Nguyễn Văn A", xuất bản năm 2025.</li>
     *   <li><b>When:</b> Thực hiện tìm kiếm có cấu trúc kết hợp cả 3 điều kiện trên.</li>
     *   <li><b>Then:</b> Trả về chính xác tài liệu "Giáo trình SQL".</li>
     * </ul>
     */
    // Test Case: ST17
    @Test
    @DisplayName("Tìm kiếm có cấu trúc: Kết hợp lọc đa điều kiện theo chủ đề, tác giả và năm xuất bản")
    void structuredSearchCanFilterByTopicAuthorAndYear() {
        Category database = new Category();
        database.setName("Cơ sở dữ liệu");
        database = entityManager.persist(database);

        Document document = persistDocument("Giáo trình SQL", "Thiết kế bảng", "database",
                DocumentStatus.PUBLISHED, database, null);
        document.setAuthorName("Nguyễn Văn A");
        document.setPublishedAt(LocalDateTime.of(2025, 3, 10, 9, 0));

        Page<Document> result = structured("", "cơ sở dữ liệu", "Nguyễn Văn A", "", 2025,
                Sort.by(Sort.Order.desc("publishedAt")));

        assertThat(result.getContent()).extracting(Document::getTitle).containsExactly("Giáo trình SQL");
    }

    /**
     * Kiểm thử thuật toán xếp hạng tương quan ưu tiên trùng khớp tiêu đề hơn trùng khớp mô tả:
     * <ul>
     *   <li><b>Given:</b> Tài liệu A khớp từ khóa "Java" ở mô tả; Tài liệu B khớp từ khóa "Java" ngay trên tiêu đề.</li>
     *   <li><b>When:</b> Tìm kiếm tương quan với từ khóa "Java".</li>
     *   <li><b>Then:</b> Tài liệu B ("Java căn bản") được xếp đứng trước Tài liệu A ("Kiến trúc phần mềm").</li>
     * </ul>
     */
    // Test Case: UT74
    @Test
    @DisplayName("Xếp hạng tương quan: Ưu tiên tài liệu trùng khớp tiêu đề đứng trước trùng khớp mô tả")
    void relevanceSearchPrefersTitleBeforeDescriptionMatches() {
        Document descriptionMatch = persistDocument("Kiến trúc phần mềm", "Có ví dụ Java", "patterns",
                DocumentStatus.PUBLISHED, null, null);
        descriptionMatch.setPublishedAt(LocalDateTime.of(2026, 1, 2, 9, 0));
        Document titleMatch = persistDocument("Java căn bản", "Nhập môn lập trình", "oop",
                DocumentStatus.PUBLISHED, null, null);
        titleMatch.setPublishedAt(LocalDateTime.of(2025, 1, 2, 9, 0));

        entityManager.flush();
        entityManager.clear();
        Page<Document> result = repository.searchPublishedRelevant("Java", "", "", "", null, PageRequest.of(0, 5));

        assertThat(result.getContent()).extracting(Document::getTitle)
                .containsExactly("Java căn bản", "Kiến trúc phần mềm");
    }

    /**
     * Kiểm thử tìm kiếm có cấu trúc hỗ trợ sắp xếp theo mức độ phổ biến (lượt xem và lượt tải):
     * <ul>
     *   <li><b>Given:</b> Hai tài liệu: "Tài liệu ít xem" (2 views, 1 download) và "Tài liệu nhiều xem" (12 views, 5 downloads).</li>
     *   <li><b>When:</b> Tìm kiếm có cấu trúc sắp xếp theo viewCount và downloadCount giảm dần.</li>
     *   <li><b>Then:</b> "Tài liệu nhiều xem" đứng đầu danh sách kết quả.</li>
     * </ul>
     */
    // Test Case: ST95
    @Test
    @DisplayName("Sắp xếp mức độ phổ biến: Ưu tiên tài liệu có lượt xem và lượt tải cao hơn lên trước")
    void structuredSearchSupportsPopularSorting() {
        Document quiet = persistDocument("Tài liệu ít xem", "Mô tả", "java", DocumentStatus.PUBLISHED, null, null);
        quiet.setViewCount(2);
        quiet.setDownloadCount(1);
        Document popular = persistDocument("Tài liệu nhiều xem", "Mô tả", "java", DocumentStatus.PUBLISHED, null, null);
        popular.setViewCount(12);
        popular.setDownloadCount(5);

        Page<Document> result = structured("", "", "", "", null,
                Sort.by(Sort.Order.desc("viewCount"), Sort.Order.desc("downloadCount")));

        assertThat(result.getContent()).extracting(Document::getTitle)
                .containsExactly("Tài liệu nhiều xem", "Tài liệu ít xem");
    }

    private Page<Document> search(String keyword, int size) {
        entityManager.flush();
        entityManager.clear();
        return repository.searchPublished(keyword,
                PageRequest.of(0, size, Sort.by(Sort.Order.desc("publishedAt"), Sort.Order.desc("id"))));
    }

    /**
     * Kiểm thử tìm kiếm có cấu trúc hỗ trợ lọc theo mã ngôn ngữ học liệu:
     * <ul>
     *   <li><b>Given:</b> Tài liệu tiếng Anh "English Java Guide" (code="en") và tài liệu tiếng Việt (code="vi").</li>
     *   <li><b>When:</b> Lọc có cấu trúc với {@code languageCode = "en"}.</li>
     *   <li><b>Then:</b> Chỉ trả về duy nhất tài liệu tiếng Anh.</li>
     * </ul>
     */
    // Test Case: UT74
    @Test
    @DisplayName("Tìm kiếm có cấu trúc hỗ trợ lọc chính xác theo mã ngôn ngữ (languageCode)")
    void structuredSearchCanFilterByLanguageCode() {
        Document english = persistDocument("English Java Guide", "Guide", "java", DocumentStatus.PUBLISHED,
                null, null);
        english.setLanguageCode("en");
        Document vietnamese = persistDocument("Giáo trình Java", "Tài liệu", "java", DocumentStatus.PUBLISHED,
                null, null);
        vietnamese.setLanguageCode("vi");

        Page<Document> result = structured("", "", "", "en", null,
                Sort.by(Sort.Order.desc("publishedAt")));

        assertThat(result.getContent()).extracting(Document::getTitle).containsExactly("English Java Guide");
    }

    private Page<Document> structured(String keyword, String topic, String author,
                                      String languageCode, Integer year, Sort sort) {
        entityManager.flush();
        entityManager.clear();
        return repository.searchPublishedStructured(keyword, topic, author, languageCode, year,
                PageRequest.of(0, 5, sort));
    }

    private Document persistDocument(String title, String description, String keywords, DocumentStatus status,
                                     Category category, User creator) {
        Document document = new Document();
        document.setTitle(title);
        document.setDescription(description);
        document.setKeywords(keywords);
        document.setAuthorName("Tác giả EduRepo");
        document.setStatus(status);
        document.setCategory(category);
        document.setCreatedBy(creator);
        document.setPublishedAt(LocalDateTime.now());
        return entityManager.persist(document);
    }
}
