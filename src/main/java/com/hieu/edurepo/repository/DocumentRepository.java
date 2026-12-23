package com.hieu.edurepo.repository;

import com.hieu.edurepo.dto.AdminAttentionDocumentRow;
import com.hieu.edurepo.dto.AdminPendingDocumentRow;
import com.hieu.edurepo.dto.AdminRecentDocumentRow;
import com.hieu.edurepo.dto.AdminTopDownloadedDocumentRow;
import com.hieu.edurepo.dto.DocumentEventRankingProjection;
import com.hieu.edurepo.dto.LiveDocument;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.dto.NamedCount;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.EducationLevel;
import com.hieu.edurepo.enums.LearningResourceType;
import com.hieu.edurepo.enums.LicenseType;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.Modifying;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * Kho lưu trữ và truy vấn dữ liệu tài liệu học liệu số của hệ thống EduRepo.
 */
public interface DocumentRepository extends JpaRepository<Document, Long>, JpaSpecificationExecutor<Document> {
        // ALL uses the cumulative counters so views/downloads from before event tracking remain visible.
        @Query("select new com.hieu.edurepo.dto.DocumentEventRankingProjection("
                        + "d.id, d.title, c.name, d.authorName, creator.fullName, d.publishedAt, d.viewCount) "
                        + "from Document d left join d.category c left join d.createdBy creator "
                        + "where d.status = :status and d.viewCount > 0 "
                        + "order by d.viewCount desc, d.publishedAt desc, d.id desc")
        List<DocumentEventRankingProjection> findTopViewedByCumulativeCount(
                        @Param("status") DocumentStatus status, Pageable pageable);

        @Query("select new com.hieu.edurepo.dto.DocumentEventRankingProjection("
                        + "d.id, d.title, c.name, d.authorName, creator.fullName, d.publishedAt, d.downloadCount) "
                        + "from Document d left join d.category c left join d.createdBy creator "
                        + "where d.status = :status and d.downloadCount > 0 "
                        + "order by d.downloadCount desc, d.viewCount desc, d.publishedAt desc, d.id desc")
        List<DocumentEventRankingProjection> findTopDownloadedByCumulativeCount(
                        @Param("status") DocumentStatus status, Pageable pageable);

        @Override
        @EntityGraph(attributePaths = { "createdBy", "category", "department" })
        Optional<Document> findById(Long id);

        @Query("select new com.hieu.edurepo.dto.LiveDocument(d.id, d.title, d.status, d.updatedAt) from Document d where d.createdBy.id = :ownerId order by d.id desc")
        List<LiveDocument> liveOwned(@Param("ownerId") Long ownerId);

        @Query("select new com.hieu.edurepo.dto.LiveDocument(d.id, d.title, d.status, d.updatedAt) from Document d where d.status in :statuses order by d.id desc")
        List<LiveDocument> liveQueue(@Param("statuses") List<DocumentStatus> statuses);

        @Lock(LockModeType.PESSIMISTIC_WRITE)
        @Query("select d from Document d where d.id = :id")
        Optional<Document> findByIdForUpdate(@Param("id") Long id);

        List<Document> findByCreatedByIdOrderByCreatedAtDesc(Long userId);
        List<Document> findByCreatedByIdOrderByCreatedAtDesc(Long userId, Pageable pageable);
        List<Document> findByCreatedByIdAndTitleContainingIgnoreCaseOrderByCreatedAtDesc(
                        Long userId, String title, Pageable pageable);

        boolean existsByCreatedById(Long userId);

        @EntityGraph(attributePaths = { "category" })
        List<Document> findByStatus(DocumentStatus status);

        List<Document> findByStatusOrderBySubmittedAtAsc(DocumentStatus status);

        List<Document> findByStatusInOrderBySubmittedAtAsc(List<DocumentStatus> statuses);

        @EntityGraph(attributePaths = { "createdBy", "category", "department" })
        @Query("select d from Document d left join d.createdBy creator "
                        + "where d.status in :queueStatuses "
                        + "and (:status is null or d.status = :status) "
                        + "and (:keyword = '' or replace(lower(d.title), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.authorName, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(creator.fullName, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!') "
                        + "order by case d.status "
                        + "when com.hieu.edurepo.enums.DocumentStatus.SUBMITTED then 0 "
                        + "when com.hieu.edurepo.enums.DocumentStatus.RESUBMITTED then 1 "
                        + "when com.hieu.edurepo.enums.DocumentStatus.UNDER_REVIEW then 2 else 3 end, "
                        + "d.submittedAt asc, d.id asc")
        Page<Document> searchReviewQueue(@Param("queueStatuses") List<DocumentStatus> queueStatuses,
                        @Param("keyword") String keyword,
                        @Param("status") DocumentStatus status,
                        Pageable pageable);

        long countByStatus(DocumentStatus status);

        Page<Document> findByStatusAndTitleContainingIgnoreCase(
                        DocumentStatus status, String keyword, Pageable pageable);

        List<Document> findTop8ByOrderByCreatedAtDesc();

        @Query("select new com.hieu.edurepo.dto.AdminRecentDocumentRow("
                        + "d.id, d.title, u.fullName, u.email, c.name, d.status, d.updatedAt) "
                        + "from Document d left join d.createdBy u left join d.category c "
                        + "order by d.createdAt desc, d.id desc")
        List<AdminRecentDocumentRow> findDashboardRecentDocuments(Pageable pageable);

        @Query("select new com.hieu.edurepo.dto.AdminPendingDocumentRow("
                        + "d.id, d.title, u.fullName, u.email, c.name, d.status, d.submittedAt, d.createdAt) "
                        + "from Document d left join d.createdBy u left join d.category c "
                        + "where d.status in :statuses "
                        + "order by d.submittedAt asc, d.id asc")
        List<AdminPendingDocumentRow> findDashboardPendingDocuments(
                        @Param("statuses") List<DocumentStatus> statuses,
                        Pageable pageable);

        @Query("select new com.hieu.edurepo.dto.AdminTopDownloadedDocumentRow("
                        + "d.id, d.title, c.name, d.viewCount, d.downloadCount, d.publishedAt) "
                        + "from Document d left join d.category c "
                        + "where d.status = com.hieu.edurepo.enums.DocumentStatus.PUBLISHED "
                        + "order by d.downloadCount desc, d.viewCount desc, d.publishedAt desc, d.id desc")
        List<AdminTopDownloadedDocumentRow> findDashboardTopDownloadedDocuments(Pageable pageable);

        @Query("select new com.hieu.edurepo.dto.AdminAttentionDocumentRow("
                        + "d.id, d.title, u.fullName, u.email, d.status, d.updatedAt) "
                        + "from Document d left join d.createdBy u "
                        + "where d.status in :statuses "
                        + "order by d.updatedAt desc, d.id desc")
        List<AdminAttentionDocumentRow> findDashboardAttentionDocuments(
                        @Param("statuses") List<DocumentStatus> statuses,
                        Pageable pageable);

        long countByDepartmentId(Long departmentId);

        long countByDepartmentFacultyId(Long facultyId);

        @Query("select new com.hieu.edurepo.dto.NamedCount(coalesce(c.name, 'Chưa phân loại'), count(d)) "
                        + "from Document d left join d.category c group by c.name order by count(d) desc")
        List<NamedCount> countByCategory();

        @Query("select new com.hieu.edurepo.dto.NamedCount(coalesce(c.name, 'Chưa phân loại'), count(d)) "
                        + "from Document d left join d.category c where d.status = com.hieu.edurepo.enums.DocumentStatus.PUBLISHED "
                        + "group by c.name order by count(d) desc")
        List<NamedCount> countPublishedByCategory();

        @Query("select new com.hieu.edurepo.dto.NamedCount(coalesce(f.name, 'Chưa gán khoa'), count(d)) "
                        + "from Document d left join d.department dep left join dep.faculty f group by f.name order by count(d) desc")
        List<NamedCount> countByFaculty();

        @EntityGraph(attributePaths = { "category", "department", "createdBy" })
        @Query("select d from Document d left join d.category c left join d.department dep left join dep.faculty f where d.status = com.hieu.edurepo.enums.DocumentStatus.PUBLISHED "
                        + "and (:keyword = '' or replace(lower(d.title), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.description, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.summary, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.keywords, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.authorName, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(c.name, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(dep.name, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(f.name, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!') "
                        + "and (:categoryId is null or c.id = :categoryId) "
                        + "and (:resourceType is null or d.learningResourceType = :resourceType) "
                        + "and (:educationLevel is null or d.educationLevel = :educationLevel) "
                        + "and (:licenseType is null or d.licenseType = :licenseType) "
                        + "and (:languageCode = '' "
                        + "or (lower(:languageCode) = 'other' and lower(coalesce(d.languageCode, 'vi')) not in ('vi', 'en', 'fr')) "
                        + "or (lower(:languageCode) <> 'other' and lower(coalesce(d.languageCode, 'vi')) = lower(:languageCode)))")
        Page<Document> searchPublishedAdvanced(@Param("keyword") String keyword,
                        @Param("categoryId") Long categoryId,
                        @Param("resourceType") LearningResourceType resourceType,
                        @Param("educationLevel") EducationLevel educationLevel,
                        @Param("licenseType") LicenseType licenseType,
                        @Param("languageCode") String languageCode,
                        Pageable pageable);

        @Query(value = "select d from Document d left join d.category c left join d.department dep "
                        + "left join dep.faculty f left join DocumentReview r on r.document = d and r.hidden = false "
                        + "where d.status = com.hieu.edurepo.enums.DocumentStatus.PUBLISHED "
                        + "and (:keyword = '' or replace(lower(d.title), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.description, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.summary, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.keywords, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.authorName, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(c.name, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(dep.name, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(f.name, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!') "
                        + "and (:categoryId is null or c.id = :categoryId) "
                        + "and (:resourceType is null or d.learningResourceType = :resourceType) "
                        + "and (:educationLevel is null or d.educationLevel = :educationLevel) "
                        + "and (:languageCode = '' "
                        + "or (lower(:languageCode) = 'other' and lower(coalesce(d.languageCode, 'vi')) not in ('vi', 'en', 'fr')) "
                        + "or (lower(:languageCode) <> 'other' and lower(coalesce(d.languageCode, 'vi')) = lower(:languageCode))) "
                        + "group by d order by coalesce(avg(r.rating), 0) desc, count(r.id) desc, d.viewCount desc, d.id desc",
                countQuery = "select count(d) from Document d left join d.category c left join d.department dep "
                        + "left join dep.faculty f where d.status = com.hieu.edurepo.enums.DocumentStatus.PUBLISHED "
                        + "and (:keyword = '' or replace(lower(d.title), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.description, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.summary, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.keywords, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.authorName, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(c.name, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(dep.name, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(f.name, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!') "
                        + "and (:categoryId is null or c.id = :categoryId) "
                        + "and (:resourceType is null or d.learningResourceType = :resourceType) "
                        + "and (:educationLevel is null or d.educationLevel = :educationLevel) "
                        + "and (:languageCode = '' "
                        + "or (lower(:languageCode) = 'other' and lower(coalesce(d.languageCode, 'vi')) not in ('vi', 'en', 'fr')) "
                        + "or (lower(:languageCode) <> 'other' and lower(coalesce(d.languageCode, 'vi')) = lower(:languageCode)))")
        Page<Document> searchPublishedTopRated(@Param("keyword") String keyword,
                        @Param("categoryId") Long categoryId,
                        @Param("resourceType") LearningResourceType resourceType,
                        @Param("educationLevel") EducationLevel educationLevel,
                        @Param("languageCode") String languageCode,
                        Pageable pageable);

        @Query(value = "select d from Document d left join d.category c left join d.department dep "
                        + "left join dep.faculty f left join DocumentReview r on r.document = d and r.hidden = false "
                        + "where d.status = com.hieu.edurepo.enums.DocumentStatus.PUBLISHED "
                        + "and (:keyword = '' or replace(lower(d.title), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.description, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.summary, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.keywords, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.authorName, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(c.name, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(dep.name, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(f.name, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!') "
                        + "and (:categoryId is null or c.id = :categoryId) "
                        + "and (:resourceType is null or d.learningResourceType = :resourceType) "
                        + "and (:educationLevel is null or d.educationLevel = :educationLevel) "
                        + "and (:languageCode = '' "
                        + "or (lower(:languageCode) = 'other' and lower(coalesce(d.languageCode, 'vi')) not in ('vi', 'en', 'fr')) "
                        + "or (lower(:languageCode) <> 'other' and lower(coalesce(d.languageCode, 'vi')) = lower(:languageCode))) "
                        + "group by d order by case when count(r.id) > 0 and avg(r.rating) >= 2.5 and avg(r.rating) < 4.0 then 0 else 1 end asc, "
                        + "abs(coalesce(avg(r.rating), 3.0) - 3.0) asc, count(r.id) desc, d.viewCount desc, d.id desc",
                countQuery = "select count(d) from Document d left join d.category c left join d.department dep "
                        + "left join dep.faculty f where d.status = com.hieu.edurepo.enums.DocumentStatus.PUBLISHED "
                        + "and (:keyword = '' or replace(lower(d.title), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.description, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.summary, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.keywords, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.authorName, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(c.name, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(dep.name, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(f.name, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!') "
                        + "and (:categoryId is null or c.id = :categoryId) "
                        + "and (:resourceType is null or d.learningResourceType = :resourceType) "
                        + "and (:educationLevel is null or d.educationLevel = :educationLevel) "
                        + "and (:languageCode = '' "
                        + "or (lower(:languageCode) = 'other' and lower(coalesce(d.languageCode, 'vi')) not in ('vi', 'en', 'fr')) "
                        + "or (lower(:languageCode) <> 'other' and lower(coalesce(d.languageCode, 'vi')) = lower(:languageCode)))")
        Page<Document> searchPublishedMediumRated(@Param("keyword") String keyword,
                        @Param("categoryId") Long categoryId,
                        @Param("resourceType") LearningResourceType resourceType,
                        @Param("educationLevel") EducationLevel educationLevel,
                        @Param("languageCode") String languageCode,
                        Pageable pageable);

        @Query(value = "select d from Document d left join d.category c left join d.department dep "
                        + "left join dep.faculty f left join DocumentReview r on r.document = d and r.hidden = false "
                        + "where d.status = com.hieu.edurepo.enums.DocumentStatus.PUBLISHED "
                        + "and (:keyword = '' or replace(lower(d.title), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.description, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.summary, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.keywords, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.authorName, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(c.name, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(dep.name, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(f.name, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!') "
                        + "and (:categoryId is null or c.id = :categoryId) "
                        + "and (:resourceType is null or d.learningResourceType = :resourceType) "
                        + "and (:educationLevel is null or d.educationLevel = :educationLevel) "
                        + "and (:languageCode = '' "
                        + "or (lower(:languageCode) = 'other' and lower(coalesce(d.languageCode, 'vi')) not in ('vi', 'en', 'fr')) "
                        + "or (lower(:languageCode) <> 'other' and lower(coalesce(d.languageCode, 'vi')) = lower(:languageCode))) "
                        + "group by d order by case when count(r.id) > 0 then 0 else 1 end asc, "
                        + "coalesce(avg(r.rating), 0) asc, count(r.id) desc, d.id desc",
                countQuery = "select count(d) from Document d left join d.category c left join d.department dep "
                        + "left join dep.faculty f where d.status = com.hieu.edurepo.enums.DocumentStatus.PUBLISHED "
                        + "and (:keyword = '' or replace(lower(d.title), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.description, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.summary, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.keywords, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.authorName, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(c.name, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(dep.name, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(f.name, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!') "
                        + "and (:categoryId is null or c.id = :categoryId) "
                        + "and (:resourceType is null or d.learningResourceType = :resourceType) "
                        + "and (:educationLevel is null or d.educationLevel = :educationLevel) "
                        + "and (:languageCode = '' "
                        + "or (lower(:languageCode) = 'other' and lower(coalesce(d.languageCode, 'vi')) not in ('vi', 'en', 'fr')) "
                        + "or (lower(:languageCode) <> 'other' and lower(coalesce(d.languageCode, 'vi')) = lower(:languageCode)))")
        Page<Document> searchPublishedLowRated(@Param("keyword") String keyword,
                        @Param("categoryId") Long categoryId,
                        @Param("resourceType") LearningResourceType resourceType,
                        @Param("educationLevel") EducationLevel educationLevel,
                        @Param("languageCode") String languageCode,
                        Pageable pageable);

        @Query(value = "select d from Document d left join d.category c left join d.department dep "
                        + "left join dep.faculty f left join DocumentReview r on r.document = d and r.hidden = false "
                        + "where d.status = com.hieu.edurepo.enums.DocumentStatus.PUBLISHED "
                        + "and (:t1 = '' or replace(lower(d.title), 'đ', 'd') like lower(concat('%', :t1, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.description, '')), 'đ', 'd') like lower(concat('%', :t1, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.summary, '')), 'đ', 'd') like lower(concat('%', :t1, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.keywords, '')), 'đ', 'd') like lower(concat('%', :t1, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.authorName, '')), 'đ', 'd') like lower(concat('%', :t1, '%')) escape '!' "
                        + "or replace(lower(coalesce(c.name, '')), 'đ', 'd') like lower(concat('%', :t1, '%')) escape '!' "
                        + "or replace(lower(coalesce(dep.name, '')), 'đ', 'd') like lower(concat('%', :t1, '%')) escape '!' "
                        + "or replace(lower(coalesce(f.name, '')), 'đ', 'd') like lower(concat('%', :t1, '%')) escape '!') "
                        + "and (:t2 = '' or replace(lower(d.title), 'đ', 'd') like lower(concat('%', :t2, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.description, '')), 'đ', 'd') like lower(concat('%', :t2, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.summary, '')), 'đ', 'd') like lower(concat('%', :t2, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.keywords, '')), 'đ', 'd') like lower(concat('%', :t2, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.authorName, '')), 'đ', 'd') like lower(concat('%', :t2, '%')) escape '!' "
                        + "or replace(lower(coalesce(c.name, '')), 'đ', 'd') like lower(concat('%', :t2, '%')) escape '!' "
                        + "or replace(lower(coalesce(dep.name, '')), 'đ', 'd') like lower(concat('%', :t2, '%')) escape '!' "
                        + "or replace(lower(coalesce(f.name, '')), 'đ', 'd') like lower(concat('%', :t2, '%')) escape '!') "
                        + "and (:t3 = '' or replace(lower(d.title), 'đ', 'd') like lower(concat('%', :t3, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.description, '')), 'đ', 'd') like lower(concat('%', :t3, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.summary, '')), 'đ', 'd') like lower(concat('%', :t3, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.keywords, '')), 'đ', 'd') like lower(concat('%', :t3, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.authorName, '')), 'đ', 'd') like lower(concat('%', :t3, '%')) escape '!' "
                        + "or replace(lower(coalesce(c.name, '')), 'đ', 'd') like lower(concat('%', :t3, '%')) escape '!' "
                        + "or replace(lower(coalesce(dep.name, '')), 'đ', 'd') like lower(concat('%', :t3, '%')) escape '!' "
                        + "or replace(lower(coalesce(f.name, '')), 'đ', 'd') like lower(concat('%', :t3, '%')) escape '!') "
                        + "and (:t4 = '' or replace(lower(d.title), 'đ', 'd') like lower(concat('%', :t4, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.description, '')), 'đ', 'd') like lower(concat('%', :t4, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.summary, '')), 'đ', 'd') like lower(concat('%', :t4, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.keywords, '')), 'đ', 'd') like lower(concat('%', :t4, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.authorName, '')), 'đ', 'd') like lower(concat('%', :t4, '%')) escape '!' "
                        + "or replace(lower(coalesce(c.name, '')), 'đ', 'd') like lower(concat('%', :t4, '%')) escape '!' "
                        + "or replace(lower(coalesce(dep.name, '')), 'đ', 'd') like lower(concat('%', :t4, '%')) escape '!' "
                        + "or replace(lower(coalesce(f.name, '')), 'đ', 'd') like lower(concat('%', :t4, '%')) escape '!') "
                        + "and (:categoryId is null or c.id = :categoryId) "
                        + "and (:facultyId is null or f.id = :facultyId) "
                        + "and (:departmentId is null or dep.id = :departmentId) "
                        + "and (:resourceType is null or d.learningResourceType = :resourceType) "
                        + "and (:educationLevel is null or d.educationLevel = :educationLevel) "
                        + "and (:languageCode = '' "
                        + "or (lower(:languageCode) = 'other' and lower(coalesce(d.languageCode, 'vi')) not in ('vi', 'en', 'fr')) "
                        + "or (lower(:languageCode) <> 'other' and lower(coalesce(d.languageCode, 'vi')) = lower(:languageCode))) "
                        + "group by d order by coalesce(avg(r.rating), 0) desc, count(r.id) desc, d.viewCount desc, d.id desc",
                countQuery = "select count(d) from Document d left join d.category c left join d.department dep "
                        + "left join dep.faculty f where d.status = com.hieu.edurepo.enums.DocumentStatus.PUBLISHED "
                        + "and (:t1 = '' or replace(lower(d.title), 'đ', 'd') like lower(concat('%', :t1, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.description, '')), 'đ', 'd') like lower(concat('%', :t1, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.summary, '')), 'đ', 'd') like lower(concat('%', :t1, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.keywords, '')), 'đ', 'd') like lower(concat('%', :t1, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.authorName, '')), 'đ', 'd') like lower(concat('%', :t1, '%')) escape '!' "
                        + "or replace(lower(coalesce(c.name, '')), 'đ', 'd') like lower(concat('%', :t1, '%')) escape '!' "
                        + "or replace(lower(coalesce(dep.name, '')), 'đ', 'd') like lower(concat('%', :t1, '%')) escape '!' "
                        + "or replace(lower(coalesce(f.name, '')), 'đ', 'd') like lower(concat('%', :t1, '%')) escape '!') "
                        + "and (:t2 = '' or replace(lower(d.title), 'đ', 'd') like lower(concat('%', :t2, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.description, '')), 'đ', 'd') like lower(concat('%', :t2, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.summary, '')), 'đ', 'd') like lower(concat('%', :t2, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.keywords, '')), 'đ', 'd') like lower(concat('%', :t2, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.authorName, '')), 'đ', 'd') like lower(concat('%', :t2, '%')) escape '!' "
                        + "or replace(lower(coalesce(c.name, '')), 'đ', 'd') like lower(concat('%', :t2, '%')) escape '!' "
                        + "or replace(lower(coalesce(dep.name, '')), 'đ', 'd') like lower(concat('%', :t2, '%')) escape '!' "
                        + "or replace(lower(coalesce(f.name, '')), 'đ', 'd') like lower(concat('%', :t2, '%')) escape '!') "
                        + "and (:t3 = '' or replace(lower(d.title), 'đ', 'd') like lower(concat('%', :t3, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.description, '')), 'đ', 'd') like lower(concat('%', :t3, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.summary, '')), 'đ', 'd') like lower(concat('%', :t3, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.keywords, '')), 'đ', 'd') like lower(concat('%', :t3, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.authorName, '')), 'đ', 'd') like lower(concat('%', :t3, '%')) escape '!' "
                        + "or replace(lower(coalesce(c.name, '')), 'đ', 'd') like lower(concat('%', :t3, '%')) escape '!' "
                        + "or replace(lower(coalesce(dep.name, '')), 'đ', 'd') like lower(concat('%', :t3, '%')) escape '!' "
                        + "or replace(lower(coalesce(f.name, '')), 'đ', 'd') like lower(concat('%', :t3, '%')) escape '!') "
                        + "and (:t4 = '' or replace(lower(d.title), 'đ', 'd') like lower(concat('%', :t4, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.description, '')), 'đ', 'd') like lower(concat('%', :t4, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.summary, '')), 'đ', 'd') like lower(concat('%', :t4, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.keywords, '')), 'đ', 'd') like lower(concat('%', :t4, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.authorName, '')), 'đ', 'd') like lower(concat('%', :t4, '%')) escape '!' "
                        + "or replace(lower(coalesce(c.name, '')), 'đ', 'd') like lower(concat('%', :t4, '%')) escape '!' "
                        + "or replace(lower(coalesce(dep.name, '')), 'đ', 'd') like lower(concat('%', :t4, '%')) escape '!' "
                        + "or replace(lower(coalesce(f.name, '')), 'đ', 'd') like lower(concat('%', :t4, '%')) escape '!') "
                        + "and (:categoryId is null or c.id = :categoryId) "
                        + "and (:facultyId is null or f.id = :facultyId) "
                        + "and (:departmentId is null or dep.id = :departmentId) "
                        + "and (:resourceType is null or d.learningResourceType = :resourceType) "
                        + "and (:educationLevel is null or d.educationLevel = :educationLevel) "
                        + "and (:languageCode = '' "
                        + "or (lower(:languageCode) = 'other' and lower(coalesce(d.languageCode, 'vi')) not in ('vi', 'en', 'fr')) "
                        + "or (lower(:languageCode) <> 'other' and lower(coalesce(d.languageCode, 'vi')) = lower(:languageCode)))")
        Page<Document> searchPublishedTopRatedWithOrganization(@Param("t1") String t1,
                        @Param("t2") String t2,
                        @Param("t3") String t3,
                        @Param("t4") String t4,
                        @Param("categoryId") Long categoryId,
                        @Param("facultyId") Long facultyId,
                        @Param("departmentId") Long departmentId,
                        @Param("resourceType") LearningResourceType resourceType,
                        @Param("educationLevel") EducationLevel educationLevel,
                        @Param("languageCode") String languageCode,
                        Pageable pageable);

        @Query("select new com.hieu.edurepo.dto.DocumentSuggestion(d.id, d.title, c.name, d.authorName, d.fileType) "
                        + "from Document d left join d.category c left join d.department dep left join dep.faculty f "
                        + "where d.status = com.hieu.edurepo.enums.DocumentStatus.PUBLISHED "
                        + "and (:t1 = '' or replace(lower(d.title), 'đ', 'd') like lower(concat('%', :t1, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.description, '')), 'đ', 'd') like lower(concat('%', :t1, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.summary, '')), 'đ', 'd') like lower(concat('%', :t1, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.keywords, '')), 'đ', 'd') like lower(concat('%', :t1, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.authorName, '')), 'đ', 'd') like lower(concat('%', :t1, '%')) escape '!' "
                        + "or replace(lower(coalesce(c.name, '')), 'đ', 'd') like lower(concat('%', :t1, '%')) escape '!' "
                        + "or replace(lower(coalesce(dep.name, '')), 'đ', 'd') like lower(concat('%', :t1, '%')) escape '!' "
                        + "or replace(lower(coalesce(f.name, '')), 'đ', 'd') like lower(concat('%', :t1, '%')) escape '!') "
                        + "and (:t2 = '' or replace(lower(d.title), 'đ', 'd') like lower(concat('%', :t2, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.description, '')), 'đ', 'd') like lower(concat('%', :t2, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.summary, '')), 'đ', 'd') like lower(concat('%', :t2, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.keywords, '')), 'đ', 'd') like lower(concat('%', :t2, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.authorName, '')), 'đ', 'd') like lower(concat('%', :t2, '%')) escape '!' "
                        + "or replace(lower(coalesce(c.name, '')), 'đ', 'd') like lower(concat('%', :t2, '%')) escape '!' "
                        + "or replace(lower(coalesce(dep.name, '')), 'đ', 'd') like lower(concat('%', :t2, '%')) escape '!' "
                        + "or replace(lower(coalesce(f.name, '')), 'đ', 'd') like lower(concat('%', :t2, '%')) escape '!') "
                        + "and (:t3 = '' or replace(lower(d.title), 'đ', 'd') like lower(concat('%', :t3, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.description, '')), 'đ', 'd') like lower(concat('%', :t3, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.summary, '')), 'đ', 'd') like lower(concat('%', :t3, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.keywords, '')), 'đ', 'd') like lower(concat('%', :t3, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.authorName, '')), 'đ', 'd') like lower(concat('%', :t3, '%')) escape '!' "
                        + "or replace(lower(coalesce(c.name, '')), 'đ', 'd') like lower(concat('%', :t3, '%')) escape '!' "
                        + "or replace(lower(coalesce(dep.name, '')), 'đ', 'd') like lower(concat('%', :t3, '%')) escape '!' "
                        + "or replace(lower(coalesce(f.name, '')), 'đ', 'd') like lower(concat('%', :t3, '%')) escape '!') "
                        + "order by d.viewCount desc")
        List<com.hieu.edurepo.dto.DocumentSuggestion> findPublishedSuggestionsByTokens(
                        @Param("t1") String t1, @Param("t2") String t2, @Param("t3") String t3, Pageable pageable);

        @Query("select new com.hieu.edurepo.dto.DocumentSuggestion(d.id, d.title, c.name, d.authorName, d.fileType) "
                        + "from Document d left join d.category c left join d.department dep left join dep.faculty f "
                        + "where d.status = com.hieu.edurepo.enums.DocumentStatus.PUBLISHED "
                        + "and (replace(lower(d.title), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.description, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.summary, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.keywords, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.authorName, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(c.name, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(dep.name, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(f.name, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!') "
                        + "order by d.viewCount desc")
        List<com.hieu.edurepo.dto.DocumentSuggestion> findPublishedSuggestions(
                        @Param("keyword") String keyword, Pageable pageable);

        @EntityGraph(attributePaths = { "category", "department", "createdBy" })
        @Query("select distinct d from Document d left join d.category c left join d.department dep left join dep.faculty f "
                        + "where d.status = com.hieu.edurepo.enums.DocumentStatus.PUBLISHED "
                        + "and (:pattern = '' or replace(lower(d.title), 'đ', 'd') like :pattern escape '!' "
                        + "or replace(lower(coalesce(d.description, '')), 'đ', 'd') like :pattern escape '!' "
                        + "or replace(lower(coalesce(d.summary, '')), 'đ', 'd') like :pattern escape '!' "
                        + "or replace(lower(coalesce(d.keywords, '')), 'đ', 'd') like :pattern escape '!' "
                        + "or replace(lower(coalesce(d.authorName, '')), 'đ', 'd') like :pattern escape '!' "
                        + "or replace(lower(coalesce(c.name, '')), 'đ', 'd') like :pattern escape '!' "
                        + "or replace(lower(coalesce(dep.name, '')), 'đ', 'd') like :pattern escape '!' "
                        + "or replace(lower(coalesce(f.name, '')), 'đ', 'd') like :pattern escape '!') "
                        + "order by d.viewCount desc, d.downloadCount desc, d.publishedAt desc, d.id desc")
        List<Document> searchPublishedByPattern(@Param("pattern") String pattern, Pageable pageable);

        @Query("select count(d) from Document d where d.status = com.hieu.edurepo.enums.DocumentStatus.PUBLISHED "
                + "and (lower(d.title) like :pattern or lower(coalesce(d.description, '')) like :pattern "
                + "or lower(coalesce(d.summary, '')) like :pattern or lower(coalesce(d.keywords, '')) like :pattern)")
        long countPublishedByTopic(@Param("pattern") String pattern);

        @Query("select d from Document d where d.status = com.hieu.edurepo.enums.DocumentStatus.PUBLISHED "
                        + "and d.id <> :documentId and d.category.id = :categoryId "
                        + "order by (d.viewCount + d.downloadCount * 2) desc, d.publishedAt desc")
        List<Document> findRelatedPublished(@Param("documentId") Long documentId,
                        @Param("categoryId") Long categoryId,
                        Pageable pageable);

        @EntityGraph(attributePaths = { "category", "department", "createdBy" })
        @Query("select distinct d from Document d where d.status = com.hieu.edurepo.enums.DocumentStatus.PUBLISHED "
                        + "and d.category.id in :categoryIds and (:excludeId is null or d.id <> :excludeId) "
                        + "order by (d.viewCount + d.downloadCount * 2) desc, d.publishedAt desc")
        List<Document> findRecommendedByCategories(@Param("categoryIds") List<Long> categoryIds,
                        @Param("excludeId") Long excludeId,
                        Pageable pageable);

        @EntityGraph(attributePaths = { "category", "department", "createdBy" })
        List<Document> findByIdInAndStatus(java.util.Collection<Long> ids, DocumentStatus status);

        @EntityGraph(attributePaths = { "category", "department", "createdBy" })
        List<Document> findTop8ByStatusOrderByDownloadCountDescViewCountDescPublishedAtDesc(DocumentStatus status);

        @EntityGraph(attributePaths = { "category", "department", "createdBy" })
        List<Document> findTop8ByStatusOrderByViewCountDescDownloadCountDescPublishedAtDesc(DocumentStatus status);

        @EntityGraph(attributePaths = { "category", "department", "createdBy" })
        List<Document> findTop10ByStatusOrderByViewCountDescDownloadCountDescPublishedAtDesc(DocumentStatus status);

        @EntityGraph(attributePaths = { "category", "department", "createdBy" })
        @Query("select d from Document d where d.status = com.hieu.edurepo.enums.DocumentStatus.PUBLISHED order by d.viewCount desc, d.downloadCount desc")
        List<Document> findTopPublishedByViews(Pageable pageable);

        @Query("select coalesce(sum(d.viewCount), 0) from Document d")
        long sumViewCount();

        @Query("select coalesce(sum(d.downloadCount), 0) from Document d")
        long sumDownloadCount();

        @Modifying(clearAutomatically = true)
        @Query("update Document d set d.viewCount = d.viewCount + 1 where d.id = :id and d.status = com.hieu.edurepo.enums.DocumentStatus.PUBLISHED")
        int incrementViewCount(@Param("id") Long id);

        @Modifying(clearAutomatically = true)
        @Query("update Document d set d.downloadCount = d.downloadCount + 1 where d.id = :id and d.status = com.hieu.edurepo.enums.DocumentStatus.PUBLISHED")
        int incrementDownloadCount(@Param("id") Long id);

        @EntityGraph(attributePaths = { "category", "department", "createdBy" })
        List<Document> findByStatusOrderByPublishedAtDesc(DocumentStatus status, Pageable pageable);

        @EntityGraph(attributePaths = { "category", "department", "createdBy" })
        List<Document> findByStatusOrderByViewCountDesc(DocumentStatus status, Pageable pageable);

        @EntityGraph(attributePaths = { "category", "department", "createdBy" })
        List<Document> findByStatusOrderByDownloadCountDesc(DocumentStatus status, Pageable pageable);

        @EntityGraph(attributePaths = { "category", "department", "createdBy" })
        List<Document> findByStatusOrderByViewCountAsc(DocumentStatus status, Pageable pageable);

        @EntityGraph(attributePaths = { "category", "department", "createdBy" })
        List<Document> findByStatusOrderByDownloadCountAsc(DocumentStatus status, Pageable pageable);

        @EntityGraph(attributePaths = { "category", "department", "createdBy" })
        List<Document> findByStatusOrderByUpdatedAtDesc(DocumentStatus status, Pageable pageable);

        @EntityGraph(attributePaths = { "category", "department", "createdBy" })
        @Query("select d from Document d where d.status = com.hieu.edurepo.enums.DocumentStatus.PUBLISHED "
                        + "and lower(d.category.name) like lower(concat('%', :categoryName, '%')) "
                        + "order by d.viewCount desc, d.publishedAt desc")
        List<Document> findPublishedByCategoryName(@Param("categoryName") String categoryName, Pageable pageable);

        @EntityGraph(attributePaths = { "category", "department", "createdBy" })
        @Query("select d from Document d left join d.department dep left join dep.faculty f "
                        + "where d.status = com.hieu.edurepo.enums.DocumentStatus.PUBLISHED "
                        + "and (lower(coalesce(dep.name, '')) like lower(concat('%', :deptName, '%')) "
                        + "or lower(coalesce(f.name, '')) like lower(concat('%', :deptName, '%'))) "
                        + "order by d.viewCount desc, d.publishedAt desc")
        List<Document> findPublishedByDepartmentOrFaculty(@Param("deptName") String deptName, Pageable pageable);

        @EntityGraph(attributePaths = { "category", "department", "createdBy" })
        @Query("select d from Document d left join d.category c left join d.department dep "
                        + "left join dep.faculty f where d.createdBy.id = :ownerId "
                        + "and (:keyword = '' or replace(lower(d.title), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.authorName, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.description, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.keywords, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.fileName, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!') "
                        + "and (:status is null or d.status = :status) "
                        + "and (:categoryId is null or c.id = :categoryId) "
                        + "and (:facultyId is null or f.id = :facultyId) "
                        + "and (:departmentId is null or dep.id = :departmentId)")
        Page<Document> searchByOwner(@Param("ownerId") Long ownerId, @Param("keyword") String keyword,
                        @Param("status") DocumentStatus status, @Param("categoryId") Long categoryId,
                        @Param("facultyId") Long facultyId, @Param("departmentId") Long departmentId,
                        Pageable pageable);

        long countByStatusIn(List<DocumentStatus> statuses);

        long countByCreatedAtGreaterThanEqualAndCreatedAtLessThan(LocalDateTime start, LocalDateTime end);

        @Query("select count(d) from Document d where d.status in :statuses "
                        + "and coalesce(d.submittedAt, d.createdAt) >= :start "
                        + "and coalesce(d.submittedAt, d.createdAt) < :end")
        long countPendingInRange(
                        @Param("statuses") List<DocumentStatus> statuses,
                        @Param("start") LocalDateTime start,
                        @Param("end") LocalDateTime end);

        @Query("select count(d) from Document d where d.status = :status "
                        + "and coalesce(d.publishedAt, d.updatedAt) >= :start "
                        + "and coalesce(d.publishedAt, d.updatedAt) < :end")
        long countPublishedInRange(
                        @Param("status") DocumentStatus status,
                        @Param("start") LocalDateTime start,
                        @Param("end") LocalDateTime end);

        @Query("select count(d) from Document d where d.status = :status "
                        + "and d.updatedAt >= :start and d.updatedAt < :end")
        long countByStatusAndUpdatedAtRange(
                        @Param("status") DocumentStatus status,
                        @Param("start") LocalDateTime start,
                        @Param("end") LocalDateTime end);

        // =========================================================================
        // Discovery Experience 12.0 — Aggregate & Bounded PUBLISHED-only Queries
        // =========================================================================

        @Query("select f.id, count(d.id) from Document d join d.department dep join dep.faculty f "
                        + "where d.status = com.hieu.edurepo.enums.DocumentStatus.PUBLISHED "
                        + "group by f.id")
        List<Object[]> countPublishedByFacultyId();

        @Query("select dep.id, count(d.id) from Document d join d.department dep "
                        + "where d.status = com.hieu.edurepo.enums.DocumentStatus.PUBLISHED "
                        + "group by dep.id")
        List<Object[]> countPublishedByDepartmentId();

        @Query("select dep.id, count(d.id) from Document d join d.department dep "
                        + "where d.status = com.hieu.edurepo.enums.DocumentStatus.PUBLISHED "
                        + "and dep.faculty.id = :facultyId "
                        + "group by dep.id")
        List<Object[]> countPublishedByDepartmentIdInFaculty(@Param("facultyId") Long facultyId);

        @Query("select c.id, count(d.id) from Document d join d.category c "
                        + "where d.status = com.hieu.edurepo.enums.DocumentStatus.PUBLISHED "
                        + "group by c.id")
        List<Object[]> countPublishedByCategoryId();

        @Query("select c.id, count(d.id) from Document d join d.category c join d.department dep "
                        + "where d.status = com.hieu.edurepo.enums.DocumentStatus.PUBLISHED "
                        + "and dep.faculty.id = :facultyId "
                        + "group by c.id")
        List<Object[]> countPublishedByCategoryIdInFaculty(@Param("facultyId") Long facultyId);

        @Query("select count(d.id) from Document d join d.department dep "
                        + "where d.status = com.hieu.edurepo.enums.DocumentStatus.PUBLISHED "
                        + "and dep.faculty.id = :facultyId")
        long countPublishedInFaculty(@Param("facultyId") Long facultyId);

        @Query("select d.keywords from Document d "
                        + "where d.status = com.hieu.edurepo.enums.DocumentStatus.PUBLISHED "
                        + "and d.keywords is not null and trim(d.keywords) <> '' "
                        + "order by d.viewCount desc, d.downloadCount desc, d.publishedAt desc, d.id desc")
        List<String> findPublishedKeywords(Pageable pageable);

        @Query("select d.keywords from Document d join d.department dep "
                        + "where d.status = com.hieu.edurepo.enums.DocumentStatus.PUBLISHED "
                        + "and dep.faculty.id = :facultyId "
                        + "and d.keywords is not null and trim(d.keywords) <> '' "
                        + "order by d.viewCount desc, d.downloadCount desc, d.publishedAt desc, d.id desc")
        List<String> findPublishedKeywordsInFaculty(@Param("facultyId") Long facultyId, Pageable pageable);

        @EntityGraph(attributePaths = { "category", "department", "department.faculty", "createdBy" })
        @Query("select d from Document d "
                        + "where d.status = com.hieu.edurepo.enums.DocumentStatus.PUBLISHED "
                        + "order by (d.viewCount + d.downloadCount * 2) desc, d.publishedAt desc, d.id desc")
        List<Document> findPublishedTrendingCandidates(Pageable pageable);

        @EntityGraph(attributePaths = { "category", "department", "department.faculty", "createdBy" })
        @Query("select d from Document d "
                        + "where d.status = com.hieu.edurepo.enums.DocumentStatus.PUBLISHED "
                        + "order by d.publishedAt desc, d.id desc")
        List<Document> findPublishedRecentWithGraph(Pageable pageable);

        @EntityGraph(attributePaths = { "category", "department", "department.faculty", "createdBy" })
        @Query("select d from Document d join d.department dep "
                        + "where d.status = com.hieu.edurepo.enums.DocumentStatus.PUBLISHED "
                        + "and dep.faculty.id = :facultyId "
                        + "order by (d.viewCount + d.downloadCount * 2) desc, d.publishedAt desc, d.id desc")
        List<Document> findPublishedPopularInFaculty(@Param("facultyId") Long facultyId, Pageable pageable);

        @EntityGraph(attributePaths = { "category", "department", "department.faculty", "createdBy" })
        @Query("select d from Document d join d.department dep "
                        + "where d.status = com.hieu.edurepo.enums.DocumentStatus.PUBLISHED "
                        + "and dep.faculty.id = :facultyId "
                        + "order by d.publishedAt desc, d.id desc")
        List<Document> findPublishedRecentInFaculty(@Param("facultyId") Long facultyId, Pageable pageable);

        @EntityGraph(attributePaths = { "category", "department", "department.faculty", "createdBy" })
        @Query("select d from Document d where d.id in :ids and d.status = com.hieu.edurepo.enums.DocumentStatus.PUBLISHED")
        List<Document> findPublishedByIdInWithGraph(@Param("ids") java.util.Collection<Long> ids);

        @EntityGraph(attributePaths = { "category", "department", "department.faculty", "createdBy" })
        @Query("select d from Document d left join d.category c left join d.department dep left join dep.faculty f "
                        + "where d.status = com.hieu.edurepo.enums.DocumentStatus.PUBLISHED "
                        + "and (:t1 = '' or replace(lower(d.title), 'đ', 'd') like lower(concat('%', :t1, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.description, '')), 'đ', 'd') like lower(concat('%', :t1, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.summary, '')), 'đ', 'd') like lower(concat('%', :t1, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.keywords, '')), 'đ', 'd') like lower(concat('%', :t1, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.authorName, '')), 'đ', 'd') like lower(concat('%', :t1, '%')) escape '!' "
                        + "or replace(lower(coalesce(c.name, '')), 'đ', 'd') like lower(concat('%', :t1, '%')) escape '!' "
                        + "or replace(lower(coalesce(dep.name, '')), 'đ', 'd') like lower(concat('%', :t1, '%')) escape '!' "
                        + "or replace(lower(coalesce(f.name, '')), 'đ', 'd') like lower(concat('%', :t1, '%')) escape '!') "
                        + "and (:t2 = '' or replace(lower(d.title), 'đ', 'd') like lower(concat('%', :t2, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.description, '')), 'đ', 'd') like lower(concat('%', :t2, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.summary, '')), 'đ', 'd') like lower(concat('%', :t2, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.keywords, '')), 'đ', 'd') like lower(concat('%', :t2, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.authorName, '')), 'đ', 'd') like lower(concat('%', :t2, '%')) escape '!' "
                        + "or replace(lower(coalesce(c.name, '')), 'đ', 'd') like lower(concat('%', :t2, '%')) escape '!' "
                        + "or replace(lower(coalesce(dep.name, '')), 'đ', 'd') like lower(concat('%', :t2, '%')) escape '!' "
                        + "or replace(lower(coalesce(f.name, '')), 'đ', 'd') like lower(concat('%', :t2, '%')) escape '!') "
                        + "and (:t3 = '' or replace(lower(d.title), 'đ', 'd') like lower(concat('%', :t3, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.description, '')), 'đ', 'd') like lower(concat('%', :t3, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.summary, '')), 'đ', 'd') like lower(concat('%', :t3, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.keywords, '')), 'đ', 'd') like lower(concat('%', :t3, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.authorName, '')), 'đ', 'd') like lower(concat('%', :t3, '%')) escape '!' "
                        + "or replace(lower(coalesce(c.name, '')), 'đ', 'd') like lower(concat('%', :t3, '%')) escape '!' "
                        + "or replace(lower(coalesce(dep.name, '')), 'đ', 'd') like lower(concat('%', :t3, '%')) escape '!' "
                        + "or replace(lower(coalesce(f.name, '')), 'đ', 'd') like lower(concat('%', :t3, '%')) escape '!') "
                        + "and (:t4 = '' or replace(lower(d.title), 'đ', 'd') like lower(concat('%', :t4, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.description, '')), 'đ', 'd') like lower(concat('%', :t4, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.summary, '')), 'đ', 'd') like lower(concat('%', :t4, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.keywords, '')), 'đ', 'd') like lower(concat('%', :t4, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.authorName, '')), 'đ', 'd') like lower(concat('%', :t4, '%')) escape '!' "
                        + "or replace(lower(coalesce(c.name, '')), 'đ', 'd') like lower(concat('%', :t4, '%')) escape '!' "
                        + "or replace(lower(coalesce(dep.name, '')), 'đ', 'd') like lower(concat('%', :t4, '%')) escape '!' "
                        + "or replace(lower(coalesce(f.name, '')), 'đ', 'd') like lower(concat('%', :t4, '%')) escape '!') "
                        + "and (:categoryId is null or c.id = :categoryId) "
                        + "and (:facultyId is null or f.id = :facultyId) "
                        + "and (:departmentId is null or dep.id = :departmentId) "
                        + "and (:resourceType is null or d.learningResourceType = :resourceType) "
                        + "and (:educationLevel is null or d.educationLevel = :educationLevel) "
                        + "and (:licenseType is null or d.licenseType = :licenseType) "
                        + "and (:languageCode = '' "
                        + "or (lower(:languageCode) = 'other' and lower(coalesce(d.languageCode, 'vi')) not in ('vi', 'en', 'fr')) "
                        + "or (lower(:languageCode) <> 'other' and lower(coalesce(d.languageCode, 'vi')) = lower(:languageCode)))")
        Page<Document> searchPublishedByTokens(@Param("t1") String t1,
                        @Param("t2") String t2,
                        @Param("t3") String t3,
                        @Param("t4") String t4,
                        @Param("categoryId") Long categoryId,
                        @Param("facultyId") Long facultyId,
                        @Param("departmentId") Long departmentId,
                        @Param("resourceType") LearningResourceType resourceType,
                        @Param("educationLevel") EducationLevel educationLevel,
                        @Param("licenseType") LicenseType licenseType,
                        @Param("languageCode") String languageCode,
                        Pageable pageable);

        @EntityGraph(attributePaths = { "category", "department", "department.faculty", "createdBy" })
        @Query("select d from Document d left join d.category c left join d.department dep left join dep.faculty f "
                        + "where d.status = com.hieu.edurepo.enums.DocumentStatus.PUBLISHED "
                        + "and (:keyword = '' or replace(lower(d.title), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.description, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.summary, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.keywords, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(d.authorName, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(c.name, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(dep.name, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!' "
                        + "or replace(lower(coalesce(f.name, '')), 'đ', 'd') like lower(concat('%', :keyword, '%')) escape '!') "
                        + "and (:categoryId is null or c.id = :categoryId) "
                        + "and (:facultyId is null or f.id = :facultyId) "
                        + "and (:departmentId is null or dep.id = :departmentId) "
                        + "and (:resourceType is null or d.learningResourceType = :resourceType) "
                        + "and (:educationLevel is null or d.educationLevel = :educationLevel) "
                        + "and (:licenseType is null or d.licenseType = :licenseType) "
                        + "and (:languageCode = '' "
                        + "or (lower(:languageCode) = 'other' and lower(coalesce(d.languageCode, 'vi')) not in ('vi', 'en', 'fr')) "
                        + "or (lower(:languageCode) <> 'other' and lower(coalesce(d.languageCode, 'vi')) = lower(:languageCode)))")
        Page<Document> searchPublishedWithOrganization(@Param("keyword") String keyword,
                        @Param("categoryId") Long categoryId,
                        @Param("facultyId") Long facultyId,
                        @Param("departmentId") Long departmentId,
                        @Param("resourceType") LearningResourceType resourceType,
                        @Param("educationLevel") EducationLevel educationLevel,
                        @Param("licenseType") LicenseType licenseType,
                        @Param("languageCode") String languageCode,
                        Pageable pageable);
}
