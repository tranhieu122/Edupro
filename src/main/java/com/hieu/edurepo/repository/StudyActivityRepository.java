package com.hieu.edurepo.repository;

import com.hieu.edurepo.entity.StudyActivity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

@Repository
public interface StudyActivityRepository extends JpaRepository<StudyActivity, Long> {

    Optional<StudyActivity> findByUserIdAndCourseIdAndStudyDate(Long userId, Long courseId, LocalDate studyDate);

    List<StudyActivity> findByUserIdAndCourseIdAndStudyDateBetween(Long userId, Long courseId, LocalDate start, LocalDate end);

    List<StudyActivity> findByUserIdAndStudyDateBetween(Long userId, LocalDate start, LocalDate end);

    @Query("SELECT COUNT(DISTINCT a.studyDate) FROM StudyActivity a WHERE a.user.id = :userId AND a.studyDate BETWEEN :start AND :end")
    long countDistinctDaysByUserIdAndDateRange(@Param("userId") Long userId, @Param("start") LocalDate start, @Param("end") LocalDate end);
}
