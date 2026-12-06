-- ============================================================================
-- V49: EduRepo Intelligent Memory & AI Learning Mentor System
-- Extends HRAM user memory settings & items, and adds learning profiles,
-- interest detection, episodic learning events, skill gap tracking,
-- personalized roadmaps, tasks, versioning, and proactive recommendations.
-- Compatible with MySQL 8+ and H2.
-- ============================================================================

ALTER TABLE assistant_user_memory_settings
    ADD COLUMN proactive_suggestions_enabled BOOLEAN NOT NULL DEFAULT TRUE;

ALTER TABLE assistant_user_memories
    ADD COLUMN source_type VARCHAR(24) NOT NULL DEFAULT 'INFERRED';

CREATE TABLE IF NOT EXISTS mentor_learning_profiles (
    user_id BIGINT PRIMARY KEY,
    major VARCHAR(160),
    academic_year VARCHAR(64),
    career_goal VARCHAR(200),
    career_goal_status VARCHAR(24) NOT NULL DEFAULT 'UNSET',
    hours_per_week INT NOT NULL DEFAULT 6,
    learning_style VARCHAR(64) NOT NULL DEFAULT 'BALANCED',
    current_focus_topic VARCHAR(160),
    memory_version BIGINT NOT NULL DEFAULT 1,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS mentor_user_interests (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    topic_key VARCHAR(120) NOT NULL,
    topic_label VARCHAR(160) NOT NULL,
    domain_category VARCHAR(100) NOT NULL DEFAULT 'GENERAL',
    interest_type VARCHAR(24) NOT NULL DEFAULT 'INFERRED',
    mention_count INT NOT NULL DEFAULT 1,
    depth_score DOUBLE NOT NULL DEFAULT 0.30,
    confidence_score DOUBLE NOT NULL DEFAULT 0.35,
    decay_weight DOUBLE NOT NULL DEFAULT 1.0,
    source_type VARCHAR(24) NOT NULL DEFAULT 'INFERRED',
    last_seen_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_mentor_interest_user_topic UNIQUE (user_id, topic_key)
);

CREATE INDEX idx_mentor_interest_user_type ON mentor_user_interests (user_id, interest_type);

CREATE TABLE IF NOT EXISTS mentor_memory_events (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    topic VARCHAR(160) NOT NULL,
    event_type VARCHAR(32) NOT NULL,
    summary VARCHAR(500) NOT NULL,
    source_type VARCHAR(24) NOT NULL DEFAULT 'INFERRED',
    status VARCHAR(24) NOT NULL DEFAULT 'RECORDED',
    session_id VARCHAR(36),
    occurred_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_mentor_events_user_time ON mentor_memory_events (user_id, occurred_at);

CREATE TABLE IF NOT EXISTS mentor_user_skills (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    skill_key VARCHAR(120) NOT NULL,
    skill_name VARCHAR(160) NOT NULL,
    level VARCHAR(24) NOT NULL DEFAULT 'UNASSESSED',
    evidence_source VARCHAR(24) NOT NULL DEFAULT 'INFERRED',
    last_score DOUBLE,
    needs_review BOOLEAN NOT NULL DEFAULT FALSE,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_mentor_skill_user_key UNIQUE (user_id, skill_key)
);

CREATE INDEX idx_mentor_skills_user_level ON mentor_user_skills (user_id, level);

CREATE TABLE IF NOT EXISTS mentor_learning_roadmaps (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    title VARCHAR(255) NOT NULL,
    target_goal VARCHAR(400) NOT NULL,
    career_track VARCHAR(160),
    major VARCHAR(160),
    hours_per_week INT NOT NULL DEFAULT 6,
    estimated_weeks INT NOT NULL DEFAULT 8,
    estimated_total_hours INT NOT NULL DEFAULT 48,
    status VARCHAR(24) NOT NULL DEFAULT 'ACTIVE',
    version INT NOT NULL DEFAULT 1,
    current_phase_order INT NOT NULL DEFAULT 1,
    current_task_id BIGINT,
    progress_percent INT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_mentor_roadmap_user_status ON mentor_learning_roadmaps (user_id, status);

CREATE TABLE IF NOT EXISTS mentor_roadmap_phases (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    roadmap_id BIGINT NOT NULL,
    phase_order INT NOT NULL,
    title VARCHAR(255) NOT NULL,
    objective VARCHAR(600),
    prerequisites VARCHAR(400),
    estimated_hours INT NOT NULL DEFAULT 10,
    completion_criteria VARCHAR(500),
    expected_outcome VARCHAR(500)
);

CREATE INDEX idx_mentor_phase_roadmap ON mentor_roadmap_phases (roadmap_id, phase_order);

CREATE TABLE IF NOT EXISTS mentor_learning_tasks (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    roadmap_id BIGINT NOT NULL,
    phase_id BIGINT NOT NULL,
    task_order INT NOT NULL,
    week_number INT NOT NULL DEFAULT 1,
    title VARCHAR(255) NOT NULL,
    objective VARCHAR(600),
    task_type VARCHAR(24) NOT NULL DEFAULT 'LESSON',
    status VARCHAR(24) NOT NULL DEFAULT 'NOT_STARTED',
    estimated_hours INT NOT NULL DEFAULT 2,
    quiz_score DOUBLE,
    resources_json TEXT,
    notes TEXT,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_mentor_task_roadmap ON mentor_learning_tasks (roadmap_id, task_order);
CREATE INDEX idx_mentor_task_phase ON mentor_learning_tasks (phase_id, task_order);

CREATE TABLE IF NOT EXISTS mentor_roadmap_versions (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    roadmap_id BIGINT NOT NULL,
    version_number INT NOT NULL,
    change_reason VARCHAR(400) NOT NULL,
    snapshot_json TEXT NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_mentor_version_roadmap ON mentor_roadmap_versions (roadmap_id, version_number);

CREATE TABLE IF NOT EXISTS mentor_recommendations (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    rec_key VARCHAR(120) NOT NULL,
    rec_type VARCHAR(32) NOT NULL,
    topic VARCHAR(160) NOT NULL,
    message VARCHAR(600) NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'SHOWN',
    shown_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    responded_at TIMESTAMP
);

CREATE INDEX idx_mentor_rec_user_key ON mentor_recommendations (user_id, rec_key);
CREATE INDEX idx_mentor_rec_user_shown ON mentor_recommendations (user_id, shown_at);
