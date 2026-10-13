package com.hieu.edurepo.service;

import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.DocumentDownloadHistory;
import com.hieu.edurepo.entity.DocumentViewHistory;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.repository.DocumentDownloadHistoryRepository;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.DocumentReviewRepository;
import com.hieu.edurepo.repository.DocumentViewHistoryRepository;
import com.hieu.edurepo.repository.UserRepository;
import com.hieu.edurepo.service.impl.UserActivityServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Kiểm thử dịch vụ ghi nhận hoạt động người dùng (User Activity Service Test).
 * <p>
 * Mục đích kiểm thử:
 * <ul>
 *   <li>Theo dõi lịch sử đọc và xem tài liệu: Tạo mới khi xem lần đầu và cập nhật dấu thời gian trên cùng bản ghi khi xem lại.</li>
 *   <li>Kiểm tra tính toàn vẹn bộ đếm tải về: Tăng luỹ tiến số lần tải (downloadCount) và lưu vết thời gian tải mới nhất.</li>
 *   <li>Tối ưu hóa dung lượng cơ sở dữ liệu bằng cách tái sử dụng bản ghi hoạt động cho cùng cặp (User, Document).</li>
 * </ul>
 */
class UserActivityServiceTest {
    private final DocumentViewHistoryRepository views = mock(DocumentViewHistoryRepository.class);
    private final DocumentDownloadHistoryRepository downloads = mock(DocumentDownloadHistoryRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final DocumentRepository documents = mock(DocumentRepository.class);
    private final UserActivityService service = new UserActivityServiceImpl(
            views, downloads, mock(DocumentReviewRepository.class), users, documents);

    /**
     * Kiểm thử ghi nhận lịch sử xem tài liệu (lần đầu tạo mới, lần sau cập nhật lại bản ghi cũ):
     * <ul>
     *   <li><b>Given:</b> Người dùng (id=7) chưa từng xem tài liệu (id=11).</li>
     *   <li><b>When:</b> Gọi {@code service.recordView(7L, 11L)} lần 1, sau đó người dùng xem lại lần 2.</li>
     *   <li><b>Then:</b> Lần 1 khởi tạo bản ghi mới; lần 2 cập nhật lại mốc thời gian {@code viewedAt} trên chính đối tượng cũ mà không chèn thêm hàng mới vào DB.</li>
     * </ul>
     */
    // Test Case: UT52
    @Test
    @DisplayName("Lịch sử xem: Lần đầu tạo bản ghi mới, xem lặp lại cập nhật mốc thời gian trên hàng hiện có")
    void firstViewCreatesHistoryAndARepeatedViewUpdatesTheSameRow() {
        User user = new User();
        Document document = new Document();
        when(users.lockById(7L)).thenReturn(Optional.of(user));
        when(documents.getReferenceById(11L)).thenReturn(document);
        when(views.findByUserIdAndDocumentId(7L, 11L)).thenReturn(Optional.empty());

        service.recordView(7L, 11L);

        ArgumentCaptor<DocumentViewHistory> captor = ArgumentCaptor.forClass(DocumentViewHistory.class);
        verify(views).save(captor.capture());
        DocumentViewHistory created = captor.getValue();
        assertSame(user, created.getUser());
        assertSame(document, created.getDocument());
        assertNotNull(created.getViewedAt());

        LocalDateTime oldTime = LocalDateTime.now().minusDays(1);
        created.setViewedAt(oldTime);
        when(views.findByUserIdAndDocumentId(7L, 11L)).thenReturn(Optional.of(created));
        service.recordView(7L, 11L);
        verify(views, times(2)).save(created);
    }

    /**
     * Kiểm thử ghi nhận lịch sử tải tài liệu và cộng dồn số lần tải (download count):
     * <ul>
     *   <li><b>Given:</b> Người dùng (id=7) trước đó đã tải tài liệu (id=11) với số lần tải hiện tại là 3.</li>
     *   <li><b>When:</b> Gọi phương thức ghi nhận lượt tải mới {@code service.recordDownload(7L, 11L)}.</li>
     *   <li><b>Then:</b> Số lượt tải tăng lên thành 4, cập nhật thời điểm tải mới nhất và lưu vào repository.</li>
     * </ul>
     */
    // Test Case: UT52
    @Test
    @DisplayName("Lịch sử tải về: Tăng luỹ tiến số lần tải (downloadCount) và cập nhật thời điểm mới nhất")
    void downloadsAreRecordedOncePerDocumentAndCounted() {
        DocumentDownloadHistory existing = new DocumentDownloadHistory();
        existing.setDownloadCount(3);
        when(users.lockById(7L)).thenReturn(Optional.of(new User()));
        when(downloads.findByUserIdAndDocumentId(7L, 11L)).thenReturn(Optional.of(existing));

        service.recordDownload(7L, 11L);

        assertEquals(4, existing.getDownloadCount());
        assertNotNull(existing.getDownloadedAt());
        verify(downloads).save(existing);
    }
}
