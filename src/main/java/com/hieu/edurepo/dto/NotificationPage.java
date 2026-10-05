package com.hieu.edurepo.dto;

import java.util.List;

/**
 * DTO phân trang danh sách thông báo gửi về client qua giao diện AJAX hoặc REST API.
 *
 * @param items Danh sách các đối tượng thông báo trong trang hiện tại
 * @param page Chỉ số trang hiện tại (bắt đầu từ 0)
 * @param size Số phần tử trên mỗi trang
 * @param totalElements Tổng số lượng thông báo thỏa mãn điều kiện lọc
 * @param totalPages Tổng số trang có thể hiển thị
 */
public record NotificationPage(List<NotificationView> items, int page, int size,
                               long totalElements, int totalPages) { }

