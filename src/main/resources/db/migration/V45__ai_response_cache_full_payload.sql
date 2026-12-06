-- ============================================================================
-- V45: Full Reusable Response Payload & Schema Version for AI Response Cache
-- Preserves full rich content (code, webResources, image/favicon metadata,
-- documentCards, citations, formatting) across Cache Hit, Restart, and F5.
-- ============================================================================

ALTER TABLE ai_response_cache
    ADD COLUMN schema_version INT NOT NULL DEFAULT 1;

ALTER TABLE ai_response_cache
    ADD COLUMN response_code VARCHAR(64) NOT NULL DEFAULT 'ANSWER';

ALTER TABLE ai_response_cache
    ADD COLUMN response_payload LONGTEXT;
