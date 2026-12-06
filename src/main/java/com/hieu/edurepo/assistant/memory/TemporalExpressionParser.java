package com.hieu.edurepo.assistant.memory;

import com.hieu.edurepo.assistant.cache.QuestionNormalizer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic backend temporal expression parser for Vietnamese and English time references.
 * Uses configured system timezone (default Asia/Ho_Chi_Minh) without guessing dates via LLM.
 * Supports unlimited historical lookbacks (days, weeks, months, years).
 */
@Component
public class TemporalExpressionParser {

    public enum OrderPreference { RELEVANCE, LATEST, EARLIEST }

    public record TimeFilter(
            LocalDateTime from,
            LocalDateTime to,
            OrderPreference order,
            String matchedExpression
    ) {
        public boolean hasDateBounds() {
            return from != null || to != null;
        }
    }

    private static final Pattern N_DAYS_AGO = Pattern.compile("(?i)\\b(\\d{1,4})\\s*(ngay|day|days)\\s*(truoc|qua|ago)\\b");
    private static final Pattern N_WEEKS_AGO = Pattern.compile("(?i)\\b(\\d{1,3})\\s*(tuan|week|weeks)\\s*(truoc|qua|ago)\\b");
    private static final Pattern N_MONTHS_AGO = Pattern.compile("(?i)\\b(\\d{1,3})\\s*(thang|month|months)\\s*(truoc|qua|ago)\\b");
    private static final Pattern DATE_RANGE = Pattern.compile(
            "(?i)\\btu\\s*(?:ngay\\s*)?(\\d{1,2})[/-](\\d{1,2})(?:[/-](\\d{4}))?\\s*den\\s*(?:ngay\\s*)?(\\d{1,2})[/-](\\d{1,2})(?:[/-](\\d{4}))?\\b");
    private static final Pattern SINGLE_DATE = Pattern.compile(
            "(?i)\\bngay\\s*(\\d{1,2})[/-](\\d{1,2})(?:[/-](\\d{4}))?\\b");

    private final QuestionNormalizer normalizer;
    private final ZoneId zoneId;

    public TemporalExpressionParser(
            QuestionNormalizer normalizer,
            @Value("${app.time.zone:Asia/Ho_Chi_Minh}") String zoneName
    ) {
        this.normalizer = normalizer;
        ZoneId resolved;
        try {
            resolved = ZoneId.of(zoneName);
        } catch (Exception e) {
            resolved = ZoneId.of("Asia/Ho_Chi_Minh");
        }
        this.zoneId = resolved;
    }

    public ZoneId zoneId() {
        return zoneId;
    }

    public TimeFilter parse(String rawQuestion) {
        return parse(rawQuestion, LocalDateTime.now(zoneId));
    }

    public TimeFilter parse(String rawQuestion, LocalDateTime referenceNow) {
        if (rawQuestion == null || rawQuestion.isBlank()) {
            return new TimeFilter(null, null, OrderPreference.RELEVANCE, null);
        }
        String folded = normalizer.stripDiacritics(normalizer.normalize(rawQuestion));
        LocalDate today = referenceNow.toLocalDate();

        // 1. Explicit date range: "từ ngày dd/MM/yyyy đến ngày dd/MM/yyyy"
        Matcher rangeM = DATE_RANGE.matcher(folded);
        if (rangeM.find()) {
            LocalDate d1 = safeDate(rangeM.group(1), rangeM.group(2), rangeM.group(3), today.getYear());
            LocalDate d2 = safeDate(rangeM.group(4), rangeM.group(5), rangeM.group(6), today.getYear());
            if (d1 != null && d2 != null) {
                if (d1.isAfter(d2)) { LocalDate t = d1; d1 = d2; d2 = t; }
                return new TimeFilter(d1.atStartOfDay(), d2.plusDays(1).atStartOfDay().minusNanos(1),
                        OrderPreference.LATEST, rangeM.group(0));
            }
        }

        // 2. Single explicit date: "ngày dd/MM/yyyy"
        Matcher singleM = SINGLE_DATE.matcher(folded);
        if (singleM.find()) {
            LocalDate d = safeDate(singleM.group(1), singleM.group(2), singleM.group(3), today.getYear());
            if (d != null) {
                return new TimeFilter(d.atStartOfDay(), d.plusDays(1).atStartOfDay().minusNanos(1),
                        OrderPreference.LATEST, singleM.group(0));
            }
        }

        // 3. Relative N days/weeks/months ago
        Matcher daysM = N_DAYS_AGO.matcher(folded);
        if (daysM.find()) {
            int n = Math.max(1, Integer.parseInt(daysM.group(1)));
            // Allow +/- 1 day tolerance around N days ago when user says "30 ngày trước" or "90 ngày trước"
            LocalDate target = today.minusDays(n);
            return new TimeFilter(target.minusDays(2).atStartOfDay(),
                    today.plusDays(1).atStartOfDay().minusNanos(1),
                    OrderPreference.RELEVANCE, daysM.group(0));
        }

        Matcher weeksM = N_WEEKS_AGO.matcher(folded);
        if (weeksM.find()) {
            int n = Math.max(1, Integer.parseInt(weeksM.group(1)));
            return new TimeFilter(today.minusWeeks(n).minusDays(3).atStartOfDay(),
                    today.plusDays(1).atStartOfDay().minusNanos(1),
                    OrderPreference.RELEVANCE, weeksM.group(0));
        }

        Matcher monthsM = N_MONTHS_AGO.matcher(folded);
        if (monthsM.find()) {
            int n = Math.max(1, Integer.parseInt(monthsM.group(1)));
            return new TimeFilter(today.minusMonths(n).minusDays(5).atStartOfDay(),
                    today.plusDays(1).atStartOfDay().minusNanos(1),
                    OrderPreference.RELEVANCE, monthsM.group(0));
        }

        // 4. Named relative expressions
        if (folded.matches(".*\\b(hom nay|today)\\b.*")) {
            return new TimeFilter(today.atStartOfDay(), referenceNow, OrderPreference.LATEST, "hom nay");
        }
        if (folded.matches(".*\\b(hom qua|yesterday)\\b.*")) {
            LocalDate y = today.minusDays(1);
            return new TimeFilter(y.atStartOfDay(), y.plusDays(1).atStartOfDay().minusNanos(1),
                    OrderPreference.LATEST, "hom qua");
        }
        if (folded.matches(".*\\b(hom kia)\\b.*")) {
            LocalDate d = today.minusDays(2);
            return new TimeFilter(d.atStartOfDay(), d.plusDays(1).atStartOfDay().minusNanos(1),
                    OrderPreference.LATEST, "hom kia");
        }
        if (folded.matches(".*\\b(tuan truoc|last week)\\b.*")) {
            return new TimeFilter(today.minusDays(14).atStartOfDay(), today.minusDays(1).atTime(LocalTime.MAX),
                    OrderPreference.RELEVANCE, "tuan truoc");
        }
        if (folded.matches(".*\\b(thang truoc|last month)\\b.*")) {
            return new TimeFilter(today.minusDays(65).atStartOfDay(), today.minusDays(7).atTime(LocalTime.MAX),
                    OrderPreference.RELEVANCE, "thang truoc");
        }

        // 5. Ordering hints
        if (folded.matches(".*\\b(lan dau tien|dau tien|first time)\\b.*")) {
            return new TimeFilter(null, null, OrderPreference.EARLIEST, "lan dau tien");
        }
        if (folded.matches(".*\\b(lan gan nhat|gan day nhat|lan truoc|hom truoc|vua roi|latest|last time)\\b.*")) {
            return new TimeFilter(null, null, OrderPreference.LATEST, "lan gan nhat");
        }

        return new TimeFilter(null, null, OrderPreference.RELEVANCE, null);
    }

    private LocalDate safeDate(String dStr, String mStr, String yStr, int defaultYear) {
        try {
            int day = Integer.parseInt(dStr);
            int month = Integer.parseInt(mStr);
            int year = (yStr != null && !yStr.isBlank()) ? Integer.parseInt(yStr) : defaultYear;
            return LocalDate.of(year, month, day);
        } catch (Exception e) {
            return null;
        }
    }
}
