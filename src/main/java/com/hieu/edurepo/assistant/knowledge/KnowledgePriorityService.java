package com.hieu.edurepo.assistant.knowledge;

import com.hieu.edurepo.assistant.knowledge.KnowledgeAgentPolicy.PriorityWeights;
import com.hieu.edurepo.assistant.knowledge.KnowledgeModels.PriorityTier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * 6-Factor Knowledge Priority Engine (§10).
 *
 * <p>Computes a normalized 0–100 internal priority score where HIGHER score ALWAYS corresponds
 * to GREATER need for new/improved learning materials. Existing document quality is explicitly
 * inverted ({@code qualityGap = 100 - existingQualityScore}) so topics with already-strong
 * documents NEVER get erroneously prioritized above weak/missing topics.</p>
 */
@Service
public class KnowledgePriorityService {

    public record PriorityBreakdown(
            double totalScore,
            PriorityTier tier,
            double demandComponent,
            double deficitComponent,
            double affectedUsersComponent,
            double qualityGapComponent,
            double growthComponent,
            double academicImportanceComponent
    ) {}

    private final KnowledgeAgentPolicy policy;

    @Autowired
    public KnowledgePriorityService(KnowledgeAgentPolicy policy) {
        this.policy = policy;
    }

    /**
     * @param normalizedDemandScore   0..100 (higher = more demand)
     * @param coverageScore           0..100 (higher = better covered; deficit = 100 - coverageScore)
     * @param uniqueUsersAffected     distinct user count
     * @param existingDocQualityScore 0..100 (higher = better existing docs; inverted so poorer docs raise priority!)
     * @param growthRatePercent       growth rate % (0..200 mapped to 0..100)
     * @param academicImportanceScore 0..100 (higher = foundational/prerequisite core topic)
     */
    public PriorityBreakdown score(
            double normalizedDemandScore,
            double coverageScore,
            int uniqueUsersAffected,
            double existingDocQualityScore,
            double growthRatePercent,
            double academicImportanceScore
    ) {
        PriorityWeights w = policy.getPriorityWeights();
        double wTotal = Math.max(1.0, w.total());

        double demandNorm = clamp100(normalizedDemandScore);
        double deficitNorm = clamp100(100.0 - clamp100(coverageScore));
        double usersNorm = clamp100(uniqueUsersAffected * 10.0); // 10+ distinct users => 100
        double qualityGapNorm = clamp100(100.0 - clamp100(existingDocQualityScore)); // NOT inverted wrong!
        double growthNorm = clamp100(Math.max(0.0, growthRatePercent));
        double academicNorm = clamp100(academicImportanceScore);

        double cDemand = demandNorm * (w.userDemand() / wTotal);
        double cDeficit = deficitNorm * (w.knowledgeDeficit() / wTotal);
        double cUsers = usersNorm * (w.affectedUsers() / wTotal);
        double cQualGap = qualityGapNorm * (w.existingQualityGap() / wTotal);
        double cGrowth = growthNorm * (w.growthTrend() / wTotal);
        double cAcad = academicNorm * (w.academicImportance() / wTotal);

        double total = round1(clamp100(cDemand + cDeficit + cUsers + cQualGap + cGrowth + cAcad));
        return new PriorityBreakdown(
                total, policy.classifyPriority(total),
                round1(cDemand), round1(cDeficit), round1(cUsers),
                round1(cQualGap), round1(cGrowth), round1(cAcad));
    }

    private static double clamp100(double v) { return Math.max(0.0, Math.min(100.0, v)); }
    private static double round1(double v) { return Math.round(v * 10.0) / 10.0; }
}
