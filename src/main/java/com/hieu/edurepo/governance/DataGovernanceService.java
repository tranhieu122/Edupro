package com.hieu.edurepo.governance;

import com.hieu.edurepo.assistant.memory.MemoryConsolidationService;
import com.hieu.edurepo.assistant.mentor.LearningProfileService;
import com.hieu.edurepo.assistant.mentor.LearningRoadmapService;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.AuditAction;
import com.hieu.edurepo.enums.AuditResult;
import com.hieu.edurepo.enums.AuditTargetType;
import com.hieu.edurepo.exception.ResourceNotFoundException;
import com.hieu.edurepo.repository.BookmarkRepository;
import com.hieu.edurepo.repository.DocumentViewHistoryRepository;
import com.hieu.edurepo.repository.UserRepository;
import com.hieu.edurepo.service.AuditLogService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;

/**
 * Data Governance & User Privacy Service (Phase 17).
 * Provides self-service user data export (strictly excluding passwords, OTPs, and other users' data),
 * synchronized AI memory deletion, and transparent retention policy reporting.
 */
@Service
public class DataGovernanceService {

    private final UserRepository userRepository;
    private final BookmarkRepository bookmarkRepository;
    private final DocumentViewHistoryRepository viewHistoryRepository;
    private final DataGovernanceProperties governanceProperties;
    @Autowired(required = false)
    private MemoryConsolidationService memoryConsolidationService;
    @Autowired(required = false)
    private LearningProfileService learningProfileService;
    @Autowired(required = false)
    private LearningRoadmapService learningRoadmapService;
    @Autowired(required = false)
    private AuditLogService auditLogService;

    public DataGovernanceService(
            UserRepository userRepository,
            BookmarkRepository bookmarkRepository,
            DocumentViewHistoryRepository viewHistoryRepository,
            DataGovernanceProperties governanceProperties
    ) {
        this.userRepository = userRepository;
        this.bookmarkRepository = bookmarkRepository;
        this.viewHistoryRepository = viewHistoryRepository;
        this.governanceProperties = governanceProperties;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> exportUserData(long userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy tài khoản."));

        Map<String, Object> profile = new LinkedHashMap<>();
        profile.put("id", user.getId());
        profile.put("fullName", user.getFullName());
        profile.put("emailMasked", SensitiveDataMasker.maskEmail(user.getEmail()));
        profile.put("phoneMasked", SensitiveDataMasker.maskPhone(user.getPhoneNumber()));
        profile.put("affiliation", user.getAffiliation());
        profile.put("bio", user.getBio());
        profile.put("createdAt", user.getCreatedAt() != null ? user.getCreatedAt().toString() : null);

        List<Map<String, Object>> bookmarks = bookmarkRepository.findDetailedByUserId(userId).stream()
                .filter(b -> b.getDocument() != null)
                .map(b -> Map.<String, Object>of(
                        "documentId", b.getDocument().getId(),
                        "title", b.getDocument().getTitle(),
                        "savedAt", b.getCreatedAt() != null ? b.getCreatedAt().toString() : ""
                ))
                .toList();

        long viewedCount = viewHistoryRepository.countByUserId(userId);

        List<Map<String, Object>> memories = memoryConsolidationService != null
                ? memoryConsolidationService.listActiveUserMemories(userId).stream()
                .map(m -> Map.<String, Object>of(
                        "id", m.getId(),
                        "category", m.getCategory(),
                        "memoryLayer", m.getMemoryLayer(),
                        "sourceType", m.getSourceType(),
                        "content", SensitiveDataMasker.maskFreeTextSecrets(m.getContent()),
                        "updatedAt", m.getUpdatedAt() != null ? m.getUpdatedAt().toString() : ""
                ))
                .toList()
                : List.of();

        List<Map<String, Object>> roadmaps = learningRoadmapService != null
                ? learningRoadmapService.listRoadmaps(userId)
                : List.of();

        Map<String, Object> export = new LinkedHashMap<>();
        export.put("schemaVersion", "edurepo-privacy-export-v2");
        export.put("exportedAt", Instant.now().toString());
        export.put("profile", profile);
        export.put("bookmarks", bookmarks);
        export.put("viewedDocumentsCount", viewedCount);
        export.put("aiMemories", memories);
        export.put("learningRoadmaps", roadmaps);
        export.put("retentionPolicy", governanceProperties.toPolicyView());

        if (auditLogService != null) {
            auditLogService.record(AuditAction.USER_UPDATED, AuditTargetType.USER, user.getId(),
                    SensitiveDataMasker.maskEmail(user.getEmail()),
                    "Người dùng xuất gói dữ liệu cá nhân (Data Governance Export)", AuditResult.SUCCESS);
        }
        return export;
    }

    @Transactional
    public Map<String, Object> wipePersonalAiMemory(long userId) {
        if (learningProfileService != null) {
            learningProfileService.wipeConversationalMemoryPreservingRoadmaps(userId);
        } else if (memoryConsolidationService != null) {
            memoryConsolidationService.deleteAllUserMemory(userId);
        }
        if (auditLogService != null) {
            auditLogService.record(AuditAction.USER_UPDATED, AuditTargetType.USER, userId,
                    "user#" + userId, "Xóa đồng bộ toàn bộ bộ nhớ AI cá nhân", AuditResult.SUCCESS);
        }
        return Map.of("ok", true, "wipedAt", Instant.now().toString());
    }

    public Map<String, Object> getRetentionPolicy() {
        return governanceProperties.toPolicyView();
    }
}
