-- Optimize Admin Dashboard "Tài liệu có lượt tải cao nhất" query:
-- EXPLAIN showed full table scan (type=ALL) + Using filesort on documents when filtering
-- status = 'PUBLISHED' and ordering by download_count DESC, view_count DESC, published_at DESC, id DESC.
CREATE INDEX idx_documents_status_downloads
    ON documents (status, download_count, view_count, published_at, id);
