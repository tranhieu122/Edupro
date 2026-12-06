package com.hieu.edurepo.moderation;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface ModerationWhitelistRepository extends JpaRepository<ModerationWhitelistEntity, Long> {
    List<ModerationWhitelistEntity> findByActiveTrue();
    Optional<ModerationWhitelistEntity> findByNormalizedTerm(String normalizedTerm);
}
