package com.hieu.edurepo.repository;

import com.hieu.edurepo.entity.Category;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.enums.DocumentStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.data.domain.PageRequest;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
/**
 * Kiểm thử tầng truy vấn CSDL cho tính năng Featured Content Showcase.
 * Đảm bảo chỉ lấy nội dung PUBLISHED, sắp xếp chính xác và giới hạn số lượng an toàn qua Pageable.
 */
class FeaturedContentRepositoryTest {

    @Autowired
    private DocumentRepository documentRepository;

    @Autowired
    private TestEntityManager entityManager;

    /**
     * Kiểm thử: Document query chỉ lấy PUBLISHED, sắp xếp viewCount DESC và giới hạn Pageable
     * - Mục tiêu: Kiểm tra hiển thị và render view template Thymeleaf thành công.
     * - Kết quả mong đợi: Các ràng buộc nghiệp vụ và assertions thực thi thành công.
     */
    // Test Case: UT10
    @Test
    @DisplayName("Document query chỉ lấy PUBLISHED, sắp xếp viewCount DESC và giới hạn Pageable")
    void documentQueryFiltersPublishedAndOrdersByViews() {
        Category cat = new Category();
        cat.setName("Công nghệ thông tin");
        cat = entityManager.persist(cat);

        // 1. Doc 1: PUBLISHED, 5000 views, 200 downloads
        Document doc1 = new Document();
        doc1.setTitle("Tài liệu Top 1");
        doc1.setStatus(DocumentStatus.PUBLISHED);
        doc1.setViewCount(5000L);
        doc1.setDownloadCount(200L);
        doc1.setCategory(cat);
        entityManager.persist(doc1);

        // 2. Doc 2: PUBLISHED, 2000 views, 500 downloads
        Document doc2 = new Document();
        doc2.setTitle("Tài liệu Top 2");
        doc2.setStatus(DocumentStatus.PUBLISHED);
        doc2.setViewCount(2000L);
        doc2.setDownloadCount(500L);
        doc2.setCategory(cat);
        entityManager.persist(doc2);

        // 3. Doc 3: PUBLISHED, 1000 views, 10 downloads
        Document doc3 = new Document();
        doc3.setTitle("Tài liệu Top 3");
        doc3.setStatus(DocumentStatus.PUBLISHED);
        doc3.setViewCount(1000L);
        doc3.setDownloadCount(10L);
        doc3.setCategory(cat);
        entityManager.persist(doc3);

        // 4. Doc 4: PUBLISHED, 500 views, 5 downloads (sẽ bị LIMIT 3 loại bỏ)
        Document doc4 = new Document();
        doc4.setTitle("Tài liệu Top 4");
        doc4.setStatus(DocumentStatus.PUBLISHED);
        doc4.setViewCount(500L);
        doc4.setDownloadCount(5L);
        doc4.setCategory(cat);
        entityManager.persist(doc4);

        // 5. Doc 5: DRAFT (không bao giờ được xuất hiện dù views cao)
        Document docDraft = new Document();
        docDraft.setTitle("Tài liệu Nháp");
        docDraft.setStatus(DocumentStatus.DRAFT);
        docDraft.setViewCount(99999L);
        docDraft.setCategory(cat);
        entityManager.persist(docDraft);

        entityManager.flush();
        entityManager.clear();

        List<Document> topDocs = documentRepository.findTopPublishedByViews(PageRequest.of(0, 3));

        assertThat(topDocs).hasSize(3);
        assertThat(topDocs).extracting(Document::getTitle)
                .containsExactly("Tài liệu Top 1", "Tài liệu Top 2", "Tài liệu Top 3");
        assertThat(topDocs).extracting(Document::getStatus)
                .containsOnly(DocumentStatus.PUBLISHED);
    }

}
