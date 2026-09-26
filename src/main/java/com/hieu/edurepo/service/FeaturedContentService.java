package com.hieu.edurepo.service;

import com.hieu.edurepo.dto.FeaturedSlideDto;
import java.util.List;

/**
 * Service quản lý và tổng hợp dữ liệu slide nổi bật (Khóa học & Tài liệu)
 * hiển thị trên Showcase Carousel của Trang chủ EduRepo.
 */
public interface FeaturedContentService {

    /**
     * Lấy danh sách tối đa 6 slide nổi bật nhất kết hợp đan xen từ Khóa học (tối đa 3)
     * và Tài liệu học thuật (tối đa 3).
     *
     * @return Danh sách FeaturedSlideDto đã được chuẩn hóa và bảo đảm null-safety.
     */
    List<FeaturedSlideDto> getFeaturedSlides();
}
