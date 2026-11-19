-- Remove the retired course feature while preserving existing Flyway history.
DELETE FROM audit_logs
WHERE target_type IN ('COURSE', 'COURSE_LESSON')
   OR action IN ('COURSE_CREATED', 'COURSE_UPDATED', 'COURSE_DELETED',
                 'COURSE_STATUS_CHANGED', 'COURSE_ENROLLED', 'LESSON_COMPLETED',
                 'COURSE_REVIEWED');

DROP TABLE IF EXISTS lesson_progress;
DROP TABLE IF EXISTS study_activities;
DROP TABLE IF EXISTS course_reviews;
DROP TABLE IF EXISTS course_enrollments;
DROP TABLE IF EXISTS course_lessons;
DROP TABLE IF EXISTS course_modules;
DROP TABLE IF EXISTS course_faqs;
DROP TABLE IF EXISTS course_tools;
DROP TABLE IF EXISTS course_skills;
DROP TABLE IF EXISTS course_learning_objectives;
DROP TABLE IF EXISTS courses;
