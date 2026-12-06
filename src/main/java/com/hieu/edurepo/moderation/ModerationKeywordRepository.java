package com.hieu.edurepo.moderation;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface ModerationKeywordRepository extends JpaRepository<ModerationKeywordEntity, Long> {
    List<ModerationKeywordEntity> findByActiveTrue();
    Optional<ModerationKeywordEntity> findByNormalizedTermAndCategory(String normalizedTerm, String category);
}
