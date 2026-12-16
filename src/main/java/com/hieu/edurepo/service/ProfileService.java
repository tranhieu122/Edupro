package com.hieu.edurepo.service;

import com.hieu.edurepo.dto.ProfileForm;
import com.hieu.edurepo.dto.ProfileView;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.CareerTrack;
import com.hieu.edurepo.enums.Gender;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.repository.*;
import com.hieu.edurepo.util.PasswordPolicy;
import com.hieu.edurepo.util.ProfileFieldValidator;
import jakarta.validation.Validator;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;
import java.util.UUID;

@Service
@Transactional
/**
 * Dịch vụ quản trị hồ sơ cá nhân của người dùng (Profile Service).
 * <p>
 * Xử lý cập nhật thông tin cá nhân, tải lên ảnh đại diện an toàn, đổi mật khẩu định kỳ,
 * kích hoạt phát sóng cập nhật SSE theo thời gian thực và xóa tài khoản an toàn (Tombstone pattern).
 * </p>
 */
public class ProfileService {
    private final UserRepository users;
    private final RoleRepository roles;
    private final BookmarkRepository bookmarks;
    private final DocumentCollectionRepository collections;
    private final CollectionItemRepository items;
    private final PasswordEncoder encoder;
    private final AvatarStorageService avatars;
    private final Validator validator;
    private final RealtimeChangeTracker realtimeChanges;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.hieu.edurepo.security.AccountSessionCacheService accountSessionCache;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.hieu.edurepo.assistant.mentor.LearningProfileService learningProfileService;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.hieu.edurepo.assistant.agent.AgentToolResultCache agentToolResultCache;
    public ProfileService(UserRepository users, RoleRepository roles, BookmarkRepository bookmarks,
                          DocumentCollectionRepository collections, CollectionItemRepository items,
                          PasswordEncoder encoder, AvatarStorageService avatars, Validator validator,
                          RealtimeChangeTracker realtimeChanges) {
        this.users = users; this.roles = roles; this.bookmarks = bookmarks;
        this.collections = collections; this.items = items; this.encoder = encoder;
        this.avatars = avatars; this.validator = validator; this.realtimeChanges = realtimeChanges;
    }
    private User active(User user) {
        if (!user.isEnabled() || user.getDeletedAt() != null) throw new AccessDeniedException("Tài khoản không còn hoạt động.");
        return user;
    }
    private User locked(Long id) {
        return active(users.lockById(id).orElseThrow(() -> new AccessDeniedException("Không tìm thấy tài khoản.")));
    }
    @Transactional(readOnly = true)
    /**
     * Lấy thông tin hồ sơ của người dùng theo mã định danh ID.
     * @param id Mã người dùng
     * @return Đối tượng DTO ProfileView dùng để hiển thị trên giao diện
     */
    public ProfileView get(Long id) {
        return ProfileView.from(active(users.findById(id).orElseThrow(() -> new AccessDeniedException("Không tìm thấy tài khoản."))));
    }
    public void update(Long id, ProfileForm form) {
        updateProfile(id, form, null);
    }

    /**
     * Cập nhật đồng bộ cả thông tin hồ sơ cá nhân và ảnh đại diện (nếu có tệp tải lên)
     * trong cùng một giao dịch (atomic transaction).
     *
     * @param id     Mã người dùng
     * @param form   Biểu mẫu thông tin cá nhân
     * @param avatar Tệp ảnh đại diện tùy chọn (bỏ qua nếu null hoặc rỗng)
     */
    public void updateProfile(Long id, ProfileForm form, MultipartFile avatar) {
        var violations = validator.validate(form);
        if (!violations.isEmpty()) throw new IllegalArgumentException(violations.iterator().next().getMessage());
        if (!ProfileFieldValidator.isValidDateOfBirth(form.getDateOfBirth())) {
            throw new IllegalArgumentException("Ngày sinh phải là ngày trong quá khứ và từ năm 1900 trở đi.");
        }
        String normalizedGender = Gender.normalize(form.getGender());
        String normalizedCareerTrack = CareerTrack.normalize(form.getCareerTrack());

        User account = locked(id);
        if (avatar != null && !avatar.isEmpty()) {
            String old = account.getAvatarKey();
            String key = avatars.store(id, avatar);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCompletion(int status) {
                    avatars.delete(id, status == STATUS_COMMITTED ? old : key);
                }
            });
            account.setAvatarKey(key);
        }
        String previousCareerTrack = account.getCareerTrack();
        account.setFullName(clean(form.getFullName()));
        account.setPhoneNumber(clean(form.getPhoneNumber()));
        account.setDateOfBirth(form.getDateOfBirth());
        account.setGender(normalizedGender);
        account.setCareerTrack(normalizedCareerTrack);
        account.setAffiliation(clean(form.getAffiliation()));
        account.setBio(clean(form.getBio()));
        if (!java.util.Objects.equals(previousCareerTrack, normalizedCareerTrack)) {
            syncCareerTrackToAssistantMemory(id, normalizedCareerTrack);
        }
        realtimeChanges.changedForUserAfterCommit(id);
    }

    private void syncCareerTrackToAssistantMemory(Long userId, String normalizedCareerTrack) {
        if (userId == null || userId <= 0) {
            return;
        }
        try {
            if (learningProfileService != null) {
                learningProfileService.syncCareerTrackFromAccount(userId, normalizedCareerTrack);
            }
            if (agentToolResultCache != null) {
                agentToolResultCache.invalidateTool(com.hieu.edurepo.assistant.agent.AgentDeterministicTools.TOOL_GET_LEARNING_PROFILE);
                agentToolResultCache.invalidateTool(com.hieu.edurepo.assistant.agent.AgentDeterministicTools.TOOL_RECOMMEND_DOCUMENTS);
            }
        } catch (Exception ignored) {
        }
    }
    private String clean(String value) { return value == null ? "" : value.strip(); }
    private void verify(User account, String password) {
        if (password == null || password.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72
                || !encoder.matches(password, account.getPassword()))
            throw new IllegalArgumentException("Mật khẩu hiện tại không đúng.");
    }
    public void changePassword(Long id, String current, String next, String confirmation) {
        User account = locked(id);
        verify(account, current);
        if (!PasswordPolicy.isValid(next)) throw new IllegalArgumentException(PasswordPolicy.MESSAGE);
        if (!next.equals(confirmation)) throw new IllegalArgumentException("Xác nhận mật khẩu mới không khớp.");
        if (encoder.matches(next, account.getPassword())) throw new IllegalArgumentException("Mật khẩu mới phải khác mật khẩu hiện tại.");
        account.setPassword(encoder.encode(next)); account.setPasswordResetRequestedAt(null);
        if (accountSessionCache != null) {
            accountSessionCache.invalidateAndExpireSessions(id, null);
        }
        realtimeChanges.changedForUserAfterCommit(id);
    }
    public void uploadAvatar(Long id, MultipartFile file) {
        User account = locked(id);
        String old = account.getAvatarKey();
        String key = avatars.store(id, file);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCompletion(int status) {
                avatars.delete(id, status == STATUS_COMMITTED ? old : key);
            }
        });
        account.setAvatarKey(key);
        realtimeChanges.changedForUserAfterCommit(id);
    }
    public void removeAvatar(Long id) {
        User account = locked(id);
        removeAfterCommit(id, account.getAvatarKey()); account.setAvatarKey(null);
        realtimeChanges.changedForUserAfterCommit(id);
    }
    private void removeAfterCommit(Long id, String key) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() { avatars.delete(id, key); }
        });
    }
    /**
     * Xóa vĩnh viễn tài khoản người dùng theo cơ chế Tombstone an toàn:
     * Khóa bi quan chống xóa đồng thời Admin cuối cùng, xóa sạch bookmark và bộ sưu tập,
     * xóa ảnh đại diện vật lý, và ẩn danh hóa thông tin cá nhân (GDPR compliance).
     *
     * @param id Mã người dùng yêu cầu xóa
     * @param password Mật khẩu xác nhận quyền sở hữu
     * @param confirmation Chuỗi văn bản xác nhận bắt buộc gõ đúng 'XÓA TÀI KHOẢN'
     * @param acknowledged Cờ xác nhận đã đọc cảnh báo rủi ro
     */
    public void deleteAccount(Long id, String password, String confirmation, boolean acknowledged) {
        // Serialize self-deletions before locking individual users, including simultaneous admins.
        roles.lockByName(RoleName.ADMIN).orElseThrow();
        User account = locked(id);
        verify(account, password);
        if (!acknowledged || !"XÓA TÀI KHOẢN".equals(confirmation))
            throw new IllegalArgumentException("Vui lòng xác nhận cảnh báo và nhập chính xác XÓA TÀI KHOẢN.");
        anonymizeAccount(account);
    }

    /** Admin xóa tài khoản bằng cùng cơ chế ẩn danh, kể cả khi tài khoản đã có tài liệu. */
    @PreAuthorize("hasRole('ADMIN')")
    public void deleteAccountAsAdmin(Long id) {
        roles.lockByName(RoleName.ADMIN).orElseThrow();
        User account = users.lockById(id)
                .filter(user -> user.getDeletedAt() == null)
                .orElseThrow(() -> new AccessDeniedException("Không tìm thấy tài khoản."));
        anonymizeAccount(account);
    }

    private void anonymizeAccount(User account) {
        Long id = account.getId();
        if (account.getRoles().stream().anyMatch(role -> role.getName() == RoleName.ADMIN)
                && users.countActiveRole(RoleName.ADMIN) <= 1)
            throw new IllegalArgumentException("Không thể xóa quản trị viên hoạt động cuối cùng. Hãy bổ sung quản trị viên trước.");
        bookmarks.deleteByUserId(id);
        for (var collection : collections.findByOwnerIdOrderByUpdatedAtDesc(id)) {
            items.deleteByCollectionId(collection.getId());
            collections.delete(collection);
        }
        removeAfterCommit(id, account.getAvatarKey());
        account.setAvatarKey(null); account.setFullName("Tài khoản đã xóa");
        account.setPhoneNumber(null); account.setDateOfBirth(null);
        account.setGender(null); account.setCareerTrack(null);
        account.setAffiliation(null); account.setBio(null);
        String tombstone = "deleted-" + UUID.randomUUID();
        account.setEmail(tombstone + "@deleted.invalid"); account.setUsername(tombstone);
        account.setPassword(encoder.encode(UUID.randomUUID().toString()));
        account.setEnabled(false); account.getRoles().clear(); account.setPasswordResetRequestedAt(null);
        account.setDeletedAt(java.time.LocalDateTime.now());
        users.flush();
        syncCareerTrackToAssistantMemory(id, null);
        if (accountSessionCache != null) {
            accountSessionCache.invalidateAndExpireSessions(id, null);
        }
        realtimeChanges.changedForUserAfterCommit(id);
    }
}
