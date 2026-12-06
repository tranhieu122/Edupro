-- Reassign existing materials before hiding redundant catalog categories.
INSERT INTO categories (name, description, active)
SELECT 'Công nghệ thông tin', 'Học liệu công nghệ phần mềm, hệ thống thông tin và kiểm thử phần mềm', 1
WHERE NOT EXISTS (SELECT 1 FROM categories WHERE LOWER(TRIM(name)) = 'công nghệ thông tin');

INSERT INTO categories (name, description, active)
SELECT 'Trí tuệ nhân tạo', 'Học liệu về trí tuệ nhân tạo và ứng dụng', 1
WHERE NOT EXISTS (SELECT 1 FROM categories WHERE LOWER(TRIM(name)) = 'trí tuệ nhân tạo');

UPDATE categories SET active = 1
WHERE LOWER(TRIM(name)) IN ('công nghệ thông tin', 'trí tuệ nhân tạo');

UPDATE documents
SET category_id = (SELECT id FROM categories WHERE LOWER(TRIM(name)) = 'công nghệ thông tin' LIMIT 1)
WHERE category_id IN (SELECT id FROM categories WHERE LOWER(TRIM(name)) IN
      ('công nghệ phần mềm', 'hệ thống thông tin', 'kiểm thử phần mềm'));

UPDATE documents
SET category_id = (SELECT id FROM categories WHERE LOWER(TRIM(name)) = 'trí tuệ nhân tạo' LIMIT 1)
WHERE category_id IN (SELECT id FROM categories WHERE LOWER(TRIM(name)) IN
      ('trí tuệ nhân tạo doanh nghiệp', 'trí tuệ nhân tạo cho doanh nghiệp'));

UPDATE categories SET active = 0
WHERE LOWER(TRIM(name)) IN
      ('công nghệ phần mềm', 'hệ thống thông tin', 'kiểm thử phần mềm',
       'trí tuệ nhân tạo doanh nghiệp', 'trí tuệ nhân tạo cho doanh nghiệp');

DELETE FROM categories
WHERE LOWER(TRIM(name)) IN
      ('công nghệ phần mềm', 'hệ thống thông tin', 'kiểm thử phần mềm',
       'trí tuệ nhân tạo doanh nghiệp', 'trí tuệ nhân tạo cho doanh nghiệp')
  AND NOT EXISTS (SELECT 1 FROM documents WHERE documents.category_id = categories.id);
