-- V41: EduRepo Chatbot Essential Features 1.0
-- Pinning sessions, message versioning for regenerate, and owner-scoped saved favorite answers.

ALTER TABLE assistant_sessions
    ADD COLUMN is_pinned BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN pinned_at TIMESTAMP(6) NULL;

CREATE INDEX idx_assistant_sessions_owner_pin_updated
    ON assistant_sessions (owner_id, is_pinned, updated_at);

ALTER TABLE assistant_messages
    ADD COLUMN parent_message_id VARCHAR(36) NULL,
    ADD COLUMN version_number INT NOT NULL DEFAULT 1,
    ADD COLUMN is_active_version BOOLEAN NOT NULL DEFAULT TRUE;

CREATE INDEX idx_assistant_messages_parent
    ON assistant_messages (session_id, parent_message_id, version_number);

CREATE TABLE assistant_saved_answers (
    id VARCHAR(36) PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    session_id VARCHAR(36) NULL,
    message_id VARCHAR(36) NULL,
    document_id BIGINT NULL,
    title VARCHAR(200) NOT NULL,
    question TEXT NOT NULL,
    answer MEDIUMTEXT NOT NULL,
    sources_json MEDIUMTEXT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    CONSTRAINT fk_saved_answers_owner FOREIGN KEY (owner_id) REFERENCES users(id) ON DELETE CASCADE,
    CONSTRAINT uq_saved_answers_owner_msg UNIQUE (owner_id, message_id)
);

CREATE INDEX idx_saved_answers_owner_created
    ON assistant_saved_answers (owner_id, created_at);
