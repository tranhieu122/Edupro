-- Portable MySQL/H2 vector storage. Cosine ranking is intentionally performed in Java
-- because the project does not require a dedicated vector database at this scale.
ALTER TABLE assistant_indexes ADD COLUMN embedding_status VARCHAR(24) NOT NULL DEFAULT 'PENDING';
ALTER TABLE assistant_indexes ADD COLUMN embedding_model VARCHAR(100);
ALTER TABLE assistant_indexes ADD COLUMN embedding_error_code VARCHAR(60);

CREATE TABLE assistant_chunk_embeddings (
 chunk_id VARCHAR(36) PRIMARY KEY,
 index_id VARCHAR(36) NOT NULL,
 model VARCHAR(100) NOT NULL,
 dimensions INT NOT NULL,
 vector_data BLOB NOT NULL,
 FOREIGN KEY (chunk_id) REFERENCES assistant_chunks(id) ON DELETE CASCADE
);
CREATE INDEX idx_assistant_embeddings_index ON assistant_chunk_embeddings(index_id);
