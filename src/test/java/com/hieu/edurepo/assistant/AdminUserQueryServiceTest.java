package com.hieu.edurepo.assistant;

import com.hieu.edurepo.assistant.model.QueryIntent;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.assistant.mcp.EduRepoMcpClient;
import com.hieu.edurepo.assistant.mcp.McpBusinessToolExecutor;
import com.hieu.edurepo.assistant.mcp.McpModels.McpCallResult;
import com.hieu.edurepo.assistant.service.AdminUserChatService;
import com.hieu.edurepo.assistant.service.AdminUserQueryService;
import com.hieu.edurepo.assistant.service.AdminUserQuestion;
import com.hieu.edurepo.assistant.service.AssistantQueryRouter;
import com.hieu.edurepo.assistant.service.ConversationService;
import com.hieu.edurepo.entity.Role;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.repository.UserRepository;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AdminUserQueryServiceTest {
    @Test
    void routesManagementQuestionsBeforeRag() {
        var router = new AssistantQueryRouter();
        for (var question : Set.of(
                "Hệ thống có bao nhiêu người dùng?", "Có bao nhiêu Reviewer?", "Các vai trò có quyền gì?",
                "Có bao nhiêu Admin và Reviewer?",
                "Reviewer được làm gì?", "Tìm tài khoản hieu123.", "Liệt kê các tài khoản bị khóa.",
                "Tài khoản hieu123 có vai trò gì?", "So sánh Submitter và User.",
                "Hệ thống có những vai trò nào?", "Ai được sử dụng AI nhận xét Rubric?",
                "Vai trò nào được duyệt tài liệu?", "Liệt kê tối đa 10 Submitter.",
                "Trang tiếp theo của danh sách Reviewer.", "Tài khoản hieu123 có đang bị khóa không?")) {
            assertEquals(QueryIntent.ADMIN_SYSTEM_QUERY, router.route(question, null).intent(), question);
        }
        for (var question : Set.of("Spring Security là gì?", "Giải thích trí tuệ nhân tạo.")) {
            assertEquals(QueryIntent.RAG_CONTENT_QUERY, router.route(question, null).intent(), question);
        }
        var query = AdminUserQuestion.parse("Tìm người dùng có tên Nguyễn Văn A?").orElseThrow();
        assertEquals("Nguyễn Văn A", query.arguments().get("keyword"));
        assertEquals("hieu123", AdminUserQuestion.parse("Tài khoản hieu123 có vai trò gì?")
                .orElseThrow().arguments().get("username"));
    }

    @Test
    void distinguishesDocumentQueriesAndKeepsExplicitUserFilters() {
        assertTrue(AdminUserQuestion.parse("Có bao nhiêu tài liệu do người dùng tải lên?").isEmpty());
        assertTrue(AdminUserQuestion.parse("Liệt kê tài liệu của Reviewer").isEmpty());
        var count = AdminUserQuestion.parse("Có bao nhiêu Submitter đang bị khóa?").orElseThrow();
        assertTrue(count.countOnly());
        assertEquals("SUBMITTER", count.arguments().get("roleFilter"));
        assertEquals(true, count.arguments().get("locked"));
        var unlocked = AdminUserQuestion.parse("Có bao nhiêu tài khoản không bị khóa?").orElseThrow();
        assertEquals(false, unlocked.arguments().get("locked"));
        assertEquals("PAGE_REQUIRED", AdminUserQuestion.parse("Trang tiếp theo của danh sách Reviewer").orElseThrow().tool());
        assertEquals(2, AdminUserQuestion.parse("Danh sách Reviewer trang 3").orElseThrow().arguments().get("page"));
    }

    @Test
    void requiredAdminQuestionsSelectReadOnlyTools() {
        var multipleRoles = AdminUserQuestion.parse("Có bao nhiêu Admin và Reviewer?").orElseThrow();
        assertEquals(AdminUserQueryService.SUMMARY, multipleRoles.tool());
        assertEquals(Set.of(RoleName.ADMIN, RoleName.REVIEWER), multipleRoles.roles());
        assertEquals(AdminUserQueryService.SEARCH,
                AdminUserQuestion.parse("Những tài khoản nào đang bị khóa?").orElseThrow().tool());
        assertEquals(AdminUserQueryService.ROLES,
                AdminUserQuestion.parse("Quyền hạn của Reviewer trong EduRepo là gì?").orElseThrow().tool());
    }

    @Test
    void rejectsMcpToolErrorWithoutAnErrorCodeEvenIfItContainsCounts() {
        var users = mock(UserRepository.class);
        var executor = mock(McpBusinessToolExecutor.class);
        var client = mock(EduRepoMcpClient.class);
        var conversations = mock(ConversationService.class);
        var json = JsonMapper.builder().build();
        var actor = new User();
        actor.setRoles(Set.of(new Role(RoleName.ADMIN)));
        when(users.findById(7L)).thenReturn(Optional.of(actor));
        when(client.isEnabled()).thenReturn(true);
        when(client.callTool(7L, AdminUserQueryService.SEARCH,
                Map.of("locked", true, "limit", 1))).thenReturn(
                new McpCallResult(AdminUserQueryService.SEARCH,
                        false, true, null, "", json.readTree("{\"totalElements\":17}"), "", 0));
        var chat = new AdminUserChatService(users, executor, client, json, conversations);
        var failure = assertThrows(AssistantFailure.class, () -> chat.ask(7, "Có bao nhiêu tài khoản bị khóa?"));
        assertEquals("ADMIN_LOOKUP_UNAVAILABLE", failure.code);
        verifyNoInteractions(executor);
    }

    @Test
    void catalogCoversEveryDefinedRole() {
        assertEquals(Set.of(RoleName.values()), AdminUserQueryService.CATALOG.stream()
                .map(AdminUserQueryService.RoleDescription::code).collect(Collectors.toSet()));
        assertEquals(RoleName.values().length, AdminUserQueryService.CATALOG.size());
    }
}
