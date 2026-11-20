package com.hieu.edurepo.repository;

import com.hieu.edurepo.dto.DocumentHandlerProjection;
import com.hieu.edurepo.entity.ApprovalHistory;
import com.hieu.edurepo.enums.ReviewAction;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.util.Collection;
import java.util.List;

/**
 * Kho lưu trữ dữ liệu lịch sử phê duyệt và kiểm duyệt tài liệu học liệu.
 */
public interface ApprovalHistoryRepository extends JpaRepository<ApprovalHistory, Long> {
    @EntityGraph(attributePaths = "reviewer")
    List<ApprovalHistory> findByDocumentIdOrderByCreatedAtAsc(Long documentId);
    @EntityGraph(attributePaths = "reviewer")
    Page<ApprovalHistory> findByDocumentIdOrderByCreatedAtDesc(Long documentId, Pageable pageable);
    boolean existsByReviewerId(Long reviewerId);

    @Query("select new com.hieu.edurepo.dto.DocumentHandlerProjection("
            + "h.document.id, r.fullName, r.email) "
            + "from ApprovalHistory h join h.reviewer r "
            + "where h.document.id in :documentIds "
            + "and h.id in ("
            + "  select max(h2.id) from ApprovalHistory h2 "
            + "  where h2.document.id in :documentIds "
            + "  and h2.action in :actions "
            + "  group by h2.document.id"
            + ")")
    List<DocumentHandlerProjection> findLatestHandlersForDocuments(
            @Param("documentIds") Collection<Long> documentIds,
            @Param("actions") Collection<ReviewAction> actions);
}
