package com.hieu.edurepo.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Kiểm thử tiện ích chuẩn hóa từ khóa tìm kiếm tiếng Việt (Search Text Normalizer Test).
 * <p>
 * Mục đích kiểm thử:
 * <ul>
 *   <li>Xác minh việc loại bỏ dấu tiếng Việt (Accent/Diacritic Folding) để người dùng tìm kiếm không dấu vẫn tìm thấy tài liệu có dấu.</li>
 *   <li>Kiểm tra chuyển đổi ký tự 'Đ', 'đ' thành 'd' và chuẩn hóa chữ in hoa thành in thường.</li>
 * </ul>
 */
class SearchTextNormalizerTest {

    /**
     * Kiểm thử chuyển đổi toàn bộ ký tự có dấu và chữ Đ thành dạng không dấu:
     * <ul>
     *   <li><b>Given:</b> Các chuỗi tiếng Việt có dấu "Cơ sở dữ liệu", "Đặng Văn A".</li>
     *   <li><b>When:</b> Gọi hàm {@code SearchTextNormalizer.fold(text)}.</li>
     *   <li><b>Then:</b> Trả về chuỗi chuẩn hóa dạng thường không dấu: "co so du lieu", "dang van a".</li>
     * </ul>
     */
    // Test Case: UT243
    @Test
    @DisplayName("Chuẩn hóa tiếng Việt: Bỏ dấu thanh, chuyển chữ Đ thành d và chuyển thành chữ thường")
    void foldsVietnameseDiacriticsAndD() {
        assertEquals("co so du lieu", SearchTextNormalizer.fold("Cơ sở dữ liệu"), "Phải chuyển 'Cơ sở dữ liệu' thành 'co so du lieu'");
        assertEquals("dang van a", SearchTextNormalizer.fold("Đặng Văn A"), "Phải chuyển 'Đặng Văn A' thành 'dang van a'");
    }
}
