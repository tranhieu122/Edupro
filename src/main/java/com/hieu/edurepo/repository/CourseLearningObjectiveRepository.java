package com.hieu.edurepo.repository;

import com.hieu.edurepo.entity.CourseFAQ;
import com.hieu.edurepo.entity.CourseSkill;
import com.hieu.edurepo.entity.CourseTool;
import com.hieu.edurepo.entity.LearningObjective;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface CourseLearningObjectiveRepository extends JpaRepository<LearningObjective, Long> {
    List<LearningObjective> findByCourseIdOrderByDisplayOrderAsc(Long courseId);
}
