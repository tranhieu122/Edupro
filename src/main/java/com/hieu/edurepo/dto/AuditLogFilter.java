package com.hieu.edurepo.dto;

import com.hieu.edurepo.enums.AuditAction;
import com.hieu.edurepo.enums.AuditActionGroup;
import com.hieu.edurepo.enums.AuditResult;
import com.hieu.edurepo.enums.AuditTargetType;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDate;

/**
 * DTO chứa các tiêu chí lọc và tra cứu nâng cao lịch sử kiểm toán hệ thống (Audit Logs).
 * <p>
 * Phục vụ màn hình quản trị bảo mật của Admin, cho phép lọc theo loại hành vi ({@link AuditAction}),
 * định danh hoặc vai trò của người thực hiện, đối tượng bị tác động ({@link AuditTargetType}),
 * kết quả thực thi ({@link AuditResult}), khoảng thời gian và từ khóa tự do.
 * </p>
 */
public class AuditLogFilter {

    /** Loại hành động kiểm toán cần lọc (ví dụ: LOGIN, DOCUMENT_CREATE, ROLE_UPDATE) */
    private AuditAction action;
    private AuditActionGroup group;

    /** ID của người dùng (User ID) đã thực hiện hành động */
    private Long actorId;

    /** Vai trò của người thực hiện hành vi tại thời điểm ghi nhận (ADMIN, MODERATOR,...) */
    private String actorRole;

    /** Phân loại đối tượng bị tác động (DOCUMENT, USER, SYSTEM,...) */
    private AuditTargetType targetType;

    /** Kết quả của thao tác cần lọc (SUCCESS, FAILURE, WARNING) */
    private AuditResult result;

    /** Ngày bắt đầu của khoảng thời gian tra cứu (định dạng YYYY-MM-DD) */
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    private LocalDate fromDate;

    /** Ngày kết thúc của khoảng thời gian tra cứu (định dạng YYYY-MM-DD) */
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    private LocalDate toDate;

    /** Từ khóa tìm kiếm tự do xuất hiện trong mô tả chi tiết, IP hoặc metadata */
    private String keyword;
    private String ipAddress;
    private Integer weekday;
    private Integer hour;

    public AuditAction getAction() { return action; }
    public void setAction(AuditAction action) { this.action = action; }
    public AuditActionGroup getGroup() { return group; }
    public void setGroup(AuditActionGroup group) { this.group = group; }
    public Long getActorId() { return actorId; }
    public void setActorId(Long actorId) { this.actorId = actorId; }
    public String getActorRole() { return actorRole; }
    public void setActorRole(String actorRole) { this.actorRole = actorRole; }
    public AuditTargetType getTargetType() { return targetType; }
    public void setTargetType(AuditTargetType targetType) { this.targetType = targetType; }
    public AuditResult getResult() { return result; }
    public void setResult(AuditResult result) { this.result = result; }
    public LocalDate getFromDate() { return fromDate; }
    public void setFromDate(LocalDate fromDate) { this.fromDate = fromDate; }
    public LocalDate getToDate() { return toDate; }
    public void setToDate(LocalDate toDate) { this.toDate = toDate; }
    public String getKeyword() { return keyword; }
    public void setKeyword(String keyword) { this.keyword = keyword; }
    public String getIpAddress() { return ipAddress; }
    public void setIpAddress(String ipAddress) { this.ipAddress = ipAddress; }
    public Integer getWeekday() { return weekday; }
    public void setWeekday(Integer weekday) { this.weekday = weekday; }
    public Integer getHour() { return hour; }
    public void setHour(Integer hour) { this.hour = hour; }
}
