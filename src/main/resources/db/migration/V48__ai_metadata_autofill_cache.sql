-- ============================================================================
-- V48: Persistent L2 Exact Cache for AI Auto-Fill Document Metadata
-- Owner-scoped cache persisted across server restarts. Compatible with MySQL 8+ and H2.
-- ============================================================================

CREATE TABLE IF NOT EXISTS ai_metadata_autofill_cache (
    cache_key VARCHAR(64) PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    file_sha256 VARCHAR(64) NOT NULL,
    model_name VARCHAR(80),
    prompt_version VARCHAR(64),
    response_json TEXT NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expires_at TIMESTAMP NOT NULL
);

CREATE INDEX idx_ai_meta_cache_owner_exp ON ai_metadata_autofill_cache (owner_id, expires_at);
CREATE INDEX idx_ai_meta_cache_expires ON ai_metadata_autofill_cache (expires_at);
