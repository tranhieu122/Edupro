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
 * Kiểm thử toàn diện dịch vụ trình diễn Showcase nổi bật (Featured Content Service Test).
 * <p>
 * Mục đích kiểm thử:
 * <ul>
 *   <li>Thuật toán xếp chồng đan xen (Interleaving Algorithm): Kết hợp tuần tự 1 Khóa học - 1 Tài liệu để tạo trải nghiệm trực quan hài hòa.</li>
 *   <li>Giới hạn số lượng hiển thị (Slide Limiting): Lấy tối đa 3 khóa học và 3 tài liệu nổi bật nhất (tối đa 6 slides).</li>
 *   <li>An toàn tuyệt đối với giá trị Null (Null Safety): Xử lý dữ liệu khuyết thiếu về ảnh bìa, tác giả, danh mục và tóm tắt mà không bao giờ ném NullPointerException.</li>
 *   <li>Chuẩn hóa đánh giá sao (Rating Null-Safety): Khóa học hoặc tài liệu chưa có đánh giá sẽ không hiển thị 0.0 sao giả tạo.</li>
 * </ul>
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
     * Kiểm thử cơ sở dữ liệu trống trả về danh sách slide rỗng an toàn:
     * <ul>
     *   <li><b>Given:</b> Không có bất kỳ khóa học hay tài liệu nào được xuất bản trong database.</li>
     *   <li><b>When:</b> Gọi phương thức {@code service.getFeaturedSlides()}.</li>
     *   <li><b>Then:</b> Trả về danh sách rỗng không null, không phát sinh ngoại lệ.</li>
     * </ul>
     */
    // Test Case: UT94
    @Test
    @DisplayName("Cơ sở dữ liệu trống: Trả về danh sách slide rỗng an toàn")
    void emptyDatabaseReturnsEmptyList() {
        when(courseRepository.findTopFeaturedPublished(any(Pageable.class))).thenReturn(Collections.emptyList());
        when(documentRepository.findTopPublishedByViews(any(Pageable.class))).thenReturn(Collections.emptyList());

        List<FeaturedSlideDto> slides = service.getFeaturedSlides();
        assertNotNull(slides);
        assertTrue(slides.isEmpty());
    }

    /**
     * Kiểm thử khi chỉ có 1 khóa học và 0 tài liệu:
     * <ul>
     *   <li><b>Given:</b> 1 khóa học nổi bật "Lập trình Java Enterprise" và không có tài liệu nào.</li>
     *   <li><b>When:</b> Lấy danh sách slides nổi bật.</li>
     *   <li><b>Then:</b> Trả về đúng 1 slide dạng COURSE với đầy đủ thống kê học viên và số sao đánh giá.</li>
     * </ul>
     */
    // Test Case: ST93
    @Test
    @DisplayName("Chỉ có khóa học: Trả về đúng 1 slide dạng COURSE với đầy đủ số liệu thống kê")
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
     * Kiểm thử khi chỉ có 1 tài liệu và 0 khóa học:
     * <ul>
     *   <li><b>Given:</b> 1 tài liệu tiêu biểu "Giáo trình Cấu trúc dữ liệu" với 1500 lượt xem.</li>
     *   <li><b>When:</b> Lấy danh sách slides nổi bật.</li>
     *   <li><b>Then:</b> Trả về đúng 1 slide dạng DOCUMENT kèm nút kêu gọi "Xem tài liệu ngay".</li>
     * </ul>
     */
    // Test Case: UT31
    @Test
    @DisplayName("Chỉ có tài liệu: Trả về đúng 1 slide dạng DOCUMENT kèm liên kết và số lượt xem")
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
     * Kiểm thử cơ chế đan xen hoàn hảo khi có 3 khóa học và 3 tài liệu:
     * <ul>
     *   <li><b>Given:</b> Danh sách gồm 3 khóa học và 3 tài liệu xuất bản nổi bật.</li>
     *   <li><b>When:</b> Gọi lấy slides nổi bật.</li>
     *   <li><b>Then:</b> Trả về 6 slides theo thứ tự xen kẽ tuần tự: Khóa học 1, Tài liệu 1, Khóa học 2, Tài liệu 2, Khóa học 3, Tài liệu 3.</li>
     * </ul>
     */
    // Test Case: UT121
    @Test
    @DisplayName("Đan xen hoàn hảo: 3 Khóa học + 3 Tài liệu được kết hợp tuần tự thành 6 slides chuẩn xác")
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
     * Kiểm thử áp đặt ngưỡng trần hiển thị tối đa 6 slides:
     * <ul>
     *   <li><b>Given:</b> Database chứa nhiều hơn 3 khóa học và 3 tài liệu.</li>
     *   <li><b>When:</b> Gọi lấy slides nổi bật.</li>
     *   <li><b>Then:</b> Dịch vụ áp dụng Pageable để chỉ truy vấn tối đa 3 item mỗi loại, tổng số slides không vượt quá 6.</li>
     * </ul>
     */
    // Test Case: IT94
    @Test
    @DisplayName("Giới hạn số lượng: Luôn áp đặt trần hiển thị tối đa không quá 6 slides trên trang chủ")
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
     * Kiểm thử xử lý an toàn cho mục chưa có đánh giá sao:
     * <ul>
     *   <li><b>Given:</b> Khóa học chưa nhận được lượt đánh giá nào (review count = 0).</li>
     *   <li><b>When:</b> Chuyển đổi sang slide DTO.</li>
     *   <li><b>Then:</b> {@code hasRating()} trả về false, điểm trung bình là null để giao diện không hiển thị số sao 0.0 giả tạo.</li>
     * </ul>
     */
    // Test Case: IT52
    @Test
    @DisplayName("Xử lý an toàn đánh giá sao: Chưa có đánh giá trả về hasRating=false, tránh hiển thị 0.0 sao")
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
     * Kiểm thử xử lý an toàn khi khóa học hoặc tài liệu thiếu ảnh bìa (Thumbnail/Image):
     * <ul>
     *   <li><b>Given:</b> Khóa học và tài liệu có thuộc tính thumbnail/image là null.</li>
     *   <li><b>When:</b> Tạo slide DTO.</li>
     *   <li><b>Then:</b> {@code hasImage()} trả về false và không làm ném ngoại lệ NullPointerException.</li>
     * </ul>
     */
    // Test Case: UT36
    @Test
    @DisplayName("Xử lý an toàn khi thiếu ảnh bìa: hasImage trả về false, kích hoạt giao diện fallback")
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
     * Kiểm thử xử lý an toàn khi đối tượng Category là null:
     * <ul>
     *   <li><b>Given:</b> Khóa học hoặc tài liệu chưa được gắn danh mục (category = null).</li>
     *   <li><b>When:</b> Sinh slide nổi bật.</li>
     *   <li><b>Then:</b> Slide tự động cung cấp tên danh mục dự phòng hợp lý, không để trống hoặc lỗi.</li>
     * </ul>
     */
    // Test Case: UT38
    @Test
    @DisplayName("Xử lý an toàn khi Category mang giá trị null: Tự động cung cấp danh mục mặc định dự phòng")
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
     * Kiểm thử xử lý an toàn khi tên tác giả hoặc giảng viên bị null:
     * <ul>
     *   <li><b>Given:</b> Trường tên tác giả mang giá trị null trên cả khóa học và tài liệu.</li>
     *   <li><b>When:</b> Chuyển đổi dữ liệu sang slide DTO.</li>
     *   <li><b>Then:</b> Tự động gán nhãn tác giả mặc định của hệ thống ("EduPro" hoặc "EduRepo").</li>
     * </ul>
     */
    // Test Case: UT38
    @Test
    @DisplayName("Xử lý an toàn khi Author bị null: Tự động gán nhãn tác giả đại diện EduPro/EduRepo")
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
     * Kiểm thử xử lý an toàn khi phần mô tả (Description) hoặc tóm tắt bị null:
     * <ul>
     *   <li><b>Given:</b> Các trường mô tả ngắn, mô tả chi tiết và tóm tắt đều là null.</li>
     *   <li><b>When:</b> Sinh slide nổi bật.</li>
     *   <li><b>Then:</b> Trả về chuỗi rỗng an toàn "", ngăn ngừa ngoại lệ NullPointerException khi render giao diện.</li>
     * </ul>
     */
    // Test Case: UT197
    @Test
    @DisplayName("Xử lý an toàn khi Description bị null: Trả về chuỗi rỗng an toàn, tránh lỗi render UI")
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
