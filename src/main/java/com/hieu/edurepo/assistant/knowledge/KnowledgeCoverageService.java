package com.hieu.edurepo.assistant.knowledge;

import com.hieu.edurepo.assistant.knowledge.KnowledgeModels.*;
import com.hieu.edurepo.entity.Category;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.repository.CategoryRepository;
import com.hieu.edurepo.repository.DocumentRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * Knowledge Coverage Engine (§7, §13).
 *
 * <p>Evaluates real PUBLISHED catalog coverage per topic and per academic domain strictly READ-ONLY
 * (NEVER creates, renames, or deletes categories in MySQL; NEVER counts DRAFT/unpublished documents
 * toward public coverage). Multi-factor scoring values content completeness, diversity, evidence quality,
 * RAG retrievability, and skill-level fit rather than raw duplicate document counts.</p>
 */
@Service
public class KnowledgeCoverageService {

    public record CoverageEvaluation(
            String topicId,
            String topicName,
            String domainName,
            int publishedDocCount,
            double coverageScore,
            CoverageLevel level,
            double completenessScore,
            double diversityScore,
            double evidenceQualityScore,
            double ragRetrievabilityScore,
            boolean hasPracticalExamples,
            Set<String> availableLanguages
    ) {}

    private final DocumentRepository documentRepository;
    private final CategoryRepository categoryRepository;
    private final KnowledgeTopicClusteringService clusteringService;
    private final KnowledgeAgentPolicy policy;

    @Autowired
    public KnowledgeCoverageService(
            @Autowired(required = false) DocumentRepository documentRepository,
            @Autowired(required = false) CategoryRepository categoryRepository,
            KnowledgeTopicClusteringService clusteringService,
            KnowledgeAgentPolicy policy
    ) {
        this.documentRepository = documentRepository;
        this.categoryRepository = categoryRepository;
        this.clusteringService = clusteringService;
        this.policy = policy;
    }

    /** Strictly READ-ONLY inspection of active MySQL categories (§7). */
    public List<String> listActiveCatalogCategories() {
        if (categoryRepository == null) return List.of();
        try {
            return categoryRepository.findByActiveTrueOrderByNameAsc().stream()
                    .map(Category::getName)
                    .filter(Objects::nonNull)
                    .toList();
        } catch (Exception ex) {
            return List.of();
        }
    }

    /** Evaluates coverage across all published documents in MySQL (returns INSUFFICIENT_EVIDENCE if repo unavailable). */
    public Map<String, CoverageEvaluation> evaluateLiveCatalogCoverage() {
        if (documentRepository == null) return Map.of();
        List<Document> published;
        try {
            published = documentRepository.findByStatus(DocumentStatus.PUBLISHED);
        } catch (Exception ex) {
            return Map.of();
        }
        return evaluateAgainstDocuments(published, true);
    }

    /**
     * Multi-factor topic coverage evaluation (§13):
     * 1 rich, well-described, non-duplicate document with exercises can outscore 3 thin duplicate docs!
     */
    public Map<String, CoverageEvaluation> evaluateAgainstDocuments(List<Document> rawDocs, boolean catalogScanned) {
        List<Document> publishedOnly = rawDocs == null ? List.of() : rawDocs.stream()
                .filter(d -> d != null && d.getStatus() == DocumentStatus.PUBLISHED)
                .toList();
        Map<String, CoverageEvaluation> out = new LinkedHashMap<>();

        for (TopicCluster tc : clusteringService.listAllTopics()) {
            List<Document> matched = new ArrayList<>();
            for (Document d : publishedOnly) {
                String haystack = safe(d.getTitle()) + " " + safe(d.getSummary()) + " "
                        + safe(d.getKeywords()) + " " + safe(d.getDescription());
                if (clusteringService.textMatchesTopic(haystack, tc)) {
                    matched.add(d);
                }
            }
            if (!catalogScanned && matched.isEmpty()) {
                out.put(tc.topicId(), new CoverageEvaluation(
                        tc.topicId(), tc.topicName(), tc.domainName(), 0, 0.0,
                        CoverageLevel.INSUFFICIENT_EVIDENCE, 0, 0, 0, 0, false, Set.of()));
                continue;
            }
            CoverageEvaluation ev = scoreTopicDocs(tc, matched);
            out.put(tc.topicId(), ev);
            clusteringService.updateClusterScores(tc.topicId(), ev.publishedDocCount(), ev.coverageScore(), ev.level(), tc.demandScore());
        }
        return out;
    }

    public CoverageEvaluation scoreTopicDocs(TopicCluster tc, List<Document> matchedPublishedDocs) {
        if (matchedPublishedDocs == null || matchedPublishedDocs.isEmpty()) {
            return new CoverageEvaluation(
                    tc.topicId(), tc.topicName(), tc.domainName(), 0, 0.0,
                    policy.classifyCoverage(0.0, true), 0.0, 0.0, 0.0, 0.0, false, Set.of());
        }
        Set<String> uniqueNormTitles = new HashSet<>();
        Set<String> resourceTypes = new HashSet<>();
        Set<String> skillLevels = new HashSet<>();
        Set<String> languages = new HashSet<>();
        double completenessAcc = 0.0;
        boolean hasPractice = false;

        for (Document d : matchedPublishedDocs) {
            uniqueNormTitles.add(safe(d.getTitle()).toLowerCase(Locale.ROOT).trim());
            if (d.getLearningResourceType() != null) resourceTypes.add(d.getLearningResourceType().name());
            if (d.getEducationLevel() != null) skillLevels.add(d.getEducationLevel().name());
            languages.add(d.getLanguageCode() == null || d.getLanguageCode().isBlank() ? "vi" : d.getLanguageCode().toLowerCase(Locale.ROOT));

            double docComp = 30.0; // baseline for published doc
            if (!isBlank(d.getSummary()) && d.getSummary().length() >= 40) docComp += 25.0;
            if (!isBlank(d.getDescription()) && d.getDescription().length() >= 80) docComp += 25.0;
            if (!isBlank(d.getKeywords())) docComp += 20.0;
            completenessAcc += docComp;

            String low = (safe(d.getTitle()) + " " + safe(d.getDescription()) + " " + safe(d.getSummary())).toLowerCase(Locale.ROOT);
            if (low.contains("thực hành") || low.contains("bài tập") || low.contains("ví dụ")
                    || low.contains("lab") || low.contains("project") || low.contains("example")) {
                hasPractice = true;
            }
        }

        int uniqueDocs = uniqueNormTitles.size();
        double avgCompleteness = Math.min(100.0, completenessAcc / matchedPublishedDocs.size());
        // Diversity rewards unique non-duplicate docs, resource types, skill levels & practical examples
        double diversity = Math.min(100.0,
                uniqueDocs * 22.0 + resourceTypes.size() * 15.0 + skillLevels.size() * 12.0 + (hasPractice ? 20.0 : 0.0));
        // Duplicate penalty: many identical titles shouldn't inflate score
        double duplicateRatio = matchedPublishedDocs.size() <= 1 ? 0.0
                : (double) (matchedPublishedDocs.size() - uniqueDocs) / matchedPublishedDocs.size();
        double evidenceQuality = Math.max(20.0, avgCompleteness * (1.0 - duplicateRatio * 0.5));
        double ragRetrievability = Math.min(100.0, 50.0 + (avgCompleteness * 0.5));

        double total = Math.round((0.35 * avgCompleteness + 0.25 * diversity + 0.25 * evidenceQuality + 0.15 * ragRetrievability) * 10.0) / 10.0;
        total = Math.max(0.0, Math.min(100.0, total));

        return new CoverageEvaluation(
                tc.topicId(), tc.topicName(), tc.domainName(),
                matchedPublishedDocs.size(), total, policy.classifyCoverage(total, true),
                Math.round(avgCompleteness * 10.0) / 10.0,
                Math.round(diversity * 10.0) / 10.0,
                Math.round(evidenceQuality * 10.0) / 10.0,
                Math.round(ragRetrievability * 10.0) / 10.0,
                hasPractice, Set.copyOf(languages));
    }

    public Map<String, Double> computeDomainCoverageSummary(Collection<TopicCluster> topics) {
        Map<String, List<Double>> grouped = new LinkedHashMap<>();
        for (TopicCluster tc : topics) {
            if (tc.coverageLevel() == CoverageLevel.INSUFFICIENT_EVIDENCE) continue;
            grouped.computeIfAbsent(tc.domainName(), k -> new ArrayList<>()).add(tc.coverageScore());
        }
        Map<String, Double> out = new LinkedHashMap<>();
        for (Map.Entry<String, List<Double>> e : grouped.entrySet()) {
            double avg = e.getValue().stream().mapToDouble(Double::doubleValue).average().orElse(0.0);
            out.put(e.getKey(), Math.round(avg * 10.0) / 10.0);
        }
        return out;
    }

    private static String safe(String s) { return s == null ? "" : s; }
    private static boolean isBlank(String s) { return s == null || s.isBlank(); }
}
