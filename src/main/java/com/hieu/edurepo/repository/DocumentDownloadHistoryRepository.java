package com.hieu.edurepo.repository;

import com.hieu.edurepo.entity.DocumentDownloadHistory;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

/**
 * Kho lưu trữ nhật ký và lịch sử tải xuống tài liệu của người dùng.
 */
public interface DocumentDownloadHistoryRepository extends JpaRepository<DocumentDownloadHistory, Long> {
    Optional<DocumentDownloadHistory> findByUserIdAndDocumentId(Long userId, Long documentId);
    @EntityGraph(attributePaths = {"document", "document.category"})
    List<DocumentDownloadHistory> findByUserIdOrderByDownloadedAtDesc(Long userId);
    @EntityGraph(attributePaths = {"document", "document.category"})
    List<DocumentDownloadHistory> findTop5ByUserIdOrderByDownloadedAtDesc(Long userId);
    @Query("select coalesce(sum(h.downloadCount), 0) from DocumentDownloadHistory h where h.user.id = :userId")
    long sumDownloadCountByUserId(@Param("userId") Long userId);
}
