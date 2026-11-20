CREATE TABLE assistant_operations (
    id VARCHAR(36) PRIMARY KEY,
    actor_id BIGINT NOT NULL,
    operation_type VARCHAR(40) NOT NULL,
    scope_type VARCHAR(16) NOT NULL,
    target_id BIGINT,
    fingerprint CHAR(64) NOT NULL,
    expected_documents INT NOT NULL,
    status VARCHAR(16) NOT NULL,
    error_code VARCHAR(40),
    result_json MEDIUMTEXT,
    created_at TIMESTAMP(6) NOT NULL,
    expires_at TIMESTAMP(6) NOT NULL
);
CREATE INDEX idx_assistant_operations_actor_time ON assistant_operations(actor_id, created_at, id);
