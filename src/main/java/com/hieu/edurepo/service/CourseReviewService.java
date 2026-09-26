package com.hieu.edurepo.service;

import com.hieu.edurepo.dto.CourseReviewForm;
import com.hieu.edurepo.dto.CourseReviewStatsDto;
import com.hieu.edurepo.entity.CourseReview;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.util.Optional;

public interface CourseReviewService {

    CourseReview addOrUpdateReview(Long userId, Long courseId, CourseReviewForm form);

    void deleteReview(Long userId, Long courseId);

    void deleteReviewById(Long reviewId, Long currentUserId, boolean isAdmin);

    CourseReviewStatsDto getReviewStats(Long courseId);

    Page<CourseReview> getReviews(Long courseId, Pageable pageable);

    Optional<CourseReview> getUserReview(Long userId, Long courseId);
}
