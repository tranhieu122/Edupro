package com.hieu.edurepo.dto;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * DTO theo dõi mục tiêu học tập hàng tuần của học viên (ví dụ: mục tiêu học 5 ngày/tuần, từ Thứ 2 đến Chủ nhật).
 * <p>
 * Lưu trữ số ngày mục tiêu, số ngày thực tế đã học trong tuần, bản đồ trạng thái từng ngày trong tuần và chuỗi ngày học liên tục (streak).
 * </p>
 */
public class WeeklyGoalDto {

    /** Số ngày mục tiêu cần học trong tuần (mặc định: 5 ngày) */
    private int targetDays = 5;

    /** Số ngày đã học thực tế trong tuần hiện tại */
    private int activeDaysCount = 0;

    /** Bản đồ trạng thái học theo từng thứ trong tuần ("T2", "T3", "T4", "T5", "T6", "T7", "CN" -> Boolean true/false) */
    private Map<String, Boolean> daysStatus = new LinkedHashMap<>();

    /** Thông điệp tóm tắt tiến độ tuần (ví dụ: "Bạn đã học 3/5 ngày trong tuần này.") */
    private String summaryText;

    /** Số ngày duy trì chuỗi học tập liên tục (Streak count) */
    private int currentStreak = 0;

    /**
     * Khởi tạo đối tượng mục tiêu tuần với mặc định ban đầu chưa học ngày nào.
     */
    public WeeklyGoalDto() {
        daysStatus.put("T2", false);
        daysStatus.put("T3", false);
        daysStatus.put("T4", false);
        daysStatus.put("T5", false);
        daysStatus.put("T6", false);
        daysStatus.put("T7", false);
        daysStatus.put("CN", false);
        this.summaryText = "Bạn đã học 0/" + targetDays + " ngày trong tuần này.";
    }

    public int getTargetDays() { return targetDays; }
    public void setTargetDays(int targetDays) { this.targetDays = targetDays; }

    public int getActiveDaysCount() { return activeDaysCount; }
    public void setActiveDaysCount(int activeDaysCount) {
        this.activeDaysCount = activeDaysCount;
        this.summaryText = "Bạn đã học " + activeDaysCount + "/" + targetDays + " ngày trong tuần này.";
    }

    public Map<String, Boolean> getDaysStatus() { return daysStatus; }
    public void setDaysStatus(Map<String, Boolean> daysStatus) { this.daysStatus = daysStatus; }

    public String getSummaryText() { return summaryText; }
    public void setSummaryText(String summaryText) { this.summaryText = summaryText; }

    public int getCurrentStreak() { return currentStreak; }
    public void setCurrentStreak(int currentStreak) { this.currentStreak = currentStreak; }
}
