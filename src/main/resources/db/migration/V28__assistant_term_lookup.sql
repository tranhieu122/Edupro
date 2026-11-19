-- Global RAG starts from matching lexical terms instead of only the newest indexes.
-- The original primary key starts with index_id and cannot efficiently serve term-first lookup.
CREATE INDEX idx_assistant_terms_lookup ON assistant_terms(term, index_id, chunk_id);
