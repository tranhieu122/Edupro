package com.hieu.edurepo.assistant.provider;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import org.springframework.stereotype.Component;

/** Configuration and circuit status only. Never sends a paid probe. */
@Component
public class ChatApiReadiness {
    private final AssistantProperties properties;
    private final AiProcessingPolicyService policy;

    public ChatApiReadiness(AssistantProperties properties, AiProcessingPolicyService policy) {
        this.properties = properties;
        this.policy = policy;
    }

    public String model() { return properties.getActiveChatModel(); }
    public boolean isEnabled() { return properties.isEnabled() && policy.isOpenAiAllowed(); }
    public boolean isAvailable() { return isEnabled() && properties.ready() && !policy.isOpenAiCircuitOpen(); }
}
