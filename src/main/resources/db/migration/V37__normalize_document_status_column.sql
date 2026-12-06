-- Existing databases may retain a native ENUM for documents.status that rejects
-- workflow transitions such as PUBLISHED -> UNDER_REVIEW. Match the V1 schema.
ALTER TABLE documents MODIFY COLUMN status VARCHAR(30) NOT NULL;
