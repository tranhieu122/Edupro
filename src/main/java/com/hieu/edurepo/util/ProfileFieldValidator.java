package com.hieu.edurepo.util;

import java.time.LocalDate;
import java.util.regex.Pattern;

/**
 * Bộ kiểm tra dữ liệu hồ sơ và đăng ký (số điện thoại, ngày sinh).
 */
public final class ProfileFieldValidator {

    private static final Pattern REGISTER_PHONE_PATTERN = Pattern.compile("^[+]?[0-9 ]+$");
    private static final LocalDate MIN_DATE_OF_BIRTH = LocalDate.of(1900, 1, 1);

    private ProfileFieldValidator() {
    }

    /**
     * Kiểm tra số điện thoại khi đăng ký (tùy chọn): chỉ gồm chữ số, dấu '+' ở đầu và khoảng trắng,
     * tổng số chữ số từ 9 đến 15.
     */
    public static boolean isValidRegisterPhone(String raw) {
        if (raw == null || raw.isBlank()) {
            return true;
        }
        String trimmed = raw.trim();
        if (trimmed.length() > 20 || !REGISTER_PHONE_PATTERN.matcher(trimmed).matches()) {
            return false;
        }
        long digitCount = trimmed.chars().filter(Character::isDigit).count();
        return digitCount >= 9 && digitCount <= 15;
    }

    /**
     * Kiểm tra ngày sinh (tùy chọn): phải là ngày trong quá khứ và từ 01/01/1900 trở đi.
     */
    public static boolean isValidDateOfBirth(LocalDate dateOfBirth) {
        if (dateOfBirth == null) {
            return true;
        }
        return dateOfBirth.isBefore(LocalDate.now()) && !dateOfBirth.isBefore(MIN_DATE_OF_BIRTH);
    }
}
