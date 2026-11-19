package com.hieu.edurepo.service;

import com.hieu.edurepo.dto.FeaturedSlideDto;
import java.util.List;

/**
 * Service quản lý và tổng hợp dữ liệu tài liệu nổi bật
 * hiển thị trên Showcase Carousel của Trang chủ EduRepo.
 */
public interface FeaturedContentService {

    /**
     * Lấy danh sách tối đa 3 tài liệu học thuật nổi bật.
     *
     * @return Danh sách FeaturedSlideDto đã được chuẩn hóa và bảo đảm null-safety.
     */
    List<FeaturedSlideDto> getFeaturedSlides();
}
