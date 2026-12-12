-- EduRepo Agent 7.0 – Phase 06: Intelligent Task Scheduler Schema (§28)
-- Compatible with MySQL 8 and H2 test databases; strictly additive, non-breaking.

CREATE TABLE IF NOT EXISTS agent_tasks (
    id                      BIGINT AUTO_INCREMENT PRIMARY KEY,
    task_id                 VARCHAR(64) NOT NULL UNIQUE,
    task_name               VARCHAR(200) NOT NULL,
    task_type               VARCHAR(64) NOT NULL,
    agent_type              VARCHAR(48) NOT NULL,
    request_id              VARCHAR(80),
    owner_id                BIGINT NOT NULL DEFAULT 0,
    execution_principal     VARCHAR(120) NOT NULL,
    priority                VARCHAR(16) NOT NULL,
    resource_type           VARCHAR(32) NOT NULL,
    scheduling_policy       VARCHAR(32) NOT NULL,
    estimated_duration_ms   BIGINT NOT NULL DEFAULT 1000,
    created_at_utc          VARCHAR(40) NOT NULL,
    scheduled_at_utc        VARCHAR(40),
    started_at_utc          VARCHAR(40),
    completed_at_utc        VARCHAR(40),
    deadline_utc            VARCHAR(40),
    timeout_ms              BIGINT NOT NULL DEFAULT 30000,
    retry_count             INT NOT NULL DEFAULT 0,
    max_retries             INT NOT NULL DEFAULT 3,
    progress_percent        DOUBLE,
    execution_status        VARCHAR(32) NOT NULL,
    idempotency_key         VARCHAR(128) UNIQUE,
    cancellation_status     VARCHAR(24) NOT NULL DEFAULT 'NONE',
    result_reference        VARCHAR(255),
    error_code              VARCHAR(64),
    error_message           VARCHAR(500),
    delay_reason            VARCHAR(255),
    version_number          BIGINT NOT NULL DEFAULT 1
);

CREATE INDEX idx_sched_tasks_status ON agent_tasks (execution_status);
CREATE INDEX idx_sched_tasks_prio ON agent_tasks (priority, scheduled_at_utc);
CREATE INDEX idx_sched_tasks_agent ON agent_tasks (agent_type);
CREATE INDEX idx_sched_tasks_owner ON agent_tasks (owner_id);
CREATE INDEX idx_sched_tasks_res ON agent_tasks (resource_type);

CREATE TABLE IF NOT EXISTS agent_task_executions (
    id                      BIGINT AUTO_INCREMENT PRIMARY KEY,
    execution_id            VARCHAR(64) NOT NULL UNIQUE,
    task_id                 VARCHAR(64) NOT NULL,
    attempt_number          INT NOT NULL DEFAULT 1,
    worker_thread           VARCHAR(120),
    started_at_utc          VARCHAR(40) NOT NULL,
    completed_at_utc        VARCHAR(40),
    duration_ms             BIGINT NOT NULL DEFAULT 0,
    outcome_status          VARCHAR(32) NOT NULL,
    error_category          VARCHAR(40),
    error_message           VARCHAR(500),
    CONSTRAINT fk_sched_exec_task FOREIGN KEY (task_id) REFERENCES agent_tasks (task_id)
);

CREATE INDEX idx_sched_exec_task ON agent_task_executions (task_id, attempt_number);

CREATE TABLE IF NOT EXISTS agent_task_dependencies (
    id                      BIGINT AUTO_INCREMENT PRIMARY KEY,
    task_id                 VARCHAR(64) NOT NULL,
    depends_on_task_id      VARCHAR(64) NOT NULL,
    dependency_mode         VARCHAR(24) NOT NULL DEFAULT 'REQUIRED',
    created_at_utc          VARCHAR(40) NOT NULL,
    CONSTRAINT uk_sched_dep_pair UNIQUE (task_id, depends_on_task_id),
    CONSTRAINT fk_sched_dep_task FOREIGN KEY (task_id) REFERENCES agent_tasks (task_id)
);

CREATE INDEX idx_sched_dep_parent ON agent_task_dependencies (depends_on_task_id);

CREATE TABLE IF NOT EXISTS agent_task_state_history (
    id                      BIGINT AUTO_INCREMENT PRIMARY KEY,
    history_id              VARCHAR(64) NOT NULL UNIQUE,
    task_id                 VARCHAR(64) NOT NULL,
    from_status             VARCHAR(32),
    to_status               VARCHAR(32) NOT NULL,
    reason                  VARCHAR(300),
    actor                   VARCHAR(120),
    transitioned_at_utc     VARCHAR(40) NOT NULL,
    CONSTRAINT fk_sched_hist_task FOREIGN KEY (task_id) REFERENCES agent_tasks (task_id)
);

CREATE INDEX idx_sched_hist_task ON agent_task_state_history (task_id, transitioned_at_utc);

CREATE TABLE IF NOT EXISTS agent_task_schedules (
    id                      BIGINT AUTO_INCREMENT PRIMARY KEY,
    schedule_id             VARCHAR(64) NOT NULL UNIQUE,
    schedule_name           VARCHAR(150) NOT NULL,
    cron_expression         VARCHAR(64) NOT NULL,
    timezone                VARCHAR(64) NOT NULL DEFAULT 'Asia/Ho_Chi_Minh',
    enabled                 BOOLEAN NOT NULL DEFAULT TRUE,
    last_expected_run_utc   VARCHAR(40),
    last_actual_run_utc     VARCHAR(40),
    missed_runs_count       INT NOT NULL DEFAULT 0,
    updated_at_utc          VARCHAR(40) NOT NULL
);

CREATE TABLE IF NOT EXISTS agent_task_resource_usage (
    id                      BIGINT AUTO_INCREMENT PRIMARY KEY,
    task_id                 VARCHAR(64) NOT NULL,
    resource_type           VARCHAR(32) NOT NULL,
    cpu_percent_avg         DOUBLE,
    ram_percent_avg         DOUBLE,
    vram_percent_avg        DOUBLE,
    gpu_held_ms             BIGINT NOT NULL DEFAULT 0,
    batch_size_used         INT,
    recorded_at_utc         VARCHAR(40) NOT NULL,
    CONSTRAINT fk_sched_res_task FOREIGN KEY (task_id) REFERENCES agent_tasks (task_id)
);

CREATE INDEX idx_sched_res_usage_task ON agent_task_resource_usage (task_id);

CREATE TABLE IF NOT EXISTS agent_scheduler_metrics (
    id                      BIGINT AUTO_INCREMENT PRIMARY KEY,
    bucket_date             VARCHAR(16) NOT NULL,
    total_submitted         INT NOT NULL DEFAULT 0,
    total_completed         INT NOT NULL DEFAULT 0,
    total_failed            INT NOT NULL DEFAULT 0,
    total_timed_out         INT NOT NULL DEFAULT 0,
    total_deferred_resource INT NOT NULL DEFAULT 0,
    total_dedup_prevented   INT NOT NULL DEFAULT 0,
    avg_wait_ms             DOUBLE NOT NULL DEFAULT 0.0,
    p95_wait_ms             DOUBLE NOT NULL DEFAULT 0.0,
    avg_exec_ms             DOUBLE NOT NULL DEFAULT 0.0,
    recorded_at_utc         VARCHAR(40) NOT NULL
);

CREATE INDEX idx_sched_metrics_date ON agent_scheduler_metrics (bucket_date);

CREATE TABLE IF NOT EXISTS agent_scheduler_policies (
    id                      BIGINT AUTO_INCREMENT PRIMARY KEY,
    policy_key              VARCHAR(80) NOT NULL UNIQUE,
    policy_value            VARCHAR(255) NOT NULL,
    description             VARCHAR(300),
    updated_at_utc          VARCHAR(40) NOT NULL
);
