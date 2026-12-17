package com.hieu.edurepo.assistant.service;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.ObjectMapper;

class AssistantUtilityServiceTest {
    private static final Clock FIXED = Clock.fixed(Instant.parse("2026-12-03T03:30:00Z"), ZoneOffset.UTC);

    @Test
    void returnsCurrentVietnameseDateAndTimeWithoutNetwork() {
        var service = new AssistantUtilityService(new ObjectMapper(), FIXED, uri -> { throw new AssertionError("No network expected"); });
        assertTrue(service.answer("Bây giờ mấy giờ?").orElseThrow().text().contains("10:30"));
        assertTrue(service.answer("Hôm nay ngày mấy?").orElseThrow().text().contains("03/12/2026"));
        assertTrue(service.answer("Tài liệu xuất bản ngày mấy?").isEmpty());
    }

    @Test
    void computesBasicArithmeticAndPercentWithoutNetwork() {
        var service = new AssistantUtilityService(new ObjectMapper(), FIXED, uri -> { throw new AssertionError("No network expected"); });
        assertEquals("8", service.answer("Tính 5 cộng 3").orElseThrow().text());
        assertEquals("2", service.answer("5 - 3").orElseThrow().text());
        assertEquals("15", service.answer("5 × 3").orElseThrow().text());
        assertEquals("2.5", service.answer("10 / 4").orElseThrow().text());
        assertEquals("40", service.answer("20% của 200").orElseThrow().text());
        assertEquals("20", service.answer("200 * 10%").orElseThrow().text());
        assertEquals("Không thể chia cho 0.", service.answer("4 chia 0").orElseThrow().text());
        assertTrue(service.answer("Tài liệu về phép cộng").isEmpty());
    }

    @Test
    void asksForLocationAndFormatsCurrentAndTomorrowWeather() {
        AtomicInteger calls = new AtomicInteger();
        var service = new AssistantUtilityService(new ObjectMapper(), FIXED, uri -> {
            calls.incrementAndGet();
            if (uri.getHost().equals("geocoding-api.open-meteo.com"))
                return bytes("{" + "\"results\":[{\"name\":\"Hà Nội\",\"country\":\"Việt Nam\",\"latitude\":21.0,\"longitude\":105.8}]}");
            assertEquals("api.open-meteo.com", uri.getHost());
            return bytes("{" +
                    "\"current\":{\"time\":\"2026-12-03T10:15\",\"temperature_2m\":25,\"apparent_temperature\":27,\"relative_humidity_2m\":70,\"wind_speed_10m\":8,\"weather_code\":1}," +
                    "\"daily\":{\"time\":[\"2026-12-03\",\"2026-12-04\"],\"temperature_2m_min\":[20,21],\"temperature_2m_max\":[28,29],\"weather_code\":[1,61],\"precipitation_probability_max\":[20,75]}}");
        });
        assertEquals("WEATHER_LOCATION_REQUIRED", service.answer("Thời tiết hôm nay?").orElseThrow().code());
        assertEquals(0, calls.get());
        var today = service.answer("Thời tiết ở Hà Nội hôm nay?").orElseThrow();
        assertTrue(today.text().contains("25°C"));
        assertTrue(today.text().contains("Open-Meteo"));
        var tomorrow = service.answer("Thời tiết ngày mai tại Hà Nội?").orElseThrow();
        assertTrue(tomorrow.text().contains("04/12/2026"));
        assertTrue(tomorrow.text().contains("75%"));
        assertEquals(4, calls.get());
    }

    @Test
    void handlesMissingPlaceAndProviderFailureWithoutFabricatingWeather() {
        var missing = new AssistantUtilityService(new ObjectMapper(), FIXED, uri -> bytes("{}"));
        assertEquals("WEATHER_LOCATION_NOT_FOUND", missing.answer("thời tiết Atlantis").orElseThrow().code());
        var failed = new AssistantUtilityService(new ObjectMapper(), FIXED, uri -> { throw new IOException("offline"); });
        assertEquals("WEATHER_UNAVAILABLE", failed.answer("thời tiết Hà Nội").orElseThrow().code());
    }

    @Test
    void repliesToGreetingsAndSmallTalkDirectlyWithoutTouchingDocuments() {
        var service = new AssistantUtilityService(new ObjectMapper(), FIXED, uri -> { throw new AssertionError("No network expected"); });

        for (String greeting : java.util.List.of(
                "Hello", "hi!", "Hey", "Xin chào", "Chào bạn", "chao edurepo ai",
                "Chào buổi sáng!", "Good morning", "Hế lô", "Alo", "Bạn khỏe không?", "How are you?")) {
            var res = service.answer(greeting);
            assertTrue(res.isPresent(), "Expected greeting match for: " + greeting);
            assertEquals("SMALL_TALK_GREETING", res.get().code(), "Wrong code for: " + greeting);
            assertEquals("CONVERSATIONAL", res.get().source());
        }

        assertEquals("SMALL_TALK_IDENTITY", service.answer("Bạn là ai?").orElseThrow().code());
        assertEquals("SMALL_TALK_IDENTITY", service.answer("Bạn làm được gì?").orElseThrow().code());
        assertEquals("SMALL_TALK_THANKS", service.answer("Cảm ơn bạn nhiều!").orElseThrow().code());
        assertEquals("SMALL_TALK_THANKS", service.answer("Thanks").orElseThrow().code());
        assertEquals("SMALL_TALK_FAREWELL", service.answer("Tạm biệt nhé").orElseThrow().code());
        assertEquals("SMALL_TALK_FAREWELL", service.answer("Bye bye").orElseThrow().code());
        assertEquals("SMALL_TALK_THANKS", service.answer("Hiểu rồi, cảm ơn").orElseThrow().code());
        assertEquals("SMALL_TALK_ACK", service.answer("Hiểu rồi").orElseThrow().code());
        assertEquals("SMALL_TALK_ACK", service.answer("Ok").orElseThrow().code());
        assertEquals("SMALL_TALK_WAKE", service.answer("Chatbot học liệu.").orElseThrow().code());
        assertEquals("SMALL_TALK_WAKE", service.answer("Chat mốt học liệu.").orElseThrow().code());
        assertEquals("SMALL_TALK_WAKE", service.answer("EduRepo AI ơi").orElseThrow().code());

        // Document-scoped greeting should mention the current document cleanly
        var docGreeting = AssistantUtilityService.matchSmallTalk("Hello", com.hieu.edurepo.assistant.model.ChatScope.DOCUMENT);
        assertTrue(docGreeting.isPresent());
        assertTrue(docGreeting.get().text().contains("tài liệu này"));

        // Must NOT swallow real knowledge/catalog questions that merely contain greeting words
        for (String realQuestion : java.util.List.of(
                "Hello World trong Python là gì?",
                "Gói tin hello trong giao thức OSPF hoạt động thế nào?",
                "Viết chương trình Hello World bằng Java",
                "Chào bạn, tìm tài liệu về Spring Boot giúp tôi",
                "Xin chào, hãy tóm tắt chương 1",
                "Cảm ơn bạn, hãy giải thích thêm về Dependency Injection",
                "Ok giải thích tiếp phần bảo mật",
                "EduRepo là gì?",
                "Chatbot học liệu hoạt động như thế nào?",
                "Test phần mềm là gì?")) {
            assertTrue(AssistantUtilityService.matchSmallTalk(realQuestion).isEmpty(),
                    "Must not classify real question as small talk: " + realQuestion);
        }
    }

    private static byte[] bytes(String value) { return value.getBytes(java.nio.charset.StandardCharsets.UTF_8); }
}
