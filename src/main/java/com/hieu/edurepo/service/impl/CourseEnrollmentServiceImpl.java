package com.hieu.edurepo.service.impl;

import com.hieu.edurepo.entity.Course;
import com.hieu.edurepo.entity.CourseEnrollment;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.EnrollmentStatus;
import com.hieu.edurepo.exception.ResourceNotFoundException;
import com.hieu.edurepo.repository.CourseEnrollmentRepository;
import com.hieu.edurepo.repository.CourseRepository;
import com.hieu.edurepo.repository.UserRepository;
import com.hieu.edurepo.service.CourseEnrollmentService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Service
@Transactional
public class CourseEnrollmentServiceImpl implements CourseEnrollmentService {

    private final CourseEnrollmentRepository enrollmentRepository;
    private final CourseRepository courseRepository;
    private final UserRepository userRepository;

    public CourseEnrollmentServiceImpl(CourseEnrollmentRepository enrollmentRepository,
                                       CourseRepository courseRepository,
                                       UserRepository userRepository) {
        this.enrollmentRepository = enrollmentRepository;
        this.courseRepository = courseRepository;
        this.userRepository = userRepository;
    }

    @Override
    public CourseEnrollment enroll(Long userId, Long courseId) {
        Optional<CourseEnrollment> existing = enrollmentRepository.findByUserIdAndCourseId(userId, courseId);
        if (existing.isPresent()) {
            return existing.get();
        }

        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy người dùng ID: " + userId));
        Course course = courseRepository.findById(courseId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy khóa học ID: " + courseId));

        CourseEnrollment enrollment = new CourseEnrollment(user, course);
        enrollment.setEnrolledAt(LocalDateTime.now());
        enrollment.setStatus(EnrollmentStatus.ACTIVE);

        return enrollmentRepository.save(enrollment);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isEnrolled(Long userId, Long courseId) {
        if (userId == null || courseId == null) return false;
        return enrollmentRepository.existsByUserIdAndCourseId(userId, courseId);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<CourseEnrollment> findEnrollment(Long userId, Long courseId) {
        if (userId == null || courseId == null) return Optional.empty();
        return enrollmentRepository.findByUserIdAndCourseId(userId, courseId);
    }

    @Override
    @Transactional(readOnly = true)
    public CourseEnrollment getEnrollment(Long userId, Long courseId) {
        return findEnrollment(userId, courseId)
                .orElseThrow(() -> new ResourceNotFoundException("Chưa đăng ký khóa học này"));
    }

    @Override
    @Transactional(readOnly = true)
    public List<CourseEnrollment> getUserEnrollments(Long userId) {
        return enrollmentRepository.findByUserIdOrderByEnrolledAtDesc(userId);
    }

    @Override
    @Transactional(readOnly = true)
    public long countEnrollmentsByCourseId(Long courseId) {
        return enrollmentRepository.countByCourseId(courseId);
    }
}
