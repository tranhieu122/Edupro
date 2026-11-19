package com.hieu.edurepo.assistant;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class DelegatingChatProviderTest {

    @Test
    void configuredProviderRemainsAuthoritativeWhenBothKeysExist() {
        var properties = new AssistantProperties();
        properties.setProvider("openai");
        properties.setOpenAiApiKey("openai-test-key");
        properties.setApiKey("stale-gemini-test-key");

        var openAi = mock(OpenAiChatProvider.class);
        var gemini = mock(GeminiChatProvider.class);
        when(openAi.generate(anyString(), anyString(), anyString()))
                .thenReturn(new AssistantData.ProviderAnswer("Spring Boot là framework.", "ANSWER"));

        var provider = new DelegatingChatProvider(properties, openAi, gemini,
                new AiRouterService(new QuestionClassificationService()));

        var answer = provider.generate("Spring Boot là gì?", "", "[S1] Spring Boot là framework.");

        assertEquals("Spring Boot là framework.", answer.answer());
        assertEquals("openai", answer.provider());
        verify(openAi).generate(anyString(), anyString(), anyString());
        verifyNoInteractions(gemini);
    }

    @Test
    void failedFallbackDoesNotMaskPrimaryProviderFailure() {
        var properties = new AssistantProperties();
        properties.setProvider("gemini");
        properties.setApiKey("gemini-test-key");
        properties.setOpenAiApiKey("stale-openai-test-key");

        var openAi = mock(OpenAiChatProvider.class);
        var gemini = mock(GeminiChatProvider.class);
        when(gemini.generate(anyString(), anyString(), anyString()))
                .thenThrow(new AssistantFailure(502, "PROVIDER_SERVER_ERROR", "Gemini HTTP 503"));
        when(openAi.generate(anyString(), anyString(), anyString()))
                .thenThrow(new AssistantFailure(502, "PROVIDER_AUTH", "OpenAI HTTP 401"));

        var provider = new DelegatingChatProvider(properties, openAi, gemini,
                new AiRouterService(new QuestionClassificationService()));

        var failure = assertThrows(AssistantFailure.class,
                () -> provider.generate("Spring Boot là gì?", "", "[S1] Spring Boot"));

        assertEquals("PROVIDER_SERVER_ERROR", failure.code);
        verify(gemini).generate(anyString(), anyString(), anyString());
        verify(openAi).generate(anyString(), anyString(), anyString());
    }
}
