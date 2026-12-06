package com.hieu.edurepo.assistant.security;

import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.DocumentVersionRepository;
import com.hieu.edurepo.service.FileStorageService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Objects;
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
    private DocumentInfo info(com.hieu.edurepo.entity.Document d) {
        long id=d.getId();
        var v=versions.findByDocumentIdAndCurrentVersionTrue(id).orElse(null);
        if(v!=null && !Objects.equals(v.getFilePath(),d.getFilePath())) throw AssistantFailure.missing();
        String checksum=v==null?null:v.getChecksum();
        if(checksum==null || checksum.isBlank()) checksum=files.checksum(d.getFilePath());
        return new DocumentInfo(id,v==null?null:v.getId(),v==null?1:v.getVersionNumber(),
            d.getTitle(),d.getFilePath(),d.getFileName(),hash(d.getFilePath()+":"+checksum+":"+(v==null?"legacy":v.getId())));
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
