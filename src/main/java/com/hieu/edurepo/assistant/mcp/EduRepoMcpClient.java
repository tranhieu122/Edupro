package com.hieu.edurepo.assistant.mcp;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.mcp.McpModels.McpCallResult;
import com.hieu.edurepo.assistant.mcp.McpModels.McpException;
import com.hieu.edurepo.assistant.mcp.McpModels.McpToolDefinition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import javax.net.ssl.SSLException;
import java.net.ConnectException;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * MCP Client phía Spring Boot giao tiếp với MCP Server bằng giao thức
 * Model Context Protocol Streamable HTTP JSON-RPC 2.0.
 *
 * - Thực hiện handshake {@code initialize} -> {@code notifications/initialized}.
 * - Khám phá công cụ qua {@code tools/list} và gọi công cụ qua {@code tools/call}.
 * - Đính kèm danh tính người dùng đã xác thực ({@code actorId}) ký HMAC-SHA256 trên mọi request.
 * - Áp dụng allowlist phía client, chặn tham số giả mạo danh tính, timeout chặt và báo lỗi rõ
 *   {@code MCP_UNAVAILABLE}/{@code MCP_TIMEOUT} mà không làm sập luồng RAG.
 */
@Service
public class EduRepoMcpClient {

    private static final Logger log = LoggerFactory.getLogger(EduRepoMcpClient.class);
    private static final int MAX_RESPONSE_BYTES = 256 * 1024;

    private final AssistantProperties properties;
    private final EduRepoMcpServer embeddedServer;
    private final McpAuthSigner signer;
    private final ObjectMapper json;
    private final AtomicLong rpcSequence = new AtomicLong(1);
    private volatile HttpClient httpClient;
    private volatile URI initializedEndpoint;
    private volatile String activeSessionId;

    public EduRepoMcpClient(AssistantProperties properties,
                            EduRepoMcpServer embeddedServer,
                            McpAuthSigner signer,
                            ObjectMapper json) {
        this.properties = properties;
        this.embeddedServer = embeddedServer;
        this.signer = signer;
        this.json = json;
    }

    public boolean isEnabled() {
        return properties.isEnabled() && properties.getMcp().isEnabled();
    }

    /**
     * Khám phá danh sách công cụ chỉ đọc được phép cho {@code actorId} qua MCP {@code tools/list}.
     */
    public List<McpToolDefinition> listTools(long actorId) {
        requireEnabled();
        if (actorId <= 0) {
            throw new McpException("MCP_UNAUTHORIZED", "Yêu cầu phiên đăng nhập hợp lệ.");
        }
        URI endpoint = resolveEndpoint();
        ensureInitialized(endpoint, actorId);
        JsonNode result = sendJsonRpc(endpoint, actorId, "tools/list", Map.of(), defaultTimeout());
        JsonNode toolsNode = result.path("tools");
        if (!toolsNode.isArray()) {
            throw new McpException("MCP_PROTOCOL_ERROR", "Phản hồi tools/list từ MCP không hợp lệ.");
        }
        List<McpToolDefinition> discovered = new ArrayList<>();
        for (JsonNode tool : toolsNode) {
            String name = tool.path("name").asString("");
            if (!McpBusinessToolExecutor.ALLOWED_TOOLS.contains(name)) {
                continue;
            }
            String description = tool.path("description").asString("");
            @SuppressWarnings("unchecked")
            Map<String, Object> inputSchema = json.convertValue(tool.path("inputSchema"), Map.class);
            @SuppressWarnings("unchecked")
            Map<String, Object> annotations = tool.has("annotations") && tool.path("annotations").isObject()
                    ? json.convertValue(tool.path("annotations"), Map.class) : Map.of();
            discovered.add(new McpToolDefinition(name, description,
                    inputSchema == null ? Map.of() : inputSchema, annotations));
        }
        return List.copyOf(discovered);
    }

    /**
     * Chuyển đổi danh sách công cụ khám phá được từ MCP {@code tools/list} sang định dạng tools của OpenAI.
     */
    public List<Map<String, Object>> openAiToolDefinitions(long actorId) {
        List<McpToolDefinition> tools = listTools(actorId);
        List<Map<String, Object>> openAiDefs = new ArrayList<>(tools.size());
        for (McpToolDefinition def : tools) {
            if (com.hieu.edurepo.assistant.service.AdminUserQueryService.TOOLS.contains(def.name())) continue;
            openAiDefs.add(Map.of(
                    "type", "function",
                    "function", Map.of(
                            "name", def.name(),
                            "description", def.description(),
                            "parameters", def.inputSchema()
                    )
            ));
        }
        return List.copyOf(openAiDefs);
    }

    public McpCallResult callTool(long actorId, String toolName, Map<String, Object> arguments) {
        return callTool(actorId, toolName, arguments, Long.MAX_VALUE);
    }

    /**
     * Gọi một công cụ nghiệp vụ chỉ đọc qua giao thức MCP {@code tools/call}.
     */
    public McpCallResult callTool(long actorId, String toolName, Map<String, Object> arguments, long remainingNanos) {
        requireEnabled();
        long started = System.nanoTime();
        String safeName = toolName == null ? "" : toolName.strip();
        if (!McpBusinessToolExecutor.ALLOWED_TOOLS.contains(safeName)) {
            throw new McpException("MCP_TOOL_NOT_ALLOWED", "Công cụ không thuộc danh sách chỉ đọc được phép.");
        }
        if (actorId <= 0) {
            throw new McpException("MCP_UNAUTHORIZED", "Yêu cầu phiên đăng nhập hợp lệ.");
        }
        Map<String, Object> safeArgs = arguments == null ? Map.of() : arguments;
        if (containsForbiddenIdentityArg(safeArgs)) {
            throw new McpException("FORBIDDEN_PARAMETER",
                    "Không được phép truyền định danh người dùng hoặc vai trò qua tham số công cụ.");
        }

        URI endpoint = resolveEndpoint();
        Duration timeout = boundedTimeout(remainingNanos);
        ensureInitialized(endpoint, actorId);

        Map<String, Object> params = new LinkedHashMap<>();
        params.put("name", safeName);
        params.put("arguments", safeArgs);

        JsonNode result = sendJsonRpc(endpoint, actorId, "tools/call", params, timeout);
        boolean isError = result.path("isError").asBoolean(false);
        String textJson = extractTextContent(result);
        JsonNode dataNode = result.has("structuredContent") && !result.get("structuredContent").isNull()
                ? result.get("structuredContent")
                : parseSafeJson(textJson);

        String errorCode = isError
                ? (dataNode != null && dataNode.has("error") ? dataNode.path("error").asString("TOOL_ERROR") : "TOOL_ERROR")
                : null;
        String message = dataNode != null && dataNode.has("message")
                ? dataNode.path("message").asString("") : "";
        String rawJson = (textJson != null && !textJson.isBlank())
                ? textJson : dataNode != null ? json.writeValueAsString(dataNode) : "{}";

        long durationMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
        log.info("MCP client tools/call completed: requestId={} actorRef={} tool={} isError={} errorCode={} durationMs={}",
                MDC.get("requestId"), com.hieu.edurepo.assistant.retrieval.AssistantMonitoringService.safeId(Long.toString(actorId)),
                safeName, isError, errorCode, durationMs);
        return new McpCallResult(safeName, !isError, isError, errorCode, message, dataNode, rawJson, durationMs);
    }

    public void resetSession() {
        this.initializedEndpoint = null;
        this.activeSessionId = null;
    }

    private void ensureInitialized(URI endpoint, long actorId) {
        if (endpoint.equals(initializedEndpoint) && activeSessionId != null) {
            return;
        }
        synchronized (this) {
            if (endpoint.equals(initializedEndpoint) && activeSessionId != null) {
                return;
            }
            Map<String, Object> initParams = Map.of(
                    "protocolVersion", McpModels.PROTOCOL_VERSION,
                    "capabilities", Map.of(),
                    "clientInfo", Map.of("name", "edurepo-chatbot-client", "version", "1.0.0")
            );
            HttpResponse<String> response = sendRawRpc(endpoint, actorId, "initialize", initParams, defaultTimeout(), true);
            JsonNode root = parseRpcEnvelope(response.body());
            if (root.has("error") && !root.get("error").isNull()) {
                throw new McpException("MCP_PROTOCOL_ERROR", "Không thể khởi tạo phiên MCP.");
            }
            String sessionId = response.headers().firstValue(McpModels.SESSION_HEADER).orElse("stateless");
            this.activeSessionId = sessionId;
            this.initializedEndpoint = endpoint;

            // Gửi notification notifications/initialized theo đặc tả MCP
            try {
                sendRawRpc(endpoint, actorId, "notifications/initialized", Map.of(), defaultTimeout(), false);
            } catch (McpException ignored) {
                // Notification lỗi nhẹ không chặn phiên nếu server không yêu cầu notification
            }
        }
    }

    private JsonNode sendJsonRpc(URI endpoint, long actorId, String method, Map<String, Object> params, Duration timeout) {
        HttpResponse<String> response;
        try {
            response = sendRawRpc(endpoint, actorId, method, params, timeout, true);
        } catch (McpException ex) {
            if ("MCP_SESSION_EXPIRED".equals(ex.code) && !"initialize".equals(method)) {
                resetSession();
                ensureInitialized(endpoint, actorId);
                response = sendRawRpc(endpoint, actorId, method, params, timeout, true);
            } else {
                throw ex;
            }
        }
        JsonNode root = parseRpcEnvelope(response.body());
        if (root.has("error") && !root.get("error").isNull()) {
            int code = root.path("error").path("code").asInt(-32603);
            if (code == -32001) {
                throw new McpException("MCP_UNAUTHORIZED", "Xác thực MCP không hợp lệ.");
            }
            if (code == -32003) {
                throw new McpException("MCP_FORBIDDEN", "Bạn không có quyền truy cập công cụ MCP này.");
            }
            throw new McpException("MCP_PROTOCOL_ERROR", "MCP trả về lỗi giao thức (" + code + ").");
        }
        return root.path("result");
    }

    private HttpResponse<String> sendRawRpc(URI endpoint, long actorId, String method,
                                            Map<String, Object> params, Duration timeout, boolean includeId) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("jsonrpc", "2.0");
        if (includeId) {
            payload.put("id", rpcSequence.getAndIncrement());
        }
        payload.put("method", method);
        payload.put("params", params == null ? Map.of() : params);

        String body = json.writeValueAsString(payload);
        var builder = HttpRequest.newBuilder(endpoint)
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .header(McpAuthSigner.HEADER_NAME, signer.signActor(actorId))
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        if (activeSessionId != null && !"initialize".equals(method)) {
            builder.header(McpModels.SESSION_HEADER, activeSessionId);
        }

        try {
            HttpResponse<String> response = client().send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.body() != null && response.body().length() > MAX_RESPONSE_BYTES) {
                throw new McpException("MCP_PROTOCOL_ERROR", "Phản hồi từ MCP vượt giới hạn kích thước.");
            }
            int status = response.statusCode();
            if (status == 401) {
                resetSession();
                throw new McpException("MCP_UNAUTHORIZED", "Phiên xác thực MCP bị từ chối.");
            }
            if (status == 403) {
                throw new McpException("MCP_FORBIDDEN", "Bạn không có quyền gọi công cụ MCP này.");
            }
            if (status == 404 && !"initialize".equals(method)) {
                resetSession();
                throw new McpException("MCP_SESSION_EXPIRED", "Phiên MCP đã hết hạn, cần khởi tạo lại.");
            }
            if (status != 200 && status != 202) {
                resetSession();
                throw new McpException("MCP_UNAVAILABLE", "Máy chủ MCP không sẵn sàng (HTTP " + status + ").");
            }
            return response;
        } catch (McpException e) {
            throw e;
        } catch (HttpTimeoutException e) {
            resetSession();
            throw new McpException("MCP_TIMEOUT", "Kết nối tới máy chủ MCP quá thời gian chờ.", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new McpException("MCP_TIMEOUT", "Yêu cầu tới máy chủ MCP bị gián đoạn.", e);
        } catch (ConnectException | UnknownHostException | SSLException e) {
            resetSession();
            throw new McpException("MCP_UNAVAILABLE", "Không thể kết nối tới máy chủ MCP.", e);
        } catch (Exception e) {
            resetSession();
            throw new McpException("MCP_UNAVAILABLE", "Máy chủ MCP hiện không phản hồi.", e);
        }
    }

    private JsonNode parseRpcEnvelope(String body) {
        if (body == null || body.isBlank()) {
            throw new McpException("MCP_PROTOCOL_ERROR", "Phản hồi MCP rỗng.");
        }
        try {
            JsonNode root = json.readTree(body);
            if (root == null || !root.isObject() || !"2.0".equals(root.path("jsonrpc").asString(""))) {
                throw new McpException("MCP_PROTOCOL_ERROR", "Phản hồi MCP không đúng chuẩn JSON-RPC 2.0.");
            }
            return root;
        } catch (McpException e) {
            throw e;
        } catch (Exception e) {
            throw new McpException("MCP_PROTOCOL_ERROR", "Không thể đọc JSON từ phản hồi MCP.", e);
        }
    }

    private URI resolveEndpoint() {
        String configured = properties.getMcp().getServerUrl();
        if (configured != null && !configured.isBlank()) {
            try {
                URI uri = URI.create(configured);
                boolean loopback = Set.of("localhost", "127.0.0.1", "[::1]").contains(uri.getHost());
                if ((!"https".equalsIgnoreCase(uri.getScheme()) && !loopback)
                        || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null) {
                    throw new McpException("MCP_UNAVAILABLE", "Cấu hình địa chỉ MCP server không hợp lệ.");
                }
                return uri;
            } catch (McpException e) {
                throw e;
            } catch (Exception e) {
                throw new McpException("MCP_UNAVAILABLE", "Địa chỉ MCP server không hợp lệ.", e);
            }
        }
        URI embedded = embeddedServer != null ? embeddedServer.getEndpointUri() : null;
        if (embedded == null) {
            throw new McpException("MCP_UNAVAILABLE", "Máy chủ MCP hiện chưa khởi động hoặc đã ngắt kết nối.");
        }
        return embedded;
    }

    private String extractTextContent(JsonNode result) {
        JsonNode content = result.path("content");
        if (content.isArray()) {
            for (JsonNode item : content) {
                if ("text".equals(item.path("type").asString(""))) {
                    return item.path("text").asString("");
                }
            }
        }
        return "";
    }

    private JsonNode parseSafeJson(String text) {
        if (text == null || text.isBlank()) return json.createObjectNode();
        try {
            return json.readTree(text);
        } catch (Exception ignored) {
            return json.createObjectNode();
        }
    }

    private static boolean containsForbiddenIdentityArg(Object value) {
        if (value == null) return false;
        if (value instanceof Map<?, ?> map) {
            for (var entry : map.entrySet()) {
                if (entry.getKey() != null && McpBusinessToolExecutor.FORBIDDEN_IDENTITY_PARAMS.contains(String.valueOf(entry.getKey()))) {
                    return true;
                }
                if (containsForbiddenIdentityArg(entry.getValue())) return true;
            }
        } else if (value instanceof Collection<?> col) {
            for (Object item : col) {
                if (containsForbiddenIdentityArg(item)) return true;
            }
        } else if (value instanceof JsonNode node) {
            if (node.isObject()) {
                for (String forbidden : McpBusinessToolExecutor.FORBIDDEN_IDENTITY_PARAMS) {
                    if (node.has(forbidden)) return true;
                }
                for (var entry : node.properties()) {
                    if (containsForbiddenIdentityArg(entry.getValue())) return true;
                }
            } else if (node.isArray()) {
                for (JsonNode child : node) {
                    if (containsForbiddenIdentityArg(child)) return true;
                }
            }
        }
        return false;
    }

    private void requireEnabled() {
        if (!isEnabled()) {
            throw new McpException("MCP_DISABLED", "Tích hợp MCP đang tắt.");
        }
    }

    private Duration defaultTimeout() {
        return Duration.ofSeconds(Math.max(1, properties.getMcp().getTimeoutSeconds()));
    }

    private Duration boundedTimeout(long remainingNanos) {
        long maxNanos = TimeUnit.SECONDS.toNanos(Math.max(1, properties.getMcp().getTimeoutSeconds()));
        long effective = Math.min(maxNanos, Math.max(TimeUnit.MILLISECONDS.toNanos(250), remainingNanos));
        return Duration.ofNanos(effective);
    }

    private HttpClient client() {
        HttpClient current = httpClient;
        if (current != null) return current;
        synchronized (this) {
            if (httpClient == null) {
                httpClient = HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(Math.min(5, Math.max(1, properties.getMcp().getTimeoutSeconds()))))
                        .followRedirects(HttpClient.Redirect.NEVER)
                        .build();
            }
            return httpClient;
        }
    }
}
