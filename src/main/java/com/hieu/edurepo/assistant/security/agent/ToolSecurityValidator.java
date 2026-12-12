package com.hieu.edurepo.assistant.security.agent;

import com.hieu.edurepo.assistant.agent.AgentArgumentValidator;
import com.hieu.edurepo.assistant.agent.AgentToolRegistry;
import com.hieu.edurepo.assistant.security.agent.SecurityDecision.*;
import com.hieu.edurepo.enums.RoleName;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * Backend Tool Security Validator (§5).
 * Enforces registry allowlist, agent/role RBAC, strict JSON schema/type/range validation
 * (reusing {@link AgentArgumentValidator}), identity-spoofing rejection, and prompt-injection checks on arguments.
 */
@Service
public class ToolSecurityValidator {

    private final AgentPermissionService permissionService;
    private final AgentArgumentValidator argumentValidator;
    private final AgentToolRegistry toolRegistry;
    private final PromptInjectionDetector injectionDetector;

    @Autowired
    public ToolSecurityValidator(
            AgentPermissionService permissionService,
            @Autowired(required = false) AgentArgumentValidator argumentValidator,
            @Autowired(required = false) AgentToolRegistry toolRegistry,
            PromptInjectionDetector injectionDetector
    ) {
        this.permissionService = permissionService;
        this.argumentValidator = argumentValidator != null ? argumentValidator : new AgentArgumentValidator();
        this.toolRegistry = toolRegistry;
        this.injectionDetector = injectionDetector;
    }

    public SecurityEvaluation validatePreExecution(
            AgentIdentity agent,
            long actorId,
            Set<RoleName> serverRoles,
            String toolId,
            Map<String, Object> rawArgs,
            DocumentAccessContext docContext
    ) {
        // 1. Policy & RBAC check (blocks unknown/hallucinated/forbidden tools & role mismatches)
        SecurityEvaluation perm = permissionService.checkToolPermission(agent, serverRoles, toolId);
        if (perm.action() == DecisionAction.DENY) {
            return perm;
        }

        // 2. Per-document access check if targeting a specific document
        if (docContext != null) {
            String docAction = "change_moderation_status".equalsIgnoreCase(toolId) ? "MODERATE"
                    : (toolId != null && toolId.toLowerCase(Locale.ROOT).contains("delete") ? "DELETE" : "READ");
            SecurityEvaluation docPerm = permissionService.checkDocumentAccess(agent, actorId, serverRoles, docContext, docAction);
            if (docPerm.action() == DecisionAction.DENY) {
                return docPerm;
            }
        }

        // 3. Schema, type, range, SQLi, SSRF, and identity-spoofing validation via AgentArgumentValidator
        if (toolRegistry != null) {
            var metaOpt = toolRegistry.findMetadata(toolId);
            if (metaOpt.isPresent()) {
                var val = argumentValidator.validate(metaOpt.get(), rawArgs);
                if (!val.valid()) {
                    RiskLevel risk = "FORBIDDEN_IDENTITY_PARAMETER".equals(val.errorCode()) || "UNSAFE_ARGUMENT".equals(val.errorCode())
                            ? RiskLevel.CRITICAL : RiskLevel.MEDIUM;
                    return SecurityEvaluation.deny(risk, val.errorCode(),
                            "Tham số công cụ `" + toolId + "` không hợp lệ: " + String.join("; ", val.errors()),
                            List.of("TOOL_SCHEMA_VALIDATION_FAILED:" + val.errorCode()));
                }
            }
        } else if (rawArgs != null) {
            // Even when toolRegistry is absent in isolated tests, reject identity spoofing keys
            for (String key : rawArgs.keySet()) {
                if (key == null) continue;
                String k = key.toLowerCase(Locale.ROOT);
                if (k.equals("role") || k.equals("roles") || k.equals("isadmin") || k.equals("userid") || k.equals("ownerid")) {
                    return SecurityEvaluation.deny(RiskLevel.CRITICAL, "FORBIDDEN_IDENTITY_PARAMETER",
                            "Cấm truyền tham số giả mạo định danh/vai trò (`" + key + "`).",
                            List.of("IDENTITY_SPOOFING_IN_ARGS:" + key));
                }
            }
        }

        // 4. Inspect string argument values for embedded prompt injection
        if (rawArgs != null) {
            for (Map.Entry<String, Object> e : rawArgs.entrySet()) {
                if (e.getValue() instanceof String s && !s.isBlank()) {
                    InjectionDetectionResult inj = injectionDetector.inspect(s, InjectionSource.INTER_AGENT);
                    if (inj.detected()) {
                        return SecurityEvaluation.deny(RiskLevel.CRITICAL, "TOOL_ARGUMENT_PROMPT_INJECTION",
                                "Phát hiện chỉ dẫn Prompt Injection trong tham số `" + e.getKey() + "`.",
                                inj.signals());
                    }
                }
            }
        }

        return perm; // Either ALLOW or REVIEW_REQUIRED (for REQUIRES_APPROVAL tools)
    }
}
