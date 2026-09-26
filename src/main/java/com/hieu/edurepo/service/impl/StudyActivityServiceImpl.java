package com.hieu.edurepo.service.impl;

import com.hieu.edurepo.dto.WeeklyGoalDto;
import com.hieu.edurepo.entity.Course;
import com.hieu.edurepo.entity.StudyActivity;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.repository.CourseRepository;
import com.hieu.edurepo.repository.StudyActivityRepository;
import com.hieu.edurepo.repository.UserRepository;
import com.hieu.edurepo.service.StudyActivityService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Service
@Transactional
public class StudyActivityServiceImpl implements StudyActivityService {

    private final StudyActivityRepository activityRepository;
    private final UserRepository userRepository;
    private final CourseRepository courseRepository;

    public StudyActivityServiceImpl(StudyActivityRepository activityRepository,
                                    UserRepository userRepository,
                                    CourseRepository courseRepository) {
        this.activityRepository = activityRepository;
        this.userRepository = userRepository;
        this.courseRepository = courseRepository;
    }

    @Override
    public void recordStudyActivity(Long userId, Long courseId, int minutes) {
        if (userId == null || courseId == null) return;
        LocalDate today = LocalDate.now();

        Optional<StudyActivity> existing = activityRepository.findByUserIdAndCourseIdAndStudyDate(userId, courseId, today);
        if (existing.isPresent()) {
            StudyActivity act = existing.get();
            act.addMinutes(Math.max(1, minutes));
            activityRepository.save(act);
        } else {
            User user = userRepository.findById(userId).orElse(null);
            Course course = courseRepository.findById(courseId).orElse(null);
            if (user != null && course != null) {
                StudyActivity act = new StudyActivity(user, course, today, Math.max(1, minutes));
                activityRepository.save(act);
            }
        }
    }

    @Override
    @Transactional(readOnly = true)
    public WeeklyGoalDto getWeeklyGoal(Long userId, Long courseId) {
        WeeklyGoalDto dto = new WeeklyGoalDto();
        if (userId == null) return dto;

        LocalDate today = LocalDate.now();
        LocalDate monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        LocalDate sunday = today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY));

        List<StudyActivity> activities;
        if (courseId != null) {
            activities = activityRepository.findByUserIdAndCourseIdAndStudyDateBetween(userId, courseId, monday, sunday);
        } else {
            activities = activityRepository.findByUserIdAndStudyDateBetween(userId, monday, sunday);
        }

        Set<LocalDate> activeDates = new HashSet<>();
        for (StudyActivity a : activities) {
            activeDates.add(a.getStudyDate());
        }

        Map<String, Boolean> statusMap = new LinkedHashMap<>();
        DayOfWeek[] days = {
                DayOfWeek.MONDAY,
                DayOfWeek.TUESDAY,
                DayOfWeek.WEDNESDAY,
                DayOfWeek.THURSDAY,
                DayOfWeek.FRIDAY,
                DayOfWeek.SATURDAY,
                DayOfWeek.SUNDAY
        };
        String[] labels = {"T2", "T3", "T4", "T5", "T6", "T7", "CN"};

        for (int i = 0; i < days.length; i++) {
            LocalDate date = monday.plusDays(i);
            boolean hasStudied = activeDates.contains(date);
            statusMap.put(labels[i], hasStudied);
        }

        dto.setDaysStatus(statusMap);
        dto.setActiveDaysCount(activeDates.size());
        return dto;
    }
}
