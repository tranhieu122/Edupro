package com.hieu.edurepo.service.impl;

import com.hieu.edurepo.dto.CourseProgressDto;
import com.hieu.edurepo.dto.LessonItemDto;
import com.hieu.edurepo.dto.ModuleProgressDto;
import com.hieu.edurepo.dto.WeeklyGoalDto;
import com.hieu.edurepo.entity.Course;
import com.hieu.edurepo.entity.CourseEnrollment;
import com.hieu.edurepo.entity.CourseLesson;
import com.hieu.edurepo.entity.CourseModule;
import com.hieu.edurepo.entity.LessonProgress;
import com.hieu.edurepo.enums.EnrollmentStatus;
import com.hieu.edurepo.enums.ProgressStatus;
import com.hieu.edurepo.exception.ResourceNotFoundException;
import com.hieu.edurepo.repository.CourseEnrollmentRepository;
import com.hieu.edurepo.repository.CourseLessonRepository;
import com.hieu.edurepo.repository.CourseModuleRepository;
import com.hieu.edurepo.repository.CourseRepository;
import com.hieu.edurepo.repository.LessonProgressRepository;
import com.hieu.edurepo.service.CourseProgressService;
import com.hieu.edurepo.service.StudyActivityService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
@Transactional
public class CourseProgressServiceImpl implements CourseProgressService {

    private final CourseRepository courseRepository;
    private final CourseModuleRepository moduleRepository;
    private final CourseLessonRepository lessonRepository;
    private final CourseEnrollmentRepository enrollmentRepository;
    private final LessonProgressRepository progressRepository;
    private final StudyActivityService studyActivityService;

    public CourseProgressServiceImpl(CourseRepository courseRepository,
                                    CourseModuleRepository moduleRepository,
                                    CourseLessonRepository lessonRepository,
                                    CourseEnrollmentRepository enrollmentRepository,
                                    LessonProgressRepository progressRepository,
                                    StudyActivityService studyActivityService) {
        this.courseRepository = courseRepository;
        this.moduleRepository = moduleRepository;
        this.lessonRepository = lessonRepository;
        this.enrollmentRepository = enrollmentRepository;
        this.progressRepository = progressRepository;
        this.studyActivityService = studyActivityService;
    }

    @Override
    @Transactional(readOnly = true)
    public CourseProgressDto getCourseProgress(Long userId, Long courseId, Long currentLessonId) {
        Course course = courseRepository.findById(courseId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy khóa học ID: " + courseId));

        CourseProgressDto progressDto = new CourseProgressDto();
        progressDto.setCourseId(course.getId());
        progressDto.setCourseTitle(course.getTitle());
        progressDto.setCourseSlug(course.getSlug());

        List<CourseModule> modules = moduleRepository.findByCourseIdOrderByDisplayOrderAsc(courseId);

        // Map lessonId -> isCompleted
        Map<Long, Boolean> completedMap = new HashMap<>();
        if (userId != null) {
            Optional<CourseEnrollment> enrollmentOpt = enrollmentRepository.findByUserIdAndCourseId(userId, courseId);
            if (enrollmentOpt.isPresent()) {
                List<LessonProgress> progressList = progressRepository.findByEnrollmentId(enrollmentOpt.get().getId());
                for (LessonProgress p : progressList) {
                    if (p.isCompleted()) {
                        completedMap.put(p.getLesson().getId(), true);
                    }
                }
            }
        }

        int totalCourseLessons = 0;
        int completedCourseLessons = 0;
        Long nextUnfinishedId = null;

        List<ModuleProgressDto> moduleProgressList = new ArrayList<>();

        for (CourseModule mod : modules) {
            ModuleProgressDto modDto = new ModuleProgressDto();
            modDto.setModuleId(mod.getId());
            modDto.setTitle(mod.getTitle());
            modDto.setDescription(mod.getDescription());

            List<CourseLesson> lessons = (mod.getLessons() != null && !mod.getLessons().isEmpty())
                    ? mod.getLessons()
                    : lessonRepository.findByModuleIdOrderByDisplayOrderAsc(mod.getId());
            int modTotal = lessons.size();
            int modCompleted = 0;
            boolean containsCurrent = false;

            List<LessonItemDto> lessonDtos = new ArrayList<>();
            for (CourseLesson l : lessons) {
                totalCourseLessons++;
                boolean isDone = completedMap.getOrDefault(l.getId(), false);
                if (isDone) {
                    modCompleted++;
                    completedCourseLessons++;
                } else if (nextUnfinishedId == null) {
                    nextUnfinishedId = l.getId();
                }

                boolean isCur = currentLessonId != null && currentLessonId.equals(l.getId());
                if (isCur) containsCurrent = true;

                LessonItemDto lDto = new LessonItemDto();
                lDto.setId(l.getId());
                lDto.setModuleId(mod.getId());
                lDto.setTitle(l.getTitle());
                lDto.setLessonType(l.getLessonType());
                lDto.setDurationMinutes(l.getDurationMinutes());
                lDto.setCompleted(isDone);
                lDto.setCurrent(isCur);
                lDto.setPreviewAllowed(l.isPreviewAllowed());
                lDto.setDisplayOrder(l.getDisplayOrder());
                lessonDtos.add(lDto);
            }

            modDto.setTotalLessons(modTotal);
            modDto.setCompletedLessons(modCompleted);
            int modPct = modTotal > 0 ? (int) Math.round(((double) modCompleted / modTotal) * 100.0) : 0;
            modDto.setModulePercent(modPct);
            modDto.setCompleted(modTotal > 0 && modCompleted == modTotal);
            modDto.setActiveModule(containsCurrent);
            modDto.setLessons(lessonDtos);

            moduleProgressList.add(modDto);
        }

        progressDto.setTotalLessons(totalCourseLessons);
        progressDto.setCompletedLessons(completedCourseLessons);
        int coursePct = totalCourseLessons > 0 ? (int) Math.round(((double) completedCourseLessons / totalCourseLessons) * 100.0) : 0;
        progressDto.setCoursePercent(coursePct);
        progressDto.setCompleted(totalCourseLessons > 0 && completedCourseLessons == totalCourseLessons);
        progressDto.setModuleProgressList(moduleProgressList);
        progressDto.setNextLessonId(nextUnfinishedId);

        // Weekly goal calculation
        if (userId != null) {
            WeeklyGoalDto weeklyGoal = studyActivityService.getWeeklyGoal(userId, courseId);
            progressDto.setWeeklyGoal(weeklyGoal);
        }

        return progressDto;
    }

    @Override
    public LessonProgress markLessonComplete(Long userId, Long courseId, Long lessonId) {
        CourseEnrollment enrollment = enrollmentRepository.findByUserIdAndCourseId(userId, courseId)
                .orElseThrow(() -> new ResourceNotFoundException("Người dùng chưa đăng ký khóa học này"));

        CourseLesson lesson = lessonRepository.findById(lessonId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy bài học ID: " + lessonId));

        LessonProgress progress = progressRepository.findByEnrollmentIdAndLessonId(enrollment.getId(), lessonId)
                .orElseGet(() -> new LessonProgress(enrollment, lesson));

        // Kiểm tra tính Idempotent: Nếu bài học đã hoàn thành trước đó, trả về ngay lập tức
        // Tránh trùng lặp hoạt động học tập và không ghi đè thời gian hoàn thành
        if (progress.isCompleted()) {
            return progress;
        }

        progress.markCompleted();
        progress = progressRepository.save(progress);

        // Check if all lessons in course are completed
        long totalCourseLessons = lessonRepository.countByCourseId(courseId);
        long completedCount = progressRepository.countByEnrollmentIdAndCompletedTrue(enrollment.getId());
        if (totalCourseLessons > 0 && completedCount >= totalCourseLessons) {
            enrollment.setStatus(EnrollmentStatus.COMPLETED);
            enrollment.setCompletedAt(LocalDateTime.now());
            enrollmentRepository.save(enrollment);
        }

        // Record study activity một lần duy nhất cho lượt hoàn thành bài học
        studyActivityService.recordStudyActivity(userId, courseId, Math.max(5, lesson.getDurationMinutes()));

        return progress;
    }

    @Override
    public LessonProgress unmarkLessonComplete(Long userId, Long courseId, Long lessonId) {
        CourseEnrollment enrollment = enrollmentRepository.findByUserIdAndCourseId(userId, courseId)
                .orElseThrow(() -> new ResourceNotFoundException("Người dùng chưa đăng ký khóa học này"));

        CourseLesson lesson = lessonRepository.findById(lessonId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy bài học ID: " + lessonId));

        LessonProgress progress = progressRepository.findByEnrollmentIdAndLessonId(enrollment.getId(), lessonId)
                .orElseGet(() -> new LessonProgress(enrollment, lesson));

        // Kiểm tra tính Idempotent: Nếu bài học đã ở trạng thái chưa hoàn thành, trả về ngay
        if (!progress.isCompleted()) {
            return progress;
        }

        progress.unmarkCompleted();
        progress = progressRepository.save(progress);

        if (enrollment.getStatus() == EnrollmentStatus.COMPLETED) {
            enrollment.setStatus(EnrollmentStatus.ACTIVE);
            enrollment.setCompletedAt(null);
            enrollmentRepository.save(enrollment);
        }

        return progress;
    }

    @Override
    public void recordLessonAccess(Long userId, Long courseId, Long lessonId) {
        if (userId == null || courseId == null || lessonId == null) return;
        Optional<CourseEnrollment> enrollmentOpt = enrollmentRepository.findByUserIdAndCourseId(userId, courseId);
        if (enrollmentOpt.isEmpty()) return;

        CourseEnrollment enrollment = enrollmentOpt.get();
        CourseLesson lesson = lessonRepository.findById(lessonId).orElse(null);
        if (lesson == null) return;

        LessonProgress progress = progressRepository.findByEnrollmentIdAndLessonId(enrollment.getId(), lessonId)
                .orElseGet(() -> {
                    LessonProgress p = new LessonProgress(enrollment, lesson);
                    p.setStatus(ProgressStatus.IN_PROGRESS);
                    return p;
                });

        progress.setLastAccessedAt(LocalDateTime.now());
        if (progress.getStatus() == ProgressStatus.NOT_STARTED) {
            progress.setStatus(ProgressStatus.IN_PROGRESS);
        }
        progressRepository.save(progress);

        studyActivityService.recordStudyActivity(userId, courseId, 2);
    }

    @Override
    @Transactional(readOnly = true)
    public CourseLesson getNextUnfinishedLesson(Long userId, Long courseId) {
        List<CourseLesson> lessons = lessonRepository.findAllByCourseIdOrdered(courseId);
        if (lessons.isEmpty()) return null;

        if (userId == null) return lessons.get(0);

        Optional<CourseEnrollment> enrollmentOpt = enrollmentRepository.findByUserIdAndCourseId(userId, courseId);
        if (enrollmentOpt.isEmpty()) return lessons.get(0);

        List<LessonProgress> progressList = progressRepository.findByEnrollmentId(enrollmentOpt.get().getId());
        Map<Long, Boolean> completedMap = new HashMap<>();
        for (LessonProgress p : progressList) {
            if (p.isCompleted()) completedMap.put(p.getLesson().getId(), true);
        }

        for (CourseLesson l : lessons) {
            if (!completedMap.getOrDefault(l.getId(), false)) {
                return l;
            }
        }
        return lessons.get(0);
    }
}
