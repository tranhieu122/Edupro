-- EduRepo Agent 7.0 – Phase 04: Intelligent Maintenance Agent Schema (§23)
-- Compatible with MySQL 8 and H2 test databases; non-breaking additive migration.

CREATE TABLE IF NOT EXISTS agent_health_snapshots (
    id                  BIGINT AUTO_INCREMENT PRIMARY KEY,
    snapshot_id         VARCHAR(64) NOT NULL UNIQUE,
    overall_score       DOUBLE NOT NULL,
    health_grade        VARCHAR(24) NOT NULL,
    coverage_percent    DOUBLE NOT NULL,
    critical_override   BOOLEAN NOT NULL DEFAULT FALSE,
    critical_reason     VARCHAR(500),
    component_scores_json TEXT,
    checked_at_utc      VARCHAR(40) NOT NULL,
    version_number      BIGINT NOT NULL DEFAULT 1
);

CREATE INDEX idx_maint_snap_checked ON agent_health_snapshots (checked_at_utc);
CREATE INDEX idx_maint_snap_grade ON agent_health_snapshots (health_grade);

CREATE TABLE IF NOT EXISTS agent_maintenance_tasks (
    id                  BIGINT AUTO_INCREMENT PRIMARY KEY,
    task_id             VARCHAR(64) NOT NULL UNIQUE,
    task_key            VARCHAR(80) NOT NULL,
    title               VARCHAR(255) NOT NULL,
    permission_tier     VARCHAR(32) NOT NULL,
    status              VARCHAR(32) NOT NULL,
    dry_run             BOOLEAN NOT NULL DEFAULT FALSE,
    requested_by        VARCHAR(120),
    approved_by         VARCHAR(120),
    affected_target     VARCHAR(255),
    before_snapshot_json TEXT,
    result_summary      TEXT,
    rollback_supported  BOOLEAN NOT NULL DEFAULT FALSE,
    rolled_back         BOOLEAN NOT NULL DEFAULT FALSE,
    created_at_utc      VARCHAR(40) NOT NULL,
    updated_at_utc      VARCHAR(40) NOT NULL,
    version_number      BIGINT NOT NULL DEFAULT 1
);

CREATE INDEX idx_maint_tasks_status ON agent_maintenance_tasks (status);
CREATE INDEX idx_maint_tasks_tier ON agent_maintenance_tasks (permission_tier);
CREATE INDEX idx_maint_tasks_created ON agent_maintenance_tasks (created_at_utc);

CREATE TABLE IF NOT EXISTS agent_maintenance_runs (
    id                  BIGINT AUTO_INCREMENT PRIMARY KEY,
    run_id              VARCHAR(64) NOT NULL UNIQUE,
    run_mode            VARCHAR(32) NOT NULL,
    trigger_source      VARCHAR(64) NOT NULL,
    actor               VARCHAR(120),
    status              VARCHAR(32) NOT NULL,
    score_before        DOUBLE,
    score_after         DOUBLE,
    findings_detected   INT NOT NULL DEFAULT 0,
    tasks_executed      INT NOT NULL DEFAULT 0,
    tasks_pending_approval INT NOT NULL DEFAULT 0,
    duration_ms         BIGINT NOT NULL DEFAULT 0,
    reflection_verified BOOLEAN NOT NULL DEFAULT FALSE,
    started_at_utc      VARCHAR(40) NOT NULL,
    completed_at_utc    VARCHAR(40),
    version_number      BIGINT NOT NULL DEFAULT 1
);

CREATE INDEX idx_maint_runs_started ON agent_maintenance_runs (started_at_utc);
CREATE INDEX idx_maint_runs_status ON agent_maintenance_runs (status);

CREATE TABLE IF NOT EXISTS agent_maintenance_findings (
    id                  BIGINT AUTO_INCREMENT PRIMARY KEY,
    finding_id          VARCHAR(64) NOT NULL UNIQUE,
    run_id              VARCHAR(64),
    component           VARCHAR(40) NOT NULL,
    severity            VARCHAR(20) NOT NULL,
    category            VARCHAR(80) NOT NULL,
    target_ref          VARCHAR(255),
    summary             VARCHAR(500) NOT NULL,
    recommendation      VARCHAR(500),
    status              VARCHAR(32) NOT NULL DEFAULT 'OPEN',
    detected_at_utc     VARCHAR(40) NOT NULL,
    resolved_at_utc     VARCHAR(40),
    version_number      BIGINT NOT NULL DEFAULT 1
);

CREATE INDEX idx_maint_findings_comp ON agent_maintenance_findings (component, severity);
CREATE INDEX idx_maint_findings_run ON agent_maintenance_findings (run_id);
CREATE INDEX idx_maint_findings_status ON agent_maintenance_findings (status);

CREATE TABLE IF NOT EXISTS agent_maintenance_metrics (
    id                  BIGINT AUTO_INCREMENT PRIMARY KEY,
    metric_date         VARCHAR(16) NOT NULL,
    component           VARCHAR(40) NOT NULL,
    metric_key          VARCHAR(80) NOT NULL,
    metric_value        DOUBLE NOT NULL,
    recorded_at_utc     VARCHAR(40) NOT NULL
);

CREATE INDEX idx_maint_metrics_date ON agent_maintenance_metrics (metric_date, component);

CREATE TABLE IF NOT EXISTS agent_maintenance_reports (
    id                  BIGINT AUTO_INCREMENT PRIMARY KEY,
    report_id           VARCHAR(64) NOT NULL UNIQUE,
    run_id              VARCHAR(64),
    report_type         VARCHAR(40) NOT NULL,
    health_score        DOUBLE NOT NULL,
    facts_json          TEXT,
    ai_insights_json    TEXT,
    recommendations_json TEXT,
    created_at_utc      VARCHAR(40) NOT NULL
);

CREATE INDEX idx_maint_reports_created ON agent_maintenance_reports (created_at_utc);

CREATE TABLE IF NOT EXISTS agent_resource_metrics (
    id                  BIGINT AUTO_INCREMENT PRIMARY KEY,
    cpu_percent         DOUBLE,
    ram_percent         DOUBLE,
    jvm_heap_percent    DOUBLE,
    gpu_percent         DOUBLE,
    vram_percent        DOUBLE,
    disk_percent        DOUBLE,
    disk_free_gb        DOUBLE,
    gpu_temp_c          DOUBLE,
    thread_count        INT,
    active_tasks        INT,
    queue_size          INT,
    sampled_at_utc      VARCHAR(40) NOT NULL
);

CREATE INDEX idx_maint_res_sampled ON agent_resource_metrics (sampled_at_utc);
