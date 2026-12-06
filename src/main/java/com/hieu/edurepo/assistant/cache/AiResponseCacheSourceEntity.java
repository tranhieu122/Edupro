package com.hieu.edurepo.assistant.cache;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "ai_response_cache_sources")
public class AiResponseCacheSourceEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "cache_id", nullable = false)
    private Long cacheId;

    @Column(name = "document_id", nullable = false)
    private Long documentId;

    @Column(name = "document_version_id")
    private Long documentVersionId;

    @Column(name = "index_id", length = 64)
    private String indexId;

    @Column(name = "source_type", nullable = false, length = 32)
    private String sourceType = "DOCUMENT";

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @PrePersist
    void prePersist() {
        if (createdAt == null) createdAt = LocalDateTime.now();
        if (sourceType == null) sourceType = "DOCUMENT";
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getCacheId() { return cacheId; }
    public void setCacheId(Long cacheId) { this.cacheId = cacheId; }

    public Long getDocumentId() { return documentId; }
    public void setDocumentId(Long documentId) { this.documentId = documentId; }

    public Long getDocumentVersionId() { return documentVersionId; }
    public void setDocumentVersionId(Long documentVersionId) { this.documentVersionId = documentVersionId; }

    public String getIndexId() { return indexId; }
    public void setIndexId(String indexId) { this.indexId = indexId; }

    public String getSourceType() { return sourceType; }
    public void setSourceType(String sourceType) { this.sourceType = sourceType; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
