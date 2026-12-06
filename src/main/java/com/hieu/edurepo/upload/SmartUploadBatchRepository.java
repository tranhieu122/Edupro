package com.hieu.edurepo.upload;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface SmartUploadBatchRepository extends JpaRepository<SmartUploadBatchEntity, String> {
    Optional<SmartUploadBatchEntity> findByBatchIdAndOwnerId(String batchId, Long ownerId);
    List<SmartUploadBatchEntity> findTop20ByOwnerIdOrderByCreatedAtDesc(Long ownerId);
}
