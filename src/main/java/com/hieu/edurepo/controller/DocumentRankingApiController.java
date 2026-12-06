package com.hieu.edurepo.controller;

import com.hieu.edurepo.dto.DocumentRankingResponseDto;
import com.hieu.edurepo.dto.DocumentDownloadComparisonDto;
import com.hieu.edurepo.enums.DocumentRankingType;
import com.hieu.edurepo.enums.RankingPeriod;
import com.hieu.edurepo.service.DocumentRankingService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.util.LinkedHashMap;
import java.util.Map;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

/**
 * REST API thống kê và xếp hạng học liệu phục vụ ba biểu đồ cột ngang tương tác.
 */
@RestController
@RequestMapping("/api/rankings")
public class DocumentRankingApiController {

    private static final Logger LOGGER = LoggerFactory.getLogger(DocumentRankingApiController.class);

    private final DocumentRankingService rankingService;

    public DocumentRankingApiController(DocumentRankingService rankingService) {
        this.rankingService = rankingService;
    }

    @GetMapping(value = "/documents", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<DocumentRankingResponseDto> getDocumentRankings(
            @RequestParam(required = false) String type,
            @RequestParam(defaultValue = "ALL") String period,
            @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) Integer minReviews,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.TIME) LocalTime fromTime,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.TIME) LocalTime toTime,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime fromDateTime,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime toDateTime,
            Authentication authentication) {
        DocumentRankingType rankingType = DocumentRankingType.parse(type);
        if ("CUSTOM".equalsIgnoreCase(period)) {
            DocumentRankingResponseDto response;
            if (fromDateTime != null || toDateTime != null) {
                response = rankingService.getRankingsForDateTimes(
                        rankingType, fromDateTime, toDateTime, limit, minReviews, authentication);
            } else if (fromDate != null && toDate != null && (fromTime != null || toTime != null)) {
                LocalDateTime start = LocalDateTime.of(fromDate, fromTime != null ? fromTime : LocalTime.MIN);
                LocalDateTime end = toTime != null
                        ? LocalDateTime.of(toDate, toTime)
                        : toDate.plusDays(1).atStartOfDay();
                response = rankingService.getRankingsForDateTimes(
                        rankingType, start, end, limit, minReviews, authentication);
            } else {
                response = rankingService.getRankingsForDates(
                        rankingType, fromDate, toDate, limit, minReviews, authentication);
            }
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(response);
        }
        RankingPeriod rankingPeriod = RankingPeriod.parse(period);
        DocumentRankingResponseDto response = rankingService.getRankings(
                rankingType, rankingPeriod, limit, minReviews, authentication);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(response);
    }

    @GetMapping(value = "/documents/download-comparison", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<DocumentDownloadComparisonDto> getDownloadComparison(
            @RequestParam(defaultValue = "MONTH") String period,
            @RequestParam(required = false) Integer limit,
            Authentication authentication) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(rankingService.getDownloadComparison(period, limit, authentication));
    }

    @ExceptionHandler({IllegalArgumentException.class, MethodArgumentTypeMismatchException.class})
    public ResponseEntity<Map<String, Object>> handleBadRequest(Exception exception) {
        String message = exception instanceof MethodArgumentTypeMismatchException
                ? "Tham số lọc thống kê không đúng định dạng."
                : exception.getMessage();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", HttpStatus.BAD_REQUEST.value());
        body.put("code", "INVALID_RANKING_FILTER");
        body.put("message", message);
        return ResponseEntity.badRequest()
                .cacheControl(CacheControl.noStore())
                .contentType(MediaType.APPLICATION_JSON)
                .body(body);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> handleUnexpected(Exception exception) {
        LOGGER.error("Failed to compute document rankings", exception);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", HttpStatus.INTERNAL_SERVER_ERROR.value());
        body.put("code", "RANKING_ERROR");
        body.put("message", "Không thể tải dữ liệu xếp hạng lúc này. Vui lòng thử lại.");
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .cacheControl(CacheControl.noStore())
                .contentType(MediaType.APPLICATION_JSON)
                .body(body);
    }
}
