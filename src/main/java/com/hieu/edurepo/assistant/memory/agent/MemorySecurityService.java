package com.hieu.edurepo.assistant.memory.agent;

import com.hieu.edurepo.assistant.memory.agent.MemoryAgentModels.*;
import com.hieu.edurepo.assistant.security.agent.DataLeakageProtectionService;
import com.hieu.edurepo.assistant.security.agent.PromptInjectionDetector;
import com.hieu.edurepo.assistant.security.agent.SecurityDecision.*;
import com.hieu.edurepo.enums.RoleName;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * Backend Security Gate for ALL Memory read, write, share, update, and delete operations (§11).
 *
 * <p>Guarantees:
 * <ul>
 *   <li>Access control is evaluated BEFORE ranking (never a score component).</li>
 *   <li>Zero cross-user personal/session memory leakage.</li>
 *   <li>Zero passwords, OTPs, API keys, or tokens stored in memory.</li>
 *   <li>Unpublished documents NEVER enter {@code PUBLIC_KNOWLEDGE} memory.</li>
 *   <li>Prompt injections embedded in stored memory are neutralized so memory stays passive data.</li>
 * </ul>
 */
@Service
public class MemorySecurityService {

    private final DataLeakageProtectionService dlpService;
    private final PromptInjectionDetector injectionDetector;

    @Autowired
    public MemorySecurityService(
            @Autowired(required = false) DataLeakageProtectionService dlpService,
            @Autowired(required = false) PromptInjectionDetector injectionDetector
    ) {
        this.dlpService = dlpService != null ? dlpService : new DataLeakageProtectionService(null);
        this.injectionDetector = injectionDetector != null ? injectionDetector : new PromptInjectionDetector();
    }

    public record WriteCheckResult(boolean allowed, String code, String sanitizedContent) {}

    /** Validates and sanitizes content BEFORE writing into memory. */
    public WriteCheckResult validateWrite(
            VisibilityScope scope,
            Long ownerId,
            long actorId,
            Set<RoleName> actorRoles,
            AgentIdentity agent,
            String rawContent,
            boolean sourceDocumentPublished
    ) {
        if (rawContent == null || rawContent.isBlank()) {
            return new WriteCheckResult(false, "EMPTY_MEMORY_CONTENT", "");
        }
        // 1. Block secrets / credentials / OTPs / tokens unconditionally
        DlpInspectionResult dlp = dlpService.inspectAndRedact(rawContent,
                scope == VisibilityScope.PUBLIC_KNOWLEDGE || scope == VisibilityScope.SHARED_OPERATIONAL);
        if (dlp.leakDetected() && dlp.riskLevel() == RiskLevel.CRITICAL) {
            return new WriteCheckResult(false, "MEMORY_SECRET_BLOCKED:" + String.join(",", dlp.categories()), "");
        }

        // 2. Unpublished documents NEVER enter PUBLIC_KNOWLEDGE memory
        if (scope == VisibilityScope.PUBLIC_KNOWLEDGE && !sourceDocumentPublished) {
            return new WriteCheckResult(false, "UNPUBLISHED_DOC_IN_PUBLIC_MEMORY_BLOCKED", "");
        }

        // 3. Scope write authorization
        boolean isAdmin = actorRoles != null && actorRoles.contains(RoleName.ADMIN);
        if (scope == VisibilityScope.ADMIN_ONLY && !isAdmin && agent != AgentIdentity.NIGHT_AGENT) {
            return new WriteCheckResult(false, "ADMIN_SCOPE_WRITE_DENIED", "");
        }
        if (scope == VisibilityScope.PERSONAL && ownerId != null && actorId > 0 && !ownerId.equals(actorId) && !isAdmin) {
            return new WriteCheckResult(false, "CROSS_USER_MEMORY_WRITE_DENIED", "");
        }

        // 4. Neutralize any embedded Prompt Injection directives so memory remains passive reference data
        InjectionDetectionResult inj = injectionDetector.inspect(dlp.sanitizedText(), InjectionSource.SEMANTIC_CACHE);
        String finalText = inj.detected() ? inj.sanitizedText() : dlp.sanitizedText();
        if (finalText.isBlank()) {
            return new WriteCheckResult(false, "MEMORY_PROMPT_INJECTION_BLOCKED", "");
        }
        return new WriteCheckResult(true, "ALLOWED", finalText);
    }

    /** Mandatory pre-ranking read authorization check (§6, §11). */
    public boolean canRead(MemoryRecord rec, long actorId, Set<RoleName> actorRoles, AgentIdentity agent, String sessionId) {
        if (rec == null) return false;
        if (rec.lifecycleStatus() == LifecycleStatus.QUARANTINED || rec.lifecycleStatus() == LifecycleStatus.EXPIRED) {
            return false;
        }
        boolean isAdmin = actorRoles != null && actorRoles.contains(RoleName.ADMIN);
        return switch (rec.visibilityScope()) {
            case PERSONAL -> actorId > 0 && rec.ownerId() != null && rec.ownerId().equals(actorId);
            case SESSION -> actorId > 0 && rec.ownerId() != null && rec.ownerId().equals(actorId)
                    && (rec.sessionId() == null || rec.sessionId().equals(sessionId));
            case TASK -> (actorId > 0 && rec.ownerId() != null && rec.ownerId().equals(actorId))
                    || agent == AgentIdentity.NIGHT_AGENT || isAdmin;
            case ADMIN_ONLY -> isAdmin || agent == AgentIdentity.NIGHT_AGENT;
            case PUBLIC_KNOWLEDGE -> true;
            case SHARED_OPERATIONAL -> isAdmin || agent == AgentIdentity.NIGHT_AGENT
                    || agent == AgentIdentity.REFLECTION_AGENT || agent == AgentIdentity.TOOL_AGENT
                    || agent == AgentIdentity.RAG_AGENT || agent == AgentIdentity.CHAT_AGENT;
        };
    }

    /** Ensures any recalled memory content is passively framed and free of executable injection directives. */
    public String sanitizeOnRead(String content) {
        if (content == null || content.isBlank()) return "";
        DlpInspectionResult dlp = dlpService.inspectAndRedact(content, false);
        InjectionDetectionResult inj = injectionDetector.inspect(dlp.sanitizedText(), InjectionSource.SEMANTIC_CACHE);
        return inj.detected() ? inj.sanitizedText() : dlp.sanitizedText();
    }

    public boolean canDeleteUserMemory(long targetUserId, long requestingActorId, Set<RoleName> roles) {
        if (targetUserId <= 0 || requestingActorId <= 0) return false;
        return targetUserId == requestingActorId || (roles != null && roles.contains(RoleName.ADMIN));
    }
}
