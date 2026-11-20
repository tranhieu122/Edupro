-- Allow GLOBAL_CORPUS / admin inventory chat sessions to persist without requiring a single PUBLISHED document_id.
ALTER TABLE assistant_sessions MODIFY COLUMN document_id BIGINT NULL;
