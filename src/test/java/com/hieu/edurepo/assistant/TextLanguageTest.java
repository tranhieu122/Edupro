package com.hieu.edurepo.assistant;

import com.hieu.edurepo.assistant.retrieval.DocumentChunker;
import com.hieu.edurepo.assistant.model.TextLanguage;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TextLanguageTest {
    @Test void languageHintsAndDeclaredLanguageDoNotModifyOriginalText() {
        assertEquals("vi",TextLanguage.detect("Spring Boot là gì?"));
        assertEquals("en",TextLanguage.detect("Spring Boot is a framework."));
        assertEquals("ja",TextLanguage.detect("これはアプリケーションです。"));
        assertEquals("ko",TextLanguage.detect("애플리케이션 구성"));
        assertEquals("zh",TextLanguage.resolve(TextLanguage.detect("自动配置"),"zh"));
        assertEquals("fr",TextLanguage.resolve(TextLanguage.detect("Une configuration automatique."),"fr"));
        assertEquals("und",TextLanguage.detect("XYZ 123"));
        assertEquals("en",TextLanguage.resolve("en","vi"));
    }
    @Test void unspacedCjkHasSearchTermsAndTechnicalIdentifiersSurvive() {
        assertTrue(DocumentChunker.terms("自动配置".repeat(40)).contains("配置"));
        assertTrue(DocumentChunker.terms("@SpringBootApplication auto-configuration starter").contains("springbootapplication"));
    }
}
