package com.hieu.edurepo.service;

import com.hieu.edurepo.dto.DocumentRankingResponseDto;
import com.hieu.edurepo.dto.DocumentDownloadComparisonDto;
import com.hieu.edurepo.enums.DocumentRankingType;
import com.hieu.edurepo.enums.RankingPeriod;
import org.springframework.security.core.Authentication;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * Dịch vụ thống kê và xếp hạng học liệu theo loại chỉ số, khoảng thời gian và giới hạn kết quả.
 */
public interface DocumentRankingService {

    /**
     * Truy vấn bảng xếp hạng học liệu đã công bố mà người dùng có quyền truy cập.
     *
     * @param type           Loại xếp hạng (VIEWS, DOWNLOADS, RATINGS)
     * @param period         Khoảng thời gian (LAST_1_HOUR, DAY, WEEK, MONTH, YEAR, ALL, ...) theo múi giờ ứng dụng
     * @param limit          Số lượng kết quả tối đa (5, 10, 15 hoặc 20)
     * @param minReviews     Ngưỡng số lượt đánh giá tối thiểu cho loại RATINGS (mặc định cấu hình là 3)
     * @param authentication Thông tin xác thực hiện tại (có thể null với khách công khai)
     * @return Dữ liệu xếp hạng định dạng chuẩn cho biểu đồ
     */
    DocumentRankingResponseDto getRankings(
            DocumentRankingType type,
            RankingPeriod period,
            Integer limit,
            Integer minReviews,
            Authentication authentication);

    DocumentRankingResponseDto getRankingsForDates(
            DocumentRankingType type, LocalDate fromDate, LocalDate toDate,
            Integer limit, Integer minReviews, Authentication authentication);

    DocumentRankingResponseDto getRankingsForDateTimes(
            DocumentRankingType type, LocalDateTime fromDateTime, LocalDateTime toDateTime,
            Integer limit, Integer minReviews, Authentication authentication);

    DocumentDownloadComparisonDto getDownloadComparison(String period, Integer limit, Authentication authentication);
}
