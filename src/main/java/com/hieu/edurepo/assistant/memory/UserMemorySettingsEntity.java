package com.hieu.edurepo.assistant.memory;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "assistant_user_memory_settings")
public class UserMemorySettingsEntity {

    @Id
    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "long_term_memory_enabled", nullable = false)
    private boolean longTermMemoryEnabled = true;

    @Column(name = "personalization_enabled", nullable = false)
    private boolean personalizationEnabled = true;

    @Column(name = "proactive_suggestions_enabled", nullable = false)
    private boolean proactiveSuggestionsEnabled = true;

    @Column(name = "conversation_history_enabled", nullable = false)
    private boolean conversationHistoryEnabled = true;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    public UserMemorySettingsEntity() {}

    public UserMemorySettingsEntity(Long userId) {
        this.userId = userId;
        this.longTermMemoryEnabled = true;
        this.personalizationEnabled = true;
        this.updatedAt = LocalDateTime.now();
    }

    @PrePersist
    @PreUpdate
    void touch() {
        updatedAt = LocalDateTime.now();
    }

    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }

    public boolean isLongTermMemoryEnabled() { return longTermMemoryEnabled; }
    public void setLongTermMemoryEnabled(boolean longTermMemoryEnabled) { this.longTermMemoryEnabled = longTermMemoryEnabled; }

    public boolean isPersonalizationEnabled() { return personalizationEnabled; }
    public void setPersonalizationEnabled(boolean personalizationEnabled) { this.personalizationEnabled = personalizationEnabled; }

    public boolean isProactiveSuggestionsEnabled() { return proactiveSuggestionsEnabled; }
    public void setProactiveSuggestionsEnabled(boolean proactiveSuggestionsEnabled) { this.proactiveSuggestionsEnabled = proactiveSuggestionsEnabled; }

    public boolean isConversationHistoryEnabled() { return conversationHistoryEnabled; }
    public void setConversationHistoryEnabled(boolean conversationHistoryEnabled) { this.conversationHistoryEnabled = conversationHistoryEnabled; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
