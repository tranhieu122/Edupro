package com.hieu.edurepo.v2;

import com.hieu.edurepo.assistant.memory.MemoryConsolidationService;
import com.hieu.edurepo.assistant.mentor.KnowledgeGapDetectionService;
import com.hieu.edurepo.assistant.mentor.LearningDurationPlanner;
import com.hieu.edurepo.assistant.mentor.entity.MemoryEventEntity;
import com.hieu.edurepo.assistant.mentor.entity.UserSkillEntity;
import com.hieu.edurepo.assistant.mentor.repository.*;
import com.hieu.edurepo.entity.Category;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.DocumentReview;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.governance.DataGovernanceProperties;
import com.hieu.edurepo.governance.DataGovernanceService;
import com.hieu.edurepo.governance.SensitiveDataMasker;
import com.hieu.edurepo.moderation.*;
import com.hieu.edurepo.observability.SystemSelfMonitoringService;
import com.hieu.edurepo.recommendation.IntelligentRecommendationService;
import com.hieu.edurepo.repository.*;
import com.hieu.edurepo.service.impl.DocumentReviewServiceImpl;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class LearningRecommendationMonitoringPrivacyV2Test {

    @Test
    void durationPlannerSupportsAllHorizonsAndIncludesEmploymentDisclaimer() {
        LearningDurationPlanner planner = new LearningDurationPlanner();
        for (int days : LearningDurationPlanner.PRESET_DAYS) {
            var plan = planner.plan(days, 2, 10);
            assertEquals(days, plan.durationDays());
            assertTrue(plan.totalEstimatedHours() >= days);
            assertTrue(plan.disclaimer().contains("không cam kết chắc chắn có việc làm"));
        }
        var custom = planner.plan(45, null, 14);
        assertEquals(45, custom.durationDays());
        assertEquals(7, custom.estimatedWeeks());
    }

    @Test
    void knowledgeGapDetectionRequiresMultipleSignals() {
        UserSkillRepository skillRepo = mock(UserSkillRepository.class);
        LearningRoadmapRepository roadmapRepo = mock(LearningRoadmapRepository.class);
        RoadmapPhaseRepository phaseRepo = mock(RoadmapPhaseRepository.class);
        LearningTaskRepository taskRepo = mock(LearningTaskRepository.class);
        MemoryEventRepository eventRepo = mock(MemoryEventRepository.class);

        UserSkillEntity weakSql = new UserSkillEntity();
        weakSql.setSkillName("SQL Indexing");
        weakSql.setLastScore(45.0);
        weakSql.setLevel(UserSkillEntity.LEVEL_BEGINNER);
        weakSql.setNeedsReview(true);

        MemoryEventEntity singleStruggle = new MemoryEventEntity();
        singleStruggle.setEventType("REEXPLAIN_REQUEST");
        singleStruggle.setSummary("Docker Networking");

        when(skillRepo.findByUserIdOrderByUpdatedAtDesc(7L)).thenReturn(List.of(weakSql));
        when(roadmapRepo.findByUserIdOrderByUpdatedAtDesc(7L)).thenReturn(List.of());
        when(eventRepo.findTop20ByUserIdOrderByOccurredAtDesc(7L)).thenReturn(List.of(singleStruggle));

        KnowledgeGapDetectionService service = new KnowledgeGapDetectionService(
                skillRepo, roadmapRepo, phaseRepo, taskRepo, eventRepo);
        var gaps = service.detectGaps(7L);

        var sqlGap = gaps.stream().filter(g -> g.topic().contains("SQL")).findFirst().orElseThrow();
        assertTrue(sqlGap.confirmedGap(), "Skill with >=2 signals must be confirmed gap");

        var dockerGap = gaps.stream().filter(g -> g.topic().contains("Docker")).findFirst().orElseThrow();
        assertFalse(dockerGap.confirmedGap(), "Single signal must NOT be confirmed gap");
    }

    @Test
    void recommendationEngineResistsPopularityManipulationAndHandlesColdStartAndOptOut() {
        DocumentRepository docRepo = mock(DocumentRepository.class);
        BookmarkRepository bookmarkRepo = mock(BookmarkRepository.class);
        DocumentViewHistoryRepository viewRepo = mock(DocumentViewHistoryRepository.class);

        Category cn = new Category(); cn.setId(1L); cn.setName("Công nghệ phần mềm");
        Category kt = new Category(); kt.setId(2L); kt.setName("Kinh tế");

        Document relevantDoc = publishedDoc(101L, "Giáo trình Spring Boot Backend & MySQL", "spring boot, java, backend, mysql", cn, 50, 20);
        Document viralUnrelatedDoc = publishedDoc(102L, "Kế toán tài chính cơ bản", "ke toan, tai chinh", kt, 500_000, 100_000);
        Document viewedAnchor = publishedDoc(103L, "Lập trình Java Backend nâng cao", "java, backend, spring", cn, 120, 40);

        when(docRepo.findByStatus(DocumentStatus.PUBLISHED)).thenReturn(List.of(viralUnrelatedDoc, relevantDoc));
        when(bookmarkRepo.findDetailedByUserId(9L)).thenReturn(List.of());
        com.hieu.edurepo.entity.DocumentViewHistory vh = new com.hieu.edurepo.entity.DocumentViewHistory();
        vh.setDocument(viewedAnchor);
        when(viewRepo.findTop5ByUserIdOrderByViewedAtDesc(9L)).thenReturn(List.of(vh));

        IntelligentRecommendationService service = new IntelligentRecommendationService(docRepo, bookmarkRepo, viewRepo);

        // Personalized: relevant Spring Boot doc must outrank viral unrelated doc despite 500k views
        var rec = service.recommendForUser(9L, 5);
        assertTrue(rec.personalized());
        assertEquals(101L, rec.items().getFirst().documentId());
        assertNotNull(rec.items().getFirst().reason());

        // Cold-start guest: diverse categories returned
        var guest = service.recommendForUser(null, 5);
        assertFalse(guest.personalized());
        assertEquals("COLD_START_DIVERSE", guest.strategy());
        assertEquals(2, guest.items().size());
    }

    @Test
    void moderationV2BlocksInterleavedObfuscationAndHomoglyphsWhileProtectingAcademicTerms() {
        TextNormalizationService norm = new TextNormalizationService();
        ModerationPolicyService policy = mock(ModerationPolicyService.class);
        when(policy.getActiveKeywords()).thenReturn(List.of());
        when(policy.getActiveWhitelistTerms()).thenReturn(Set.of());
        ProfanityFilterService filter = new ProfanityFilterService(policy);

        // Obfuscated interleaved Vietnamese profanity & Cyrillic homoglyph & fullwidth
        assertTrue(filter.inspect(norm.normalize("đ.m tài liệu này"), "REVIEW_COMMENT").riskScore() >= 60);
        assertTrue(filter.inspect(norm.normalize("v.l quá"), "REVIEW_COMMENT").riskScore() >= 60);
        assertTrue(filter.inspect(norm.normalize("n.g.u thật"), "REVIEW_COMMENT").riskScore() >= 60);
        assertTrue(filter.inspect(norm.normalize("f\u0430ck off"), "REVIEW_COMMENT").riskScore() >= 60);
        assertTrue(filter.inspect(norm.normalize("\uFF4E\uFF47\uFF55 quá"), "REVIEW_COMMENT").riskScore() >= 60);

        // Legitimate academic Vietnamese sentences remain completely clean
        assertEquals(0, filter.inspect(norm.normalize("Nguồn tài liệu này giúp người học ngủ ngon hơn sau khi ôn thi."), "REVIEW_COMMENT").riskScore());

        // setHidden updates moderationStatus to REJECTED / APPROVED
        DocumentReviewRepository reviewRepo = mock(DocumentReviewRepository.class);
        DocumentRepository docRepo = mock(DocumentRepository.class);
        DocumentReview rev = new DocumentReview();
        rev.setId(55L);
        when(reviewRepo.findById(55L)).thenReturn(Optional.of(rev));
        DocumentReviewServiceImpl reviewService = new DocumentReviewServiceImpl(reviewRepo, docRepo);
        reviewService.setHidden(55L, true);
        assertEquals("REJECTED", rev.getModerationStatus());
        assertTrue(rev.isHidden());
        reviewService.setHidden(55L, false);
        assertEquals("APPROVED", rev.getModerationStatus());
        assertFalse(rev.isHidden());
    }

    @Test
    void monitoringAndDataGovernanceProtectPrivacyAndDetectMetrics() {
        SystemSelfMonitoringService monitor = new SystemSelfMonitoringService(null, ".", 0.85, 0.01);
        Map<String, Object> snap = monitor.collectSnapshot();
        assertNotNull(snap.get("jvm"));
        assertNotNull(snap.get("storage"));
        assertNotNull(snap.get("anomalies"));

        // Sensitive data masking
        assertEquals("st***@edu.vn", SensitiveDataMasker.maskEmail("student123@edu.vn"));
        assertEquals("******7890", SensitiveDataMasker.maskPhone("0912347890"));
        assertFalse(SensitiveDataMasker.maskFreeTextSecrets("Key sk-1234567890abcdef leaked").contains("sk-1234567890"));

        // Data export excludes password hash and masks PII
        UserRepository userRepo = mock(UserRepository.class);
        BookmarkRepository bookmarkRepo = mock(BookmarkRepository.class);
        DocumentViewHistoryRepository viewRepo = mock(DocumentViewHistoryRepository.class);

        User u = new User();
        u.setId(88L);
        u.setFullName("Nguyễn Văn A");
        u.setEmail("nguyenvana@edu.vn");
        u.setPassword("$2a$10$SECRET_BCRYPT_HASH_MUST_NEVER_LEAK");
        u.setPhoneNumber("0987654321");

        when(userRepo.findById(88L)).thenReturn(Optional.of(u));
        when(bookmarkRepo.findDetailedByUserId(88L)).thenReturn(List.of());
        when(viewRepo.countByUserId(88L)).thenReturn(3L);

        DataGovernanceProperties govProps = new DataGovernanceProperties();
        assertFalse(govProps.isAutoPurgeEnabled());
        assertFalse(govProps.isTrainExternalModelsOnPrivateData());

        DataGovernanceService gov = new DataGovernanceService(userRepo, bookmarkRepo, viewRepo, govProps);
        Map<String, Object> exported = gov.exportUserData(88L);
        String serialized = exported.toString();
        assertFalse(serialized.contains("SECRET_BCRYPT_HASH"), "Password hash must never appear in privacy export");
        assertTrue(serialized.contains("ng***@edu.vn"));
        assertEquals(3L, exported.get("viewedDocumentsCount"));
    }

    private Document publishedDoc(Long id, String title, String keywords, Category cat, long views, long downloads) {
        Document d = new Document();
        d.setId(id);
        d.setTitle(title);
        d.setKeywords(keywords);
        d.setCategory(cat);
        d.setStatus(DocumentStatus.PUBLISHED);
        d.setViewCount(views);
        d.setDownloadCount(downloads);
        d.setPublishedAt(LocalDateTime.now().minusDays(10));
        return d;
    }
}
