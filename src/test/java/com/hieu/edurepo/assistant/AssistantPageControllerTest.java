package com.hieu.edurepo.assistant;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.ui.ConcurrentModel;

class AssistantPageControllerTest {
    private final AssistantPageController controller = new AssistantPageController();

    @Test
    void marksHistorySessionForImmediateRestore() {
        var model = new ConcurrentModel();

        String view = controller.page("spring-session", model);

        assertThat(view).isEqualTo("assistant/workspace");
        assertThat(model.getAttribute("restoringSession")).isEqualTo(true);
    }

    @Test
    void keepsNewChatVisibleWithoutSessionId() {
        var model = new ConcurrentModel();

        controller.page(null, model);

        assertThat(model.getAttribute("restoringSession")).isEqualTo(false);
    }
}
