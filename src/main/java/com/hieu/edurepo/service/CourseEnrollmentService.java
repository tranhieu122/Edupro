package com.hieu.edurepo.service;

import com.hieu.edurepo.entity.CourseEnrollment;

import java.util.List;
import java.util.Optional;

public interface CourseEnrollmentService {

    CourseEnrollment enroll(Long userId, Long courseId);

    boolean isEnrolled(Long userId, Long courseId);

    Optional<CourseEnrollment> findEnrollment(Long userId, Long courseId);

    CourseEnrollment getEnrollment(Long userId, Long courseId);

    List<CourseEnrollment> getUserEnrollments(Long userId);

    long countEnrollmentsByCourseId(Long courseId);
}
