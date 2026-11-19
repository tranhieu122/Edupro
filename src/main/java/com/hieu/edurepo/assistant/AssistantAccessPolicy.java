package com.hieu.edurepo.assistant;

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
import static com.hieu.edurepo.assistant.AssistantData.*;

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
        var v=versions.findByDocumentIdAndCurrentVersionTrue(id).orElse(null);
        if(v!=null && !Objects.equals(v.getFilePath(),d.getFilePath())) throw AssistantFailure.missing();
        String checksum=v==null?null:v.getChecksum();
        if(checksum==null || checksum.isBlank()) checksum=files.checksum(d.getFilePath());
        return new DocumentInfo(id,v==null?null:v.getId(),v==null?1:v.getVersionNumber(),
            d.getTitle(),d.getFilePath(),d.getFileName(),hash(d.getFilePath()+":"+checksum+":"+(v==null?"legacy":v.getId())));
    }
    public boolean current(Index index) {
        try { return document(index.documentId()).fingerprint().equals(index.fingerprint()); }
        catch(RuntimeException e) { return false; }
    }
    public void requireCurrent(Index index) { if(!current(index)) throw AssistantFailure.missing(); }
    static String hash(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch(java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
