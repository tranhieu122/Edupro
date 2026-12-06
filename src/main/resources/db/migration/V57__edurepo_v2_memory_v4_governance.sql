-- ============================================================================
-- V57: EduRepo V2.0 – HRAM Memory 4.0 (8-layer memory taxonomy, importance
-- scoring, expiration, last-accessed tracking, conversation-history privacy toggle).
-- Compatible with MySQL 8+ and H2 test mode (single ALTER statements).
-- ============================================================================

ALTER TABLE assistant_user_memories
    ADD COLUMN memory_layer VARCHAR(32) NOT NULL DEFAULT 'SEMANTIC';

ALTER TABLE assistant_user_memories
    ADD COLUMN importance_score DOUBLE NOT NULL DEFAULT 0.70;

ALTER TABLE assistant_user_memories
    ADD COLUMN last_accessed_at TIMESTAMP NULL;

ALTER TABLE assistant_user_memories
    ADD COLUMN expires_at TIMESTAMP NULL;

CREATE INDEX idx_user_memories_layer_imp
    ON assistant_user_memories (user_id, status, memory_layer, importance_score);

ALTER TABLE assistant_user_memory_settings
    ADD COLUMN conversation_history_enabled BOOLEAN NOT NULL DEFAULT TRUE;
