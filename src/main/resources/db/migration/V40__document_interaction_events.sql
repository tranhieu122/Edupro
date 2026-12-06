-- Event-level history for time-bounded document view and download rankings.
-- Existing cumulative counters on `documents` are intentionally NOT backfilled into fake historical events.

CREATE TABLE document_view_events (
    id BIGINT NOT NULL AUTO_INCREMENT,
    document_id BIGINT NOT NULL,
    user_id BIGINT NULL,
    actor_fingerprint VARCHAR(64) NOT NULL,
    occurred_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_view_events_document FOREIGN KEY (document_id) REFERENCES documents (id) ON DELETE CASCADE,
    CONSTRAINT fk_view_events_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE INDEX idx_view_events_time_doc ON document_view_events (occurred_at, document_id);
CREATE INDEX idx_view_events_doc_time ON document_view_events (document_id, occurred_at);
CREATE INDEX idx_view_events_dedup ON document_view_events (document_id, actor_fingerprint, occurred_at);

CREATE TABLE document_download_events (
    id BIGINT NOT NULL AUTO_INCREMENT,
    document_id BIGINT NOT NULL,
    user_id BIGINT NULL,
    actor_fingerprint VARCHAR(64) NOT NULL,
    occurred_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_download_events_document FOREIGN KEY (document_id) REFERENCES documents (id) ON DELETE CASCADE,
    CONSTRAINT fk_download_events_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE INDEX idx_download_events_time_doc ON document_download_events (occurred_at, document_id);
CREATE INDEX idx_download_events_doc_time ON document_download_events (document_id, occurred_at);
CREATE INDEX idx_download_events_dedup ON document_download_events (document_id, actor_fingerprint, occurred_at);

-- Covering indexes for time-bounded and all-time visible review ranking aggregations.
CREATE INDEX idx_document_reviews_period_doc ON document_reviews (hidden, created_at, document_id, rating);
CREATE INDEX idx_document_reviews_all_doc ON document_reviews (hidden, document_id, rating);
