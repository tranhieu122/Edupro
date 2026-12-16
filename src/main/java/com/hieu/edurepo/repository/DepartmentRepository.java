package com.hieu.edurepo.repository;

import com.hieu.edurepo.entity.Department;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

/**
 * Kho lưu trữ thông tin các bộ môn / chuyên ngành trực thuộc khoa.
 */
public interface DepartmentRepository extends JpaRepository<Department, Long> {
    @EntityGraph(attributePaths = { "faculty" })
    List<Department> findByActiveTrueOrderByNameAsc();
    @EntityGraph(attributePaths = { "faculty" })
    List<Department> findByFacultyIdAndActiveTrueOrderByNameAsc(Long facultyId);
    boolean existsByNameIgnoreCase(String name);
    boolean existsByNameIgnoreCaseAndIdNot(String name, Long id);
    boolean existsByFacultyIdAndNameIgnoreCase(Long facultyId, String name);
    boolean existsByFacultyIdAndNameIgnoreCaseAndIdNot(Long facultyId, String name, Long id);
    long countByFacultyId(Long facultyId);

    @Query("select d.faculty.id, count(d.id) from Department d "
            + "where d.active = true and d.faculty is not null "
            + "group by d.faculty.id")
    List<Object[]> countActiveByFacultyId();
}
