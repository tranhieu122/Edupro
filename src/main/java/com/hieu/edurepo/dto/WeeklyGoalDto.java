package com.hieu.edurepo.dto;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * DTO mục tiêu học tập hàng tuần (ví dụ: mục tiêu 5 ngày/tuần, T2-CN).
 */
public class WeeklyGoalDto {

    private int targetDays = 5;
    private int activeDaysCount = 0;
    // Map with keys "T2", "T3", "T4", "T5", "T6", "T7", "CN" -> Boolean true/false
    private Map<String, Boolean> daysStatus = new LinkedHashMap<>();
    private String summaryText;
    private int currentStreak = 0;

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
