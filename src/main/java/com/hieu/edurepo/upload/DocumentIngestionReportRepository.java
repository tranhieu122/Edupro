package com.hieu.edurepo.upload;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface DocumentIngestionReportRepository extends JpaRepository<DocumentIngestionReportEntity, Long> {
    Optional<DocumentIngestionReportEntity> findByDocumentId(Long documentId);
    List<DocumentIngestionReportEntity> findByFileSha256(String fileSha256);
    List<DocumentIngestionReportEntity> findByNormalizedTextHash(String normalizedTextHash);
    List<DocumentIngestionReportEntity> findTop200BySimhash64IsNotNullOrderByCreatedAtDesc();
}
