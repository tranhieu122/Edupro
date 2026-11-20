-- Deterministic PDF bounding-box coordinates extracted by Apache PDFBox during indexing.
-- Nullable so existing chunks remain readable without data loss; reindex populates coordinates.
ALTER TABLE assistant_chunks ADD COLUMN page_width DOUBLE;
ALTER TABLE assistant_chunks ADD COLUMN page_height DOUBLE;
ALTER TABLE assistant_chunks ADD COLUMN highlight_boxes MEDIUMTEXT;
