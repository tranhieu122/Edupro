package com.hieu.edurepo.assistant.skydive;

import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.assistant.skydive.SkydiveDtos.ActionTarget;
import com.hieu.edurepo.assistant.skydive.SkydiveDtos.PageSnapshot;
import com.hieu.edurepo.assistant.skydive.SkydiveDtos.PlanRequest;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.Role;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SkydiveCopilotServiceTest {
    @Test
    void explicitClickResolvesOnlyOneExactVisibleLabelAndNeverNavigatesByKeyword() {
        UserRepository users = mock(UserRepository.class);
        DocumentRepository docs = mock(DocumentRepository.class);
        when(users.findById(7L)).thenReturn(Optional.of(mockUser(RoleName.ADMIN)));
        var service = new SkydiveCopilotService(users, docs);
        var correct = new ActionTarget("save", "button", "", "", "", "", "Lưu tài liệu");
        var delete = new ActionTarget("delete", "button", "Xóa tài liệu", "", "", "", "");
        var repository = new ActionTarget("repo", "a", "Kho học liệu", "/repository", "", "", "");
        var page = new PageSnapshot("/assistant", "Chatbot", "", List.of(), List.of(delete, correct, repository), List.of());
        for (String command : List.of("Ấn vào nút lưu tài liệu", "Nhấp chuột vào nút lưu tài liệu", "Click nút lưu tài liệu", "Bấm nút lưu tài liệu giúp tôi")) {
            var result = service.plan(7L, new PlanRequest(command, page, false));
            assertEquals("save", result.steps().getFirst().targetRef());
            assertEquals("CLICK", result.steps().getFirst().type());
            assertFalse(result.requiresPermission());
        }
        assertEquals("CLICK", service.plan(7L, new PlanRequest("Bấm nút kho học liệu", page, false)).steps().getFirst().type());
        assertThrows(AssistantFailure.class, () -> service.plan(7L, new PlanRequest("Bấm nút tài liệu", page, false)));
        var duplicate = new PageSnapshot("/assistant", "", "", List.of(), List.of(correct,
                new ActionTarget("other", "button", "Lưu tài liệu", "", "", "", "")), List.of());
        assertThrows(AssistantFailure.class, () -> service.plan(7L, new PlanRequest("Bấm nút lưu tài liệu", duplicate, false)));
        when(users.findById(7L)).thenReturn(Optional.of(mockUser(RoleName.USER)));
        assertTrue(service.plan(7L, new PlanRequest("Bấm nút lưu tài liệu", page, false)).requiresPermission());
    }

    private static User mockUser(RoleName... roles) {
        User u = new User();
        u.setId(7L);
        u.setEnabled(true);
        Set<Role> roleSet = new java.util.HashSet<>();
        for (RoleName rn : roles) {
            Role r = new Role();
            r.setName(rn);
            roleSet.add(r);
        }
        u.setRoles(roleSet);
        return u;
    }

    @Test
    void plansCrossPageRepositorySearchAndSortActions() {
        UserRepository users = mock(UserRepository.class);
        DocumentRepository docs = mock(DocumentRepository.class);
        when(users.findById(7L)).thenReturn(Optional.of(mockUser(RoleName.USER)));

        var service = new SkydiveCopilotService(users, docs);
        var page = new PageSnapshot("/assistant", "Chatbot", "", List.of(), List.of(), List.of());
        var res = service.plan(7L, new PlanRequest(
                "Mở kho học liệu và tìm kiếm Java Spring sắp xếp đánh giá cao nhất", page, false));

        assertTrue(res.ok());
        assertEquals("ACT", res.mode());
        assertTrue(res.requiresPermission());
        assertTrue(res.steps().stream().anyMatch(s -> "NAVIGATE".equals(s.type()) && "/repository".equals(s.url())));
        assertTrue(res.steps().stream().anyMatch(s -> "TYPE".equals(s.type()) && "Java Spring".equals(s.value())));
        assertTrue(res.steps().stream().anyMatch(s -> "SET_HIDDEN".equals(s.type()) && "top-rated".equals(s.value())));
        assertTrue(res.steps().stream().anyMatch(s -> "SUBMIT_OR_CLICK".equals(s.type())));

        var newestSortOnly = service.plan(7L, new PlanRequest(
                "Sắp xếp tài liệu mới nhất", new PageSnapshot("/repository", "Kho", "", List.of(), List.of(), List.of()), false));
        assertTrue(newestSortOnly.steps().stream().anyMatch(s -> "SELECT".equals(s.type()) && "newest".equals(s.value())));
    }

    @Test
    void enforcesReadOnlyUiAuditWithoutMutations() {
        UserRepository users = mock(UserRepository.class);
        DocumentRepository docs = mock(DocumentRepository.class);
        when(users.findById(7L)).thenReturn(Optional.of(mockUser(RoleName.USER)));

        var service = new SkydiveCopilotService(users, docs);
        var page = new PageSnapshot("/", "EduRepo", "", List.of(), List.of(), List.of());
        var res = service.plan(7L, new PlanRequest(
                "Mở giao diện chatbot, kiểm tra các nút chức năng, bố cục, thanh cuộn và lỗi hiển thị. Chỉ kiểm tra, không tự ý sửa mã nguồn.",
                page, false));

        assertTrue(res.ok());
        assertEquals("INSPECT", res.mode());
        assertTrue(res.steps().stream().anyMatch(s -> "NAVIGATE".equals(s.type()) && "/assistant".equals(s.url())));
        assertTrue(res.steps().stream().anyMatch(s -> "AUDIT_UI".equals(s.type())));
        assertFalse(res.steps().stream().anyMatch(s -> "CLICK".equals(s.type()) || "TYPE".equals(s.type())));
    }

    @Test
    void blocksPrivilegedRoutesForRegularUsers() {
        UserRepository users = mock(UserRepository.class);
        DocumentRepository docs = mock(DocumentRepository.class);
        when(users.findById(7L)).thenReturn(Optional.of(mockUser(RoleName.USER)));

        var service = new SkydiveCopilotService(users, docs);
        var page = new PageSnapshot("/assistant", "Chatbot", "", List.of(), List.of(), List.of());
        var adminRes = service.plan(7L, new PlanRequest("Mở nhật ký hệ thống audit-logs", page, false));
        assertFalse(adminRes.steps().stream().anyMatch(s -> "/admin/audit-logs".equals(s.url())));
        assertTrue(adminRes.notes().stream().anyMatch(n -> n.contains("quản trị viên")));

        var docsRes = service.plan(7L, new PlanRequest("Mở tài liệu của tôi", page, false));
        assertFalse(docsRes.steps().stream().anyMatch(s -> "/documents".equals(s.url())));
        assertTrue(docsRes.notes().stream().anyMatch(n -> n.contains("/documents")));
    }

    @Test
    void opensMatchingPublishedDocumentAndJumpsToRequestedPdfPage() {
        UserRepository users = mock(UserRepository.class);
        DocumentRepository docs = mock(DocumentRepository.class);
        when(users.findById(7L)).thenReturn(Optional.of(mockUser(RoleName.USER)));
        Document matched = new Document();
        matched.setId(328L);
        matched.setTitle("Toán học cho Học máy");
        when(docs.searchPublishedAdvanced(anyString(), isNull(), isNull(), isNull(), isNull(), isNull(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(matched)));

        var service = new SkydiveCopilotService(users, docs);
        var page = new PageSnapshot("/assistant", "Chatbot", "", List.of(), List.of(), List.of());
        var res = service.plan(7L, new PlanRequest("Mở tài liệu Python trang 12", page, false));

        assertTrue(res.steps().stream().anyMatch(s -> "NAVIGATE".equals(s.type()) && "/repository/328".equals(s.url())));
        assertTrue(res.steps().stream().anyMatch(s -> "JUMP_PDF_PAGE".equals(s.type()) && "12".equals(s.value())
                && s.selector().contains("iframe.document-reader-frame")));
    }

    @Test
    void supportsScreenVisionAndFlagsDestructiveVisibleTargetForConfirmation() {
        UserRepository users = mock(UserRepository.class);
        DocumentRepository docs = mock(DocumentRepository.class);
        when(users.findById(7L)).thenReturn(Optional.of(mockUser(RoleName.USER)));

        var service = new SkydiveCopilotService(users, docs);
        assertThrows(AssistantFailure.class, () -> service.plan(7L,
                new PlanRequest("Chia sẻ màn hình để AI quan sát", null, false)));
        when(users.findById(7L)).thenReturn(Optional.of(mockUser(RoleName.ADMIN)));
        var screenRes = service.plan(7L, new PlanRequest("Chia sẻ màn hình để AI quan sát", null, false));
        assertTrue(screenRes.steps().stream().anyMatch(s -> "SCREEN_SHARE".equals(s.type())));

        var destructivePage = new PageSnapshot("/documents", "Tài liệu", "", List.of(),
                List.of(new ActionTarget("sd-9", "button", "Xóa tài liệu", "", "", "", "Xóa tài liệu")), List.of());
        var clickRes = service.plan(7L, new PlanRequest("Nhấn nút xóa tài liệu", destructivePage, false));
        assertTrue(clickRes.steps().stream().anyMatch(s -> "sd-9".equals(s.targetRef()) && s.requiresConfirm()));

        assertFalse(SkydiveCopilotService.isSafeRelativeUrl("https://evil.example/phish"));
        assertFalse(SkydiveCopilotService.isSafeRelativeUrl("//evil.example"));
        assertFalse(SkydiveCopilotService.isSafeRelativeUrl("/view/../admin"));
        assertTrue(SkydiveCopilotService.isSafeRelativeUrl("/repository?keyword=java"));
        assertThrows(AssistantFailure.class, () -> service.plan(7L, new PlanRequest("   ", null, false)));
    }

    @Test
    void adminInspectsAndActsOnTheCurrentPageWithoutScreenCaptureOrApproval() {
        UserRepository users = mock(UserRepository.class);
        DocumentRepository docs = mock(DocumentRepository.class);
        when(users.findById(7L)).thenReturn(Optional.of(mockUser(RoleName.ADMIN)));
        var service = new SkydiveCopilotService(users, docs);
        var page = new PageSnapshot("/assistant", "Chatbot", "", List.of(), List.of(), List.of());
        for (String command : List.of("Nhìn màn hình", "Xem màn hình đang mở",
                "Kiểm tra giao diện", "Nhìn màn hình rồi bật chế độ tối",
                "Mở quản lý người dùng", "Cuộn xuống cuối trang")) {
            var result = service.plan(7L, new PlanRequest(command, page, false));
            assertFalse(result.requiresPermission(), command);
            assertFalse(result.steps().stream().anyMatch(step -> "SCREEN_SHARE".equals(step.type())), command);
            assertFalse(result.steps().isEmpty(), command);
        }
        var combined = service.plan(7L, new PlanRequest("Nhìn màn hình rồi bật chế độ tối", page, false));
        assertTrue(combined.steps().stream().anyMatch(step -> "SET_THEME".equals(step.type())));
        assertTrue(combined.steps().stream().anyMatch(step -> "AUDIT_UI".equals(step.type())));
    }

    @Test
    void autoApprovesSafePlansForAdminsButConfirmsDestructiveSteps() {
        UserRepository users = mock(UserRepository.class);
        DocumentRepository docs = mock(DocumentRepository.class);
        when(users.findById(7L)).thenReturn(Optional.of(mockUser(RoleName.ADMIN)));

        var service = new SkydiveCopilotService(users, docs);
        var page = new PageSnapshot("/assistant", "Chatbot", "", List.of(), List.of(), List.of());
        var safeRes = service.plan(7L, new PlanRequest("Tìm tài liệu về backend", page, false));
        assertTrue(safeRes.ok());
        assertFalse(safeRes.requiresPermission());

        var destructivePage = new PageSnapshot("/documents", "Tài liệu", "", List.of(),
                List.of(new ActionTarget("sd-9", "button", "Xóa tài liệu", "", "", "", "Xóa tài liệu")), List.of());
        var destructiveRes = service.plan(7L, new PlanRequest("Nhấn nút xóa tài liệu", destructivePage, false));
        assertTrue(destructiveRes.requiresPermission());

        var adminUsers = service.plan(7L, new PlanRequest("Mở quản lý người dùng", page, false));
        assertTrue(adminUsers.steps().stream().anyMatch(s -> "NAVIGATE".equals(s.type()) && "/admin/users".equals(s.url())));
        var adminAiIdx = service.plan(7L, new PlanRequest("Mở chỉ mục RAG", page, false));
        assertTrue(adminAiIdx.steps().stream().anyMatch(s -> "NAVIGATE".equals(s.type()) && "/admin/ai-indexing".equals(s.url())));
        var adminMod = service.plan(7L, new PlanRequest("Mở kiểm duyệt nội dung", page, false));
        assertTrue(adminMod.steps().stream().anyMatch(s -> "NAVIGATE".equals(s.type()) && "/admin/moderation".equals(s.url())));
    }

    @Test
    void plansRatingTierAuthorDocumentAndAdminUserSearchesDirectlyInUi() {
        UserRepository users = mock(UserRepository.class);
        DocumentRepository docs = mock(DocumentRepository.class);
        when(users.findById(7L)).thenReturn(Optional.of(mockUser(RoleName.ADMIN)));

        var service = new SkydiveCopilotService(users, docs);
        var page = new PageSnapshot("/assistant", "Chatbot", "", List.of(), List.of(), List.of());

        var high = service.plan(7L, new PlanRequest("Tìm kiếm cho tôi tài liệu đánh giá cao", page, false));
        assertFalse(high.requiresPermission());
        assertTrue(high.steps().stream().anyMatch(s -> "NAVIGATE".equals(s.type()) && "/repository".equals(s.url())));
        assertTrue(high.steps().stream().anyMatch(s -> "SELECT".equals(s.type()) && "top-rated".equals(s.value())));

        var med = service.plan(7L, new PlanRequest("Tìm tài liệu đánh giá trung bình", page, false));
        assertTrue(med.steps().stream().anyMatch(s -> "SELECT".equals(s.type()) && "medium-rated".equals(s.value())));

        var low = service.plan(7L, new PlanRequest("Tìm tài liệu đánh giá thấp", page, false));
        assertTrue(low.steps().stream().anyMatch(s -> "SELECT".equals(s.type()) && "low-rated".equals(s.value())));

        var mostViewed = service.plan(7L, new PlanRequest("Tìm tài liệu có nhiều lượt xem nhất", page, false));
        assertTrue(mostViewed.steps().stream().anyMatch(s -> "NAVIGATE".equals(s.type()) && "/repository".equals(s.url())));
        assertTrue(mostViewed.steps().stream().anyMatch(s -> "SELECT".equals(s.type()) && "most-viewed".equals(s.value())));
        assertFalse(mostViewed.steps().stream().anyMatch(s -> "TYPE".equals(s.type())),
                "Must not type sort phrase 'có nhiều lượt xem nhất' into the keyword input");

        var byAuthor = service.plan(7L, new PlanRequest("Tìm tài liệu của người dùng A", page, false));
        assertTrue(byAuthor.steps().stream().anyMatch(s -> "NAVIGATE".equals(s.type()) && "/repository".equals(s.url())));
        assertTrue(byAuthor.steps().stream().anyMatch(s -> "TYPE".equals(s.type()) && "A".equals(s.value())));
        assertTrue(byAuthor.steps().stream().anyMatch(s -> "SUBMIT_OR_CLICK".equals(s.type())));

        var findUser = service.plan(7L, new PlanRequest("Tìm người dùng Nguyễn Văn A", page, false));
        assertTrue(findUser.steps().stream().anyMatch(s -> "NAVIGATE".equals(s.type()) && "/admin/users".equals(s.url())));
        assertTrue(findUser.steps().stream().anyMatch(s -> "TYPE".equals(s.type()) && "input[data-au-search]".equals(s.selector())
                && "Nguyễn Văn A".equals(s.value())));
    }
}
