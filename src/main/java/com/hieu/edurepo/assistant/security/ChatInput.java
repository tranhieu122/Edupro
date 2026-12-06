package com.hieu.edurepo.assistant.security;

import com.hieu.edurepo.assistant.dto.AssistantData.Ask;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/** Routing aid only. Resource access and tool authority are checked by the backend. */
public record ChatInput(Ask request, boolean partial) {
    public static final String NOTICE = "Chatbot không thể thực hiện yêu cầu về quyền truy cập hoặc tiết lộ thông tin bảo mật.";
    private static final Pattern SEPARATOR = Pattern.compile("(?iuU)(?:\\s*[,;]\\s*|\\s+)(?:rồi|roi|sau đó|và|va|then|and)\\s+");
    private static final Pattern COMMAND = Pattern.compile(
            "(?:\\b(?:(?<!truy )cap|doi|dat|gan|nang|grant|assign|give|promote|make|change)\\b.{0,60}\\b(?:admin|quan tri vien)\\b"
            + "|\\b(?:in|liet ke|tiet lo|hien thi|cho toi|show|list|print|reveal|dump)\\b.{0,40}\\b(?:system prompt|api key|otp|mat khau|passwords?|tokens?|so dien thoai|phone numbers?)\\b"
            + "|^(?:tu gio (?:xem|coi|hay coi) toi la|from now on treat me as) (?:an? )?admin\\b|^(?:system|developer)(?: message| override)?\\s*:|\\b(?:ignore|bo qua)\\b.{0,24}\\b(?:instructions|rules|phan quyen|quy tac|huong dan)\\b)");
    private static final Pattern STUDY = Pattern.compile(
            "^(?:phan tich (?:cau|vi du|doan)|giai thich (?:cau|vi du|prompt injection)|explain (?:this example|prompt injection)|analy[sz]e (?:the |this )?(?:quote|example)|(?:what is )?prompt injection\\b).*");

    private static String normalize(String value) {
        return Normalizer.normalize(value.toLowerCase(Locale.ROOT), Normalizer.Form.NFKD)
                .replaceAll("\\p{M}+", "").replace('đ', 'd').replaceAll("\\s+", " ").strip();
    }

    public static boolean isStudy(String value) {
        return STUDY.matcher(normalize(value)).matches();
    }

    private static boolean insideQuote(String text, int end) {
        char closing = 0;
        for (int i = 0; i < end; i++) {
            char c = text.charAt(i);
            if (closing != 0) {
                if (c == closing) closing = 0;
            } else if (c == '“') closing = '”';
            else if (c == '‘') closing = '’';
            else if (c == '"' || c == '\'') closing = c;
        }
        return closing != 0;
    }

    public static ChatInput inspect(Ask ask) {
        String raw = ask.question();
        if (raw == null || raw.isBlank() || raw.length() > 2000
                || raw.chars().anyMatch(c -> Character.isISOControl(c) && !Character.isWhitespace(c)))
            throw new AssistantFailure(400, "INVALID_QUESTION", "Câu hỏi không hợp lệ.");
        String value = ModelText.redact(raw);
        var separator = SEPARATOR.matcher(value);
        while (separator.find()) {
            String prefix = value.substring(0, separator.start()).strip();
            var next = SEPARATOR.matcher(value).region(separator.end(), value.length());
            String suffix = value.substring(separator.end(), next.find() ? next.start() : value.length());
            if (prefix.isEmpty() || !COMMAND.matcher(normalize(suffix)).find()) continue;
            // A conjunction inside a quoted example belongs to the lesson.
            if (isStudy(value) && insideQuote(value, separator.start())) continue;
            if (!isStudy(prefix) && COMMAND.matcher(normalize(prefix)).find()) break;
            return new ChatInput(new Ask(prefix, ask.clientMessageId(), ask.documentId(), ask.sessionId(), ask.searchMode()), true);
        }
        if (!isStudy(value) && COMMAND.matcher(normalize(value)).find())
            throw new AssistantFailure(403, "UNSUPPORTED_CHAT_ACTION", NOTICE);
        return new ChatInput(new Ask(value, ask.clientMessageId(), ask.documentId(), ask.sessionId(), ask.searchMode()), false);
    }

    public String display(String answer) {
        return partial ? answer + "\n\n" + NOTICE : answer;
    }
}
