-- EduRepo Agent 8.0 – Phase 08: Adaptive Learning & Continuous Improvement Schema (§16)
-- Reuses existing agent_knowledge_gaps (V60), agent_incidents (V62), agent_memory_records (V58).
-- Strictly additive, non-destructive, compatible with MySQL 8 and H2 test databases.

CREATE TABLE IF NOT EXISTS agent_experiences (
    id                      BIGINT AUTO_INCREMENT PRIMARY KEY,
    experience_id           VARCHAR(64) NOT NULL UNIQUE,
    task_type               VARCHAR(64) NOT NULL,
    intent                  VARCHAR(80) NOT NULL,
    scope                   VARCHAR(32) NOT NULL,
    memory_tier             VARCHAR(24) NOT NULL,
    owner_id                BIGINT,
    sanitized_context       TEXT NOT NULL,
    strategy_used           VARCHAR(120) NOT NULL,
    tools_selected_json     VARCHAR(500),
    execution_outcome       VARCHAR(32) NOT NULL,
    succeeded               BOOLEAN NOT NULL DEFAULT FALSE,
    confidence_score        DOUBLE NOT NULL DEFAULT 0.5,
    decay_weight            DOUBLE NOT NULL DEFAULT 1.0,
    duration_ms             BIGINT NOT NULL DEFAULT 0,
    user_feedback           VARCHAR(40),
    agent_version           VARCHAR(40) NOT NULL,
    model_version           VARCHAR(80) NOT NULL,
    content_hash            VARCHAR(64) NOT NULL,
    usage_count             INT NOT NULL DEFAULT 0,
    created_at_utc          VARCHAR(40) NOT NULL,
    last_used_at_utc        VARCHAR(40) NOT NULL,
    expires_at_utc          VARCHAR(40)
);

CREATE INDEX idx_al_exp_intent ON agent_experiences (intent, succeeded);
CREATE INDEX idx_al_exp_owner_scope ON agent_experiences (scope, owner_id);
CREATE INDEX idx_al_exp_hash ON agent_experiences (content_hash);
CREATE INDEX idx_al_exp_expires ON agent_experiences (expires_at_utc);

CREATE TABLE IF NOT EXISTS agent_failure_memory (
    id                      BIGINT AUTO_INCREMENT PRIMARY KEY,
    failure_id              VARCHAR(64) NOT NULL UNIQUE,
    incident_id             VARCHAR(64),
    error_fingerprint       VARCHAR(128) NOT NULL,
    failure_category        VARCHAR(48) NOT NULL,
    root_cause_summary      VARCHAR(1000) NOT NULL,
    verified_fix_playbook   VARCHAR(80),
    verified_fix_steps      TEXT,
    recurrence_count        INT NOT NULL DEFAULT 1,
    recovery_attempts       INT NOT NULL DEFAULT 0,
    recovery_successes      INT NOT NULL DEFAULT 0,
    last_verified_ok        BOOLEAN NOT NULL DEFAULT FALSE,
    first_seen_at_utc       VARCHAR(40) NOT NULL,
    last_seen_at_utc        VARCHAR(40) NOT NULL
);

CREATE INDEX idx_al_fail_fp ON agent_failure_memory (error_fingerprint);
CREATE INDEX idx_al_fail_cat ON agent_failure_memory (failure_category);

CREATE TABLE IF NOT EXISTS agent_learning_feedback (
    id                      BIGINT AUTO_INCREMENT PRIMARY KEY,
    feedback_id             VARCHAR(64) NOT NULL UNIQUE,
    message_id              VARCHAR(64),
    user_id                 BIGINT NOT NULL,
    signal_type             VARCHAR(40) NOT NULL,
    reliability_class       VARCHAR(32) NOT NULL,
    positive                BOOLEAN NOT NULL DEFAULT FALSE,
    sanitized_comment       VARCHAR(1000),
    quality_score           DOUBLE NOT NULL DEFAULT 0.0,
    validation_status       VARCHAR(32) NOT NULL,
    rejection_reason        VARCHAR(255),
    experience_id           VARCHAR(64),
    dataset_candidate_id    VARCHAR(64),
    created_at_utc          VARCHAR(40) NOT NULL
);

CREATE INDEX idx_al_fb_user ON agent_learning_feedback (user_id, created_at_utc);
CREATE INDEX idx_al_fb_status ON agent_learning_feedback (validation_status, signal_type);

CREATE TABLE IF NOT EXISTS agent_tool_metrics (
    id                      BIGINT AUTO_INCREMENT PRIMARY KEY,
    tool_id                 VARCHAR(80) NOT NULL UNIQUE,
    total_calls             BIGINT NOT NULL DEFAULT 0,
    success_calls           BIGINT NOT NULL DEFAULT 0,
    failure_calls           BIGINT NOT NULL DEFAULT 0,
    avg_duration_ms         DOUBLE NOT NULL DEFAULT 0.0,
    avg_resource_cost       DOUBLE NOT NULL DEFAULT 0.1,
    loop_detections         INT NOT NULL DEFAULT 0,
    last_error_code         VARCHAR(64),
    updated_at_utc          VARCHAR(40) NOT NULL
);

CREATE TABLE IF NOT EXISTS agent_strategy_versions (
    id                      BIGINT AUTO_INCREMENT PRIMARY KEY,
    strategy_version_id     VARCHAR(64) NOT NULL UNIQUE,
    strategy_name           VARCHAR(80) NOT NULL,
    top_k                   INT NOT NULL DEFAULT 6,
    retrieval_threshold     DOUBLE NOT NULL DEFAULT 0.25,
    reranking_threshold     DOUBLE NOT NULL DEFAULT 0.30,
    context_window_tokens   INT NOT NULL DEFAULT 3200,
    semantic_weight         DOUBLE NOT NULL DEFAULT 0.70,
    keyword_weight          DOUBLE NOT NULL DEFAULT 0.30,
    query_decomp_mode       VARCHAR(32) NOT NULL DEFAULT 'AUTO',
    max_extra_retrievals    INT NOT NULL DEFAULT 1,
    status                  VARCHAR(24) NOT NULL,
    parent_version_id       VARCHAR(64),
    created_by              VARCHAR(120) NOT NULL,
    created_at_utc          VARCHAR(40) NOT NULL
);

CREATE INDEX idx_al_strat_status ON agent_strategy_versions (status);

CREATE TABLE IF NOT EXISTS agent_retrieval_metrics (
    id                      BIGINT AUTO_INCREMENT PRIMARY KEY,
    metric_id               VARCHAR(64) NOT NULL UNIQUE,
    strategy_version_id     VARCHAR(64) NOT NULL,
    query_complexity        VARCHAR(24) NOT NULL,
    language_code           VARCHAR(16) NOT NULL,
    evidence_score          DOUBLE NOT NULL DEFAULT 0.0,
    citation_valid          BOOLEAN NOT NULL DEFAULT TRUE,
    latency_ms              BIGINT NOT NULL DEFAULT 0,
    chunks_returned         INT NOT NULL DEFAULT 0,
    recorded_at_utc         VARCHAR(40) NOT NULL,
    CONSTRAINT fk_al_ret_strat FOREIGN KEY (strategy_version_id) REFERENCES agent_strategy_versions (strategy_version_id)
);

CREATE INDEX idx_al_ret_strat ON agent_retrieval_metrics (strategy_version_id, recorded_at_utc);

CREATE TABLE IF NOT EXISTS agent_dataset_versions (
    id                      BIGINT AUTO_INCREMENT PRIMARY KEY,
    dataset_version_id      VARCHAR(64) NOT NULL UNIQUE,
    total_candidates        INT NOT NULL DEFAULT 0,
    approved_samples        INT NOT NULL DEFAULT 0,
    rejected_samples        INT NOT NULL DEFAULT 0,
    train_count             INT NOT NULL DEFAULT 0,
    val_count               INT NOT NULL DEFAULT 0,
    test_count              INT NOT NULL DEFAULT 0,
    avg_quality_score       DOUBLE NOT NULL DEFAULT 0.0,
    checksum_sha256         VARCHAR(64) NOT NULL,
    status                  VARCHAR(24) NOT NULL,
    created_by              VARCHAR(120) NOT NULL,
    created_at_utc          VARCHAR(40) NOT NULL
);

CREATE TABLE IF NOT EXISTS agent_dataset_candidates (
    id                      BIGINT AUTO_INCREMENT PRIMARY KEY,
    candidate_id            VARCHAR(64) NOT NULL UNIQUE,
    category                VARCHAR(48) NOT NULL,
    source_type             VARCHAR(48) NOT NULL,
    source_reference        VARCHAR(255) NOT NULL,
    prompt_text             TEXT NOT NULL,
    response_text           TEXT NOT NULL,
    content_hash            VARCHAR(64) NOT NULL UNIQUE,
    quality_score           DOUBLE NOT NULL DEFAULT 0.0,
    split_bucket            VARCHAR(16) NOT NULL DEFAULT 'UNASSIGNED',
    status                  VARCHAR(24) NOT NULL,
    rejection_reason        VARCHAR(255),
    dataset_version_id      VARCHAR(64),
    reviewed_by             VARCHAR(120),
    created_at_utc          VARCHAR(40) NOT NULL,
    reviewed_at_utc         VARCHAR(40)
);

CREATE INDEX idx_al_ds_cand_status ON agent_dataset_candidates (status, category);

CREATE TABLE IF NOT EXISTS agent_model_versions (
    id                      BIGINT AUTO_INCREMENT PRIMARY KEY,
    model_version_id        VARCHAR(64) NOT NULL UNIQUE,
    model_name              VARCHAR(120) NOT NULL,
    base_model              VARCHAR(120) NOT NULL,
    adapter_version         VARCHAR(64),
    dataset_version_id      VARCHAR(64),
    strategy_version_id     VARCHAR(64),
    training_params_json    TEXT,
    eval_metrics_json       TEXT,
    artifact_checksum       VARCHAR(64) NOT NULL,
    deployment_status       VARCHAR(24) NOT NULL,
    vram_required_mb        INT NOT NULL DEFAULT 3072,
    ram_required_mb         INT NOT NULL DEFAULT 8192,
    rollback_target_id      VARCHAR(64),
    created_by              VARCHAR(120) NOT NULL,
    created_at_utc          VARCHAR(40) NOT NULL,
    updated_at_utc          VARCHAR(40) NOT NULL
);

CREATE INDEX idx_al_model_status ON agent_model_versions (deployment_status);

CREATE TABLE IF NOT EXISTS agent_evaluation_runs (
    id                      BIGINT AUTO_INCREMENT PRIMARY KEY,
    evaluation_id           VARCHAR(64) NOT NULL UNIQUE,
    candidate_label         VARCHAR(120) NOT NULL,
    baseline_label          VARCHAR(120) NOT NULL,
    model_version_id        VARCHAR(64),
    strategy_version_id     VARCHAR(64),
    metrics_json            TEXT NOT NULL,
    passed_gate             BOOLEAN NOT NULL DEFAULT FALSE,
    verdict_summary         VARCHAR(500) NOT NULL,
    evaluated_at_utc        VARCHAR(40) NOT NULL
);

CREATE INDEX idx_al_eval_model ON agent_evaluation_runs (model_version_id, evaluated_at_utc);

CREATE TABLE IF NOT EXISTS agent_learning_jobs (
    id                      BIGINT AUTO_INCREMENT PRIMARY KEY,
    job_id                  VARCHAR(64) NOT NULL UNIQUE,
    job_type                VARCHAR(48) NOT NULL,
    idempotency_key         VARCHAR(128) NOT NULL UNIQUE,
    status                  VARCHAR(24) NOT NULL,
    checkpoint_step         VARCHAR(80),
    retry_count             INT NOT NULL DEFAULT 0,
    max_retries             INT NOT NULL DEFAULT 2,
    actor                   VARCHAR(120) NOT NULL,
    summary_json            TEXT,
    started_at_utc          VARCHAR(40) NOT NULL,
    completed_at_utc        VARCHAR(40)
);

CREATE INDEX idx_al_jobs_status ON agent_learning_jobs (status, started_at_utc);
