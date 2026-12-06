-- Production performance composite indexes (MySQL 8 & H2 compatible)
-- Accelerates public catalog sorting/filtering, owner dashboards, and review aggregation.

CREATE INDEX idx_documents_status_views_pub
    ON documents (status, view_count, download_count, published_at);

CREATE INDEX idx_documents_status_cat_pub
    ON documents (status, category_id, published_at);

CREATE INDEX idx_documents_owner_status_created
    ON documents (created_by, status, created_at);

CREATE INDEX idx_doc_reviews_doc_hidden_rating
    ON document_reviews (document_id, hidden, rating);
