package com.hieu.edurepo.assistant;

import com.hieu.edurepo.assistant.controller.AssistantPageController;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.ui.ConcurrentModel;

class AssistantPageControllerTest {
    private final AssistantPageController controller = new AssistantPageController();

    @Test
    void marksHistorySessionForImmediateRestore() {
        var model = new ConcurrentModel();

        String view = controller.page("spring-session", null, model);

        assertThat(view).isEqualTo("assistant/workspace");
        assertThat(model.getAttribute("restoringSession")).isEqualTo(true);
        assertThat(model.getAttribute("assistantRoles")).isEqualTo(Set.of());
    }

    @Test
    void keepsNewChatVisibleWithoutSessionId() {
        var model = new ConcurrentModel();

        controller.page(null, null, model);

        assertThat(model.getAttribute("restoringSession")).isEqualTo(false);
        assertThat(model.getAttribute("assistantRoles")).isEqualTo(Set.of());
    }
}
