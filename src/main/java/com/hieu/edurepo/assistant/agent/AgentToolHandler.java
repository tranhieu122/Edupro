package com.hieu.edurepo.assistant.agent;

import java.util.Map;

/**
 * Contract for every bounded EduRepo Agent 6.0 tool handler.
 * Handlers must reuse existing business services/repositories and never accept
 * spoofed identity parameters from LLM output.
 */
public interface AgentToolHandler {

    AgentModels.ToolMetadata metadata();

    AgentModels.ToolResult execute(Map<String, Object> validatedArgs, AgentModels.ToolExecutionContext context);
}
