package com.hieu.edurepo.service.impl;

import com.hieu.edurepo.dto.CourseReviewForm;
import com.hieu.edurepo.dto.CourseReviewStatsDto;
import com.hieu.edurepo.entity.Course;
import com.hieu.edurepo.entity.CourseReview;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.exception.ResourceNotFoundException;
import com.hieu.edurepo.repository.CourseEnrollmentRepository;
import com.hieu.edurepo.repository.CourseRepository;
import com.hieu.edurepo.repository.CourseReviewRepository;
import com.hieu.edurepo.repository.UserRepository;
import com.hieu.edurepo.service.CourseReviewService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

@Service
@Transactional
public class CourseReviewServiceImpl implements CourseReviewService {

    private final CourseReviewRepository reviewRepository;
    private final CourseRepository courseRepository;
    private final CourseEnrollmentRepository enrollmentRepository;
    private final UserRepository userRepository;

    public CourseReviewServiceImpl(CourseReviewRepository reviewRepository,
                                  CourseRepository courseRepository,
                                  CourseEnrollmentRepository enrollmentRepository,
                                  UserRepository userRepository) {
        this.reviewRepository = reviewRepository;
        this.courseRepository = courseRepository;
        this.enrollmentRepository = enrollmentRepository;
        this.userRepository = userRepository;
    }

    @Override
    public CourseReview addOrUpdateReview(Long userId, Long courseId, CourseReviewForm form) {
        if (!enrollmentRepository.existsByUserIdAndCourseId(userId, courseId)) {
            throw new IllegalStateException("Chỉ học viên đã đăng ký khóa học mới có thể gửi đánh giá.");
        }

        Course course = courseRepository.findById(courseId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy khóa học ID: " + courseId));
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy người dùng ID: " + userId));

        Optional<CourseReview> existing = reviewRepository.findByCourseIdAndUserId(courseId, userId);
        CourseReview review;
        if (existing.isPresent()) {
            review = existing.get();
            review.setRating(Math.max(1, Math.min(5, form.getRating())));
            review.setComment(form.getComment());
        } else {
            review = new CourseReview(course, user, Math.max(1, Math.min(5, form.getRating())), form.getComment());
        }

        return reviewRepository.save(review);
    }

    @Override
    public void deleteReview(Long userId, Long courseId) {
        Optional<CourseReview> reviewOpt = reviewRepository.findByCourseIdAndUserId(courseId, userId);
        reviewOpt.ifPresent(reviewRepository::delete);
    }

    @Override
    public void deleteReviewById(Long reviewId, Long currentUserId, boolean isAdmin) {
        CourseReview review = reviewRepository.findById(reviewId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy đánh giá ID: " + reviewId));

        if (!isAdmin && !review.getUser().getId().equals(currentUserId)) {
            throw new AccessDeniedException("Bạn không có quyền xóa đánh giá này.");
        }

        reviewRepository.delete(review);
    }

    @Override
    @Transactional(readOnly = true)
    public CourseReviewStatsDto getReviewStats(Long courseId) {
        CourseReviewStatsDto stats = new CourseReviewStatsDto();
        long total = reviewRepository.countByCourseId(courseId);
        stats.setTotalReviews(total);

        // Khởi tạo mặc định số đếm bằng 0 cho tất cả các sao từ 1 đến 5
        for (int star = 1; star <= 5; star++) {
            stats.getCountByStar().put(star, 0L);
        }

        if (total > 0) {
            Double avg = reviewRepository.getAverageRating(courseId);
            if (avg != null) {
                stats.setAverageRating(Math.round(avg * 10.0) / 10.0);
            }

            boolean populated = false;
            try {
                List<Object[]> ratingCounts = reviewRepository.countReviewsGroupByRating(courseId);
                if (ratingCounts != null && !ratingCounts.isEmpty()) {
                    for (Object[] row : ratingCounts) {
                        Number ratingNum = (Number) row[0];
                        Number countNum = (Number) row[1];
                        if (ratingNum != null && countNum != null) {
                            int rating = ratingNum.intValue();
                            long count = countNum.longValue();
                            if (rating >= 1 && rating <= 5) {
                                stats.getCountByStar().put(rating, count);
                            }
                        }
                    }
                    populated = true;
                }
            } catch (Exception ignored) {}

            if (!populated) {
                for (int star = 5; star >= 1; star--) {
                    long count = reviewRepository.countByCourseIdAndRating(courseId, star);
                    stats.getCountByStar().put(star, count);
                }
            }
            stats.calculatePercentages();
        }

        return stats;
    }

    @Override
    @Transactional(readOnly = true)
    public Page<CourseReview> getReviews(Long courseId, Pageable pageable) {
        return reviewRepository.findByCourseId(courseId, pageable);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<CourseReview> getUserReview(Long userId, Long courseId) {
        if (userId == null || courseId == null) return Optional.empty();
        return reviewRepository.findByCourseIdAndUserId(courseId, userId);
    }
}
