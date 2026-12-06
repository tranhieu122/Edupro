-- H2 fixture for the message columns added by V41. The production migration uses MySQL syntax.
ALTER TABLE assistant_messages ADD COLUMN parent_message_id VARCHAR(36) NULL;
ALTER TABLE assistant_messages ADD COLUMN version_number INT NOT NULL DEFAULT 1;
ALTER TABLE assistant_messages ADD COLUMN is_active_version BOOLEAN NOT NULL DEFAULT TRUE;
