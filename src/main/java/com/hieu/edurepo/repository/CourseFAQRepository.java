package com.hieu.edurepo.repository;

import com.hieu.edurepo.entity.CourseFAQ;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface CourseFAQRepository extends JpaRepository<CourseFAQ, Long> {
    List<CourseFAQ> findByCourseIdOrderByDisplayOrderAsc(Long courseId);
}
