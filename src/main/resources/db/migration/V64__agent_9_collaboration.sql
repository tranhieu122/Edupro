-- Additive workflow journal. No historical Phase 01-08 records are modified.
CREATE TABLE agent9_workflows (
    workflow_id VARCHAR(64) PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    session_id VARCHAR(100),
    request_key VARCHAR(64) NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    profile VARCHAR(24) NOT NULL,
    state VARCHAR(40) NOT NULL,
    question TEXT NOT NULL,
    outcome_json LONGTEXT,
    created_at BIGINT NOT NULL,
    updated_at BIGINT NOT NULL,
    lock_version INT NOT NULL DEFAULT 0,
    CONSTRAINT uk_agent9_request UNIQUE(owner_id, request_key)
);
CREATE INDEX idx_agent9_owner_time ON agent9_workflows(owner_id, created_at);
CREATE INDEX idx_agent9_state ON agent9_workflows(state, updated_at);
CREATE TABLE agent9_journal (
    event_id VARCHAR(64) PRIMARY KEY,
    workflow_id VARCHAR(64) NOT NULL,
    task_id VARCHAR(64),
    agent_id VARCHAR(64),
    event_type VARCHAR(40) NOT NULL,
    state VARCHAR(40),
    duration_ms BIGINT NOT NULL DEFAULT 0,
    payload_json TEXT NOT NULL,
    created_at BIGINT NOT NULL,
    CONSTRAINT fk_agent9_journal_workflow FOREIGN KEY(workflow_id) REFERENCES agent9_workflows(workflow_id)
);
CREATE INDEX idx_agent9_journal_workflow ON agent9_journal(workflow_id, created_at);
CREATE TABLE agent9_registry_settings (
    agent_id VARCHAR(64) PRIMARY KEY,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    agent_version VARCHAR(40) NOT NULL,
    updated_at BIGINT NOT NULL
);
