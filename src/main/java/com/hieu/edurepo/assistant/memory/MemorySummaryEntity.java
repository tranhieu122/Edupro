package com.hieu.edurepo.assistant.memory;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "assistant_memory_summaries")
public class MemorySummaryEntity {

    public static final String KIND_EPISODIC = "EPISODIC_SUMMARY";
    public static final String KIND_SEMANTIC = "SEMANTIC_CONCEPT";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "topic", nullable = false, length = 100)
    private String topic;

    @Column(name = "memory_kind", nullable = false, length = 32)
    private String memoryKind = KIND_EPISODIC;

    @Column(name = "summary_text", nullable = false, columnDefinition = "TEXT")
    private String summaryText;

    @Column(name = "entities_json", columnDefinition = "TEXT")
    private String entitiesJson;

    @Column(name = "source_session_ids", columnDefinition = "TEXT")
    private String sourceSessionIds;

    @Column(name = "source_memory_count", nullable = false)
    private int sourceMemoryCount = 1;

    @Column(name = "version", nullable = false)
    private int version = 1;

    @Column(name = "conflict_notes", length = 400)
    private String conflictNotes;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    void prePersist() {
        LocalDateTime now = LocalDateTime.now();
        if (createdAt == null) createdAt = now;
        if (updatedAt == null) updatedAt = now;
        if (memoryKind == null) memoryKind = KIND_EPISODIC;
    }

    @PreUpdate
    void preUpdate() {
        updatedAt = LocalDateTime.now();
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }

    public String getTopic() { return topic; }
    public void setTopic(String topic) { this.topic = topic; }

    public String getMemoryKind() { return memoryKind; }
    public void setMemoryKind(String memoryKind) { this.memoryKind = memoryKind; }

    public String getSummaryText() { return summaryText; }
    public void setSummaryText(String summaryText) { this.summaryText = summaryText; }

    public String getEntitiesJson() { return entitiesJson; }
    public void setEntitiesJson(String entitiesJson) { this.entitiesJson = entitiesJson; }

    public String getSourceSessionIds() { return sourceSessionIds; }
    public void setSourceSessionIds(String sourceSessionIds) { this.sourceSessionIds = sourceSessionIds; }

    public int getSourceMemoryCount() { return sourceMemoryCount; }
    public void setSourceMemoryCount(int sourceMemoryCount) { this.sourceMemoryCount = sourceMemoryCount; }

    public int getVersion() { return version; }
    public void setVersion(int version) { this.version = version; }

    public String getConflictNotes() { return conflictNotes; }
    public void setConflictNotes(String conflictNotes) { this.conflictNotes = conflictNotes; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
