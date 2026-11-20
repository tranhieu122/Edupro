-- Nullable location metadata keeps existing indexes readable; a reindex populates exact anchors.
ALTER TABLE assistant_chunks ADD COLUMN start_offset BIGINT;
ALTER TABLE assistant_chunks ADD COLUMN end_offset BIGINT;
ALTER TABLE assistant_chunks ADD COLUMN paragraph_number INT;
ALTER TABLE assistant_chunks ADD COLUMN table_index INT;
ALTER TABLE assistant_chunks ADD COLUMN start_line INT;
ALTER TABLE assistant_chunks ADD COLUMN end_line INT;
ALTER TABLE assistant_chunks ADD COLUMN location_type VARCHAR(16) NOT NULL DEFAULT 'UNKNOWN';
ALTER TABLE assistant_chunks ADD COLUMN text_hash VARCHAR(64);

CREATE TABLE private_chat_files (
 id VARCHAR(64) PRIMARY KEY,
 owner_id BIGINT NOT NULL,
 storage_path VARCHAR(255) NOT NULL UNIQUE,
 original_file_name VARCHAR(255) NOT NULL,
 mime_type VARCHAR(150) NOT NULL,
 size_bytes BIGINT NOT NULL,
 content_hash VARCHAR(64) NOT NULL,
 extracted_text MEDIUMTEXT NOT NULL,
 expires_at TIMESTAMP(6) NOT NULL,
 created_at TIMESTAMP(6) NOT NULL,
 deleted_at TIMESTAMP(6),
 FOREIGN KEY (owner_id) REFERENCES users(id) ON DELETE CASCADE
);
CREATE INDEX idx_private_chat_files_owner_expiry ON private_chat_files(owner_id, expires_at);
