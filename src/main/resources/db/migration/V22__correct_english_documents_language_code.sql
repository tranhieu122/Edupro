-- ==============================================================================
-- Migration V22: Cập nhật chính xác mã ngôn ngữ sang tiếng Anh ('en') cho các
-- tài liệu có nội dung tệp PDF là tiếng Anh thay vì để mặc định là 'vi'.
-- Giữ nguyên các tài liệu thực sự có nội dung bằng tiếng Việt.
-- ==============================================================================

UPDATE documents
SET language_code = 'en'
WHERE language_code = 'vi'
  AND id NOT IN (1, 4, 5, 6, 60, 87, 88, 89, 90)
  AND file_name NOT LIKE '%Vietnamese%'
  AND file_name NOT LIKE '%PTIT%'
  AND file_name NOT LIKE '%Chương 5%'
  AND file_name NOT LIKE '%SachCSDL%'
  AND file_name NOT LIKE '%giao-trinh%'
  AND file_name NOT LIKE '%100_cau_hoi%';
