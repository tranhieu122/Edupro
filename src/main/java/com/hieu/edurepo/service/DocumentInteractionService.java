package com.hieu.edurepo.service;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Dịch vụ ghi nhận sự kiện lượt xem và lượt tải học liệu có kiểm soát chống spam.
 */
public interface DocumentInteractionService {

    /**
     * Ghi nhận một lượt xem hợp lệ cho tài liệu đã công bố.
     *
     * @param documentId ID tài liệu
     * @param userId     ID người dùng đang đăng nhập (null nếu là khách)
     * @param request    HTTP request hiện hành để kiểm tra prefetch và tính định danh chống spam
     * @return {@code true} nếu lượt xem được tính mới; {@code false} nếu bị bỏ qua do spam/prefetch hoặc chưa công bố
     */
    boolean recordViewIfEligible(Long documentId, Long userId, HttpServletRequest request);

    /**
     * Ghi nhận một lượt tải thành công hợp lệ cho tài liệu đã công bố.
     *
     * @param documentId ID tài liệu
     * @param userId     ID người dùng đang đăng nhập (null nếu là khách)
     * @param request    HTTP request hiện hành để kiểm tra Range và tính định danh chống spam
     * @return {@code true} nếu lượt tải được tính mới; {@code false} nếu bị bỏ qua do spam/Range hoặc chưa công bố
     */
    boolean recordDownloadIfEligible(Long documentId, Long userId, HttpServletRequest request);
}
