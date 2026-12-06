-- ============================================================================
-- V48: Global Hybrid Content Moderation & Anti-Spam Engine
-- Compatible with MySQL 8+ and H2 test mode.
-- ============================================================================

ALTER TABLE document_reviews
    ADD COLUMN moderation_status VARCHAR(24) NOT NULL DEFAULT 'PUBLISHED';

ALTER TABLE document_reviews
    ADD COLUMN deleted_at TIMESTAMP NULL;

CREATE TABLE IF NOT EXISTS moderation_keywords (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    term VARCHAR(120) NOT NULL,
    normalized_term VARCHAR(120) NOT NULL,
    category VARCHAR(32) NOT NULL DEFAULT 'PROFANITY',
    severity VARCHAR(24) NOT NULL DEFAULT 'HIGH',
    is_regex BOOLEAN NOT NULL DEFAULT FALSE,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_mod_keyword_norm UNIQUE (normalized_term, category)
);

CREATE TABLE IF NOT EXISTS moderation_whitelist (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    term VARCHAR(120) NOT NULL,
    normalized_term VARCHAR(120) NOT NULL,
    domain_note VARCHAR(200),
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_mod_whitelist_norm UNIQUE (normalized_term)
);

CREATE TABLE IF NOT EXISTS moderation_policies (
    policy_key VARCHAR(80) PRIMARY KEY,
    policy_value VARCHAR(120) NOT NULL,
    description VARCHAR(255),
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS moderation_events (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT,
    content_type VARCHAR(32) NOT NULL,
    target_id BIGINT,
    violation_type VARCHAR(32) NOT NULL DEFAULT 'NONE',
    risk_score INT NOT NULL DEFAULT 0,
    decision VARCHAR(24) NOT NULL,
    reason_code VARCHAR(64),
    reason_summary VARCHAR(255),
    content_hash VARCHAR(64),
    content_excerpt VARCHAR(240),
    policy_version VARCHAR(24) NOT NULL DEFAULT 'v1',
    restored_by_admin BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_mod_events_created ON moderation_events (created_at, decision);
CREATE INDEX idx_mod_events_user ON moderation_events (user_id, created_at);
CREATE INDEX idx_mod_events_type ON moderation_events (content_type, violation_type);

CREATE TABLE IF NOT EXISTS user_violations (
    user_id BIGINT PRIMARY KEY,
    violation_count INT NOT NULL DEFAULT 0,
    active_risk_points INT NOT NULL DEFAULT 0,
    last_violation_at TIMESTAMP NULL,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS user_restrictions (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    feature_scope VARCHAR(24) NOT NULL DEFAULT 'ALL',
    reason VARCHAR(255),
    restricted_until TIMESTAMP NOT NULL,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    lifted_by_admin_id BIGINT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_user_restrictions_lookup ON user_restrictions (user_id, feature_scope, active, restricted_until);
