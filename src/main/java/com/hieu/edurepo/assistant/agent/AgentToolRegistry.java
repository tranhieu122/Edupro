package com.hieu.edurepo.assistant.agent;

import com.hieu.edurepo.assistant.agent.AgentModels.ToolMetadata;
import com.hieu.edurepo.assistant.agent.AgentModels.ToolRiskLevel;
import com.hieu.edurepo.enums.RoleName;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Centralized Intelligent Tool Registry for EduRepo AI Agent 6.0.
 *
 * <p>Guarantees:
 * <ul>
 *   <li>Only explicitly registered allowlist tools exist.</li>
 *   <li>Forbidden tool names cannot be registered.</li>
 *   <li>Tool discovery and OpenAI function schemas are strictly filtered by user roles
 *       (e.g., {@code search_internet} is invisible to non-Admin roles).</li>
 * </ul>
 */
@Service
public class AgentToolRegistry {

    private final Map<String, AgentToolHandler> handlers = new ConcurrentHashMap<>();
    private final AgentPermissionGuard permissionGuard;

    @Autowired
    public AgentToolRegistry(AgentPermissionGuard permissionGuard,
                             @Autowired(required = false) List<AgentToolHandler> initialHandlers) {
        this.permissionGuard = permissionGuard;
        if (initialHandlers != null) {
            for (AgentToolHandler h : initialHandlers) {
                register(h);
            }
        }
    }

    public AgentToolRegistry(AgentPermissionGuard permissionGuard) {
        this(permissionGuard, List.of());
    }

    public void register(AgentToolHandler handler) {
        if (handler == null || handler.metadata() == null) {
            return;
        }
        ToolMetadata meta = handler.metadata();
        if (meta.toolId() == null || meta.toolId().isBlank()) {
            throw new IllegalArgumentException("toolId must not be blank");
        }
        if (AgentPermissionGuard.FORBIDDEN_TOOL_IDS.contains(meta.toolId())
                || meta.riskLevel() == ToolRiskLevel.FORBIDDEN) {
            throw new IllegalArgumentException("Refusing to register forbidden tool: " + meta.toolId());
        }
        handlers.put(meta.toolId(), handler);
    }

    public Optional<AgentToolHandler> findHandler(String toolId) {
        if (toolId == null || toolId.isBlank() || AgentPermissionGuard.FORBIDDEN_TOOL_IDS.contains(toolId)) {
            return Optional.empty();
        }
        return Optional.ofNullable(handlers.get(toolId.strip()));
    }

    public Optional<ToolMetadata> findMetadata(String toolId) {
        return findHandler(toolId).map(AgentToolHandler::metadata);
    }

    /** Returns only enabled, authorized tools for the given roles (used for discovery & LLM schemas). */
    public List<ToolMetadata> discoverToolsFor(Set<RoleName> roles, boolean isAdmin) {
        return handlers.values().stream()
                .map(AgentToolHandler::metadata)
                .filter(meta -> permissionGuard.canDiscover(meta, roles, isAdmin))
                .sorted(Comparator.comparing(ToolMetadata::toolId))
                .toList();
    }

    /** Builds OpenAI-compatible function tool definitions strictly filtered by the actor's roles. */
    public List<Map<String, Object>> openAiToolSchemasFor(Set<RoleName> roles, boolean isAdmin, Set<String> allowSubset) {
        return discoverToolsFor(roles, isAdmin).stream()
                .filter(meta -> allowSubset == null || allowSubset.isEmpty() || allowSubset.contains(meta.toolId()))
                .map(meta -> Map.<String, Object>of(
                        "type", "function",
                        "function", Map.of(
                                "name", meta.toolId(),
                                "description", meta.description(),
                                "parameters", meta.inputSchema() == null ? Map.of("type", "object", "properties", Map.of()) : meta.inputSchema()
                        )
                ))
                .toList();
    }

    /** Admin inventory snapshot of all registered Agent 6.0 tools (metadata only). */
    public List<Map<String, Object>> inventorySnapshot() {
        return handlers.values().stream()
                .map(AgentToolHandler::metadata)
                .sorted(Comparator.comparing(ToolMetadata::toolId))
                .map(m -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("toolId", m.toolId());
                    row.put("name", m.name());
                    row.put("category", m.category());
                    row.put("riskLevel", m.riskLevel().name());
                    row.put("readOnly", m.readOnly());
                    row.put("requiresConfirmation", m.requiresConfirmation());
                    row.put("cachePolicy", m.cachePolicy().name());
                    row.put("timeoutMs", m.timeoutMs());
                    row.put("supportedRoles", m.supportedRoles().stream().map(Enum::name).sorted().toList());
                    row.put("enabled", m.enabled());
                    row.put("version", m.version());
                    return row;
                })
                .toList();
    }

    public int size() {
        return handlers.size();
    }
}
