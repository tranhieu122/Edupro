package com.hieu.edurepo.assistant.skydive;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Real Node/MCP bridge, mocked AI only. Never calls an external provider. */
class SkydiveWorkerBridgeTest {
    @Test void workerDelegatesInferenceToJavaAndReceivesTheAnswer() {
        var json=new ObjectMapper(); var router=mock(SkydiveModelRouter.class);
        when(router.complete(any())).thenReturn(json.readTree("{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"Mock answer\"}}]}"));
        var service=new SkydiveBrowserService(new AssistantProperties(),json,router);
        org.springframework.test.util.ReflectionTestUtils.setField(service,"headless",true);
        try {
            var answer=service.run(7L,"Đọc trang đang mở");
            assertTrue(answer.path("ok").asBoolean(),answer.toString());
            assertEquals("Mock answer",answer.path("answer").asString());
            verify(router,times(1)).complete(argThat(body->body.path("messages").isArray() && !body.has("apiKey")));
        } finally { service.close(); }
    }
}
