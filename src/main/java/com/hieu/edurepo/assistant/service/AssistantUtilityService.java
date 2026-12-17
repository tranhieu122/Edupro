package com.hieu.edurepo.assistant.service;

import com.hieu.edurepo.assistant.model.ChatScope;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.MathContext;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Short, deterministic answers that do not need document retrieval or an LLM. */
@Service
public class AssistantUtilityService {
    private static final ZoneId VIETNAM = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final String NUMBER = "(-?\\d+(?:[.,]\\d+)?)";
    private static final Pattern PERCENT_OF = Pattern.compile("^" + NUMBER + "\\s*%\\s*(?:của|of)\\s*" + NUMBER + "$", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern MATH = Pattern.compile("^" + NUMBER + "\\s*(\\+|\\-|\\*|×|x|/|÷|%|cộng|trừ|nhân|chia)\\s*" + NUMBER + "(%?)$", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern WEATHER = Pattern.compile("^(?:thời tiết|dự báo thời tiết|weather)(?:\\s+(?:ở|tại|in))?\\s*(.*)$", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("HH:mm, EEEE dd/MM/yyyy", Locale.forLanguageTag("vi-VN"));
    private static final String ADDRESSEE = "(?:\\s+(?:ban|em|anh|chi|ad|admin|bot|ai|edurepo|edurepo\\s+ai|tro\\s+ly|cau|may|bro|nha|nhe|a|oi|nhi|there|everyone|all))*";
    private static final Pattern SMALL_TALK_GREETING = Pattern.compile(
            "^(?:hello+|helo+|hillo+|hi+|hey+|yo+|halo+|he\\s*lo+|h[eê]\\s*l[oô]+|xin\\s+chao|chao(?:\\s+buoi\\s+(?:sang|trua|chieu|toi))?|good\\s+(?:morning|afternoon|evening)|chao\\s+mung)"
                    + ADDRESSEE + "$");
    private static final Pattern SMALL_TALK_CHECKIN = Pattern.compile(
            "^(?:(?:(?:hello+|hi+|hey+|xin\\s+chao|chao|alo+|a\\s*lo+)" + ADDRESSEE + "\\s+)?"
                    + "(?:ban\\s+khoe\\s+khong|khoe\\s+khong|co\\s+ai\\s+o\\s+do\\s+khong|co\\s+ai\\s+khong|ban\\s+co\\s+do\\s+khong|how\\s+are\\s+you|how\\s+r\\s+u|whats\\s+up|what\\s+is\\s+up|sup)"
                    + "|alo+|a\\s*lo+|alo\\s+123|test|testing)$");
    private static final Pattern SMALL_TALK_IDENTITY = Pattern.compile(
            "^(?:ban\\s+la\\s+ai|may\\s+la\\s+ai|ai\\s+day|ai\\s+vay|ban\\s+ten\\s+(?:la\\s+)?gi|ten\\s+ban\\s+la\\s+gi|who\\s+are\\s+you|what\\s+is\\s+your\\s+name"
                    + "|ban\\s+(?:co\\s+the\\s+)?(?:giup|lam)\\s+(?:duoc\\s+)?gi(?:\\s+cho\\s+(?:toi|minh))?"
                    + "|what\\s+can\\s+you\\s+do|help\\s+me|giup\\s+(?:toi|minh)\\s+voi)$");
    private static final Pattern SMALL_TALK_THANKS = Pattern.compile(
            "^(?:(?:ok|oke|okay|okie|vang|da|(?:(?:toi|minh)\\s+)?hieu\\s+roi)\\s+)?(?:cam\\s+on|thank(?:s|\\s+you)?|thx|tks|ty)"
                    + "(?:\\s+(?:ban|bot|ai|edurepo|tro\\s+ly|nhieu|rat\\s+nhieu|nha|nhe|a|so\\s+much|a\\s+lot|very\\s+much))*$");
    private static final Pattern SMALL_TALK_FAREWELL = Pattern.compile(
            "^(?:tam\\s+biet|chao\\s+tam\\s+biet|bye(?:\\s+bye)?|byebye|goodbye|good\\s+bye|hen\\s+gap\\s+lai|see\\s+you(?:\\s+(?:later|soon))?|chuc\\s+ngu\\s+ngon|good\\s+night)"
                    + ADDRESSEE + "$");
    private static final Pattern SMALL_TALK_WAKE = Pattern.compile(
            "^(?:(?:hey+|hi+|hello+|alo+|a\\s*lo+|e|nay|oi)\\s+)?"
                    + "(?:chatbot|chat\\s+(?:bot|mot|boss)|edurepo(?:\\s+ai)?|tro\\s+ly(?:\\s+ai)?)(?:\\s+(?:hoc\\s+lieu|hoc\\s+tap|ai))?"
                    + "(?:\\s+(?:oi|a|nha|nhe|giup\\s+(?:toi|minh)(?:\\s+voi)?))*$");
    private static final Pattern SMALL_TALK_ACK = Pattern.compile(
            "^(?:ok|oke|okay|okie|okey|vang|da\\s+vang|on\\s+roi|duoc\\s+roi|(?:toi\\s+|minh\\s+)?hieu\\s+roi|ro\\s+roi|hay\\s+qua|tuyet\\s+voi|tot\\s+qua|nice|great|cool|got\\s+it|awesome)"
                    + "(?:\\s+(?:ban|nha|nhe|a|luon))*$");
    private final Clock clock;
    private final ObjectMapper json;
    private final WeatherTransport transport;

    @Autowired
    public AssistantUtilityService(ObjectMapper json) {
        this(json, Clock.system(VIETNAM), new HttpWeatherTransport());
    }

    AssistantUtilityService(ObjectMapper json, Clock clock, WeatherTransport transport) {
        this.json = json;
        this.clock = clock;
        this.transport = transport;
    }

    /**
     * Detects standalone conversational greetings / small talk so they never trigger
     * document RAG retrieval or waste LLM calls. Strictly anchored so real questions
     * (e.g. "Hello World trong Python là gì?" or "Chào bạn, tìm tài liệu Java") never match.
     */
    public static Optional<Answer> matchSmallTalk(String raw) {
        return matchSmallTalk(raw, ChatScope.GLOBAL);
    }

    public static Optional<Answer> matchSmallTalk(String raw, ChatScope scope) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        String trimmed = raw.strip();
        if (trimmed.length() > 80) {
            return Optional.empty();
        }
        String folded = AssistantQueryRouter.removeDiacritics(trimmed.toLowerCase(Locale.ROOT))
                .replaceAll("[^a-z0-9\\s]", " ")
                .replaceAll("\\s+", " ")
                .trim();
        if (folded.isEmpty()) {
            return Optional.empty();
        }
        boolean inDocument = scope == ChatScope.DOCUMENT || scope == ChatScope.PRIVATE_FILE;

        if (SMALL_TALK_GREETING.matcher(folded).matches()) {
            String reply = inDocument
                    ? "Xin chào! Mình là **EduRepo AI**. Bạn muốn mình tóm tắt, giải thích hay tra cứu phần nào trong tài liệu này?"
                    : "Xin chào! Mình là **EduRepo AI**, trợ lý học tập và tra cứu học liệu của bạn. Bạn cần tìm tài liệu, tóm tắt nội dung hay giải đáp kiến thức nào hôm nay?";
            return Optional.of(new Answer(reply, "SMALL_TALK_GREETING", "CONVERSATIONAL"));
        }
        if (SMALL_TALK_CHECKIN.matcher(folded).matches()) {
            String reply = inDocument
                    ? "Chào bạn! Mình luôn sẵn sàng hỗ trợ. Bạn muốn hỏi nội dung nào trong tài liệu này?"
                    : "Chào bạn! Mình luôn sẵn sàng hỗ trợ đây. Bạn cần tìm tài liệu hay giải đáp kiến thức nào?";
            return Optional.of(new Answer(reply, "SMALL_TALK_GREETING", "CONVERSATIONAL"));
        }
        if (SMALL_TALK_IDENTITY.matcher(folded).matches()) {
            String reply = inDocument
                    ? "Mình là **EduRepo AI**, trợ lý học liệu thông minh của EduRepo. Với tài liệu này, mình có thể giúp bạn tóm tắt nội dung chính, giải thích khái niệm khó hoặc trả lời câu hỏi dựa trên tài liệu. Bạn muốn bắt đầu từ phần nào?"
                    : "Mình là **EduRepo AI**, trợ lý học liệu thông minh của hệ thống EduRepo. Mình có thể giúp bạn tìm kiếm tài liệu trong kho, tóm tắt bài giảng và giải đáp các câu hỏi học tập. Bạn muốn bắt đầu với chủ đề nào?";
            return Optional.of(new Answer(reply, "SMALL_TALK_IDENTITY", "CONVERSATIONAL"));
        }
        if (SMALL_TALK_THANKS.matcher(folded).matches()) {
            return Optional.of(new Answer(
                    "Không có gì đâu! Nếu bạn cần tìm thêm tài liệu hay giải đáp câu hỏi nào khác, cứ nhắn mình nhé.",
                    "SMALL_TALK_THANKS",
                    "CONVERSATIONAL"));
        }
        if (SMALL_TALK_FAREWELL.matcher(folded).matches()) {
            return Optional.of(new Answer(
                    "Tạm biệt bạn! Chúc bạn học tập hiệu quả. Hẹn gặp lại khi bạn cần hỗ trợ nhé!",
                    "SMALL_TALK_FAREWELL",
                    "CONVERSATIONAL"));
        }
        if (SMALL_TALK_WAKE.matcher(folded).matches()) {
            String reply = inDocument
                    ? "Mình nghe đây! Bạn muốn mình tóm tắt, giải thích hay tra cứu phần nào trong tài liệu này?"
                    : "Mình nghe đây! Mình là **EduRepo AI**, trợ lý học liệu của bạn. Bạn muốn tìm tài liệu, lập lộ trình học hay hỏi kiến thức nào?";
            return Optional.of(new Answer(reply, "SMALL_TALK_WAKE", "CONVERSATIONAL"));
        }
        if (SMALL_TALK_ACK.matcher(folded).matches()) {
            return Optional.of(new Answer(
                    "Rất vui vì đã giúp được bạn! Bạn có muốn hỏi thêm nội dung nào khác không?",
                    "SMALL_TALK_ACK",
                    "CONVERSATIONAL"));
        }
        return Optional.empty();
    }

    public Optional<Answer> answer(String raw) {
        Optional<Answer> smallTalk = matchSmallTalk(raw, ChatScope.GLOBAL);
        if (smallTalk.isPresent()) {
            return smallTalk;
        }
        String question = raw.strip().replaceAll("[?？!！.。]+$", "").strip();
        String lower = question.toLowerCase(Locale.ROOT);
        if (lower.matches("^(?:bây giờ|hiện tại|hôm nay)?\\s*(?:là\\s*)?(?:mấy giờ|giờ mấy|ngày mấy|ngày bao nhiêu|ngày gì|thứ mấy|ngày giờ|ngày tháng năm)(?:\\s+(?:rồi|vậy|hôm nay|hiện tại|ở việt nam))?$")
                || lower.matches("^(?:hôm nay|bây giờ|hiện tại)\\s+(?:là\\s*)?(?:ngày|thứ|giờ)(?:\\s+(?:mấy|bao nhiêu))?$")
                || lower.matches("^(?:what time is it|what is the date|current time|current date)$")) {
            return Optional.of(new Answer("Theo giờ Việt Nam: **" + DATE_TIME.format(ZonedDateTime.now(clock).withZoneSameInstant(VIETNAM)) + "** (UTC+7).", "LOCAL_TIME", "CLOCK"));
        }

        Matcher weather = WEATHER.matcher(question);
        if (weather.matches()) return Optional.of(weather(weather.group(1)));

        String expression = lower.replaceFirst("^(?:tính|hãy tính|calculate)\\s+", "")
                .replaceFirst("\\s*(?:bằng bao nhiêu|là bao nhiêu|bằng mấy|là mấy)$", "").strip();
        if (expression.endsWith("=")) expression = expression.substring(0, expression.length() - 1).strip();
        Matcher percent = PERCENT_OF.matcher(expression);
        if (percent.matches()) {
            BigDecimal result = number(percent.group(1)).multiply(number(percent.group(2)))
                    .divide(BigDecimal.valueOf(100), MathContext.DECIMAL64);
            return Optional.of(new Answer(format(result), "CALCULATION", "CALCULATOR"));
        }
        Matcher math = MATH.matcher(expression);
        if (!math.matches()) return Optional.empty();
        BigDecimal left = number(math.group(1));
        BigDecimal right = number(math.group(3));
        if (!math.group(4).isEmpty()) right = right.divide(BigDecimal.valueOf(100), MathContext.DECIMAL64);
        BigDecimal result;
        switch (math.group(2)) {
            case "+", "cộng" -> result = left.add(right);
            case "-", "trừ" -> result = left.subtract(right);
            case "*", "×", "x", "nhân" -> result = left.multiply(right);
            case "/", "÷", "chia" -> {
                if (right.signum() == 0) return Optional.of(new Answer("Không thể chia cho 0.", "CALCULATION", "CALCULATOR"));
                result = left.divide(right, MathContext.DECIMAL64);
            }
            case "%" -> {
                if (right.signum() == 0) return Optional.of(new Answer("Không thể chia lấy dư cho 0.", "CALCULATION", "CALCULATOR"));
                result = left.remainder(right);
            }
            default -> throw new IllegalStateException("Unrecognized operator");
        }
        return Optional.of(new Answer(format(result), "CALCULATION", "CALCULATOR"));
    }

    private Answer weather(String rawLocation) {
        String location = rawLocation.replaceFirst("(?i)^(?:hôm nay|ngày mai|today|tomorrow)\\s+(?:ở|tại|in)?\\s*", "")
                .replaceFirst("(?i)\\s+(?:hôm nay|ngày mai|today|tomorrow)$", "").strip();
        String lowerLocation = rawLocation.toLowerCase(Locale.ROOT);
        boolean tomorrow = lowerLocation.contains("ngày mai") || lowerLocation.contains("tomorrow");
        if (location.matches("(?i)hôm nay|ngày mai|today|tomorrow")) location = "";
        if (location.isBlank()) return new Answer("Bạn muốn xem thời tiết ở đâu? Ví dụ: **thời tiết Hà Nội hôm nay**.", "WEATHER_LOCATION_REQUIRED", "OPEN_METEO");
        if (location.length() > 80 || !location.matches("[\\p{L}\\p{M}0-9 .,'’-]+"))
            return new Answer("Vui lòng nhập tên địa điểm ngắn gọn, ví dụ: **thời tiết Đà Nẵng**.", "WEATHER_LOCATION_REQUIRED", "OPEN_METEO");
        try {
            URI geocode = URI.create("https://geocoding-api.open-meteo.com/v1/search?name="
                    + URLEncoder.encode(location, StandardCharsets.UTF_8) + "&count=1&language=vi&format=json");
            JsonNode results = json.readTree(transport.get(geocode)).path("results");
            if (!results.isArray() || results.isEmpty())
                return new Answer("Không tìm thấy địa điểm **" + location + "**. Hãy thử tên thành phố hoặc tỉnh cụ thể hơn.", "WEATHER_LOCATION_NOT_FOUND", "OPEN_METEO");
            JsonNode place = results.get(0);
            double latitude = place.path("latitude").asDouble(Double.NaN);
            double longitude = place.path("longitude").asDouble(Double.NaN);
            if (!Double.isFinite(latitude) || !Double.isFinite(longitude)) throw new IOException("Missing coordinates");
            URI forecast = URI.create("https://api.open-meteo.com/v1/forecast?latitude=" + latitude
                    + "&longitude=" + longitude
                    + "&current=temperature_2m,relative_humidity_2m,apparent_temperature,precipitation,weather_code,wind_speed_10m"
                    + "&daily=temperature_2m_max,temperature_2m_min,weather_code,precipitation_probability_max"
                    + "&forecast_days=2&timezone=auto");
            JsonNode data = json.readTree(transport.get(forecast));
            String placeName = place.path("name").asString(location) + ", " + place.path("country").asString("");
            if (tomorrow) {
                JsonNode daily = data.path("daily");
                String date = daily.path("time").get(1).asString();
                String result = "Dự báo thời tiết **" + placeName.strip().replaceAll(",$", "") + "** ngày " + LocalDate.parse(date).format(DateTimeFormatter.ofPattern("dd/MM/yyyy"))
                        + ": " + condition(daily.path("weather_code").get(1).asInt())
                        + ", thấp nhất **" + daily.path("temperature_2m_min").get(1).asString() + "°C**"
                        + ", cao nhất **" + daily.path("temperature_2m_max").get(1).asString() + "°C**"
                        + ", xác suất mưa cao nhất **" + daily.path("precipitation_probability_max").get(1).asString() + "%**.\n\nNguồn: Open-Meteo (dự báo có thể thay đổi).";
                return new Answer(result, "WEATHER_FORECAST", "OPEN_METEO");
            }
            JsonNode current = data.path("current");
            if (current.isMissingNode() || current.path("temperature_2m").isMissingNode()) throw new IOException("Missing current weather");
            String result = "Thời tiết **" + placeName.strip().replaceAll(",$", "") + "** lúc " + current.path("time").asString()
                    + ": " + condition(current.path("weather_code").asInt())
                    + ", **" + current.path("temperature_2m").asString() + "°C**"
                    + " (cảm giác " + current.path("apparent_temperature").asString() + "°C), độ ẩm "
                    + current.path("relative_humidity_2m").asString() + "%, gió "
                    + current.path("wind_speed_10m").asString() + " km/h.\n\nNguồn: Open-Meteo (dữ liệu mô hình thời tiết).";
            return new Answer(result, "WEATHER_CURRENT", "OPEN_METEO");
        } catch (IOException | InterruptedException | RuntimeException ex) {
            if (ex instanceof InterruptedException) Thread.currentThread().interrupt();
            return new Answer("Hiện chưa lấy được thời tiết. Vui lòng thử lại sau.", "WEATHER_UNAVAILABLE", "OPEN_METEO");
        }
    }

    private static BigDecimal number(String value) { return new BigDecimal(value.replace(',', '.')); }
    private static String format(BigDecimal value) { return value.stripTrailingZeros().toPlainString(); }

    private static String condition(int code) {
        if (code == 0) return "trời quang";
        if (code <= 3) return "nhiều mây";
        if (code <= 48) return "sương mù";
        if (code <= 67) return "mưa";
        if (code <= 77) return "tuyết";
        if (code <= 82) return "mưa rào";
        if (code <= 86) return "tuyết rào";
        if (code <= 99) return "dông";
        return "không rõ điều kiện";
    }

    public record Answer(String text, String code, String source) {}

    @FunctionalInterface
    interface WeatherTransport { byte[] get(URI uri) throws IOException, InterruptedException; }

    private static final class HttpWeatherTransport implements WeatherTransport {
        private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3))
                .followRedirects(HttpClient.Redirect.NEVER).build();

        public byte[] get(URI uri) throws IOException, InterruptedException {
            HttpRequest request = HttpRequest.newBuilder(uri).GET().timeout(Duration.ofSeconds(6))
                    .header("Accept", "application/json").build();
            HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream body = response.body()) {
                if (response.statusCode() != 200) throw new IOException("Weather provider status " + response.statusCode());
                byte[] bytes = body.readNBytes(32_769);
                if (bytes.length > 32_768) throw new IOException("Weather provider response too large");
                return bytes;
            }
        }
    }
}
