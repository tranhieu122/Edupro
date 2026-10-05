package com.hieu.edurepo.dto;
import com.hieu.edurepo.enums.DocumentStatus;
import java.time.LocalDateTime;
/**
 * DTO dữ liệu rút gọn của tài liệu phục vụ phát sóng cập nhật trạng thái thời gian thực qua Server-Sent Events (SSE).
 *
 * @param id ID của tài liệu
 * @param title Tiêu đề của tài liệu
 * @param status Trạng thái phê duyệt hiện tại của tài liệu (PENDING, APPROVED, REJECTED)
 * @param updatedAt Thời điểm cập nhật trạng thái gần nhất
 */
public record LiveDocument(Long id, String title, DocumentStatus status, LocalDateTime updatedAt) { }
