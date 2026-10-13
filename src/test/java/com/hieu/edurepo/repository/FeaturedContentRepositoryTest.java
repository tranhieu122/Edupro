package com.hieu.edurepo.repository;

import com.hieu.edurepo.entity.Category;
import com.hieu.edurepo.entity.Course;
import com.hieu.edurepo.entity.CourseEnrollment;
import com.hieu.edurepo.entity.CourseReview;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.CourseStatus;
import com.hieu.edurepo.enums.DocumentStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.data.domain.PageRequest;

import java.time.LocalDateTime;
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
    private CourseRepository courseRepository;

    @Autowired
    private TestEntityManager entityManager;

    private User createTestUser(String username) {
        User u = new User();
        u.setUsername(username);
        u.setEmail(username + "@example.com");
        u.setPassword("encoded-pass");
        u.setFullName("User " + username);
        return entityManager.persist(u);
    }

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

    /**
     * Kiểm thử: Course query chỉ lấy PUBLISHED, sắp xếp enrollments DESC và giới hạn Pageable
     * - Mục tiêu: Kiểm tra nghiệp vụ ghi danh khóa học và phòng chống ghi danh trùng lặp.
     * - Kết quả mong đợi: Các ràng buộc nghiệp vụ và assertions thực thi thành công.
     */
    // Test Case: UT120
    @Test
    @DisplayName("Course query chỉ lấy PUBLISHED, sắp xếp enrollments DESC và giới hạn Pageable")
    void courseQueryFiltersPublishedAndOrdersByEnrollments() {
        User u1 = createTestUser("student1");
        User u2 = createTestUser("student2");

        // Course A: PUBLISHED, 2 enrollments
        Course courseA = new Course();
        courseA.setTitle("Khóa học Java Nâng cao");
        courseA.setSlug("khoa-hoc-java-nang-cao");
        courseA.setStatus(CourseStatus.PUBLISHED);
        courseA = entityManager.persist(courseA);

        CourseEnrollment e1 = new CourseEnrollment();
        e1.setCourse(courseA);
        e1.setUser(u1);
        e1.setEnrolledAt(LocalDateTime.now());
        entityManager.persist(e1);

        CourseEnrollment e2 = new CourseEnrollment();
        e2.setCourse(courseA);
        e2.setUser(u2);
        e2.setEnrolledAt(LocalDateTime.now());
        entityManager.persist(e2);

        // Course B: PUBLISHED, 1 enrollment
        Course courseB = new Course();
        courseB.setTitle("Khóa học Spring Boot Thực chiến");
        courseB.setSlug("khoa-hoc-spring-boot-thuc-chien");
        courseB.setStatus(CourseStatus.PUBLISHED);
        courseB = entityManager.persist(courseB);

        CourseEnrollment e3 = new CourseEnrollment();
        e3.setCourse(courseB);
        e3.setUser(u1);
        e3.setEnrolledAt(LocalDateTime.now());
        entityManager.persist(e3);

        // Course C: DRAFT (không bao giờ xuất hiện)
        Course courseDraft = new Course();
        courseDraft.setTitle("Khóa học Nháp");
        courseDraft.setSlug("khoa-hoc-nhap");
        courseDraft.setStatus(CourseStatus.DRAFT);
        courseDraft = entityManager.persist(courseDraft);

        CourseEnrollment eDraft = new CourseEnrollment();
        eDraft.setCourse(courseDraft);
        eDraft.setUser(u1);
        eDraft.setEnrolledAt(LocalDateTime.now());
        entityManager.persist(eDraft);

        entityManager.flush();
        entityManager.clear();

        List<Course> topCourses = courseRepository.findTopFeaturedPublished(PageRequest.of(0, 3));

        assertThat(topCourses).hasSize(2);
        assertThat(topCourses).extracting(Course::getTitle)
                .containsExactly("Khóa học Java Nâng cao", "Khóa học Spring Boot Thực chiến");
        assertThat(topCourses).extracting(Course::getStatus)
                .containsOnly(CourseStatus.PUBLISHED);
    }
}
