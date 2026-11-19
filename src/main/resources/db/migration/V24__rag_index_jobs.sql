-- Migration chỉ chạy trên MySQL; schema vector được khởi tạo riêng bằng kết nối PostgreSQL.
-- Không tạo khóa ngoại document_id để vẫn giữ công việc dọn vector sau khi tài liệu bị xóa.
CREATE TABLE rag_index_jobs (
    document_id BIGINT NOT NULL PRIMARY KEY,
    expected_published BOOLEAN NOT NULL DEFAULT FALSE,
    target_version_id BIGINT NULL,
    target_file_path VARCHAR(1000), target_file_name VARCHAR(1000), title VARCHAR(1000),
    target_checksum VARCHAR(64), target_fingerprint VARCHAR(24),
    status VARCHAR(24) NOT NULL, attempts INT NOT NULL DEFAULT 0,
    next_attempt_at DATETIME(6), run_generation VARCHAR(36),
    active_generation VARCHAR(36), active_version_id BIGINT,
    active_file_path VARCHAR(1000), active_checksum VARCHAR(64), active_fingerprint VARCHAR(24),
    embedding_model VARCHAR(200), dimensions INT, chunk_count INT NOT NULL DEFAULT 0,
    error_code VARCHAR(80), error_message VARCHAR(500), updated_at DATETIME(6) NOT NULL
);
CREATE INDEX idx_rag_job_schedule ON rag_index_jobs(status,next_attempt_at);
