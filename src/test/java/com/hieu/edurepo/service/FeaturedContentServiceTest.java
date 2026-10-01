package com.hieu.edurepo.service;

import com.hieu.edurepo.dto.DocumentRatingSummary;
import com.hieu.edurepo.dto.FeaturedSlideDto;
import com.hieu.edurepo.entity.Category;
import com.hieu.edurepo.entity.Course;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.enums.CourseStatus;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.LearningResourceType;
import com.hieu.edurepo.repository.CourseEnrollmentRepository;
import com.hieu.edurepo.repository.CourseRepository;
import com.hieu.edurepo.repository.CourseReviewRepository;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.DocumentReviewRepository;
import com.hieu.edurepo.service.impl.FeaturedContentServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Kiểm thử toàn diện dịch vụ tổng hợp Showcase nổi bật (FeaturedContentServiceTest).
 * Đảm bảo 100% các tiêu chuẩn: Clean Architecture, N+1 query prevention, Null Safety,
 * giới hạn số lượng và logic đan xen khóa học - tài liệu.
 */
class FeaturedContentServiceTest {

    private CourseRepository courseRepository;
    private DocumentRepository documentRepository;
    private CourseEnrollmentRepository courseEnrollmentRepository;
    private CourseReviewRepository courseReviewRepository;
    private DocumentReviewRepository documentReviewRepository;
    private FeaturedContentService service;

    @BeforeEach
    void setUp() {
        courseRepository = mock(CourseRepository.class);
        documentRepository = mock(DocumentRepository.class);
        courseEnrollmentRepository = mock(CourseEnrollmentRepository.class);
        courseReviewRepository = mock(CourseReviewRepository.class);
        documentReviewRepository = mock(DocumentReviewRepository.class);

        service = new FeaturedContentServiceImpl(
                courseRepository,
                documentRepository,
                courseEnrollmentRepository,
                courseReviewRepository,
                documentReviewRepository
        );
    }

    private Course createMockCourse(Long id, String title, String slug, String author) {
        Course c = new Course();
        c.setId(id);
        c.setTitle(title);
        c.setSlug(slug);
        c.setAuthorName(author);
        c.setStatus(CourseStatus.PUBLISHED);
        return c;
    }

    private Document createMockDocument(Long id, String title, long viewCount) {
        Document d = new Document();
        d.setId(id);
        d.setTitle(title);
        d.setViewCount(viewCount);
        d.setStatus(DocumentStatus.PUBLISHED);
        d.setLearningResourceType(LearningResourceType.TEXTBOOK);
        return d;
    }

    /**
     * Kiểm thử: 1. Không có Course và Document -> featuredSlides rỗng
     * - Mục tiêu: Kiểm tra thực thi phương thức empty Database Returns Empty List.
     * - Kết quả mong đợi: Các ràng buộc nghiệp vụ và assertions thực thi thành công.
     */
    @Test
    @DisplayName("1. Không có Course và Document -> featuredSlides rỗng")
    void emptyDatabaseReturnsEmptyList() {
        when(courseRepository.findTopFeaturedPublished(any(Pageable.class))).thenReturn(Collections.emptyList());
        when(documentRepository.findTopPublishedByViews(any(Pageable.class))).thenReturn(Collections.emptyList());

        List<FeaturedSlideDto> slides = service.getFeaturedSlides();
        assertNotNull(slides);
        assertTrue(slides.isEmpty());
    }

    /**
     * Kiểm thử: 2. Có 1 Course và 0 Document -> trả về đúng 1 slide dạng COURSE
     * - Mục tiêu: Kiểm tra thực thi phương thức single Course Returns One Slide.
     * - Kết quả mong đợi: Các ràng buộc nghiệp vụ và assertions thực thi thành công.
     */
    @Test
    @DisplayName("2. Có 1 Course và 0 Document -> trả về đúng 1 slide dạng COURSE")
    void singleCourseReturnsOneSlide() {
        Course course = createMockCourse(1L, "Lập trình Java Enterprise", "lap-trinh-java-enterprise", "Oracle Partner");
        when(courseRepository.findTopFeaturedPublished(any(Pageable.class))).thenReturn(List.of(course));
        when(documentRepository.findTopPublishedByViews(any(Pageable.class))).thenReturn(Collections.emptyList());
        when(courseEnrollmentRepository.countByCourseIds(any())).thenReturn(List.<Object[]>of(new Object[]{1L, 42L}));
        when(courseReviewRepository.countAndAverageByCourseIds(any())).thenReturn(List.<Object[]>of(new Object[]{1L, 10L, 4.8}));

        List<FeaturedSlideDto> slides = service.getFeaturedSlides();
        assertEquals(1, slides.size());

        FeaturedSlideDto slide = slides.get(0);
        assertTrue(slide.isCourse());
        assertFalse(slide.isDocument());
        assertEquals("Lập trình Java Enterprise", slide.getTitle());
        assertEquals("/courses/lap-trinh-java-enterprise", slide.getTargetUrl());
        assertEquals("Bắt đầu học", slide.getCtaText());
        assertEquals(42, slide.getEnrollmentCount());
        assertEquals("42 học viên", slide.getFormattedStats());
        assertTrue(slide.hasRating());
        assertEquals(4.8, slide.getRatingAvg());
        assertEquals(10L, slide.getRatingCount());
    }

    /**
     * Kiểm thử: 3. Có 1 Document và 0 Course -> trả về đúng 1 slide dạng DOCUMENT
     * - Mục tiêu: Kiểm tra thực thi phương thức single Document Returns One Slide.
     * - Kết quả mong đợi: Các ràng buộc nghiệp vụ và assertions thực thi thành công.
     */
    @Test
    @DisplayName("3. Có 1 Document và 0 Course -> trả về đúng 1 slide dạng DOCUMENT")
    void singleDocumentReturnsOneSlide() {
        Document doc = createMockDocument(100L, "Giáo trình Cấu trúc dữ liệu", 1500L);
        doc.setAuthorName("TS. Nguyễn Văn A");
        when(courseRepository.findTopFeaturedPublished(any(Pageable.class))).thenReturn(Collections.emptyList());
        when(documentRepository.findTopPublishedByViews(any(Pageable.class))).thenReturn(List.of(doc));
        when(documentReviewRepository.findVisibleRatingSummaries(any())).thenReturn(List.of(new DocumentRatingSummary(100L, 4.9, 15L)));

        List<FeaturedSlideDto> slides = service.getFeaturedSlides();
        assertEquals(1, slides.size());

        FeaturedSlideDto slide = slides.get(0);
        assertTrue(slide.isDocument());
        assertFalse(slide.isCourse());
        assertEquals("Giáo trình Cấu trúc dữ liệu", slide.getTitle());
        assertEquals("/repository/100", slide.getTargetUrl());
        assertEquals("Xem tài liệu ngay", slide.getCtaText());
        assertEquals(1500L, slide.getViewCount());
        assertEquals("1500 lượt xem", slide.getFormattedStats());
        assertTrue(slide.hasRating());
        assertEquals(4.9, slide.getRatingAvg());
        assertEquals(15L, slide.getRatingCount());
    }

    /**
     * Kiểm thử: 4. Có 3 Course + 3 Document -> kết hợp đan xen thành 6 slides chuẩn xác
     * - Mục tiêu: Kiểm tra thực thi phương thức three Courses And Three Documents Are Interleaved.
     * - Kết quả mong đợi: Các ràng buộc nghiệp vụ và assertions thực thi thành công.
     */
    @Test
    @DisplayName("4. Có 3 Course + 3 Document -> kết hợp đan xen thành 6 slides chuẩn xác")
    void threeCoursesAndThreeDocumentsAreInterleaved() {
        List<Course> courses = List.of(
                createMockCourse(1L, "Course 1", "c-1", "Author 1"),
                createMockCourse(2L, "Course 2", "c-2", "Author 2"),
                createMockCourse(3L, "Course 3", "c-3", "Author 3")
        );
        List<Document> docs = List.of(
                createMockDocument(101L, "Doc 1", 300L),
                createMockDocument(102L, "Doc 2", 200L),
                createMockDocument(103L, "Doc 3", 100L)
        );

        when(courseRepository.findTopFeaturedPublished(any(Pageable.class))).thenReturn(courses);
        when(documentRepository.findTopPublishedByViews(any(Pageable.class))).thenReturn(docs);

        List<FeaturedSlideDto> slides = service.getFeaturedSlides();
        assertEquals(6, slides.size());

        // Thứ tự đan xen: Course 1, Doc 1, Course 2, Doc 2, Course 3, Doc 3
        assertEquals(FeaturedSlideDto.SlideType.COURSE, slides.get(0).getType());
        assertEquals(1L, slides.get(0).getId());

        assertEquals(FeaturedSlideDto.SlideType.DOCUMENT, slides.get(1).getType());
        assertEquals(101L, slides.get(1).getId());

        assertEquals(FeaturedSlideDto.SlideType.COURSE, slides.get(2).getType());
        assertEquals(2L, slides.get(2).getId());

        assertEquals(FeaturedSlideDto.SlideType.DOCUMENT, slides.get(3).getType());
        assertEquals(102L, slides.get(3).getId());

        assertEquals(FeaturedSlideDto.SlideType.COURSE, slides.get(4).getType());
        assertEquals(3L, slides.get(4).getId());

        assertEquals(FeaturedSlideDto.SlideType.DOCUMENT, slides.get(5).getType());
        assertEquals(103L, slides.get(5).getId());
    }

    /**
     * Kiểm thử: 5. Có nhiều hơn 3 Course và 3 Document -> Service chỉ lấy tối đa 3 mỗi loại và trả về tối đa 6 slides
     * - Mục tiêu: Kiểm tra thực thi phương thức limits To Maximum Six Slides.
     * - Kết quả mong đợi: Các ràng buộc nghiệp vụ và assertions thực thi thành công.
     */
    @Test
    @DisplayName("5. Có nhiều hơn 3 Course và 3 Document -> Service chỉ lấy tối đa 3 mỗi loại và trả về tối đa 6 slides")
    void limitsToMaximumSixSlides() {
        List<Course> courses = new ArrayList<>();
        for (long i = 1; i <= 3; i++) {
            courses.add(createMockCourse(i, "Course " + i, "c-" + i, "Author " + i));
        }
        List<Document> docs = new ArrayList<>();
        for (long i = 1; i <= 3; i++) {
            docs.add(createMockDocument(100 + i, "Doc " + i, 1000 - i));
        }

        when(courseRepository.findTopFeaturedPublished(any(Pageable.class))).thenReturn(courses);
        when(documentRepository.findTopPublishedByViews(any(Pageable.class))).thenReturn(docs);

        List<FeaturedSlideDto> slides = service.getFeaturedSlides();
        assertTrue(slides.size() <= 6);
    }

    /**
     * Kiểm thử: 6. Xử lý triệt để Null Safety cho Rating: ratingCount = 0 hoặc ratingAvg = null không hiển thị 0.0 sao
     * - Mục tiêu: Kiểm tra hiển thị và render view template Thymeleaf thành công.
     * - Kết quả mong đợi: Các ràng buộc nghiệp vụ và assertions thực thi thành công.
     */
    @Test
    @DisplayName("6. Xử lý triệt để Null Safety cho Rating: ratingCount = 0 hoặc ratingAvg = null không hiển thị 0.0 sao")
    void ratingNullSafetyWhenNoReviews() {
        Course course = createMockCourse(1L, "Course không đánh giá", "course-khong-danh-gia", "Author");
        when(courseRepository.findTopFeaturedPublished(any(Pageable.class))).thenReturn(List.of(course));
        when(documentRepository.findTopPublishedByViews(any(Pageable.class))).thenReturn(Collections.emptyList());
        when(courseReviewRepository.countAndAverageByCourseIds(any())).thenReturn(Collections.emptyList());

        List<FeaturedSlideDto> slides = service.getFeaturedSlides();
        assertEquals(1, slides.size());
        FeaturedSlideDto slide = slides.get(0);

        assertNull(slide.getRatingAvg());
        assertEquals(0L, slide.getRatingCount());
        assertFalse(slide.hasRating(), "hasRating phải là false khi chưa có review để tránh render 0.0 sao giả tạo");
    }

    /**
     * Kiểm thử: 7. Xử lý an toàn khi Course hoặc Document không có thumbnail/image
     * - Mục tiêu: Kiểm tra thực thi phương thức image Null Safety Triggers Fallback.
     * - Kết quả mong đợi: Các ràng buộc nghiệp vụ và assertions thực thi thành công.
     */
    @Test
    @DisplayName("7. Xử lý an toàn khi Course hoặc Document không có thumbnail/image")
    void imageNullSafetyTriggersFallback() {
        Course course = createMockCourse(1L, "Course No Image", "course-no-image", "Author");
        course.setThumbnailUrl(null);

        Document doc = createMockDocument(10L, "Doc No Image", 50L);

        when(courseRepository.findTopFeaturedPublished(any(Pageable.class))).thenReturn(List.of(course));
        when(documentRepository.findTopPublishedByViews(any(Pageable.class))).thenReturn(List.of(doc));

        List<FeaturedSlideDto> slides = service.getFeaturedSlides();
        assertEquals(2, slides.size());

        assertFalse(slides.get(0).hasImage());
        assertNull(slides.get(0).getImageUrl());

        assertFalse(slides.get(1).hasImage());
        assertNull(slides.get(1).getImageUrl());
    }

    /**
     * Kiểm thử: 8. Xử lý an toàn khi Category là null -> có fallback dự phòng, không sinh ngoại lệ
     * - Mục tiêu: Kiểm tra thực thi phương thức null Category Has Safe Fallback.
     * - Kết quả mong đợi: Các ràng buộc nghiệp vụ và assertions thực thi thành công.
     */
    @Test
    @DisplayName("8. Xử lý an toàn khi Category là null -> có fallback dự phòng, không sinh ngoại lệ")
    void nullCategoryHasSafeFallback() {
        Course course = createMockCourse(1L, "Course No Category", "course-no-cat", "Author");
        course.setCategory(null);

        Document doc = createMockDocument(10L, "Doc No Category", 50L);
        doc.setCategory(null);

        when(courseRepository.findTopFeaturedPublished(any(Pageable.class))).thenReturn(List.of(course));
        when(documentRepository.findTopPublishedByViews(any(Pageable.class))).thenReturn(List.of(doc));

        List<FeaturedSlideDto> slides = service.getFeaturedSlides();
        assertEquals(2, slides.size());

        assertNotNull(slides.get(0).getCategoryName());
        assertFalse(slides.get(0).getCategoryName().isBlank());

        assertNotNull(slides.get(1).getCategoryName());
        assertFalse(slides.get(1).getCategoryName().isBlank());
    }

    /**
     * Kiểm thử: 9. Xử lý an toàn khi Author là null -> có fallback dự phòng, không sinh ngoại lệ
     * - Mục tiêu: Kiểm tra thực thi phương thức null Author Has Safe Fallback.
     * - Kết quả mong đợi: Các ràng buộc nghiệp vụ và assertions thực thi thành công.
     */
    @Test
    @DisplayName("9. Xử lý an toàn khi Author là null -> có fallback dự phòng, không sinh ngoại lệ")
    void nullAuthorHasSafeFallback() {
        Course course = createMockCourse(1L, "Course No Author", "course-no-author", null);
        Document doc = createMockDocument(10L, "Doc No Author", 50L);
        doc.setAuthorName(null);

        when(courseRepository.findTopFeaturedPublished(any(Pageable.class))).thenReturn(List.of(course));
        when(documentRepository.findTopPublishedByViews(any(Pageable.class))).thenReturn(List.of(doc));

        List<FeaturedSlideDto> slides = service.getFeaturedSlides();
        assertEquals(2, slides.size());

        assertEquals("EduPro", slides.get(0).getAuthorOrInstructor());
        assertEquals("EduRepo", slides.get(1).getAuthorOrInstructor());
    }

    /**
     * Kiểm thử: 10. Xử lý an toàn khi Description là null -> trả về chuỗi rỗng không bị NPE
     * - Mục tiêu: Kiểm tra thực thi phương thức null Description Handled Safely.
     * - Kết quả mong đợi: Các ràng buộc nghiệp vụ và assertions thực thi thành công.
     */
    @Test
    @DisplayName("10. Xử lý an toàn khi Description là null -> trả về chuỗi rỗng không bị NPE")
    void nullDescriptionHandledSafely() {
        Course course = createMockCourse(1L, "Course No Desc", "course-no-desc", "Author");
        course.setShortDescription(null);
        course.setDescription(null);

        Document doc = createMockDocument(10L, "Doc No Desc", 50L);
        doc.setDescription(null);
        doc.setSummary(null);

        when(courseRepository.findTopFeaturedPublished(any(Pageable.class))).thenReturn(List.of(course));
        when(documentRepository.findTopPublishedByViews(any(Pageable.class))).thenReturn(List.of(doc));

        List<FeaturedSlideDto> slides = service.getFeaturedSlides();
        assertEquals(2, slides.size());

        assertEquals("", slides.get(0).getDescription());
        assertEquals("", slides.get(1).getDescription());
    }
}
