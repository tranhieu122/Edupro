-- ============================================================================
-- V50: Consolidate Academic Organization to Exactly 4 Active Majors
-- Active Majors:
--   1. Công nghệ phần mềm  (Faculty: Khoa Công nghệ Thông tin)
--   2. Trí tuệ nhân tạo    (Faculty: Khoa Công nghệ Thông tin)
--   3. Khoa học máy tính   (Faculty: Khoa Công nghệ Thông tin)
--   4. Ngôn ngữ Anh        (Faculty: Khoa Ngoại ngữ)
--
-- Safely migrates matching documents into the 4 majors, queues out-of-scope
-- documents into document_major_review_queue without deleting PDFs/users/stats,
-- and removes or deactivates all obsolete faculties and departments.
-- Compatible with MySQL 8+ and H2.
-- ============================================================================

CREATE TABLE IF NOT EXISTS document_major_review_queue (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    document_id BIGINT NOT NULL,
    previous_department_name VARCHAR(255),
    previous_faculty_name VARCHAR(255),
    reason VARCHAR(500) NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'PENDING_REVIEW',
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_doc_major_review_doc (document_id, status)
);

-- 1. Ensure the 2 internal parent faculties exist and are active
INSERT INTO faculties (name, description, active)
SELECT 'Khoa Công nghệ Thông tin', 'Đơn vị quản lý các chuyên ngành Công nghệ phần mềm, Trí tuệ nhân tạo và Khoa học máy tính', TRUE
WHERE NOT EXISTS (SELECT 1 FROM faculties WHERE LOWER(TRIM(name)) = 'khoa công nghệ thông tin');

INSERT INTO faculties (name, description, active)
SELECT 'Khoa Ngoại ngữ', 'Đơn vị quản lý chuyên ngành Ngôn ngữ Anh', TRUE
WHERE NOT EXISTS (SELECT 1 FROM faculties WHERE LOWER(TRIM(name)) = 'khoa ngoại ngữ');

UPDATE faculties
SET active = TRUE
WHERE LOWER(TRIM(name)) IN ('khoa công nghệ thông tin', 'khoa ngoại ngữ');

-- 2. Rename legacy canonical departments if present so existing IDs stay intact where possible
UPDATE departments
SET name = 'Công nghệ phần mềm', active = TRUE
WHERE LOWER(TRIM(name)) = 'kỹ thuật phần mềm'
  AND NOT EXISTS (SELECT 1 FROM (SELECT name FROM departments) d2 WHERE LOWER(TRIM(d2.name)) = 'công nghệ phần mềm');

UPDATE departments
SET name = 'Khoa học máy tính', active = TRUE
WHERE LOWER(TRIM(name)) = 'khoa học máy tính';

UPDATE departments
SET name = 'Ngôn ngữ Anh', active = TRUE
WHERE LOWER(TRIM(name)) = 'tiếng anh'
  AND NOT EXISTS (SELECT 1 FROM (SELECT name FROM departments) d2 WHERE LOWER(TRIM(d2.name)) = 'ngôn ngữ anh');

-- 3. Ensure all 4 active majors exist under their respective faculties
INSERT INTO departments (name, description, faculty_id, active)
SELECT 'Công nghệ phần mềm', 'Chuyên ngành Công nghệ phần mềm',
       (SELECT id FROM faculties WHERE LOWER(TRIM(name)) = 'khoa công nghệ thông tin' LIMIT 1), TRUE
WHERE NOT EXISTS (SELECT 1 FROM departments WHERE LOWER(TRIM(name)) = 'công nghệ phần mềm');

INSERT INTO departments (name, description, faculty_id, active)
SELECT 'Trí tuệ nhân tạo', 'Chuyên ngành Trí tuệ nhân tạo',
       (SELECT id FROM faculties WHERE LOWER(TRIM(name)) = 'khoa công nghệ thông tin' LIMIT 1), TRUE
WHERE NOT EXISTS (SELECT 1 FROM departments WHERE LOWER(TRIM(name)) = 'trí tuệ nhân tạo');

INSERT INTO departments (name, description, faculty_id, active)
SELECT 'Khoa học máy tính', 'Chuyên ngành Khoa học máy tính',
       (SELECT id FROM faculties WHERE LOWER(TRIM(name)) = 'khoa công nghệ thông tin' LIMIT 1), TRUE
WHERE NOT EXISTS (SELECT 1 FROM departments WHERE LOWER(TRIM(name)) = 'khoa học máy tính');

INSERT INTO departments (name, description, faculty_id, active)
SELECT 'Ngôn ngữ Anh', 'Chuyên ngành Ngôn ngữ Anh',
       (SELECT id FROM faculties WHERE LOWER(TRIM(name)) = 'khoa ngoại ngữ' LIMIT 1), TRUE
WHERE NOT EXISTS (SELECT 1 FROM departments WHERE LOWER(TRIM(name)) = 'ngôn ngữ anh');

-- Ensure correct parent faculty & active flag on the 4 canonical majors
UPDATE departments
SET faculty_id = (SELECT id FROM faculties WHERE LOWER(TRIM(name)) = 'khoa công nghệ thông tin' LIMIT 1),
    active = TRUE
WHERE LOWER(TRIM(name)) IN ('công nghệ phần mềm', 'trí tuệ nhân tạo', 'khoa học máy tính');

UPDATE departments
SET faculty_id = (SELECT id FROM faculties WHERE LOWER(TRIM(name)) = 'khoa ngoại ngữ' LIMIT 1),
    active = TRUE
WHERE LOWER(TRIM(name)) = 'ngôn ngữ anh';

-- 4. Re-map documents from legacy compatible IT/Language departments to the 4 canonical majors
UPDATE documents
SET department_id = (SELECT id FROM departments WHERE LOWER(TRIM(name)) = 'công nghệ phần mềm' LIMIT 1)
WHERE department_id IN (
    SELECT id FROM departments WHERE LOWER(TRIM(name)) IN ('kỹ thuật phần mềm', 'hệ thống thông tin')
);

UPDATE documents
SET department_id = (SELECT id FROM departments WHERE LOWER(TRIM(name)) = 'khoa học máy tính' LIMIT 1)
WHERE department_id IN (
    SELECT id FROM departments WHERE LOWER(TRIM(name)) IN ('mạng máy tính và truyền thông', 'toán học')
);

UPDATE documents
SET department_id = (SELECT id FROM departments WHERE LOWER(TRIM(name)) = 'ngôn ngữ anh' LIMIT 1)
WHERE department_id IN (
    SELECT id FROM departments WHERE LOWER(TRIM(name)) IN ('tiếng anh', 'ngôn ngữ học ứng dụng')
);

-- 5. Queue remaining documents linked to obsolete departments (e.g., Chemistry, Physics, Economics, Mechanics)
--    for manual review instead of randomly reassigning or deleting them.
INSERT INTO document_major_review_queue (document_id, previous_department_name, previous_faculty_name, reason, status)
SELECT d.id, dep.name, fac.name,
       'Chuyên ngành/bộ môn cũ không thuộc 4 chuyên ngành hoạt động; cần rà soát phân loại lại.',
       'PENDING_REVIEW'
FROM documents d
JOIN departments dep ON d.department_id = dep.id
LEFT JOIN faculties fac ON dep.faculty_id = fac.id
WHERE LOWER(TRIM(dep.name)) NOT IN ('công nghệ phần mềm', 'trí tuệ nhân tạo', 'khoa học máy tính', 'ngôn ngữ anh')
  AND NOT EXISTS (
      SELECT 1 FROM document_major_review_queue q
      WHERE q.document_id = d.id AND q.status = 'PENDING_REVIEW'
  );

-- Detach obsolete department references safely so obsolete departments can be removed cleanly
UPDATE documents
SET department_id = NULL
WHERE department_id IN (
    SELECT id FROM departments
    WHERE LOWER(TRIM(name)) NOT IN ('công nghệ phần mềm', 'trí tuệ nhân tạo', 'khoa học máy tính', 'ngôn ngữ anh')
);

-- 6. Deactivate and delete obsolete departments that have no remaining document references
UPDATE departments
SET active = FALSE
WHERE LOWER(TRIM(name)) NOT IN ('công nghệ phần mềm', 'trí tuệ nhân tạo', 'khoa học máy tính', 'ngôn ngữ anh');

DELETE FROM departments
WHERE active = FALSE
  AND id NOT IN (SELECT DISTINCT department_id FROM documents WHERE department_id IS NOT NULL);

-- 7. Deactivate and delete obsolete faculties that have no remaining department references
UPDATE faculties
SET active = FALSE
WHERE LOWER(TRIM(name)) NOT IN ('khoa công nghệ thông tin', 'khoa ngoại ngữ');

DELETE FROM faculties
WHERE active = FALSE
  AND id NOT IN (SELECT DISTINCT faculty_id FROM departments WHERE faculty_id IS NOT NULL);

-- 8. Invalidate stale AI metadata cache entries referencing old faculties/departments
DELETE FROM ai_metadata_autofill_cache;
