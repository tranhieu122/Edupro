package com.hieu.edurepo.assistant.mcp;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.mcp.McpModels.McpToolDefinition;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * MCP Server nhúng trên loopback (127.0.0.1) nói chuẩn giao thức Model Context Protocol
 * Streamable HTTP JSON-RPC 2.0 tại endpoint {@code POST /mcp}.
 *
 * - Chỉ lắng nghe trên địa chỉ loopback {@code 127.0.0.1}, không lộ ra mạng ngoài.
 * - Mọi yêu cầu phải mang header {@code X-EduRepo-Mcp-Auth} đã ký HMAC-SHA256 chứa actorId
 *   của phiên đăng nhập đã xác thực từ Spring Boot; không bao giờ tin danh tính/role từ tham số tool.
 * - Hỗ trợ đầy đủ vòng đời MCP: {@code initialize}, {@code notifications/initialized}, {@code ping},
 *   {@code tools/list} (khám phá công cụ theo quyền sống trong DB) và {@code tools/call}.
 */
@Component
public class EduRepoMcpServer implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(EduRepoMcpServer.class);
    private static final int MAX_REQUEST_BYTES = 64 * 1024;
    private static final int MAX_TRACKED_SESSIONS = 512;
    private static final String MCP_PATH = "/mcp";

    private final AssistantProperties properties;
    private final McpAuthSigner signer;
    private final McpBusinessToolExecutor executor;
    private final ObjectMapper json;

    private final Map<String, Long> sessions = Collections.synchronizedMap(
            new LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Long> eldest) {
                    return size() > MAX_TRACKED_SESSIONS;
                }
            });
    private volatile HttpServer server;
    private volatile ExecutorService workerPool;
    private volatile int boundPort = -1;
    private volatile boolean running = false;

    public EduRepoMcpServer(AssistantProperties properties,
                            McpAuthSigner signer,
                            McpBusinessToolExecutor executor,
                            ObjectMapper json) {
        this.properties = properties;
        this.signer = signer;
        this.executor = executor;
        this.json = json;
    }

    @Override
    public boolean isAutoStartup() {
        return properties.isEnabled()
                && properties.getMcp().isEnabled()
                && properties.getMcp().isEmbeddedServerEnabled();
    }

    @Override
    public synchronized void start() {
        if (running) return;
        try {
            int requestedPort = properties.getMcp().getPort();
            HttpServer httpServer = HttpServer.create(new InetSocketAddress("127.0.0.1", requestedPort), 0);
            ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor();
            httpServer.setExecutor(pool);
            httpServer.createContext(MCP_PATH, this::handleMcpRequest);
            httpServer.start();
            this.server = httpServer;
            this.workerPool = pool;
            this.boundPort = httpServer.getAddress().getPort();
            this.running = true;
            log.info("EduRepo read-only MCP server started on http://127.0.0.1:{}{}", this.boundPort, MCP_PATH);
        } catch (IOException e) {
            log.error("Failed to start embedded EduRepo MCP server on loopback: {}", e.getMessage());
            this.running = false;
            this.boundPort = -1;
        }
    }

    @Override
    public synchronized void stop() {
        if (!running && server == null) return;
        try {
            if (server != null) {
                server.stop(0);
            }
        } finally {
            if (workerPool != null) {
                workerPool.shutdownNow();
            }
            server = null;
            workerPool = null;
            boundPort = -1;
            running = false;
            sessions.clear();
            log.info("EduRepo read-only MCP server stopped.");
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    public URI getEndpointUri() {
        if (!running || boundPort <= 0) return null;
        return URI.create("http://127.0.0.1:" + boundPort + MCP_PATH);
    }

    private void handleMcpRequest(HttpExchange exchange) throws IOException {
        try {
            if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
                writeJson(exchange, 405, jsonRpcError(null, -32600, "Method Not Allowed: POST required"), null);
                return;
            }

            // 1. Xác thực danh tính server-to-server bằng chữ ký HMAC-SHA256
            String authHeader = exchange.getRequestHeaders().getFirst(McpAuthSigner.HEADER_NAME);
            OptionalLong verifiedActor = signer.verifyActor(authHeader);
            if (verifiedActor.isEmpty()) {
                log.warn("MCP server rejected unauthenticated request from {}", exchange.getRemoteAddress());
                writeJson(exchange, 401, jsonRpcError(null, -32001, "UNAUTHORIZED"), null);
                return;
            }
            long actorId = verifiedActor.getAsLong();

            // 2. Đọc body giới hạn kích thước
            byte[] rawBody = readLimitedBody(exchange.getRequestBody(), MAX_REQUEST_BYTES);
            if (rawBody == null) {
                writeJson(exchange, 413, jsonRpcError(null, -32600, "Request payload too large"), null);
                return;
            }

            JsonNode requestNode;
            try {
                requestNode = json.readTree(rawBody);
            } catch (Exception parseError) {
                writeJson(exchange, 400, jsonRpcError(null, -32700, "Parse error"), null);
                return;
            }

            if (requestNode == null || !requestNode.isObject()
                    || !"2.0".equals(requestNode.path("jsonrpc").asString(""))) {
                writeJson(exchange, 400, jsonRpcError(null, -32600, "Invalid JSON-RPC 2.0 request"), null);
                return;
            }

            String method = requestNode.path("method").asString("");
            JsonNode idNode = requestNode.get("id");
            JsonNode paramsNode = requestNode.path("params");
            Object rpcId = extractRpcId(idNode);

            // Nếu client gửi Mcp-Session-Id (trừ initialize), xác minh session còn tồn tại để hỗ trợ re-init sau restart
            String sessionHeader = exchange.getRequestHeaders().getFirst(McpModels.SESSION_HEADER);
            if (!"initialize".equals(method) && sessionHeader != null && !sessionHeader.isBlank()
                    && !"stateless".equals(sessionHeader) && !sessions.containsKey(sessionHeader)) {
                writeJson(exchange, 404, jsonRpcError(rpcId, -32004, "MCP session expired or unknown"), null);
                return;
            }

            // JSON-RPC notification (không có id)
            if ("notifications/initialized".equals(method)) {
                exchange.getResponseHeaders().set("Cache-Control", "no-store");
                exchange.sendResponseHeaders(202, -1);
                exchange.close();
                return;
            }

            switch (method) {
                case "initialize" -> handleInitialize(exchange, rpcId);
                case "ping" -> writeJson(exchange, 200, jsonRpcResult(rpcId, Map.of()), null);
                case "tools/list" -> handleToolsList(exchange, rpcId, actorId);
                case "tools/call" -> handleToolsCall(exchange, rpcId, actorId, paramsNode);
                default -> writeJson(exchange, 200, jsonRpcError(rpcId, -32601, "Method not found: " + method), null);
            }
        } catch (Exception e) {
            log.warn("MCP server unexpected error: {}", e.getClass().getSimpleName());
            writeJson(exchange, 500, jsonRpcError(null, -32603, "Internal server error"), null);
        }
    }

    private void handleInitialize(HttpExchange exchange, Object rpcId) throws IOException {
        String sessionId = UUID.randomUUID().toString();
        sessions.put(sessionId, System.currentTimeMillis());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("protocolVersion", McpModels.PROTOCOL_VERSION);
        result.put("capabilities", Map.of("tools", Map.of("listChanged", false)));
        result.put("serverInfo", Map.of("name", "edurepo-mcp-server", "version", "1.0.0"));
        writeJson(exchange, 200, jsonRpcResult(rpcId, result), sessionId);
    }

    private void handleToolsList(HttpExchange exchange, Object rpcId, long actorId) throws IOException {
        List<McpToolDefinition> defs = executor.listAuthorizedTools(actorId);
        List<Map<String, Object>> wireTools = new ArrayList<>(defs.size());
        for (McpToolDefinition def : defs) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", def.name());
            item.put("description", def.description());
            item.put("inputSchema", def.inputSchema());
            item.put("annotations", def.annotations());
            wireTools.add(item);
        }
        writeJson(exchange, 200, jsonRpcResult(rpcId, Map.of("tools", wireTools)), null);
    }

    private void handleToolsCall(HttpExchange exchange, Object rpcId, long actorId, JsonNode paramsNode) throws IOException {
        if (paramsNode == null || !paramsNode.isObject()) {
            writeJson(exchange, 200, jsonRpcError(rpcId, -32602, "Invalid params: object expected"), null);
            return;
        }
        String toolName = paramsNode.path("name").asString("");
        JsonNode arguments = paramsNode.get("arguments");
        var outcome = executor.execute(actorId, toolName, arguments);
        if (com.hieu.edurepo.assistant.service.AdminUserQueryService.TOOLS.contains(toolName)
                && ("ACCESS_DENIED".equals(outcome.errorCode()) || "SESSION_EXPIRED".equals(outcome.errorCode()))) {
            writeJson(exchange, 403, jsonRpcError(rpcId, -32003, "FORBIDDEN"), null);
            return;
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("content", List.of(Map.of("type", "text", "text", outcome.serializedJson())));
        result.put("structuredContent", outcome.structuredContent());
        result.put("isError", outcome.isError());
        writeJson(exchange, 200, jsonRpcResult(rpcId, result), null);
    }

    private Map<String, Object> jsonRpcResult(Object id, Object result) {
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("jsonrpc", "2.0");
        envelope.put("id", id);
        envelope.put("result", result);
        return envelope;
    }

    private Map<String, Object> jsonRpcError(Object id, int code, String message) {
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("jsonrpc", "2.0");
        envelope.put("id", id);
        envelope.put("error", Map.of("code", code, "message", message));
        return envelope;
    }

    private void writeJson(HttpExchange exchange, int httpStatus, Map<String, Object> body, String sessionId) throws IOException {
        byte[] bytes = json.writeValueAsString(body).getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        if (sessionId != null) {
            exchange.getResponseHeaders().set(McpModels.SESSION_HEADER, sessionId);
        }
        exchange.sendResponseHeaders(httpStatus, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static Object extractRpcId(JsonNode idNode) {
        if (idNode == null || idNode.isNull()) return null;
        if (idNode.isIntegralNumber()) return idNode.asLong();
        return idNode.asString();
    }

    private static byte[] readLimitedBody(InputStream in, int maxBytes) throws IOException {
        byte[] buffer = new byte[4096];
        var out = new java.io.ByteArrayOutputStream();
        int read;
        while ((read = in.read(buffer)) != -1) {
            if (out.size() + read > maxBytes) return null;
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }
}
