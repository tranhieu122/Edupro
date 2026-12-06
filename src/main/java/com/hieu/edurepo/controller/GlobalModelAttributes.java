package com.hieu.edurepo.controller;

import java.time.Clock;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

/**
 * Bộ bổ sung thuộc tính toàn cục cho mọi trang Thymeleaf (Global Model Attributes).
 * Tự động nạp tên hệ thống, năm hiện tại, số lượng thông báo chưa đọc và cấu hình giao diện.
 */
@ControllerAdvice(annotations = Controller.class)
public class GlobalModelAttributes {

    private static final Locale VIETNAMESE_LOCALE = Locale.forLanguageTag("vi-VN");

    private final Clock clock;
    private final ZoneId appZoneId;
    private final DateTimeFormatter displayFormatter;
    private final int rankingDefaultMinReviews;

    public GlobalModelAttributes(
            Clock clock,
            String zoneId,
            String displayFormat) {
        this(clock, zoneId, displayFormat, 10);
    }

    @Autowired
    public GlobalModelAttributes(
            Clock clock,
            @Value("${app.time.zone:Asia/Ho_Chi_Minh}") String zoneId,
            @Value("${app.time.display-format:dd/MM/yyyy HH:mm}") String displayFormat,
            @Value("${app.analytics.rating-min-reviews:10}") int rankingDefaultMinReviews) {
        this.clock = clock;
        this.appZoneId = ZoneId.of(zoneId);
        this.displayFormatter = DateTimeFormatter.ofPattern(displayFormat, VIETNAMESE_LOCALE);
        this.rankingDefaultMinReviews = Math.max(1, rankingDefaultMinReviews);
    }

    /**
     * Nạp các thông tin thời gian hiện tại theo múi giờ chuẩn của ứng dụng vào Model của mọi request.
     *
     * @param model Đối tượng chứa dữ liệu truyền tới giao diện Thymeleaf
     */
    @ModelAttribute
    public void addGlobalAttributes(Model model) {
        ZonedDateTime currentDateTime = ZonedDateTime.now(clock).withZoneSameInstant(appZoneId);
        model.addAttribute("currentDateTime", currentDateTime);
        model.addAttribute("currentDateTimeText", displayFormatter.format(currentDateTime));
        model.addAttribute("appZoneId", appZoneId.getId());
        model.addAttribute("rankingDefaultMinReviews", rankingDefaultMinReviews);
    }
}
