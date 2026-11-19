-- New assistant storage. V16-V24 and their historical data are intentionally untouched.
-- Schema riêng cho chatbot tài liệu.
-- Không sửa bảng nghiệp vụ cũ. assistant_indexes đồng thời là durable job:
-- status, attempts, lease và claim_token giúp worker phục hồi sau restart.
CREATE TABLE assistant_sessions (
 id VARCHAR(36) PRIMARY KEY, owner_id BIGINT NOT NULL, document_id BIGINT NOT NULL,
 title VARCHAR(160) NOT NULL, scope_type VARCHAR(32) NOT NULL DEFAULT 'SINGLE_DOCUMENT',
 next_sequence BIGINT NOT NULL DEFAULT 0, busy_message_id VARCHAR(36), busy_until TIMESTAMP(6),
 created_at TIMESTAMP(6) NOT NULL, updated_at TIMESTAMP(6) NOT NULL,
 FOREIGN KEY (owner_id) REFERENCES users(id), FOREIGN KEY (document_id) REFERENCES documents(id)
);
CREATE INDEX idx_assistant_sessions_owner ON assistant_sessions(owner_id, updated_at);
-- Usage survives conversation deletion, so deleting history cannot reset the rate limit.
CREATE TABLE assistant_usage (
 owner_id BIGINT PRIMARY KEY, window_start TIMESTAMP(6) NOT NULL, request_count INT NOT NULL,
 FOREIGN KEY (owner_id) REFERENCES users(id)
);
-- Each index generation is also a durable extraction job (claim token + lease + retries).
CREATE TABLE assistant_indexes (
 id VARCHAR(36) PRIMARY KEY, document_id BIGINT NOT NULL, version_id BIGINT,
 fingerprint VARCHAR(64) NOT NULL, file_path VARCHAR(1000) NOT NULL, file_name VARCHAR(1000) NOT NULL,
 version_number INT NOT NULL, algorithm VARCHAR(40) NOT NULL,
 status VARCHAR(24) NOT NULL, attempts INT NOT NULL DEFAULT 0, claim_token VARCHAR(36),
 lease_until TIMESTAMP(6), next_attempt_at TIMESTAMP(6) NOT NULL, error_code VARCHAR(60),
 chunk_count INT NOT NULL DEFAULT 0, partial_content BOOLEAN NOT NULL DEFAULT FALSE,
 created_at TIMESTAMP(6) NOT NULL, finished_at TIMESTAMP(6),
 FOREIGN KEY (document_id) REFERENCES documents(id)
);
CREATE INDEX idx_assistant_index_document ON assistant_indexes(document_id, created_at);
CREATE INDEX idx_assistant_index_jobs ON assistant_indexes(status, next_attempt_at);
CREATE TABLE assistant_chunks (
 id VARCHAR(36) PRIMARY KEY, index_id VARCHAR(36) NOT NULL, ordinal INT NOT NULL,
 page_number INT, section_label VARCHAR(255) NOT NULL, content MEDIUMTEXT NOT NULL,
 FOREIGN KEY (index_id) REFERENCES assistant_indexes(id) ON DELETE CASCADE,
 UNIQUE(index_id, ordinal)
);
-- Portable inverted keyword index; query candidates are bounded and filtered by index_id.
CREATE TABLE assistant_terms (
 index_id VARCHAR(36) NOT NULL, term VARCHAR(64) NOT NULL, chunk_id VARCHAR(36) NOT NULL,
 PRIMARY KEY(index_id, term, chunk_id),
 FOREIGN KEY (chunk_id) REFERENCES assistant_chunks(id) ON DELETE CASCADE
);
CREATE TABLE assistant_messages (
 id VARCHAR(36) PRIMARY KEY, session_id VARCHAR(36) NOT NULL, client_message_id VARCHAR(64) NOT NULL,
 role VARCHAR(16) NOT NULL, sequence_number BIGINT NOT NULL, status VARCHAR(24) NOT NULL,
 content MEDIUMTEXT NOT NULL, index_id VARCHAR(36), code VARCHAR(60), feedback VARCHAR(16),
 created_at TIMESTAMP(6) NOT NULL,
 FOREIGN KEY (session_id) REFERENCES assistant_sessions(id) ON DELETE CASCADE,
 FOREIGN KEY (index_id) REFERENCES assistant_indexes(id),
 UNIQUE(session_id, client_message_id, role), UNIQUE(session_id, sequence_number)
);
CREATE TABLE assistant_sources (
 message_id VARCHAR(36) NOT NULL, source_number INT NOT NULL, chunk_id VARCHAR(36) NOT NULL,
 PRIMARY KEY(message_id, source_number),
 FOREIGN KEY (message_id) REFERENCES assistant_messages(id) ON DELETE CASCADE,
 FOREIGN KEY (chunk_id) REFERENCES assistant_chunks(id)
);
