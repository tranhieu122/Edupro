package com.hieu.edurepo.assistant.mcp;

import tools.jackson.databind.JsonNode;

import java.util.Map;

/**
 * Các kiểu dữ liệu chuẩn cho giao thức Model Context Protocol (MCP) JSON-RPC 2.0 chỉ đọc.
 */
public final class McpModels {

    public static final String PROTOCOL_VERSION = "2025-03-26";
    public static final String SESSION_HEADER = "Mcp-Session-Id";

    private McpModels() {}

    public record McpToolDefinition(
            String name,
            String description,
            Map<String, Object> inputSchema,
            Map<String, Object> annotations
    ) {}

    public record McpCallResult(
            String toolName,
            boolean success,
            boolean isError,
            String errorCode,
            String message,
            JsonNode data,
            String rawJson,
            long durationMs
    ) {
        public boolean isAccessDenied() {
            return "ACCESS_DENIED".equals(errorCode) || "MCP_FORBIDDEN".equals(errorCode);
        }

        public boolean isMissingInfo() {
            return "MISSING_INFO".equals(errorCode) || "INVALID_ARGUMENT".equals(errorCode);
        }
    }

    public static class McpException extends RuntimeException {
        public final String code;

        public McpException(String code, String message) {
            super(message);
            this.code = code;
        }

        public McpException(String code, String message, Throwable cause) {
            super(message, cause);
            this.code = code;
        }
    }
}
