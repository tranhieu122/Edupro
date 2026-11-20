-- H2 uses one ALTER statement per column. Production uses Flyway V35.
ALTER TABLE assistant_rubric_drafts ADD COLUMN index_scope VARCHAR(24) NOT NULL DEFAULT 'PUBLIC';
ALTER TABLE assistant_rubric_drafts ADD COLUMN force_refresh BOOLEAN NOT NULL DEFAULT FALSE;
CREATE INDEX idx_rubric_drafts_rerun_limit
 ON assistant_rubric_drafts(document_id, requested_by, force_refresh, created_at);
