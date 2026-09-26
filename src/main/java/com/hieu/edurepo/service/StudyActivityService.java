package com.hieu.edurepo.service;

import com.hieu.edurepo.dto.WeeklyGoalDto;

public interface StudyActivityService {

    void recordStudyActivity(Long userId, Long courseId, int minutes);

    WeeklyGoalDto getWeeklyGoal(Long userId, Long courseId);
}
