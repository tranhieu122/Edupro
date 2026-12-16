CREATE TABLE IF NOT EXISTS assistant_session_task_states (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    session_id VARCHAR(64) NOT NULL,
    learning_goal VARCHAR(200) NULL,
    primary_language VARCHAR(80) NULL,
    learner_level VARCHAR(64) NULL,
    duration_plan VARCHAR(64) NULL,
    current_stage VARCHAR(120) NULL,
    active_topic VARCHAR(200) NULL,
    selected_resources_json TEXT NULL,
    roadmap_outline TEXT NULL,
    rolling_summary TEXT NULL,
    previous_goal VARCHAR(200) NULL,
    previous_topic VARCHAR(200) NULL,
    turn_count INT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_session_task_owner_session UNIQUE (owner_id, session_id)
);

CREATE INDEX idx_session_task_owner_updated ON assistant_session_task_states (owner_id, updated_at);
