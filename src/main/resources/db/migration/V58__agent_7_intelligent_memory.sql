-- ============================================================================
-- V58: EduRepo Agent 7.0 – Phase 03: Intelligent Memory Agent
-- Adds normalized, indexed, optimistic-locked tables for multi-layer Agent
-- Memory (Episodic, Semantic, Procedural, Shared Agent Memory & Conflicts).
-- 100% compatible with MySQL 8+ and H2 test mode; preserves all existing tables.
-- ============================================================================

CREATE TABLE IF NOT EXISTS agent_memories (
    memory_id VARCHAR(64) NOT NULL PRIMARY KEY,
    memory_type VARCHAR(32) NOT NULL,
    owner_id BIGINT NULL,
    agent_id VARCHAR(40) NOT NULL,
    visibility_scope VARCHAR(32) NOT NULL,
    source_reference VARCHAR(255) NULL,
    content_hash VARCHAR(64) NOT NULL,
    topic VARCHAR(160) NULL,
    content TEXT NOT NULL,
    importance_score DOUBLE NOT NULL DEFAULT 0.60,
    reliability_score DOUBLE NOT NULL DEFAULT 0.70,
    usage_count INT NOT NULL DEFAULT 0,
    success_count INT NOT NULL DEFAULT 0,
    lifecycle_status VARCHAR(24) NOT NULL DEFAULT 'ACTIVE',
    verification_status VARCHAR(24) NOT NULL DEFAULT 'UNVERIFIED',
    embedding_version VARCHAR(64) NULL,
    embedding_vector TEXT NULL,
    model_version VARCHAR(64) NULL,
    created_at TIMESTAMP NOT NULL,
    updated_at TIMESTAMP NOT NULL,
    last_accessed_at TIMESTAMP NULL,
    expiration_at TIMESTAMP NULL,
    version_number BIGINT NOT NULL DEFAULT 0
);

CREATE INDEX idx_agent_mem_type_status ON agent_memories (memory_type, lifecycle_status);
CREATE INDEX idx_agent_mem_owner_scope ON agent_memories (owner_id, visibility_scope, lifecycle_status);
CREATE INDEX idx_agent_mem_hash ON agent_memories (content_hash);
CREATE INDEX idx_agent_mem_exp ON agent_memories (expiration_at);

CREATE TABLE IF NOT EXISTS agent_memory_events (
    event_id VARCHAR(64) NOT NULL PRIMARY KEY,
    occurred_at TIMESTAMP NOT NULL,
    agent_id VARCHAR(40) NOT NULL,
    task_type VARCHAR(64) NOT NULL,
    cause_summary VARCHAR(255) NOT NULL,
    tools_used VARCHAR(255) NULL,
    strategy_applied VARCHAR(255) NOT NULL,
    outcome_status VARCHAR(32) NOT NULL,
    verification_status VARCHAR(24) NOT NULL,
    model_version VARCHAR(64) NULL,
    score_before INT NULL,
    score_after INT NULL,
    reusable BOOLEAN NOT NULL DEFAULT TRUE
);

CREATE INDEX idx_agent_mem_events_task ON agent_memory_events (task_type, outcome_status);
CREATE INDEX idx_agent_mem_events_time ON agent_memory_events (occurred_at);

CREATE TABLE IF NOT EXISTS agent_memory_procedures (
    procedure_id VARCHAR(64) NOT NULL PRIMARY KEY,
    procedure_key VARCHAR(80) NOT NULL UNIQUE,
    title VARCHAR(180) NOT NULL,
    trigger_condition VARCHAR(255) NOT NULL,
    steps_json TEXT NOT NULL,
    allowed_tools VARCHAR(255) NOT NULL,
    stop_condition VARCHAR(255) NOT NULL,
    expected_outcome VARCHAR(255) NOT NULL,
    procedure_version INT NOT NULL DEFAULT 1,
    approval_status VARCHAR(24) NOT NULL DEFAULT 'APPROVED',
    updated_at TIMESTAMP NOT NULL
);

CREATE TABLE IF NOT EXISTS agent_memory_conflicts (
    conflict_id VARCHAR(64) NOT NULL PRIMARY KEY,
    older_memory_id VARCHAR(64) NOT NULL,
    newer_memory_id VARCHAR(64) NULL,
    conflict_type VARCHAR(48) NOT NULL,
    resolution_summary VARCHAR(500) NOT NULL,
    resolved_by VARCHAR(64) NOT NULL,
    resolved_at TIMESTAMP NOT NULL
);

CREATE INDEX idx_agent_mem_conflicts_time ON agent_memory_conflicts (resolved_at);
