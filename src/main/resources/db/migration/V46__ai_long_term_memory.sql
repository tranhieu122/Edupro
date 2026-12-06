-- ============================================================================
-- V46: Long-Term Personal Memory Index, Historical Backfill Jobs & Metrics
-- Compatible with MySQL 8+ and H2 test mode.
-- ============================================================================

CREATE TABLE IF NOT EXISTS ai_memory_index (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    conversation_id VARCHAR(36) NOT NULL,
    user_message_id VARCHAR(36) NOT NULL,
    assistant_message_id VARCHAR(36) NOT NULL,
    question_hash VARCHAR(64) NOT NULL,
    original_question TEXT NOT NULL,
    normalized_question TEXT NOT NULL,
    answer_preview VARCHAR(600),
    response_code VARCHAR(64) NOT NULL DEFAULT 'ANSWER',
    memory_type VARCHAR(32) NOT NULL DEFAULT 'CONVERSATION_QA',
    access_scope VARCHAR(32) NOT NULL DEFAULT 'PERSONAL',
    topic VARCHAR(80),
    language VARCHAR(16) NOT NULL DEFAULT 'vi',
    embedding_model VARCHAR(64),
    embedding_dimension INT,
    embedding_vector LONGTEXT,
    shared_cache_id BIGINT NULL,
    indexing_status VARCHAR(24) NOT NULL DEFAULT 'INDEXED',
    quality_status VARCHAR(24) NOT NULL DEFAULT 'VALID',
    retrieval_count BIGINT NOT NULL DEFAULT 0,
    source_created_at TIMESTAMP NOT NULL,
    indexed_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    last_retrieved_at TIMESTAMP NULL,
    CONSTRAINT uq_ai_memory_user_msg UNIQUE (user_id, user_message_id)
);

CREATE INDEX idx_ai_memory_user_date ON ai_memory_index (user_id, source_created_at);
CREATE INDEX idx_ai_memory_user_hash ON ai_memory_index (user_id, question_hash);
CREATE INDEX idx_ai_memory_conv_id ON ai_memory_index (conversation_id);
CREATE INDEX idx_ai_memory_status ON ai_memory_index (indexing_status);

CREATE TABLE IF NOT EXISTS ai_memory_indexing_jobs (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    job_type VARCHAR(32) NOT NULL DEFAULT 'HISTORICAL_BACKFILL',
    status VARCHAR(24) NOT NULL DEFAULT 'IDLE',
    last_processed_created_at TIMESTAMP NULL,
    last_processed_message_id VARCHAR(36) NULL,
    total_scanned BIGINT NOT NULL DEFAULT 0,
    indexed_count BIGINT NOT NULL DEFAULT 0,
    shared_promoted_count BIGINT NOT NULL DEFAULT 0,
    skipped_security_count BIGINT NOT NULL DEFAULT 0,
    error_count BIGINT NOT NULL DEFAULT 0,
    attempts INT NOT NULL DEFAULT 0,
    started_at TIMESTAMP NULL,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    finished_at TIMESTAMP NULL,
    error_message VARCHAR(500)
);

CREATE TABLE IF NOT EXISTS ai_memory_retrieval_metrics (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    intent VARCHAR(32) NOT NULL,
    hit BOOLEAN NOT NULL DEFAULT FALSE,
    cross_session BOOLEAN NOT NULL DEFAULT FALSE,
    matched_memory_id BIGINT NULL,
    similarity_score DOUBLE NULL,
    latency_ms BIGINT NOT NULL DEFAULT 0,
    api_called BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_ai_memory_metrics_created ON ai_memory_retrieval_metrics (created_at, hit);
