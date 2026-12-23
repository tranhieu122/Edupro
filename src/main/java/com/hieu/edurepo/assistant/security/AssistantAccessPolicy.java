package com.hieu.edurepo.assistant.security;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.DocumentVersion;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.DocumentVersionRepository;
import com.hieu.edurepo.service.FileStorageService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import static com.hieu.edurepo.assistant.dto.AssistantData.*;

/**
 * Kiểm tra quyền và phiên bản tài liệu trước mọi thao tác assistant.
 * Chỉ tài liệu PUBLISHED và phiên bản hiện hành mới được phép dùng.
 * Fingerprint giúp phát hiện nội dung đã thay đổi trong lúc indexing hoặc gọi model.
 */
@Service
public class AssistantAccessPolicy {
    private final DocumentRepository documents;
    private final DocumentVersionRepository versions;
    private final FileStorageService files;
    private final Cache<String, String> fileChecksumCache = Caffeine.newBuilder()
            .maximumSize(500)
            .expireAfterAccess(Duration.ofMinutes(30))
            .build();
    public AssistantAccessPolicy(DocumentRepository documents,DocumentVersionRepository versions,FileStorageService files) {
        this.documents=documents; this.versions=versions; this.files=files;
    }
    @Transactional(readOnly=true)
    public DocumentInfo document(long id) {
        var d=documents.findById(id).orElseThrow(AssistantFailure::missing);
        if(d.getStatus()!=DocumentStatus.PUBLISHED || d.getFilePath()==null || d.getFileName()==null)
            throw AssistantFailure.missing();
        return info(d);
    }
    @Transactional(readOnly=true)
    public DocumentInfo reviewDocument(long id) {
        var d=documents.findById(id).orElseThrow(AssistantFailure::missing);
        if(!java.util.Set.of(DocumentStatus.SUBMITTED,DocumentStatus.RESUBMITTED,DocumentStatus.UNDER_REVIEW)
                .contains(d.getStatus()) || d.getFilePath()==null || d.getFileName()==null)
            throw AssistantFailure.missing();
        if(versions.findByDocumentIdAndCurrentVersionTrue(id).isEmpty()) throw AssistantFailure.missing();
        return info(d);
    }
    private String cachedChecksum(String filePath) {
        if (filePath == null || filePath.isBlank()) return "";
        try {
            var res = files.load(filePath);
            if (res != null && res.isFile()) {
                String cacheKey = filePath + "|" + res.contentLength() + "|" + res.lastModified();
                return fileChecksumCache.get(cacheKey, k -> {
                    String sum = files.checksum(filePath);
                    return sum == null ? "" : sum;
                });
            }
        } catch (Exception ignored) {
        }
        String sum = files.checksum(filePath);
        return sum == null ? "" : sum;
    }

    private DocumentInfo info(Document d, DocumentVersion v) {
        long id = d.getId();
        if (v != null && !Objects.equals(v.getFilePath(), d.getFilePath())) throw AssistantFailure.missing();
        String checksum = v == null ? null : v.getChecksum();
        if (checksum == null || checksum.isBlank()) checksum = cachedChecksum(d.getFilePath());
        return new DocumentInfo(id, v == null ? null : v.getId(), v == null ? 1 : v.getVersionNumber(),
                d.getTitle(), d.getFilePath(), d.getFileName(),
                hash(d.getFilePath() + ":" + checksum + ":" + (v == null ? "legacy" : v.getId())));
    }

    private DocumentInfo info(Document d) {
        var v = versions.findByDocumentIdAndCurrentVersionTrue(d.getId()).orElse(null);
        return info(d, v);
    }

    /**
     * Batched current-index validation: checks up to 50 candidate indexes in 2 SQL queries
     * instead of 100+ individual JPA queries and repeated disk SHA-256 reads.
     */
    @Transactional(readOnly = true)
    public Set<String> currentIndexIds(Collection<Index> indexes) {
        if (indexes == null || indexes.isEmpty()) return Set.of();
        Set<Long> docIds = new LinkedHashSet<>();
        for (Index idx : indexes) {
            if (idx != null) docIds.add(idx.documentId());
        }
        if (docIds.isEmpty()) return Set.of();
        Map<Long, Document> docById = new HashMap<>(docIds.size() * 2);
        for (Document d : documents.findAllById(docIds)) {
            if (d != null && d.getId() != null) docById.put(d.getId(), d);
        }
        Map<Long, DocumentVersion> verByDocId = new HashMap<>(docIds.size() * 2);
        for (DocumentVersion v : versions.findByDocumentIdInAndCurrentVersionTrue(docIds)) {
            if (v != null && v.getDocument() != null && v.getDocument().getId() != null) {
                verByDocId.putIfAbsent(v.getDocument().getId(), v);
            }
        }
        Set<String> valid = new HashSet<>(indexes.size());
        Set<DocumentStatus> reviewStatuses = Set.of(
                DocumentStatus.SUBMITTED, DocumentStatus.RESUBMITTED, DocumentStatus.UNDER_REVIEW);
        for (Index idx : indexes) {
            if (idx == null) continue;
            Document d = docById.get(idx.documentId());
            if (d == null || d.getFilePath() == null || d.getFileName() == null) continue;
            boolean review = "REVIEW_PRIVATE".equals(idx.scopeType());
            DocumentVersion v = verByDocId.get(idx.documentId());
            if (review) {
                if (!reviewStatuses.contains(d.getStatus()) || v == null) continue;
            } else {
                if (d.getStatus() != DocumentStatus.PUBLISHED) continue;
            }
            try {
                DocumentInfo docInfo = info(d, v);
                if (docInfo.fingerprint().equals(idx.fingerprint())
                        && Objects.equals(docInfo.versionId(), idx.versionId())) {
                    valid.add(idx.id());
                }
            } catch (RuntimeException ignored) {
            }
        }
        return valid;
    }
    public boolean current(Index index) {
        try {
            var doc = "REVIEW_PRIVATE".equals(index.scopeType())
                    ? reviewDocument(index.documentId()) : document(index.documentId());
            return doc.fingerprint().equals(index.fingerprint())
                    && Objects.equals(doc.versionId(), index.versionId());
        }
        catch(RuntimeException e) { return false; }
    }
    @Transactional(readOnly=true)
    public boolean fileChecksumMatches(long documentId) {
        return fileChecksumMatches(documentId, false);
    }
    @Transactional(readOnly=true)
    public boolean reviewFileChecksumMatches(long documentId) {
        return fileChecksumMatches(documentId, true);
    }
    private boolean fileChecksumMatches(long documentId, boolean review) {
        try {
            var d = documents.findById(documentId).orElse(null);
            if (d == null || d.getFilePath() == null || (review
                    ? !java.util.Set.of(DocumentStatus.SUBMITTED,DocumentStatus.RESUBMITTED,DocumentStatus.UNDER_REVIEW).contains(d.getStatus())
                    : d.getStatus() != DocumentStatus.PUBLISHED)) return false;
            var v = versions.findByDocumentIdAndCurrentVersionTrue(documentId).orElse(null);
            if (v == null || v.getChecksum() == null || v.getChecksum().isBlank()) return !review;
            String actual = files.checksum(d.getFilePath());
            if (actual == null || actual.isBlank()) return !review;
            return Objects.equals(v.getChecksum(), actual);
        } catch (RuntimeException e) {
            return false;
        }
    }
    public void requireCurrent(Index index) { if(!current(index)) throw AssistantFailure.missing(); }
    public static String hash(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch(java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
