ALTER TABLE users
    ADD COLUMN created_at DATETIME(6) NULL;

CREATE INDEX idx_users_created_at ON users (created_at);
