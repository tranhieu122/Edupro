-- ============================================================================
-- V47: EduRepo AI Memory 2.0 – Hybrid Retrieval-Augmented Memory (HRAM)
-- Adds per-user memory settings, Personalized User Memory, and Consolidated
-- Episodic/Semantic Memory Summaries. Compatible with MySQL 8+ and H2.
-- ============================================================================

CREATE TABLE IF NOT EXISTS assistant_user_memory_settings (
    user_id BIGINT PRIMARY KEY,
    long_term_memory_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    personalization_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS assistant_user_memories (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    memory_key VARCHAR(120) NOT NULL,
    category VARCHAR(32) NOT NULL DEFAULT 'INTEREST_TOPIC',
    content TEXT NOT NULL,
    source_session_id VARCHAR(36),
    confidence DOUBLE NOT NULL DEFAULT 0.85,
    version INT NOT NULL DEFAULT 1,
    conflict_flag BOOLEAN NOT NULL DEFAULT FALSE,
    status VARCHAR(24) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_user_memories_user_status ON assistant_user_memories (user_id, status);
CREATE INDEX idx_user_memories_user_key ON assistant_user_memories (user_id, memory_key);

CREATE TABLE IF NOT EXISTS assistant_memory_summaries (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    topic VARCHAR(100) NOT NULL,
    memory_kind VARCHAR(32) NOT NULL DEFAULT 'EPISODIC_SUMMARY',
    summary_text TEXT NOT NULL,
    entities_json TEXT,
    source_session_ids TEXT,
    source_memory_count INT NOT NULL DEFAULT 1,
    version INT NOT NULL DEFAULT 1,
    conflict_notes VARCHAR(400),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_mem_summaries_user_topic ON assistant_memory_summaries (user_id, topic);
