ALTER TABLE document_view_history
    ADD COLUMN view_count BIGINT NOT NULL DEFAULT 1;
