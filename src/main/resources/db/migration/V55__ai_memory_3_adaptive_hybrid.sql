-- ============================================================================
-- V55: EduRepo AI Memory 3.0 – Adaptive Hybrid Long-Term Memory System
-- Adds Verified Semantic Knowledge Memory, Adaptive Feedback Log,
-- Invalidation Audit Trail, and Quality/Feedback/Expiration columns.
-- Compatible with MySQL 8+ and H2 test mode.
-- ============================================================================

CREATE TABLE IF NOT EXISTS ai_semantic_knowledge (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    topic VARCHAR(100) NOT NULL,
    title VARCHAR(255) NOT NULL,
    content LONGTEXT NOT NULL,
    structured_payload LONGTEXT,
    keywords TEXT,
    embedding_model VARCHAR(64),
    embedding_dimension INT,
    embedding_vector LONGTEXT,
    source_references_json LONGTEXT,
    access_scope VARCHAR(32) NOT NULL DEFAULT 'PERSONAL',
    owner_user_id BIGINT NULL,
    verification_status VARCHAR(24) NOT NULL DEFAULT 'UNVERIFIED',
    quality_score DOUBLE NOT NULL DEFAULT 0.70,
    positive_feedback_count INT NOT NULL DEFAULT 0,
    negative_feedback_count INT NOT NULL DEFAULT 0,
    access_count BIGINT NOT NULL DEFAULT 0,
    last_accessed_at TIMESTAMP NULL,
    source_data_version VARCHAR(32) NOT NULL DEFAULT 'v1',
    expires_at TIMESTAMP NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_sem_know_scope_status ON ai_semantic_knowledge (access_scope, verification_status, expires_at);
CREATE INDEX idx_sem_know_owner_status ON ai_semantic_knowledge (owner_user_id, verification_status);
CREATE INDEX idx_sem_know_topic_status ON ai_semantic_knowledge (topic, verification_status);

CREATE TABLE IF NOT EXISTS ai_memory_feedback (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    message_id VARCHAR(36),
    target_type VARCHAR(32) NOT NULL,
    target_id BIGINT NOT NULL,
    signal_type VARCHAR(32) NOT NULL,
    notes VARCHAR(400),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_mem_fb_target ON ai_memory_feedback (target_type, target_id);
CREATE INDEX idx_mem_fb_signal_date ON ai_memory_feedback (signal_type, created_at);
CREATE INDEX idx_mem_fb_user_date ON ai_memory_feedback (user_id, created_at);

CREATE TABLE IF NOT EXISTS ai_memory_invalidations (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    target_type VARCHAR(32) NOT NULL,
    target_id BIGINT NULL,
    document_id BIGINT NULL,
    reason VARCHAR(255) NOT NULL,
    triggered_by VARCHAR(64) NOT NULL DEFAULT 'SYSTEM',
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_mem_inv_date_type ON ai_memory_invalidations (created_at, target_type);
CREATE INDEX idx_mem_inv_doc ON ai_memory_invalidations (document_id);

ALTER TABLE ai_response_cache
    ADD COLUMN positive_feedback_count INT NOT NULL DEFAULT 0;

ALTER TABLE ai_response_cache
    ADD COLUMN negative_feedback_count INT NOT NULL DEFAULT 0;

ALTER TABLE ai_response_cache
    ADD COLUMN quality_score DOUBLE NOT NULL DEFAULT 0.85;

ALTER TABLE ai_memory_index
    ADD COLUMN positive_feedback_count INT NOT NULL DEFAULT 0;

ALTER TABLE ai_memory_index
    ADD COLUMN negative_feedback_count INT NOT NULL DEFAULT 0;

ALTER TABLE ai_memory_index
    ADD COLUMN quality_score DOUBLE NOT NULL DEFAULT 0.80;

ALTER TABLE ai_memory_index
    ADD COLUMN expires_at TIMESTAMP NULL;

ALTER TABLE ai_memory_index
    ADD COLUMN source_data_version VARCHAR(32) NOT NULL DEFAULT 'v1';

ALTER TABLE ai_memory_retrieval_metrics
    ADD COLUMN retrieval_type VARCHAR(32) NOT NULL DEFAULT 'DIRECT_RECALL';

ALTER TABLE ai_memory_retrieval_metrics
    ADD COLUMN tokens_used INT NOT NULL DEFAULT 0;

ALTER TABLE ai_memory_retrieval_metrics
    ADD COLUMN tokens_saved INT NOT NULL DEFAULT 0;
