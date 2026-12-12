package com.hieu.edurepo.service;

import com.hieu.edurepo.entity.Bookmark;
import com.hieu.edurepo.entity.Category;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.exception.ResourceNotFoundException;
import com.hieu.edurepo.repository.BookmarkRepository;
import com.hieu.edurepo.repository.CollectionItemRepository;
import com.hieu.edurepo.repository.DocumentCollectionRepository;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.service.impl.LibraryServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Kiểm thử dịch vụ thư viện học tập cá nhân (Library Service Test).
 * <p>
 * Mục đích kiểm thử:
 * <ul>
 *   <li>Quản lý trạng thái đánh dấu yêu thích (Bookmark Toggle): Đánh dấu tài liệu đã xuất bản và tự động gỡ bỏ nếu đã tồn tại.</li>
 *   <li>Bảo mật dữ liệu học liệu: Ngăn chặn tuyệt đối việc đánh dấu bookmark đối với các tài liệu riêng tư, bản nháp (DRAFT).</li>
 *   <li>Thuật toán gợi ý học tập (Recommendations): Chỉ gợi ý các tài liệu cùng danh mục và chủ động loại trừ tài liệu hiện tại đang xem.</li>
 * </ul>
 */
class LibraryServiceTest {

    /**
     * Kiểm thử đánh dấu tài liệu đã xuất bản vào danh sách yêu thích (Bookmark):
     * <ul>
     *   <li><b>Given:</b> Tài liệu đang ở trạng thái công khai {@code PUBLISHED} và người dùng chưa từng bookmark tài liệu này.</li>
     *   <li><b>When:</b> Gọi {@code service.toggleBookmark(user, 11L)}.</li>
     *   <li><b>Then:</b> Trả về {@code true}, khởi tạo bản ghi {@link Bookmark} mới liên kết giữa user và tài liệu rồi lưu vào DB.</li>
     * </ul>
     */
    // Test Case: UT54
    @Test
    @DisplayName("Thêm tài liệu đã xuất bản vào danh sách yêu thích (Bookmark)")
    void publishedDocumentCanBeBookmarked() {
        Fixture fixture = new Fixture();
        User user = new User();
        user.setId(7L);
        Document document = fixture.document(DocumentStatus.PUBLISHED);
        when(fixture.documentService.findById(11L)).thenReturn(document);
        when(fixture.bookmarkRepository.findByUserIdAndDocumentId(7L, 11L)).thenReturn(Optional.empty());

        assertTrue(fixture.service.toggleBookmark(user, 11L));

        ArgumentCaptor<Bookmark> captor = ArgumentCaptor.forClass(Bookmark.class);
        verify(fixture.bookmarkRepository).save(captor.capture());
        assertTrue(captor.getValue().getDocument() == document);
    }

    /**
     * Kiểm thử chặn rò rỉ tài liệu nháp/chưa xuất bản vào danh sách Bookmark:
     * <ul>
     *   <li><b>Given:</b> Tài liệu đang ở trạng thái bản nháp {@code DRAFT}.</li>
     *   <li><b>When:</b> Người dùng cố gắng gọi hàm bookmark tài liệu này.</li>
     *   <li><b>Then:</b> Ném ngoại lệ {@link ResourceNotFoundException} và không bao giờ lưu bản ghi vào BookmarkRepository.</li>
     * </ul>
     */
    // Test Case: UT54
    @Test
    @DisplayName("Ngăn chặn đánh dấu Bookmark đối với tài liệu chưa xuất bản (DRAFT)")
    void privateDocumentCannotLeakIntoBookmarks() {
        Fixture fixture = new Fixture();
        User user = new User();
        user.setId(7L);
        when(fixture.documentService.findById(11L)).thenReturn(fixture.document(DocumentStatus.DRAFT));

        assertThrows(ResourceNotFoundException.class, () -> fixture.service.toggleBookmark(user, 11L));
        verify(fixture.bookmarkRepository, never()).save(any());
    }

    /**
     * Kiểm thử gỡ bỏ đánh dấu yêu thích khi gọi toggle lần thứ hai:
     * <ul>
     *   <li><b>Given:</b> Tài liệu đã tồn tại trong danh sách Bookmark của người dùng.</li>
     *   <li><b>When:</b> Người dùng thực hiện thao tác bấm toggle bookmark lần nữa.</li>
     *   <li><b>Then:</b> Trả về {@code false} và thực thi lệnh xóa bản ghi {@code delete(bookmark)} khỏi cơ sở dữ liệu.</li>
     * </ul>
     */
    // Test Case: UT54
    @Test
    @DisplayName("Gỡ bỏ đánh dấu yêu thích khi người dùng bấm toggle lại trên tài liệu đã bookmark")
    void togglingExistingBookmarkRemovesIt() {
        Fixture fixture = new Fixture();
        User user = new User();
        user.setId(7L);
        Bookmark bookmark = new Bookmark();
        when(fixture.documentService.findById(11L)).thenReturn(fixture.document(DocumentStatus.PUBLISHED));
        when(fixture.bookmarkRepository.findByUserIdAndDocumentId(7L, 11L)).thenReturn(Optional.of(bookmark));

        assertFalse(fixture.service.toggleBookmark(user, 11L));
        verify(fixture.bookmarkRepository).delete(bookmark);
    }

    /**
     * Kiểm thử cơ chế gợi ý học liệu liên quan theo danh mục và loại trừ tài liệu hiện hành:
     * <ul>
     *   <li><b>Given:</b> Tài liệu hiện tại có ID=11 thuộc danh mục ID=3.</li>
     *   <li><b>When:</b> Yêu cầu hệ thống gợi ý 4 tài liệu tương quan qua {@code recommend}.</li>
     *   <li><b>Then:</b> Hệ thống tìm kiếm theo danh mục [3L] và gửi ID loại trừ là 11L để không bị lặp lại chính tài liệu đang đọc.</li>
     * </ul>
     */
    // Test Case: UT54
    @Test
    @DisplayName("Thuật toán gợi ý sử dụng danh mục phù hợp và loại trừ tài liệu đang mở")
    void recommendationsUseOnlySelectedCategoriesAndExcludeCurrentDocument() {
        Fixture fixture = new Fixture();
        Document current = fixture.document(DocumentStatus.PUBLISHED);
        current.setId(11L);
        Category category = new Category();
        category.setId(3L);
        current.setCategory(category);

        fixture.service.recommend(null, current, 4);

        verify(fixture.documentRepository).findRecommendedByCategories(eq(List.of(3L)), eq(11L), any());
    }

    @Test
    void recommendationsReadCategoryIdsWithoutLoadingBookmarkedDocuments() {
        Fixture fixture = new Fixture();
        when(fixture.bookmarkRepository.findCategoryIdsByUserId(7L)).thenReturn(List.of(3L, 5L));
        Document current = fixture.document(DocumentStatus.PUBLISHED);
        Category category = new Category();
        category.setId(3L);
        current.setCategory(category);

        fixture.service.recommend(7L, current, 4);

        verify(fixture.bookmarkRepository, never()).findDetailedByUserId(any());
        verify(fixture.documentRepository).findRecommendedByCategories(eq(List.of(3L, 5L)), eq(11L), any());
    }

    @Test
    void collectionCountsUseOwnerScopeAndSkipNullOwner() {
        Fixture fixture = new Fixture();
        var row = mock(CollectionItemRepository.CollectionSize.class);
        when(row.getCollectionId()).thenReturn(10L);
        when(row.getItemCount()).thenReturn(3L);
        when(fixture.itemRepository.countByOwnerId(7L)).thenReturn(List.of(row));
        org.junit.jupiter.api.Assertions.assertEquals(java.util.Map.of(10L, 3L), fixture.service.collectionSizes(7L));
        assertTrue(fixture.service.collectionSizes(null).isEmpty());
        verify(fixture.itemRepository, never()).countByOwnerId(null);
        verify(fixture.itemRepository, never()).countByCollectionId(any());
    }

    private static class Fixture {
        final BookmarkRepository bookmarkRepository = mock(BookmarkRepository.class);
        final DocumentCollectionRepository collectionRepository = mock(DocumentCollectionRepository.class);
        final CollectionItemRepository itemRepository = mock(CollectionItemRepository.class);
        final DocumentRepository documentRepository = mock(DocumentRepository.class);
        final DocumentService documentService = mock(DocumentService.class);
        final LibraryService service = new LibraryServiceImpl(bookmarkRepository, collectionRepository,
                itemRepository, documentRepository, documentService);

        Document document(DocumentStatus status) {
            Document document = new Document();
            document.setId(11L);
            document.setStatus(status);
            return document;
        }
    }
}
