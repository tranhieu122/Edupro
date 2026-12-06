package com.hieu.edurepo.service.impl;

import com.hieu.edurepo.entity.DocumentDownloadEvent;
import com.hieu.edurepo.entity.DocumentViewEvent;
import com.hieu.edurepo.repository.DocumentDownloadEventRepository;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.DocumentViewEventRepository;
import com.hieu.edurepo.repository.UserRepository;
import com.hieu.edurepo.service.DocumentInteractionService;
import com.hieu.edurepo.service.RealtimeChangeTracker;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Ghi nhận sự kiện lượt xem và lượt tải thực tế có gắn thời gian kèm chống spam theo cửa sổ trượt.
 */
@Service
public class DocumentInteractionServiceImpl implements DocumentInteractionService {

    private static final int STRIPE_COUNT = 256;
    private static final long MAX_COOLDOWN_SECONDS = 86_400L;

    private final DocumentRepository documentRepository;
    private final UserRepository userRepository;
    private final DocumentViewEventRepository viewEventRepository;
    private final DocumentDownloadEventRepository downloadEventRepository;
    private final TransactionOperations transactionOperations;
    private final Clock clock;
    private final ZoneId storageZoneId;
    private final long viewCooldownSeconds;
    private final long downloadCooldownSeconds;
    private final ReentrantLock[] locks;
    private RealtimeChangeTracker realtimeChanges;

    @Autowired(required = false)
    public void setRealtimeChanges(RealtimeChangeTracker realtimeChanges) {
        this.realtimeChanges = realtimeChanges;
    }

    @Autowired
    public DocumentInteractionServiceImpl(
            DocumentRepository documentRepository,
            UserRepository userRepository,
            DocumentViewEventRepository viewEventRepository,
            DocumentDownloadEventRepository downloadEventRepository,
            PlatformTransactionManager transactionManager,
            Clock clock,
            @Value("${app.analytics.view-cooldown-seconds:300}") long viewCooldownSeconds,
            @Value("${app.analytics.download-cooldown-seconds:60}") long downloadCooldownSeconds) {
        this(documentRepository, userRepository, viewEventRepository, downloadEventRepository,
                new TransactionTemplate(transactionManager), clock, ZoneId.systemDefault(),
                viewCooldownSeconds, downloadCooldownSeconds);
    }

    public DocumentInteractionServiceImpl(
            DocumentRepository documentRepository,
            UserRepository userRepository,
            DocumentViewEventRepository viewEventRepository,
            DocumentDownloadEventRepository downloadEventRepository,
            TransactionOperations transactionOperations,
            Clock clock,
            ZoneId storageZoneId,
            long viewCooldownSeconds,
            long downloadCooldownSeconds) {
        this.documentRepository = Objects.requireNonNull(documentRepository);
        this.userRepository = Objects.requireNonNull(userRepository);
        this.viewEventRepository = Objects.requireNonNull(viewEventRepository);
        this.downloadEventRepository = Objects.requireNonNull(downloadEventRepository);
        this.transactionOperations = Objects.requireNonNull(transactionOperations);
        this.clock = Objects.requireNonNull(clock);
        this.storageZoneId = Objects.requireNonNull(storageZoneId);
        this.viewCooldownSeconds = Math.max(0L, Math.min(MAX_COOLDOWN_SECONDS, viewCooldownSeconds));
        this.downloadCooldownSeconds = Math.max(0L, Math.min(MAX_COOLDOWN_SECONDS, downloadCooldownSeconds));
        this.locks = new ReentrantLock[STRIPE_COUNT];
        for (int i = 0; i < STRIPE_COUNT; i++) {
            this.locks[i] = new ReentrantLock();
        }
    }

    @Override
    public boolean recordViewIfEligible(Long documentId, Long userId, HttpServletRequest request) {
        if (documentId == null || isNonCountableRequest(request)) {
            return false;
        }
        String fingerprint = computeActorFingerprint("view", userId, request);
        ReentrantLock lock = stripeLock("view", documentId, fingerprint);
        lock.lock();
        try {
            Boolean recorded = transactionOperations.execute(status -> {
                LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), storageZoneId);
                if (viewCooldownSeconds > 0) {
                    LocalDateTime cutoff = now.minusSeconds(viewCooldownSeconds);
                    if (viewEventRepository.existsByDocumentIdAndActorFingerprintAndOccurredAtGreaterThanEqual(
                            documentId, fingerprint, cutoff)) {
                        return false;
                    }
                }
                int updated = documentRepository.incrementViewCount(documentId);
                if (updated <= 0) {
                    return false;
                }
                DocumentViewEvent event = new DocumentViewEvent();
                event.setDocument(documentRepository.getReferenceById(documentId));
                if (userId != null) {
                    event.setUser(userRepository.getReferenceById(userId));
                }
                event.setActorFingerprint(fingerprint);
                event.setOccurredAt(now);
                viewEventRepository.save(event);
                return true;
            });
            boolean success = Boolean.TRUE.equals(recorded);
            if (success && realtimeChanges != null) {
                realtimeChanges.analyticsChangedAfterCommit();
            }
            return success;
        } finally {
            lock.unlock();
        }
    }

    @Override
    public boolean recordDownloadIfEligible(Long documentId, Long userId, HttpServletRequest request) {
        if (documentId == null || isNonCountableRequest(request) || isContinuationRangeRequest(request)) {
            return false;
        }
        String fingerprint = computeActorFingerprint("download", userId, request);
        ReentrantLock lock = stripeLock("download", documentId, fingerprint);
        lock.lock();
        try {
            Boolean recorded = transactionOperations.execute(status -> {
                LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), storageZoneId);
                if (downloadCooldownSeconds > 0) {
                    LocalDateTime cutoff = now.minusSeconds(downloadCooldownSeconds);
                    if (downloadEventRepository.existsByDocumentIdAndActorFingerprintAndOccurredAtGreaterThanEqual(
                            documentId, fingerprint, cutoff)) {
                        return false;
                    }
                }
                int updated = documentRepository.incrementDownloadCount(documentId);
                if (updated <= 0) {
                    return false;
                }
                DocumentDownloadEvent event = new DocumentDownloadEvent();
                event.setDocument(documentRepository.getReferenceById(documentId));
                if (userId != null) {
                    event.setUser(userRepository.getReferenceById(userId));
                }
                event.setActorFingerprint(fingerprint);
                event.setOccurredAt(now);
                downloadEventRepository.save(event);
                return true;
            });
            boolean success = Boolean.TRUE.equals(recorded);
            if (success && realtimeChanges != null) {
                realtimeChanges.analyticsChangedAfterCommit();
            }
            return success;
        } finally {
            lock.unlock();
        }
    }

    private boolean isNonCountableRequest(HttpServletRequest request) {
        if (request == null) {
            return false;
        }
        if ("HEAD".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        return isPrefetchRequest(request);
    }

    private boolean isPrefetchRequest(HttpServletRequest request) {
        if (request == null) {
            return false;
        }
        for (String headerName : new String[]{"Purpose", "Sec-Purpose", "X-Moz"}) {
            String value = request.getHeader(headerName);
            if (value != null) {
                String lower = value.toLowerCase(Locale.ROOT);
                if (lower.contains("prefetch") || lower.contains("preview")) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean isContinuationRangeRequest(HttpServletRequest request) {
        if (request == null) {
            return false;
        }
        String range = request.getHeader("Range");
        if (range == null || range.isBlank()) {
            return false;
        }
        String normalized = range.trim().toLowerCase(Locale.ROOT);
        return normalized.startsWith("bytes=") && !normalized.startsWith("bytes=0-");
    }

    String computeActorFingerprint(String namespace, Long userId, HttpServletRequest request) {
        String rawActor;
        if (userId != null) {
            rawActor = namespace + ":user:" + userId;
        } else {
            String ip = request != null && request.getRemoteAddr() != null
                    ? request.getRemoteAddr().trim()
                    : "unknown-ip";
            String ua = sanitizeHeader(request, "User-Agent", "unknown-ua", 256);
            String lang = sanitizeHeader(request, "Accept-Language", "", 64);
            String chUa = sanitizeHeader(request, "Sec-CH-UA", "", 128);
            rawActor = namespace + ":anon:" + ip + "|" + ua + "|" + lang + "|" + chUa;
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(rawActor.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private String sanitizeHeader(HttpServletRequest request, String headerName, String fallback, int maxLen) {
        if (request == null) {
            return fallback;
        }
        String value = request.getHeader(headerName);
        if (value == null || value.isBlank()) {
            return fallback;
        }
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        return normalized.length() > maxLen ? normalized.substring(0, maxLen) : normalized;
    }

    private ReentrantLock stripeLock(String namespace, Long documentId, String fingerprint) {
        int hash = Objects.hash(namespace, documentId, fingerprint);
        return locks[hash & (STRIPE_COUNT - 1)];
    }
}
