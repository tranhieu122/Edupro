package com.hieu.edurepo.security;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.repository.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.session.SessionInformation;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Bộ nhớ đệm ngắn hạn (Caffeine, TTL 5–15 giây) cho trạng thái tài khoản trong {@link AccountSessionFilter},
 * kèm cơ chế hủy cache chủ động ngay lập tức khi tài khoản bị khóa, đổi mật khẩu, đổi vai trò hoặc bị xóa.
 */
@Service
public class AccountSessionCacheService {

    public record AccountSnapshot(
            Long id,
            String email,
            String passwordHash,
            boolean enabled,
            boolean deleted,
            Set<String> roleAuthorities
    ) {
        public boolean matches(CustomUserPrincipal principal) {
            if (principal == null || !enabled || deleted) {
                return false;
            }
            Set<String> sessionRoles = principal.getAuthorities().stream()
                    .map(authority -> authority.getAuthority())
                    .collect(Collectors.toSet());
            return Objects.equals(passwordHash, principal.getPassword())
                    && Objects.equals(email, principal.getUsername())
                    && roleAuthorities.equals(sessionRoles);
        }

        static AccountSnapshot from(User account) {
            Set<String> roles = account.getRoles() == null ? Set.of() : account.getRoles().stream()
                    .map(role -> "ROLE_" + role.getName().name())
                    .collect(Collectors.toUnmodifiableSet());
            return new AccountSnapshot(
                    account.getId(),
                    account.getEmail(),
                    account.getPassword(),
                    account.isEnabled(),
                    account.getDeletedAt() != null,
                    roles
            );
        }
    }

    private final UserRepository users;
    private final long ttlSeconds;
    private final Cache<Long, Optional<AccountSnapshot>> cache;
    private SessionRegistry sessionRegistry;

    @Autowired
    public AccountSessionCacheService(
            UserRepository users,
            @Value("${app.security.session-cache.ttl-seconds:10}") long ttlSeconds,
            @Value("${app.security.session-cache.max-size:10000}") long maxSize) {
        this.users = Objects.requireNonNull(users);
        this.ttlSeconds = Math.max(0L, Math.min(60L, ttlSeconds));
        long boundedTtl = Math.max(1L, this.ttlSeconds);
        long boundedSize = Math.max(100L, Math.min(100_000L, maxSize));
        this.cache = Caffeine.newBuilder()
                .expireAfterWrite(Duration.ofSeconds(boundedTtl))
                .maximumSize(boundedSize)
                .build();
    }

    @Autowired(required = false)
    public void setSessionRegistry(SessionRegistry sessionRegistry) {
        this.sessionRegistry = sessionRegistry;
    }

    public AccountSnapshot getOrLoad(Long userId, boolean bypassCache) {
        if (userId == null) {
            return null;
        }
        if (bypassCache || ttlSeconds <= 0L) {
            Optional<AccountSnapshot> fresh = loadFromDb(userId);
            if (ttlSeconds > 0L) {
                cache.put(userId, fresh);
            }
            return fresh.orElse(null);
        }
        Optional<AccountSnapshot> cached = cache.get(userId, this::loadFromDb);
        return cached != null ? cached.orElse(null) : null;
    }

    public void invalidate(Long userId) {
        if (userId != null) {
            cache.invalidate(userId);
        }
    }

    public void invalidateAndExpireSessions(Long userId, String keepSessionId) {
        invalidate(userId);
        if (userId == null || sessionRegistry == null) {
            return;
        }
        for (Object principalObj : sessionRegistry.getAllPrincipals()) {
            if (principalObj instanceof CustomUserPrincipal principal && Objects.equals(principal.getId(), userId)) {
                for (SessionInformation info : sessionRegistry.getAllSessions(principalObj, false)) {
                    if (keepSessionId == null || !keepSessionId.equals(info.getSessionId())) {
                        info.expireNow();
                    }
                }
            }
        }
    }

    public int countActiveSessions(Long userId) {
        if (userId == null || sessionRegistry == null) {
            return 0;
        }
        int count = 0;
        for (Object principalObj : sessionRegistry.getAllPrincipals()) {
            if (principalObj instanceof CustomUserPrincipal principal && Objects.equals(principal.getId(), userId)) {
                count += sessionRegistry.getAllSessions(principalObj, false).size();
            }
        }
        return count;
    }

    public void invalidateAll() {
        cache.invalidateAll();
    }

    private Optional<AccountSnapshot> loadFromDb(Long userId) {
        return users.findById(userId).map(AccountSnapshot::from);
    }
}
