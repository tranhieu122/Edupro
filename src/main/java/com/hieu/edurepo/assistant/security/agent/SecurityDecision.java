package com.hieu.edurepo.assistant.security.agent;

import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.RoleName;

import java.time.Instant;
import java.util.*;

/**
 * Standardized security contracts, enums, and DTOs for EduRepo Agent 7.0 – Phase 02: Intelligent Security Agent.
 */
public final class SecurityDecision {

    private SecurityDecision() {}

    /** Standardized security verdicts (§9). */
    public enum DecisionAction {
        ALLOW,
        DENY,
        REQUIRE_APPROVAL,
        SANITIZE,
        RATE_LIMITED,
        REVIEW_REQUIRED
    }

    /** Standardized risk classification (§9). */
    public enum RiskLevel {
        LOW,
        MEDIUM,
        HIGH,
        CRITICAL
    }

    /** 4-tier Tool Permission Registry classification (§5). */
    public enum ToolPermissionLevel {
        READ_ONLY,
        SAFE_WRITE,
        REQUIRES_APPROVAL,
        FORBIDDEN
    }

    /** Known autonomous & interactive agent identities in EduRepo. */
    public enum AgentIdentity {
        CHAT_AGENT,
        RAG_AGENT,
        TOOL_AGENT,
        REFLECTION_AGENT,
        NIGHT_AGENT,
        SELF_HEALING_AGENT,
        ADAPTIVE_LEARNING_AGENT
    }

    /** 8 Prompt Injection monitoring channels (§6). */
    public enum InjectionSource {
        USER_PROMPT,
        DOCUMENT_FILE,
        RAG_CHUNK,
        TOOL_OUTPUT,
        CHAT_HISTORY,
        SEMANTIC_CACHE,
        WEB_SEARCH,
        INTER_AGENT
    }

    public enum ApprovalStatus {
        PENDING,
        APPROVED,
        REJECTED,
        EXPIRED,
        EXECUTED
    }

    public record ToolPolicyEntry(
            String toolId,
            String displayNameVi,
            ToolPermissionLevel permissionLevel,
            Set<AgentIdentity> allowedAgents,
            Set<RoleName> allowedRoles,
            RiskLevel baseRisk,
            String descriptionVi
    ) {}

    public record DocumentAccessContext(
            long documentId,
            Long ownerId,
            DocumentStatus status,
            boolean privateUpload,
            Long privateOwnerId
    ) {}

    public record InjectionDetectionResult(
            boolean detected,
            InjectionSource source,
            RiskLevel riskLevel,
            List<String> signals,
            String sanitizedText
    ) {
        public static InjectionDetectionResult clean(InjectionSource source, String text) {
            return new InjectionDetectionResult(false, source, RiskLevel.LOW, List.of(), text);
        }
    }

    public record DlpInspectionResult(
            boolean leakDetected,
            RiskLevel riskLevel,
            List<String> categories,
            String sanitizedText
    ) {
        public static DlpInspectionResult clean(String text) {
            return new DlpInspectionResult(false, RiskLevel.LOW, List.of(), text);
        }
    }

    /**
     * Authoritative Security Decision produced by SecurityAgentService.
     * Reflection Agent and LLMs are strictly prohibited from overriding {@code DENY} or {@code REQUIRE_APPROVAL}.
     */
    public record SecurityEvaluation(
            DecisionAction action,
            RiskLevel riskLevel,
            String code,
            String messageVi,
            String sanitizedContent,
            String approvalRequestId,
            List<String> signals
    ) {
        public boolean isAllowed() {
            return action == DecisionAction.ALLOW || action == DecisionAction.SANITIZE;
        }

        public boolean isBlocked() {
            return action == DecisionAction.DENY
                    || action == DecisionAction.REQUIRE_APPROVAL
                    || action == DecisionAction.RATE_LIMITED;
        }

        public static SecurityEvaluation allow(String code, String messageVi) {
            return new SecurityEvaluation(DecisionAction.ALLOW, RiskLevel.LOW, code, messageVi, null, null, List.of());
        }

        public static SecurityEvaluation deny(RiskLevel risk, String code, String messageVi, List<String> signals) {
            return new SecurityEvaluation(DecisionAction.DENY, risk, code, messageVi, null, null,
                    signals == null ? List.of() : List.copyOf(signals));
        }

        public static SecurityEvaluation sanitize(RiskLevel risk, String code, String messageVi, String sanitized, List<String> signals) {
            return new SecurityEvaluation(DecisionAction.SANITIZE, risk, code, messageVi, sanitized, null,
                    signals == null ? List.of() : List.copyOf(signals));
        }

        public static SecurityEvaluation requireApproval(RiskLevel risk, String code, String messageVi, String approvalId, List<String> signals) {
            return new SecurityEvaluation(DecisionAction.REQUIRE_APPROVAL, risk, code, messageVi, null, approvalId,
                    signals == null ? List.of() : List.copyOf(signals));
        }

        public static SecurityEvaluation rateLimited(String messageVi) {
            return new SecurityEvaluation(DecisionAction.RATE_LIMITED, RiskLevel.MEDIUM, "RATE_LIMITED", messageVi, null, null, List.of("RATE_LIMIT_EXCEEDED"));
        }

        public static SecurityEvaluation reviewRequired(RiskLevel risk, String code, String messageVi, List<String> signals) {
            return new SecurityEvaluation(DecisionAction.REVIEW_REQUIRED, risk, code, messageVi, null, null,
                    signals == null ? List.of() : List.copyOf(signals));
        }
    }

    /** Human-in-the-Loop approval record bound to exact action payload digest (§8). */
    public record ApprovalRequestRecord(
            String approvalId,
            AgentIdentity proposingAgent,
            long requesterActorId,
            Set<RoleName> requesterRoles,
            String actionToolId,
            String reasonVi,
            String affectedTarget,
            RiskLevel riskLevel,
            Map<String, Object> expectedChanges,
            String payloadDigestSha256,
            Instant requestedAt,
            Instant expiresAt,
            ApprovalStatus status,
            Long decidedByAdminId,
            Instant decidedAt,
            String decisionNote
    ) {}

    /** Sanitized Security Audit Log record — strictly ZERO passwords, OTPs, tokens, or raw sensitive text (§12). */
    public record AuditEventEntry(
            String eventId,
            String timestampUtc,
            String requestId,
            String agentId,
            String maskedActor,
            String roles,
            String requestedTool,
            String decision,
            String reason,
            String riskLevel,
            String approvalStatus,
            String executionOutcome,
            String eventCategory
    ) {}
}
