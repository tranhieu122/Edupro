package com.hieu.edurepo.repository;

import com.hieu.edurepo.entity.CourseSkill;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface CourseSkillRepository extends JpaRepository<CourseSkill, Long> {
    List<CourseSkill> findByCourseIdOrderByDisplayOrderAsc(Long courseId);
}
