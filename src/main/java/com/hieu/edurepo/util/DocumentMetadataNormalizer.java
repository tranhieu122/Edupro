package com.hieu.edurepo.util;

import com.hieu.edurepo.entity.Document;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** Chuẩn hóa metadata trước khi lưu, giữ nguyên thứ tự và cách viết đầu tiên của từ khóa. */
public final class DocumentMetadataNormalizer {

    private DocumentMetadataNormalizer() {
    }

    public static void normalize(Document taiLieu) {
        String maNgonNgu = taiLieu.getLanguageCode();
        taiLieu.setLanguageCode(maNgonNgu == null || maNgonNgu.isBlank()
                ? "vi" : maNgonNgu.trim().toLowerCase(Locale.ROOT));

        String tuKhoa = taiLieu.getKeywords();
        if (tuKhoa == null || tuKhoa.isBlank()) {
            taiLieu.setKeywords(null);
            return;
        }

        Map<String, String> tuKhoaDuyNhat = new LinkedHashMap<>();
        for (String muc : tuKhoa.split(",")) {
            String giaTri = muc.trim().replaceAll("\\s+", " ");
            if (!giaTri.isEmpty()) {
                tuKhoaDuyNhat.putIfAbsent(giaTri.toLowerCase(Locale.ROOT), giaTri);
            }
        }
        taiLieu.setKeywords(tuKhoaDuyNhat.isEmpty() ? null : String.join(", ", tuKhoaDuyNhat.values()));
    }
}
