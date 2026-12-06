-- Add this default insult keyword to existing moderation dictionaries without
-- recreating defaults that an administrator may have intentionally removed.
INSERT INTO moderation_keywords (
    term, normalized_term, category, severity, is_regex, active, created_at, updated_at
)
SELECT 'ngu ngốc', 'ngu ngoc', 'INSULT', 'HIGH', FALSE, TRUE, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
FROM DUAL
WHERE EXISTS (SELECT 1 FROM moderation_keywords)
  AND NOT EXISTS (
      SELECT 1
      FROM moderation_keywords
      WHERE normalized_term = 'ngu ngoc' AND category = 'INSULT'
  );
