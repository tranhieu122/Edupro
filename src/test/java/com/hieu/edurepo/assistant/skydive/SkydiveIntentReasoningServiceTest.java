package com.hieu.edurepo.assistant.skydive;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.skydive.SkydiveDtos.ActionTarget;
import com.hieu.edurepo.assistant.skydive.SkydiveDtos.PageSnapshot;
import com.hieu.edurepo.assistant.skydive.SkydiveDtos.RecentTurn;
import com.hieu.edurepo.assistant.skydive.SkydiveDtos.UnderstandRequest;
import com.hieu.edurepo.entity.Role;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.UserRepository;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SkydiveIntentReasoningServiceTest {

    private static User mockUser(RoleName... roles) {
        User u = new User();
        u.setId(7L);
        u.setEnabled(true);
        Set<Role> set = new HashSet<>();
        for (RoleName rn : roles) {
            Role r = new Role();
            r.setName(rn);
            set.add(r);
        }
        u.setRoles(set);
        return u;
    }

    private static SkydiveIntentReasoningService buildService(
            UserRepository users, DocumentRepository docs, SkydiveIntentReasoningService.LlmClient llm) {
        var copilot = new SkydiveCopilotService(users, docs);
        return new SkydiveIntentReasoningService(
                users, copilot, new AssistantProperties(), new SkydiveFallbackProperties(), new ObjectMapper(), llm);
    }

    @Test
    void llmSemanticDecisionsCompileSafelyWithRoleAndTargetValidation() {
        UserRepository users = mock(UserRepository.class);
        DocumentRepository docs = mock(DocumentRepository.class);
        when(users.findById(7L)).thenReturn(Optional.of(mockUser(RoleName.ADMIN)));

        // 1. Direct visible targetRef click (destructive button forces confirmation even for admin!)
        var page = new PageSnapshot("/documents", "Tài liệu", "", List.of("Quản lý tài liệu"),
                List.of(
                        new ActionTarget("sd-1", "button", "Xuất báo cáo CSV", "", "", "", "Xuất báo cáo"),
                        new ActionTarget("sd-2", "button", "Xóa tài liệu", "", "", "", "Xóa tài liệu")
                ), List.of());

        var exportService = buildService(users, docs, (sys, usr) -> """
                {"decision":"IN_APP_PLAN","confidence":0.95,"reasoning":"Người dùng muốn bấm nút xuất báo cáo.","targetRef":"sd-1","reply":"Đang nhấn nút Xuất báo cáo CSV…"}
                """);
        var exportRes = exportService.understand(7L, new UnderstandRequest("Ở đây có nút xuất file không bấm giùm mình", page, "control", false, List.of()));
        assertEquals("IN_APP_PLAN", exportRes.decision());
        assertNotNull(exportRes.plan());
        assertEquals("sd-1", exportRes.plan().steps().getFirst().targetRef());
        assertFalse(exportRes.plan().requiresPermission());

        var deleteService = buildService(users, docs, (sys, usr) -> """
                {"decision":"IN_APP_PLAN","confidence":0.9,"reasoning":"Người dùng yêu cầu xóa.","targetRef":"sd-2","reply":"Cần xác nhận xóa."}
                """);
        var deleteRes = deleteService.understand(7L, new UnderstandRequest("Bỏ tài liệu này đi", page, "control", false, List.of()));
        assertEquals("IN_APP_PLAN", deleteRes.decision());
        assertTrue(deleteRes.plan().requiresPermission(), "Destructive LLM target click must still require confirmation");

        // 2. Non-admin is blocked from BROWSER_ACTION even if LLM proposes it
        when(users.findById(7L)).thenReturn(Optional.of(mockUser(RoleName.USER)));
        var browserService = buildService(users, docs, (sys, usr) -> """
                {"decision":"BROWSER_ACTION","confidence":0.92,"reasoning":"Mở YouTube.","normalizedInstruction":"Mở YouTube tìm video Java","reply":"Mở YouTube"}
                """);
        var blockedBrowser = browserService.understand(7L, new UnderstandRequest("Tìm video Java trên YouTube", page, "control", false, List.of()));
        assertEquals("CLARIFY", blockedBrowser.decision());
        assertTrue(blockedBrowser.reply().contains("quản trị viên"));

        // 3. Explicit vs non-explicit ASK_CHATBOT preserves flag
        var askService = buildService(users, docs, (sys, usr) -> """
                {"decision":"ASK_CHATBOT","confidence":0.94,"reasoning":"Câu hỏi kiến thức.","chatQuestion":"Thuật toán Dijkstra khác BFS ở điểm nào?","explicitChatRequest":false,"reply":"Câu hỏi kiến thức"}
                """);
        var askRes = askService.understand(7L, new UnderstandRequest("Dijkstra khác BFS chỗ nào?", page, "control", false, List.of()));
        assertEquals("ASK_CHATBOT", askRes.decision());
        assertFalse(askRes.explicitChatRequest());
        assertEquals("Thuật toán Dijkstra khác BFS ở điểm nào?", askRes.chatQuestion());
    }

    @Test
    void heuristicFallbackUnderstandsIndirectIntentCorrectionsAndQuestionsWhenLlmOffline() {
        UserRepository users = mock(UserRepository.class);
        DocumentRepository docs = mock(DocumentRepository.class);
        when(users.findById(7L)).thenReturn(Optional.of(mockUser(RoleName.ADMIN)));

        var offlineService = buildService(users, docs, (sys, usr) -> {
            throw new IllegalStateException("offline");
        });
        var page = new PageSnapshot("/repository", "Kho học liệu", "", List.of(), List.of(), List.of());

        // 1. Filler noise -> NO_OP
        var noise = offlineService.understand(7L, new UnderstandRequest("à ừm để mình xem đã", page, "control", false, List.of()));
        assertEquals("NO_OP", noise.decision());

        // 2. Indirect dark mode description -> IN_APP_PLAN (SET_THEME dark)
        var dark = offlineService.understand(7L, new UnderstandRequest("Chói mắt quá, tối màn hình lại giùm mình", page, "control", false, List.of()));
        assertEquals("IN_APP_PLAN", dark.decision());
        assertTrue(dark.plan().steps().stream().anyMatch(s -> "SET_THEME".equals(s.type()) && "dark".equals(s.value())));

        // 3. Indirect route description -> /moderation/reports
        var reports = offlineService.understand(7L, new UnderstandRequest("Mở chỗ xem mấy tài liệu người dùng báo cáo vi phạm", page, "control", false, List.of()));
        assertEquals("IN_APP_PLAN", reports.decision());
        assertTrue(reports.plan().steps().stream().anyMatch(s -> "NAVIGATE".equals(s.type()) && "/moderation/reports".equals(s.url())));

        // 4. Context-aware YouTube correction using recentTurns
        var ytHistory = List.of(new RecentTurn("Mở YouTube tìm thuật toán", "BROWSER_ACTION", "Đã phát video 1", "https://www.youtube.com/watch?v=abc123"));
        var switchVid = offlineService.understand(7L, new UnderstandRequest("Không phải cái này, chọn cái thứ 3 đi", page, "control", true, ytHistory));
        assertEquals("BROWSER_ACTION", switchVid.decision());
        assertTrue(switchVid.normalizedInstruction().toLowerCase().contains("video thứ 3")
                || switchVid.normalizedInstruction().toLowerCase().contains("video thu 3"));

        // 5. Contrastive search topic switch ("Thôi đừng tìm Java nữa, đổi sang Python đi")
        var swapTopic = offlineService.understand(7L, new UnderstandRequest("Thôi đừng tìm Java nữa, đổi sang Python đi", page, "control", false, List.of()));
        assertEquals("IN_APP_PLAN", swapTopic.decision());
        assertTrue(swapTopic.plan().steps().stream().anyMatch(s -> "TYPE".equals(s.type()) && "Python".equals(s.value())));

        // 6. Plain question vs explicit Chatbot ask
        var plainQ = offlineService.understand(7L, new UnderstandRequest("Thuật toán Quicksort độ phức tạp là bao nhiêu?", page, "control", false, List.of()));
        assertEquals("ASK_CHATBOT", plainQ.decision());
        assertFalse(plainQ.explicitChatRequest());

        var explicitQ = offlineService.understand(7L, new UnderstandRequest("Nhờ AI giải thích giúp tôi thuật toán Dijkstra", page, "control", false, List.of()));
        assertEquals("ASK_CHATBOT", explicitQ.decision());
        assertTrue(explicitQ.explicitChatRequest());

        // 7. Indirect video seek phrasing -> BROWSER_ACTION ("Tua đến đoạn giữa")
        var seekMid = offlineService.understand(7L, new UnderstandRequest("Đoạn đầu dài quá, bỏ qua tới giữa video đi", page, "control", true, ytHistory));
        assertEquals("BROWSER_ACTION", seekMid.decision());
        assertEquals("Tua đến đoạn giữa", seekMid.normalizedInstruction());
    }
}
