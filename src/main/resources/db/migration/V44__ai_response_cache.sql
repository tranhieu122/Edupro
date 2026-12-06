-- ============================================================================
-- V44: Multi-Layer AI Response Cache & Semantic Caching
-- Compatible with MySQL 8+ and H2 (PostgreSQL/MySQL test compatibility mode)
-- ============================================================================

CREATE TABLE IF NOT EXISTS ai_response_cache (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    cache_key VARCHAR(64) NOT NULL,
    question_hash VARCHAR(64) NOT NULL,
    original_question TEXT NOT NULL,
    normalized_question TEXT NOT NULL,
    answer_markdown LONGTEXT NOT NULL,
    sources_json LONGTEXT,
    documents_json LONGTEXT,
    intent VARCHAR(64) NOT NULL,
    topic VARCHAR(80),
    language VARCHAR(16) NOT NULL DEFAULT 'vi',
    access_scope VARCHAR(32) NOT NULL DEFAULT 'PUBLIC_SHARED',
    response_source VARCHAR(32) NOT NULL DEFAULT 'RAG',
    knowledge_version VARCHAR(32) NOT NULL DEFAULT 'v1',
    prompt_version VARCHAR(32) NOT NULL DEFAULT 'v1',
    model_version VARCHAR(64) NOT NULL DEFAULT 'gpt-6-luna',
    embedding_model VARCHAR(64),
    embedding_dimension INT,
    embedding_vector LONGTEXT,
    constraints_json TEXT,
    hit_count BIGINT NOT NULL DEFAULT 0,
    estimated_input_tokens INT NOT NULL DEFAULT 0,
    estimated_output_tokens INT NOT NULL DEFAULT 0,
    status VARCHAR(24) NOT NULL DEFAULT 'ACTIVE',
    invalidation_reason VARCHAR(255),
    admin_approved BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    last_hit_at TIMESTAMP NULL,
    expires_at TIMESTAMP NOT NULL,
    CONSTRAINT uq_ai_response_cache_key UNIQUE (cache_key)
);

CREATE INDEX idx_ai_cache_question_hash ON ai_response_cache (question_hash);
CREATE INDEX idx_ai_cache_status_expires ON ai_response_cache (status, expires_at);
CREATE INDEX idx_ai_cache_scope_intent_lang ON ai_response_cache (access_scope, intent, language, status);
CREATE INDEX idx_ai_cache_hit_count ON ai_response_cache (hit_count);
CREATE INDEX idx_ai_cache_created_at ON ai_response_cache (created_at);

CREATE TABLE IF NOT EXISTS ai_response_cache_sources (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    cache_id BIGINT NOT NULL,
    document_id BIGINT NOT NULL,
    document_version_id BIGINT,
    index_id VARCHAR(64),
    source_type VARCHAR(32) NOT NULL DEFAULT 'DOCUMENT',
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_ai_cache_sources_cache
        FOREIGN KEY (cache_id) REFERENCES ai_response_cache (id) ON DELETE CASCADE
);

CREATE INDEX idx_ai_cache_sources_doc_id ON ai_response_cache_sources (document_id);
CREATE INDEX idx_ai_cache_sources_cache_id ON ai_response_cache_sources (cache_id);

CREATE TABLE IF NOT EXISTS ai_response_cache_events (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    event_type VARCHAR(32) NOT NULL,
    cache_id BIGINT,
    intent VARCHAR(64),
    topic VARCHAR(80),
    access_scope VARCHAR(32),
    similarity_score DOUBLE,
    latency_ms BIGINT NOT NULL DEFAULT 0,
    saved_input_tokens INT NOT NULL DEFAULT 0,
    saved_output_tokens INT NOT NULL DEFAULT 0,
    api_called BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_ai_cache_events_created_type ON ai_response_cache_events (created_at, event_type);
CREATE INDEX idx_ai_cache_events_cache_id ON ai_response_cache_events (cache_id);
