package com.hieu.edurepo.assistant;

import com.hieu.edurepo.assistant.service.SavedLibraryQueryService;
import com.hieu.edurepo.entity.Bookmark;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.service.LibraryService;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SavedLibraryQueryServiceTest {
    @Test void routesPersonalSavedDocumentsButNotArchivedWorkflow() {
        var service = new SavedLibraryQueryService(library(List.of(), new AtomicLong()));
        assertTrue(service.matches("hiện tại thư viện tôi đang lưu trữ những tài liệu nào"));
        assertTrue(service.matches("tài liệu lưu trong thư viện ấy"));
        assertTrue(service.matches("Liệt kê các tài liệu tôi đã đánh dấu lưu (bookmark)"));
        assertFalse(service.matches("Liệt kê tài liệu của tôi đã lưu trữ (ARCHIVED)"));
        assertFalse(service.matches("Tìm tài liệu về lưu trữ dữ liệu"));
    }

    @Test void readsOnlyCurrentUsersBookmarksAndPublishedDocuments() {
        Document published = new Document();
        published.setId(14L);
        published.setTitle("Nền tảng lý thuyết cơ sở dữ liệu logic");
        published.setStatus(DocumentStatus.PUBLISHED);
        Bookmark bookmark = new Bookmark();
        bookmark.setDocument(published);
        Document archived = new Document();
        archived.setId(3L);
        archived.setStatus(DocumentStatus.ARCHIVED);
        Bookmark hidden = new Bookmark();
        hidden.setDocument(archived);
        AtomicLong requestedUser = new AtomicLong();
        var service = new SavedLibraryQueryService(library(List.of(bookmark, hidden), requestedUser));
        String answer = service.answer(12L);
        assertTrue(answer.contains("1 tài liệu"));
        assertTrue(answer.contains("/view/14"));
        assertFalse(answer.contains("/view/3"));
        assertEquals(12L, requestedUser.get());
    }

    private static LibraryService library(List<Bookmark> bookmarks, AtomicLong requestedUser) {
        return (LibraryService) Proxy.newProxyInstance(LibraryService.class.getClassLoader(),
                new Class<?>[]{LibraryService.class}, (proxy, method, args) -> {
                    if (!method.getName().equals("bookmarks")) throw new AssertionError("Unexpected library call");
                    requestedUser.set((Long) args[0]);
                    return bookmarks;
                });
    }
}
