package com.hieu.edurepo.service.impl;

import com.hieu.edurepo.dto.DocumentRatingSummary;
import com.hieu.edurepo.dto.FeaturedSlideDto;
import com.hieu.edurepo.entity.Course;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.repository.CourseEnrollmentRepository;
import com.hieu.edurepo.repository.CourseRepository;
import com.hieu.edurepo.repository.CourseReviewRepository;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.DocumentReviewRepository;
import com.hieu.edurepo.service.FeaturedContentService;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Triển khai nghiệp vụ tổng hợp Featured Content Showcase cho Trang chủ EduRepo.
 * <p>
 * Chiến lược:
 * 1. Truy vấn tối đa 3 Khóa học đã công bố có lượt ghi danh và đánh giá cao nhất.
 * 2. Truy vấn tối đa 3 Tài liệu đã công bố có lượt xem và tải về cao nhất.
 * 3. Tải trước các thực thể liên quan qua EntityGraph và truy vấn gom nhóm theo mảng ID
 *    để ngăn ngừa hoàn toàn vấn đề N+1 query.
 * 4. Xử lý triệt để Null Safety cho Rating, Author, Category, Description và Image.
 * 5. Kết hợp đan xen (Interleave) Khóa học và Tài liệu với số lượng từ 0 đến 6 slide,
 *    không tạo dữ liệu giả lập.
 */
@Service
@Transactional(readOnly = true)
public class FeaturedContentServiceImpl implements FeaturedContentService {

    private final CourseRepository courseRepository;
    private final DocumentRepository documentRepository;
    private final CourseEnrollmentRepository courseEnrollmentRepository;
    private final CourseReviewRepository courseReviewRepository;
    private final DocumentReviewRepository documentReviewRepository;

    public FeaturedContentServiceImpl(CourseRepository courseRepository,
                                      DocumentRepository documentRepository,
                                      CourseEnrollmentRepository courseEnrollmentRepository,
                                      CourseReviewRepository courseReviewRepository,
                                      DocumentReviewRepository documentReviewRepository) {
        this.courseRepository = courseRepository;
        this.documentRepository = documentRepository;
        this.courseEnrollmentRepository = courseEnrollmentRepository;
        this.courseReviewRepository = courseReviewRepository;
        this.documentReviewRepository = documentReviewRepository;
    }

    @Override
    public List<FeaturedSlideDto> getFeaturedSlides() {
        // 1. Tối đa 3 Khóa học PUBLISHED
        List<Course> courses = courseRepository.findTopFeaturedPublished(PageRequest.of(0, 3));

        // 2. Tối đa 3 Tài liệu PUBLISHED
        List<Document> documents = documentRepository.findTopPublishedByViews(PageRequest.of(0, 3));

        // 3. Nạp batch thống kê cho Khóa học (ngăn chặn N+1)
        Map<Long, Integer> enrollmentMap = new HashMap<>();
        Map<Long, RatingInfo> courseRatingMap = new HashMap<>();

        if (!courses.isEmpty()) {
            List<Long> courseIds = courses.stream().map(Course::getId).toList();

            List<Object[]> enrollmentResults = courseEnrollmentRepository.countByCourseIds(courseIds);
            for (Object[] row : enrollmentResults) {
                Long courseId = ((Number) row[0]).longValue();
                int count = ((Number) row[1]).intValue();
                enrollmentMap.put(courseId, count);
            }

            List<Object[]> reviewResults = courseReviewRepository.countAndAverageByCourseIds(courseIds);
            for (Object[] row : reviewResults) {
                Long courseId = ((Number) row[0]).longValue();
                long count = ((Number) row[1]).longValue();
                Double avg = row[2] != null ? ((Number) row[2]).doubleValue() : null;
                courseRatingMap.put(courseId, new RatingInfo(avg, count));
            }
        }

        // 4. Nạp batch thống kê cho Tài liệu (ngăn chặn N+1)
        Map<Long, DocumentRatingSummary> docRatingMap = new HashMap<>();
        if (!documents.isEmpty()) {
            List<Long> docIds = documents.stream().map(Document::getId).toList();
            List<DocumentRatingSummary> docSummaries = documentReviewRepository.findVisibleRatingSummaries(docIds);
            for (DocumentRatingSummary summary : docSummaries) {
                docRatingMap.put(summary.documentId(), summary);
            }
        }

        // 5. Chuyển đổi Khóa học sang FeaturedSlideDto với Null Safety
        List<FeaturedSlideDto> courseSlides = new ArrayList<>();
        for (Course c : courses) {
            RatingInfo rInfo = courseRatingMap.get(c.getId());
            Double ratingAvg = (rInfo != null && rInfo.count > 0 && rInfo.avg != null && rInfo.avg > 0.0)
                    ? Math.round(rInfo.avg * 10.0) / 10.0
                    : null;
            Long ratingCount = rInfo != null ? rInfo.count : 0L;

            int enrollments = enrollmentMap.getOrDefault(c.getId(), 0);

            String author = c.getAuthorName();
            if (author == null || author.isBlank()) {
                author = (c.getDepartment() != null && c.getDepartment().getName() != null && !c.getDepartment().getName().isBlank())
                        ? c.getDepartment().getName()
                        : "EduPro";
            }

            String category = (c.getCategory() != null && c.getCategory().getName() != null)
                    ? c.getCategory().getName()
                    : ((c.getDepartment() != null && c.getDepartment().getName() != null) ? c.getDepartment().getName() : "Khóa học trực tuyến");

            String desc = (c.getShortDescription() != null && !c.getShortDescription().isBlank())
                    ? c.getShortDescription()
                    : ((c.getDescription() != null && !c.getDescription().isBlank()) ? c.getDescription() : "");

            FeaturedSlideDto dto = new FeaturedSlideDto();
            dto.setId(c.getId());
            dto.setType(FeaturedSlideDto.SlideType.COURSE);
            dto.setBadgeText(c.isSpecialization() ? "Chuyên ngành" : "Khóa học trực tuyến");
            dto.setTitle(c.getTitle());
            dto.setDescription(desc);
            dto.setAuthorOrInstructor(author);
            dto.setCategoryName(category);
            dto.setViewCount(null);
            dto.setEnrollmentCount(enrollments);
            dto.setRatingAvg(ratingAvg);
            dto.setRatingCount(ratingCount);
            dto.setTargetUrl("/courses/" + c.getSlug());
            dto.setImageUrl(c.getThumbnailUrl());
            dto.setFeaturedTag(c.isNewRelease() ? "MỚI RA MẮT" : "KHÓA HỌC HÀNG ĐẦU");
            courseSlides.add(dto);
        }

        // 6. Chuyển đổi Tài liệu sang FeaturedSlideDto với Null Safety
        List<FeaturedSlideDto> documentSlides = new ArrayList<>();
        for (Document d : documents) {
            DocumentRatingSummary summary = docRatingMap.get(d.getId());
            Double ratingAvg = (summary != null && summary.reviewCount() > 0 && summary.averageRating() > 0.0)
                    ? Math.round(summary.averageRating() * 10.0) / 10.0
                    : null;
            Long ratingCount = summary != null ? summary.reviewCount() : 0L;

            String author = d.getAuthorName();
            if (author == null || author.isBlank()) {
                author = (d.getCreatedBy() != null && d.getCreatedBy().getFullName() != null && !d.getCreatedBy().getFullName().isBlank())
                        ? d.getCreatedBy().getFullName()
                        : ((d.getDepartment() != null && d.getDepartment().getName() != null) ? d.getDepartment().getName() : "EduRepo");
            }

            String category = (d.getCategory() != null && d.getCategory().getName() != null)
                    ? d.getCategory().getName()
                    : ((d.getDepartment() != null && d.getDepartment().getName() != null) ? d.getDepartment().getName() : "Tài liệu học thuật");

            String desc = (d.getDescription() != null && !d.getDescription().isBlank())
                    ? d.getDescription()
                    : ((d.getSummary() != null && !d.getSummary().isBlank()) ? d.getSummary() : "");

            String badge = d.getLearningResourceType() != null ? d.getLearningResourceType().getLabel() : "Tài liệu số";

            FeaturedSlideDto dto = new FeaturedSlideDto();
            dto.setId(d.getId());
            dto.setType(FeaturedSlideDto.SlideType.DOCUMENT);
            dto.setBadgeText(badge);
            dto.setTitle(d.getTitle());
            dto.setDescription(desc);
            dto.setAuthorOrInstructor(author);
            dto.setCategoryName(category);
            dto.setViewCount(d.getViewCount());
            dto.setEnrollmentCount(null);
            dto.setRatingAvg(ratingAvg);
            dto.setRatingCount(ratingCount);
            dto.setTargetUrl("/repository/" + d.getId());
            dto.setImageUrl(null); // Document tận dụng fallback UI phong cách EduRepo
            dto.setFeaturedTag("TÀI LIỆU NỔI BẬT");
            documentSlides.add(dto);
        }

        // 7. Kết hợp đan xen: Course 1, Document 1, Course 2, Document 2, Course 3, Document 3
        List<FeaturedSlideDto> result = new ArrayList<>();
        int max = Math.max(courseSlides.size(), documentSlides.size());
        for (int i = 0; i < max; i++) {
            if (i < courseSlides.size()) {
                result.add(courseSlides.get(i));
            }
            if (i < documentSlides.size()) {
                result.add(documentSlides.get(i));
            }
        }

        return result;
    }

    private record RatingInfo(Double avg, long count) {}
}
