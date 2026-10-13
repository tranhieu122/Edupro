package com.hieu.edurepo.service;

import com.hieu.edurepo.entity.Role;
import com.hieu.edurepo.entity.SubmitterRequest;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.enums.SubmitterRequestStatus;
import com.hieu.edurepo.exception.InvalidStatusException;
import com.hieu.edurepo.repository.RoleRepository;
import com.hieu.edurepo.repository.SubmitterRequestRepository;
import com.hieu.edurepo.repository.UserRepository;
import com.hieu.edurepo.service.impl.SubmitterRequestServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Kiểm thử dịch vụ xét duyệt quyền tác giả đóng góp học liệu (Submitter Request Service Test).
 * <p>
 * Mục đích kiểm thử:
 * <ul>
 *   <li>Đảm bảo mỗi người dùng chỉ được phép gửi duy nhất 1 yêu cầu đăng ký đang ở trạng thái PENDING tại một thời điểm.</li>
 *   <li>Xác minh khi Quản trị viên phê duyệt đơn, hệ thống tự động bổ sung quyền ROLE_SUBMITTER mà vẫn bảo toàn các quyền hiện có.</li>
 *   <li>Bắt buộc phải có lý do từ chối rõ ràng và lưu vết lý do khi bác bỏ đơn xin cấp quyền.</li>
 * </ul>
 */
class SubmitterRequestServiceTest {
    private final SubmitterRequestRepository requests = mock(SubmitterRequestRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final RoleRepository roles = mock(RoleRepository.class);
    private final NotificationService notificationService = mock(NotificationService.class);
    private final SubmitterRequestService service = new SubmitterRequestServiceImpl(requests, users, roles, notificationService);

    /**
     * Kiểm thử người dùng chỉ được tạo duy nhất một yêu cầu cấp quyền chờ xử lý (PENDING):
     * <ul>
     *   <li><b>Given:</b> Người dùng với id=7 chưa có yêu cầu nào đang chờ xử lý.</li>
     *   <li><b>When:</b> Gửi yêu cầu đầu tiên, sau đó cố gắng gửi tiếp yêu cầu thứ hai khi đơn cũ chưa được duyệt.</li>
     *   <li><b>Then:</b> Yêu cầu thứ nhất được lưu thành công; yêu cầu thứ hai bị chặn và ném {@link InvalidStatusException}.</li>
     * </ul>
     */
    // Test Case: UT99
    @Test
    @DisplayName("Người dùng chỉ được phép duy trì 1 yêu cầu trở thành Submitter ở trạng thái PENDING")
    void userCanCreateOnePendingRequestOnly() {
        User requester = user(7L, RoleName.USER);
        when(users.lockById(7L)).thenReturn(Optional.of(requester));
        when(requests.existsByRequesterIdAndStatus(7L, SubmitterRequestStatus.PENDING))
                .thenReturn(false, true);

        service.create(7L, "  Tôi muốn đóng góp giáo trình Java.  ");

        ArgumentCaptor<SubmitterRequest> captor = ArgumentCaptor.forClass(SubmitterRequest.class);
        verify(requests).save(captor.capture());
        assertEquals("Tôi muốn đóng góp giáo trình Java.", captor.getValue().getReason());
        assertEquals(SubmitterRequestStatus.PENDING, captor.getValue().getStatus());
        verify(notificationService).submitterRequestCreated(any(SubmitterRequest.class));
        assertThrows(InvalidStatusException.class, () -> service.create(7L, "Yêu cầu thứ hai"));
    }

    /**
     * Kiểm thử phê duyệt yêu cầu bổ sung quyền ROLE_SUBMITTER và bảo toàn các vai trò hiện hữu:
     * <ul>
     *   <li><b>Given:</b> Người dùng đang có quyền ROLE_USER với đơn đăng ký mã số 10L.</li>
     *   <li><b>When:</b> Quản trị viên (id=1L) duyệt đơn qua {@code service.approve(10L, 1L)}.</li>
     *   <li><b>Then:</b> Đơn chuyển thành APPROVED, người dùng sở hữu đồng thời cả ROLE_USER và ROLE_SUBMITTER.</li>
     * </ul>
     */
    // Test Case: UT50
    @Test
    @DisplayName("Phê duyệt đơn thành công: Cấp thêm quyền ROLE_SUBMITTER mà không làm mất các vai trò hiện có")
    void approvalAddsSubmitterWithoutRemovingExistingRoles() {
        User requester = user(7L, RoleName.USER);
        User admin = user(1L, RoleName.ADMIN);
        SubmitterRequest request = pending(10L, requester);
        Role submitter = new Role(RoleName.SUBMITTER);
        when(requests.lockById(10L)).thenReturn(Optional.of(request));
        when(users.lockById(7L)).thenReturn(Optional.of(requester));
        when(users.findById(1L)).thenReturn(Optional.of(admin));
        when(roles.findByName(RoleName.SUBMITTER)).thenReturn(Optional.of(submitter));

        service.approve(10L, 1L);

        assertEquals(SubmitterRequestStatus.APPROVED, request.getStatus());
        assertTrue(requester.getRoles().stream().anyMatch(role -> role.getName() == RoleName.USER));
        assertTrue(requester.getRoles().stream().anyMatch(role -> role.getName() == RoleName.SUBMITTER));
        verify(users).save(requester);
        verify(notificationService).submitterRequestApproved(request);
    }

    /**
     * Kiểm thử từ chối đơn yêu cầu bắt buộc phải có lý do chi tiết và không được để trống:
     * <ul>
     *   <li><b>Given:</b> Đơn đăng ký mã 10L đang chờ duyệt.</li>
     *   <li><b>When:</b> Cố gắng từ chối với lý do khoảng trắng " ", sau đó từ chối với lý do hợp lệ.</li>
     *   <li><b>Then:</b> Ném {@link IllegalArgumentException} khi lý do rỗng; chuyển sang REJECTED và lưu lý do khi hợp lệ.</li>
     * </ul>
     */
    // Test Case: UT50
    @Test
    @DisplayName("Từ chối đơn: Bắt buộc cung cấp lý do bác bỏ và cập nhật trạng thái REJECTED")
    void rejectionRequiresAndStoresAReason() {
        User requester = user(7L, RoleName.USER);
        User admin = user(1L, RoleName.ADMIN);
        SubmitterRequest request = pending(10L, requester);
        when(requests.lockById(10L)).thenReturn(Optional.of(request));
        when(users.findById(1L)).thenReturn(Optional.of(admin));

        assertThrows(IllegalArgumentException.class, () -> service.reject(10L, 1L, " "));
        verify(requests, never()).save(request);

        service.reject(10L, 1L, "  Chưa mô tả rõ nguồn học liệu.  ");
        assertEquals(SubmitterRequestStatus.REJECTED, request.getStatus());
        assertEquals("Chưa mô tả rõ nguồn học liệu.", request.getRejectionReason());
        verify(notificationService).submitterRequestRejected(request, "Chưa mô tả rõ nguồn học liệu.");
    }

    private User user(Long id, RoleName roleName) {
        User user = new User();
        user.setId(id);
        user.setRoles(Set.of(new Role(roleName)));
        return user;
    }

    private SubmitterRequest pending(Long id, User requester) {
        SubmitterRequest request = new SubmitterRequest();
        request.setRequester(requester);
        return request;
    }
}
