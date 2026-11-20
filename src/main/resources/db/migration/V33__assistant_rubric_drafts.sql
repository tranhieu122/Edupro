-- Bảng lưu phiếu nhận xét sơ bộ theo Rubric do AI tạo (tách biệt hoàn toàn với approval_history và documents.status).
CREATE TABLE assistant_rubric_drafts (
 id VARCHAR(36) PRIMARY KEY,
 document_id BIGINT NOT NULL,
 version_id BIGINT,
 version_number INT NOT NULL,
 index_id VARCHAR(36) NOT NULL,
 fingerprint VARCHAR(64) NOT NULL,
 rubric_version VARCHAR(40) NOT NULL,
 prompt_version VARCHAR(40) NOT NULL,
 model_name VARCHAR(80) NOT NULL,
 status VARCHAR(24) NOT NULL DEFAULT 'AI_DRAFT',
 requested_by BIGINT NOT NULL,
 total_chunks INT NOT NULL DEFAULT 0,
 sampled_chunk_count INT NOT NULL DEFAULT 0,
 sampled_chars INT NOT NULL DEFAULT 0,
 estimated_input_tokens INT NOT NULL DEFAULT 0,
 actual_input_tokens INT,
 actual_output_tokens INT,
 actual_total_tokens INT,
 estimated_cost_usd DECIMAL(12,6),
 duration_ms BIGINT NOT NULL DEFAULT 0,
 report_json MEDIUMTEXT NOT NULL,
 created_at TIMESTAMP(6) NOT NULL,
 FOREIGN KEY (document_id) REFERENCES documents(id) ON DELETE CASCADE,
 FOREIGN KEY (index_id) REFERENCES assistant_indexes(id) ON DELETE CASCADE,
 FOREIGN KEY (requested_by) REFERENCES users(id)
);

CREATE INDEX idx_rubric_drafts_cache
 ON assistant_rubric_drafts(document_id, index_id, rubric_version, prompt_version, created_at);
CREATE INDEX idx_rubric_drafts_doc_latest
 ON assistant_rubric_drafts(document_id, created_at);
