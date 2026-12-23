package com.hieu.edurepo.assistant.service;

import org.junit.jupiter.api.Test;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.assistant.retrieval.AssistantStore;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.repository.UserRepository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ConversationChecklistTest {
    @Test
    void changesOnlyTheSelectedTaskAndPreservesOtherContent() {
        String answer = """
                # Lộ trình
                - [ ] Đọc nhập môn [W1](https://example.org/book)
                - [x] Làm bài tập
                ```markdown
                - [ ] Đây chỉ là ví dụ mã
                ```
                1. [ ] Làm dự án
                """;
        String updated = ConversationService.toggleChecklistItem(answer, 2, true);
        assertNotNull(updated);
        assertTrue(updated.contains("1. [x] Làm dự án"));
        assertTrue(updated.contains("- [ ] Đây chỉ là ví dụ mã"));
        assertTrue(updated.contains("- [ ] Đọc nhập môn [W1](https://example.org/book)"));
        assertNull(ConversationService.toggleChecklistItem(answer, 3, true));
    }

    @Test
    void togglesSequentialTaskIndexAcrossQuarterAndMonthChecklistStages() {
        String staged = """
                ## 4. Checklist mục tiêu theo quý & tháng (12 tháng)

                ### Quý 1 (Tháng 1–3): Nền tảng cốt lõi
                - [ ] **Tháng 1:** Hoàn thành Python & OOP
                - [ ] **Tháng 2:** Thiết kế schema PostgreSQL

                ### Quý 2 (Tháng 4–6): Thực chiến hệ thống
                - [ ] **Tháng 4:** Xây dựng CRUD API FastAPI
                - [ ] **Tháng 6:** Hoàn thiện dự án Backend có JWT & Docker
                """;
        String updated = ConversationService.toggleChecklistItem(staged, 2, true);
        assertNotNull(updated);
        assertTrue(updated.contains("- [ ] **Tháng 1:** Hoàn thành Python & OOP"));
        assertTrue(updated.contains("- [ ] **Tháng 2:** Thiết kế schema PostgreSQL"));
        assertTrue(updated.contains("- [x] **Tháng 4:** Xây dựng CRUD API FastAPI"));
        assertTrue(updated.contains("- [ ] **Tháng 6:** Hoàn thiện dự án Backend có JWT & Docker"));
    }

    @Test
    void rejectsChecklistUpdateWhenSessionDoesNotBelongToUser() {
        AssistantStore store = mock(AssistantStore.class);
        UserRepository users = mock(UserRepository.class);
        PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
        when(manager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        User user = mock(User.class);
        when(user.isEnabled()).thenReturn(true);
        when(users.findById(2L)).thenReturn(Optional.of(user));
        when(store.session("other-user-session", 2L, true)).thenThrow(AssistantFailure.missing());
        var service = new ConversationService(store, null, null, null, null,
                new AssistantProperties(), users, manager, null, null, null, null, null,
                null, null);
        assertThrows(AssistantFailure.class, () -> service.updateChecklist(
                2L, "other-user-session", "message", 0, true));
        verify(store).session("other-user-session", 2L, true);
        verify(store, never()).update(any(), any());
    }
}
