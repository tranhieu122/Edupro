-- EduRepo Agent 7.0 – Phase 07: Intelligent Self-Healing Agent Schema (§27)
-- Compatible with MySQL 8 and H2 test databases; strictly additive, non-destructive.

CREATE TABLE IF NOT EXISTS agent_incidents (
    id                      BIGINT AUTO_INCREMENT PRIMARY KEY,
    incident_id             VARCHAR(64) NOT NULL UNIQUE,
    correlation_id          VARCHAR(64) NOT NULL,
    error_fingerprint       VARCHAR(128) NOT NULL,
    incident_type           VARCHAR(48) NOT NULL,
    severity                VARCHAR(16) NOT NULL,
    recoverability          VARCHAR(40) NOT NULL,
    status                  VARCHAR(32) NOT NULL,
    source_component        VARCHAR(64) NOT NULL,
    affected_resource       VARCHAR(255) NOT NULL,
    title                   VARCHAR(255) NOT NULL,
    root_cause_summary      VARCHAR(1000),
    root_cause_certainty    VARCHAR(32) NOT NULL DEFAULT 'UNVERIFIED_HYPOTHESIS',
    recovery_attempt_count  INT NOT NULL DEFAULT 0,
    recurrence_count        INT NOT NULL DEFAULT 0,
    resolution_mode         VARCHAR(32),
    verification_status     VARCHAR(32),
    playbook_id             VARCHAR(64),
    playbook_version        VARCHAR(32),
    execution_principal     VARCHAR(120) NOT NULL,
    first_detected_at_utc   VARCHAR(40) NOT NULL,
    last_detected_at_utc    VARCHAR(40) NOT NULL,
    resolved_at_utc         VARCHAR(40),
    recovery_duration_ms    BIGINT NOT NULL DEFAULT 0
);

CREATE INDEX idx_sh_inc_status ON agent_incidents (status);
CREATE INDEX idx_sh_inc_corr ON agent_incidents (correlation_id);
CREATE INDEX idx_sh_inc_fp ON agent_incidents (error_fingerprint);
CREATE INDEX idx_sh_inc_type_sev ON agent_incidents (incident_type, severity);
CREATE INDEX idx_sh_inc_detected ON agent_incidents (first_detected_at_utc);

CREATE TABLE IF NOT EXISTS agent_incident_events (
    id                      BIGINT AUTO_INCREMENT PRIMARY KEY,
    event_id                VARCHAR(64) NOT NULL UNIQUE,
    incident_id             VARCHAR(64) NOT NULL,
    from_status             VARCHAR(32),
    to_status               VARCHAR(32) NOT NULL,
    event_type              VARCHAR(48) NOT NULL,
    actor                   VARCHAR(120) NOT NULL,
    detail                  VARCHAR(1000),
    created_at_utc          VARCHAR(40) NOT NULL,
    CONSTRAINT fk_sh_evt_inc FOREIGN KEY (incident_id) REFERENCES agent_incidents (incident_id)
);

CREATE INDEX idx_sh_evt_inc ON agent_incident_events (incident_id, created_at_utc);

CREATE TABLE IF NOT EXISTS agent_root_cause_analyses (
    id                      BIGINT AUTO_INCREMENT PRIMARY KEY,
    rca_id                  VARCHAR(64) NOT NULL UNIQUE,
    incident_id             VARCHAR(64) NOT NULL,
    certainty               VARCHAR(32) NOT NULL,
    root_cause_candidate    VARCHAR(255) NOT NULL,
    analysis_method         VARCHAR(32) NOT NULL,
    evidence_json           TEXT,
    model_version           VARCHAR(80),
    embedding_version       VARCHAR(80),
    analyzed_at_utc         VARCHAR(40) NOT NULL,
    CONSTRAINT fk_sh_rca_inc FOREIGN KEY (incident_id) REFERENCES agent_incidents (incident_id)
);

CREATE INDEX idx_sh_rca_inc ON agent_root_cause_analyses (incident_id);

CREATE TABLE IF NOT EXISTS agent_recovery_playbooks (
    id                      BIGINT AUTO_INCREMENT PRIMARY KEY,
    playbook_id             VARCHAR(64) NOT NULL UNIQUE,
    playbook_name           VARCHAR(160) NOT NULL,
    incident_type           VARCHAR(48) NOT NULL,
    healing_level           VARCHAR(32) NOT NULL,
    risk_level              VARCHAR(16) NOT NULL,
    approval_status         VARCHAR(24) NOT NULL,
    version                 VARCHAR(32) NOT NULL,
    rollback_supported      BOOLEAN NOT NULL DEFAULT FALSE,
    timeout_ms              BIGINT NOT NULL DEFAULT 30000,
    max_attempts            INT NOT NULL DEFAULT 3,
    executable_handler      BOOLEAN NOT NULL DEFAULT TRUE,
    updated_at_utc          VARCHAR(40) NOT NULL
);

CREATE INDEX idx_sh_pb_type ON agent_recovery_playbooks (incident_type, approval_status);

CREATE TABLE IF NOT EXISTS agent_recovery_attempts (
    id                      BIGINT AUTO_INCREMENT PRIMARY KEY,
    attempt_id              VARCHAR(64) NOT NULL UNIQUE,
    incident_id             VARCHAR(64) NOT NULL,
    playbook_id             VARCHAR(64) NOT NULL,
    playbook_version        VARCHAR(32) NOT NULL,
    attempt_number          INT NOT NULL DEFAULT 1,
    dry_run                 BOOLEAN NOT NULL DEFAULT FALSE,
    scheduler_task_id       VARCHAR(64),
    execution_principal     VARCHAR(120) NOT NULL,
    outcome                 VARCHAR(32) NOT NULL,
    summary                 VARCHAR(1000),
    started_at_utc          VARCHAR(40) NOT NULL,
    completed_at_utc        VARCHAR(40),
    duration_ms             BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT fk_sh_att_inc FOREIGN KEY (incident_id) REFERENCES agent_incidents (incident_id)
);

CREATE INDEX idx_sh_att_inc ON agent_recovery_attempts (incident_id, attempt_number);

CREATE TABLE IF NOT EXISTS agent_recovery_verifications (
    id                      BIGINT AUTO_INCREMENT PRIMARY KEY,
    verification_id         VARCHAR(64) NOT NULL UNIQUE,
    incident_id             VARCHAR(64) NOT NULL,
    attempt_id              VARCHAR(64) NOT NULL,
    passed                  BOOLEAN NOT NULL DEFAULT FALSE,
    partial                 BOOLEAN NOT NULL DEFAULT FALSE,
    reflection_used         BOOLEAN NOT NULL DEFAULT FALSE,
    health_score_before     DOUBLE,
    health_score_after      DOUBLE,
    evidence_summary        VARCHAR(1000),
    verified_at_utc         VARCHAR(40) NOT NULL,
    CONSTRAINT fk_sh_ver_inc FOREIGN KEY (incident_id) REFERENCES agent_incidents (incident_id)
);

CREATE INDEX idx_sh_ver_inc ON agent_recovery_verifications (incident_id);

CREATE TABLE IF NOT EXISTS agent_recovery_rollbacks (
    id                      BIGINT AUTO_INCREMENT PRIMARY KEY,
    rollback_id             VARCHAR(64) NOT NULL UNIQUE,
    incident_id             VARCHAR(64) NOT NULL,
    attempt_id              VARCHAR(64) NOT NULL,
    snapshot_ref            VARCHAR(255),
    rollback_status         VARCHAR(32) NOT NULL,
    verified_after_rollback BOOLEAN NOT NULL DEFAULT FALSE,
    detail                  VARCHAR(1000),
    executed_at_utc         VARCHAR(40) NOT NULL,
    CONSTRAINT fk_sh_rb_inc FOREIGN KEY (incident_id) REFERENCES agent_incidents (incident_id)
);

CREATE INDEX idx_sh_rb_inc ON agent_recovery_rollbacks (incident_id);

CREATE TABLE IF NOT EXISTS agent_recovery_metrics (
    id                      BIGINT AUTO_INCREMENT PRIMARY KEY,
    bucket_date             VARCHAR(16) NOT NULL UNIQUE,
    total_detected          INT NOT NULL DEFAULT 0,
    auto_recovered          INT NOT NULL DEFAULT 0,
    manual_resolved         INT NOT NULL DEFAULT 0,
    partially_resolved      INT NOT NULL DEFAULT 0,
    escalated_count         INT NOT NULL DEFAULT 0,
    dismissed_count         INT NOT NULL DEFAULT 0,
    recurred_count          INT NOT NULL DEFAULT 0,
    rollback_count          INT NOT NULL DEFAULT 0,
    circuit_breaker_trips   INT NOT NULL DEFAULT 0,
    avg_mttd_ms             DOUBLE NOT NULL DEFAULT 0.0,
    avg_mttr_ms             DOUBLE NOT NULL DEFAULT 0.0,
    updated_at_utc          VARCHAR(40) NOT NULL
);

CREATE TABLE IF NOT EXISTS agent_incident_escalations (
    id                      BIGINT AUTO_INCREMENT PRIMARY KEY,
    escalation_id           VARCHAR(64) NOT NULL UNIQUE,
    incident_id             VARCHAR(64) NOT NULL,
    urgency                 VARCHAR(24) NOT NULL,
    reason                  VARCHAR(1000) NOT NULL,
    recommended_actions     TEXT,
    rollback_status         VARCHAR(32),
    acknowledged_by         VARCHAR(120),
    escalated_at_utc        VARCHAR(40) NOT NULL,
    CONSTRAINT fk_sh_esc_inc FOREIGN KEY (incident_id) REFERENCES agent_incidents (incident_id)
);

CREATE INDEX idx_sh_esc_inc ON agent_incident_escalations (incident_id);
