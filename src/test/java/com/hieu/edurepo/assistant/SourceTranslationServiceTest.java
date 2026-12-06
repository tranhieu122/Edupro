package com.hieu.edurepo.assistant;

import com.hieu.edurepo.assistant.provider.SourceTranslationService;
import com.hieu.edurepo.assistant.provider.TranslationProvider;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static com.hieu.edurepo.assistant.dto.AssistantData.Source;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SourceTranslationServiceTest {

    AssistantProperties properties;
    TranslationProvider provider;
    SourceTranslationService service;

    @BeforeEach
    void setup() {
        properties = new AssistantProperties();
        properties.setEnabled(true);
        properties.setTranslateEnabled(true);
        properties.setTranslateMaxChars(5000);
        properties.setTranslateCacheTtlMinutes(30);
        properties.setTranslateCacheMaxEntries(500);
        provider = mock(TranslationProvider.class);
        when(provider.configured()).thenReturn(true);
        service = new SourceTranslationService(properties, provider);
    }

    private static Source sourceWithLang(String quote, String chunkLang, String docLang) {
        return new Source(1, "Tài liệu tham khảo", 1, 10, "Section 1", quote,
                "/api/assistant/messages/m1/sources/1/file#page=10", 100L, "c1", "idx1", chunkLang, docLang);
    }

    @Test
    void translatesEnglishChineseJapaneseKoreanAndSkipsVietnamese() {
        // 1. English (en)
        when(provider.translate("Spring Boot auto-configuration.", "en", "vi"))
                .thenReturn(new TranslationProvider.TranslationResult("Cấu hình tự động Spring Boot.", "en", "vi"));
        assertEquals("Cấu hình tự động Spring Boot.",
                service.translate(sourceWithLang("Spring Boot auto-configuration.", "en", "en")));
        verify(provider).translate("Spring Boot auto-configuration.", "en", "vi");

        // 2. Chinese with declared language (zh) and auto-detected when undetermined (und)
        when(provider.translate("Spring Boot 自动配置机制", "zh", "vi"))
                .thenReturn(new TranslationProvider.TranslationResult("Cơ chế cấu hình tự động của Spring Boot", "zh", "vi"));
        assertEquals("Cơ chế cấu hình tự động của Spring Boot",
                service.translate(sourceWithLang("Spring Boot 自动配置机制", "und", "zh")));
        verify(provider).translate("Spring Boot 自动配置机制", "zh", "vi");

        when(provider.translate("依赖注入与控制反转", null, "vi"))
                .thenReturn(new TranslationProvider.TranslationResult("Tiêm phụ thuộc và đảo ngược điều khiển", "zh-CN", "vi"));
        assertEquals("Tiêm phụ thuộc và đảo ngược điều khiển",
                service.translate(sourceWithLang("依赖注入与控制反转", "und", "und")));
        verify(provider).translate("依赖注入与控制反转", null, "vi");

        // 3. Japanese (ja)
        when(provider.translate("これは自動構成の仕組みです。", "ja", "vi"))
                .thenReturn(new TranslationProvider.TranslationResult("Đây là cơ chế cấu hình tự động.", "ja", "vi"));
        assertEquals("Đây là cơ chế cấu hình tự động.",
                service.translate(sourceWithLang("これは自動構成の仕組みです。", "ja", "und")));
        verify(provider).translate("これは自動構成の仕組みです。", "ja", "vi");

        // 4. Korean (ko)
        when(provider.translate("스프링 부트 자동 설정", "ko", "vi"))
                .thenReturn(new TranslationProvider.TranslationResult("Tự động cấu hình Spring Boot", "ko", "vi"));
        assertEquals("Tự động cấu hình Spring Boot",
                service.translate(sourceWithLang("스프링 부트 자동 설정", "ko", "ko")));
        verify(provider).translate("스프링 부트 자동 설정", "ko", "vi");

        // 5. Vietnamese (vi) -> returns original quote immediately without calling Google Cloud Translation API
        clearInvocations(provider);
        String vietnamese = "Đa hình cho phép một giao diện có nhiều cách triển khai.";
        assertEquals(vietnamese, service.translate(sourceWithLang(vietnamese, "vi", "vi")));
        verifyNoInteractions(provider);
    }

    @Test
    void cachesRepeatedTranslationsByContentSourceLanguageAndTargetLanguage() {
        String quote = "Microservices communicate over stateless protocols.";
        when(provider.translate(quote, "en", "vi"))
                .thenReturn(new TranslationProvider.TranslationResult("Các dịch vụ nhỏ giao tiếp qua giao thức phi trạng thái.", "en", "vi"));

        AtomicInteger usageCount = new AtomicInteger();
        String first = service.translate(sourceWithLang(quote, "en", "en"), usageCount::incrementAndGet, null);
        String second = service.translate(sourceWithLang(quote, "en", "en"), usageCount::incrementAndGet, null);

        assertEquals("Các dịch vụ nhỏ giao tiếp qua giao thức phi trạng thái.", first);
        assertEquals(first, second);
        assertEquals(1, usageCount.get(), "Cached translation must not consume rate-limit quota again");
        verify(provider, times(1)).translate(quote, "en", "vi");

        // Different content (e.g. updated document version) must not receive stale translation
        String updatedQuote = "Microservices use event-driven messaging.";
        when(provider.translate(updatedQuote, "en", "vi"))
                .thenReturn(new TranslationProvider.TranslationResult("Các dịch vụ nhỏ dùng thông điệp hướng sự kiện.", "en", "vi"));
        String third = service.translate(sourceWithLang(updatedQuote, "en", "en"), usageCount::incrementAndGet, null);
        assertEquals("Các dịch vụ nhỏ dùng thông điệp hướng sự kiện.", third);
        assertEquals(2, usageCount.get());
        verify(provider, times(1)).translate(updatedQuote, "en", "vi");
    }

    @Test
    void rejectsEmptyOrOversizedExcerptsAndUnconfiguredProviderBeforeConsumingQuota() {
        AtomicInteger usageCount = new AtomicInteger();

        // Empty quote
        var emptyErr = assertThrows(AssistantFailure.class,
                () -> service.translate(sourceWithLang("   ", "en", "en"), usageCount::incrementAndGet, null));
        assertEquals(400, emptyErr.status);
        assertEquals("TRANSLATION_EMPTY", emptyErr.code);

        // Oversized quote
        properties.setTranslateMaxChars(30);
        var longErr = assertThrows(AssistantFailure.class,
                () -> service.translate(sourceWithLang("A".repeat(31), "en", "en"), usageCount::incrementAndGet, null));
        assertEquals(413, longErr.status);
        assertEquals("TRANSLATION_TOO_LONG", longErr.code);

        // Unconfigured provider
        properties.setTranslateMaxChars(5000);
        when(provider.configured()).thenReturn(false);
        var unconfErr = assertThrows(AssistantFailure.class,
                () -> service.translate(sourceWithLang("Valid short quote.", "en", "en"), usageCount::incrementAndGet, null));
        assertEquals(503, unconfErr.status);
        assertEquals("TRANSLATION_NOT_CONFIGURED", unconfErr.code);

        assertEquals(0, usageCount.get(), "Failed validation/configuration checks must not charge user quota");
        verify(provider, never()).translate(anyString(), any(), anyString());
    }
}
