-- Hỗ trợ phân biệt phạm vi chỉ mục (PUBLIC / REVIEW_PRIVATE) và giới hạn lượt phân tích lại cho Trợ lý AI kiểm duyệt.
ALTER TABLE assistant_rubric_drafts
 ADD COLUMN index_scope VARCHAR(24) NOT NULL DEFAULT 'PUBLIC',
 ADD COLUMN force_refresh BOOLEAN NOT NULL DEFAULT FALSE;

CREATE INDEX idx_rubric_drafts_rerun_limit
 ON assistant_rubric_drafts(document_id, requested_by, force_refresh, created_at);
