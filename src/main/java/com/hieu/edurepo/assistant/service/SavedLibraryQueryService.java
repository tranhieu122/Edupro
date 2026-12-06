package com.hieu.edurepo.assistant.service;

import com.hieu.edurepo.entity.Bookmark;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.service.LibraryService;
import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Service;

/** Answers personal saved-document questions from the same bookmarks as /library. */
@Service
public class SavedLibraryQueryService {
    private final LibraryService library;

    public SavedLibraryQueryService(LibraryService library) {
        this.library = library;
    }

    public boolean matches(String question) {
        if (question == null) return false;
        String norm = Normalizer.normalize(question.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "").replace('đ', 'd');
        boolean saved = norm.matches(".*\\b(da luu|dang luu|luu trong|luu vao|bookmark|danh dau luu)\\b.*");
        boolean library = norm.contains("thu vien") || norm.contains("bookmark")
                || norm.contains("tai lieu da luu") || norm.contains("tai lieu toi da luu")
                || norm.contains("tai lieu minh da luu");
        boolean ownership = norm.contains("toi") || norm.contains("minh") || norm.contains("ban")
                || norm.contains("thu vien") || norm.contains("bookmark");
        return saved && library && ownership && !norm.contains("luu tru (archived)");
    }

    public String answer(long userId) {
        List<Bookmark> saved = library.bookmarks(userId).stream()
                .filter(b -> b.getDocument() != null && b.getDocument().getStatus() == DocumentStatus.PUBLISHED)
                .toList();
        if (saved.isEmpty()) return "Bạn chưa có tài liệu đã lưu nào trong Thư viện.";
        StringBuilder text = new StringBuilder("Bạn đã lưu ").append(saved.size())
                .append(" tài liệu trong Thư viện:\n\n");
        for (Bookmark bookmark : saved) {
            var doc = bookmark.getDocument();
            String title = doc.getTitle().replace("\\", "\\\\")
                    .replace("[", "\\[").replace("]", "\\]")
                    .replace("\n", " ").replace("\r", " ");
            text.append("- [").append(title).append("](/view/").append(doc.getId())
                    .append(")\n");
        }
        return text.toString().stripTrailing();
    }
}
