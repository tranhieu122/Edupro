-- V53: Expand Vietnamese personal insult & harassment keywords for content moderation
INSERT INTO moderation_keywords (term, normalized_term, category, severity, is_regex, active)
SELECT v.term, v.norm, v.cat, v.sev, FALSE, TRUE
FROM (
    SELECT 'ngu vậy' AS term, 'ngu vay' AS norm, 'INSULT' AS cat, 'HIGH' AS sev
    UNION ALL SELECT 'ngu thế', 'ngu the', 'INSULT', 'HIGH'
    UNION ALL SELECT 'ngu quá', 'ngu qua', 'INSULT', 'HIGH'
    UNION ALL SELECT 'ngu si', 'ngu si', 'INSULT', 'HIGH'
    UNION ALL SELECT 'ngu dốt', 'ngu dot', 'INSULT', 'HIGH'
    UNION ALL SELECT 'ngu xuẩn', 'ngu xuan', 'INSULT', 'HIGH'
    UNION ALL SELECT 'đần độn', 'dan don', 'INSULT', 'HIGH'
    UNION ALL SELECT 'thiểu năng', 'thieu nang', 'INSULT', 'HIGH'
    UNION ALL SELECT 'mất dạy', 'mat day', 'INSULT', 'HIGH'
    UNION ALL SELECT 'vô học', 'vo hoc', 'INSULT', 'HIGH'
    UNION ALL SELECT 'súc vật', 'suc vat', 'HARASSMENT', 'CRITICAL'
    UNION ALL SELECT 'khốn nạn', 'khon nan', 'HARASSMENT', 'HIGH'
    UNION ALL SELECT 'cho chó viết', 'cho cho viet', 'INSULT', 'HIGH'
    UNION ALL SELECT 'rẻ rách', 're rach', 'INSULT', 'HIGH'
    UNION ALL SELECT 'não phẳng', 'nao phang', 'INSULT', 'HIGH'
) v
WHERE NOT EXISTS (
    SELECT 1 FROM moderation_keywords mk
    WHERE mk.normalized_term = v.norm AND mk.category = v.cat
);
