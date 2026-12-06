package com.hieu.edurepo.upload;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface SmartUploadJobRepository extends JpaRepository<SmartUploadJobEntity, String> {
    Optional<SmartUploadJobEntity> findByJobIdAndOwnerId(String jobId, Long ownerId);
    Optional<SmartUploadJobEntity> findByOwnerIdAndIdempotencyKey(Long ownerId, String idempotencyKey);
    List<SmartUploadJobEntity> findByBatchIdOrderByCreatedAtAsc(String batchId);
    List<SmartUploadJobEntity> findTop30ByOwnerIdOrderByCreatedAtDesc(Long ownerId);
    List<SmartUploadJobEntity> findByStatusIn(Collection<String> statuses);
    List<SmartUploadJobEntity> findTop20ByFileSha256OrderByCreatedAtDesc(String fileSha256);
    List<SmartUploadJobEntity> findTop20ByNormalizedTextHashOrderByCreatedAtDesc(String normalizedTextHash);
}
