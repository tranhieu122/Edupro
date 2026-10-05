package com.hieu.edurepo.dto;

import java.util.Map;

/**
 * DTO đóng gói câu hỏi và các tham số truy vấn ngữ cảnh gửi tới Trợ lý AI Chatbot.
 *
 * @param intent Ý định nhận diện của người dùng (ví dụ: SEARCH, EXPLAIN, SUMMARIZE)
 * @param keyword Từ khóa chính của câu hỏi
 * @param topic Chủ đề hoặc chuyên ngành cần tra cứu
 * @param author Tên tác giả học liệu
 * @param languageCode Mã ngôn ngữ của học liệu (ví dụ: "vi", "en")
 * @param year Năm phát hành tài liệu cần tìm
 * @param sortMode Chế độ sắp xếp ưu tiên (ví dụ: "relevance", "newest")
 * @param page Chỉ số trang kết quả mong muốn
 */
public record DocumentAssistantQuery(String intent, String keyword, String topic, String author, String languageCode,
                                     Integer year, String sortMode, int page) {

    public DocumentAssistantQuery {
        intent = clean(intent);
        keyword = clean(keyword);
        topic = clean(topic);
        author = clean(author);
        languageCode = clean(languageCode);
        sortMode = clean(sortMode);
        page = Math.max(0, page);
    }

    public Map<String, String> filters() {
        java.util.LinkedHashMap<String, String> values = new java.util.LinkedHashMap<>();
        put(values, "intent", intent);
        put(values, "keyword", keyword);
        put(values, "topic", topic);
        put(values, "author", author);
        put(values, "languageCode", languageCode);
        if (year != null) values.put("year", String.valueOf(year));
        put(values, "sortMode", sortMode);
        if (page > 0) values.put("page", String.valueOf(page));
        return Map.copyOf(values);
    }

    private static void put(Map<String, String> values, String key, String value) {
        if (value != null && !value.isBlank()) values.put(key, value);
    }

    private static String clean(String value) {
        return value == null ? "" : value.strip().replaceAll("\\s+", " ");
    }
}
