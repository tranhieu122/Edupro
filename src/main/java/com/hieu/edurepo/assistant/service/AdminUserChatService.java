package com.hieu.edurepo.assistant.service;

import com.hieu.edurepo.assistant.dto.AssistantData.GlobalAnswer;
import com.hieu.edurepo.assistant.mcp.*;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.assistant.model.QueryIntent;
import com.hieu.edurepo.repository.UserRepository;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

import static com.hieu.edurepo.assistant.service.AdminUserQueryService.*;

@Service
public class AdminUserChatService {
    private final UserRepository users;
    private final McpBusinessToolExecutor executor;
    private final EduRepoMcpClient client;
    private final ObjectMapper json;
    private final ConversationService conversations;

    public AdminUserChatService(UserRepository users, McpBusinessToolExecutor executor,
                                EduRepoMcpClient client, ObjectMapper json, ConversationService conversations) {
        this.users = users;
        this.executor = executor;
        this.client = client;
        this.json = json;
        this.conversations = conversations;
    }

    public GlobalAnswer ask(long actor, String question) {
        requireAdmin(actor);
        conversations.consumeStandalone(actor);
        var query = AdminUserQuestion.parse(question).orElseThrow();
        if ("READ_ONLY".equals(query.tool())) {
            return answer("Mình chỉ hỗ trợ tra cứu. Bạn có thể cập nhật tài khoản tại trang Quản lý người dùng.",
                    "ANSWER", "ADMIN_READ_ONLY", "SYSTEM");
        }
        if ("CLARIFY".equals(query.tool())) {
            return answer("Bạn muốn xem thống kê, tìm một tài khoản hay xem quyền của một vai trò?",
                    "CLARIFY", "ADMIN_QUERY_CLARIFY", "SYSTEM");
        }
        if ("PAGE_REQUIRED".equals(query.tool())) {
            return answer("Hãy ghi số trang muốn xem và giữ lại bộ lọc, ví dụ “Danh sách Reviewer trang 3”.",
                    "CLARIFY", "ADMIN_PAGE_REQUIRED", "SYSTEM");
        }
        boolean mcp = client.isEnabled();
        String source = mcp ? "MCP" : "DATABASE";
        JsonNode data;
        boolean reportedError;
        try {
            if (mcp) {
                var outcome = client.callTool(actor, query.tool(), query.arguments());
                data = outcome.data();
                reportedError = outcome.isError();
            } else {
                var outcome = executor.execute(actor, query.tool(), json.valueToTree(query.arguments()));
                data = json.valueToTree(outcome.structuredContent());
                reportedError = outcome.isError();
            }
        } catch (McpModels.McpException e) {
            if ("MCP_FORBIDDEN".equals(e.code)) throw denied();
            throw unavailable();
        } catch (org.springframework.dao.DataAccessException e) {
            throw unavailable();
        }
        requireAdmin(actor);
        if (data == null || !data.isObject() || data.path("truncated").asBoolean(false)) throw unavailable();
        String error = data.path("error").asString("");
        if (reportedError != !error.isBlank() || (data.has("error") && error.isBlank())) throw unavailable();
        return switch (error) {
            case "" -> format(query, data, source);
            case "ACCESS_DENIED", "SESSION_EXPIRED" -> throw denied();
            case "USER_NOT_FOUND" -> answer("Không tìm thấy tài khoản có định danh này.", "NO_EVIDENCE", error, source);
            case "AMBIGUOUS_USER", "INVALID_ARGUMENT" -> answer(
                    "Hãy kiểm tra lại định danh hoặc bộ lọc rồi thử lại.", "CLARIFY", error, source);
            default -> throw unavailable();
        };
    }

    private static GlobalAnswer format(AdminUserQuestion query, JsonNode data, String source) {
        try {
            String content = McpAnswerFormatter.formatAdminUsers(query, data);
            if (content.isBlank()) throw unavailable();
            return answer(content, "ANSWER", "ADMIN_USER_RESULT", source);
        } catch (IllegalArgumentException | java.time.DateTimeException e) {
            throw unavailable();
        }
    }

    private void requireAdmin(long actor) {
        if (actor <= 0) throw new AssistantFailure(401, "AUTH_REQUIRED", "Hãy đăng nhập để tiếp tục.");
        if (!AssistantDataAuthorization.canUseTool(users.findById(actor).orElse(null), SUMMARY)) throw denied();
    }

    private static AssistantFailure denied() {
        return new AssistantFailure(403, "ACCESS_DENIED", "Chỉ quản trị viên mới có thể tra cứu dữ liệu này.");
    }

    private static AssistantFailure unavailable() {
        return new AssistantFailure(503, "ADMIN_LOOKUP_UNAVAILABLE", "Dữ liệu quản trị hiện chưa truy xuất được. Bạn hãy thử lại sau.");
    }

    private static GlobalAnswer answer(String content, String status, String code, String source) {
        return new GlobalAnswer(content, status, List.of(), code, true, QueryIntent.ADMIN_SYSTEM_QUERY.name(),
                source, content, List.of(), 0);
    }
}
