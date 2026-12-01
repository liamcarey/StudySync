CREATE TABLE IF NOT EXISTS chat_messages (
 id BIGSERIAL PRIMARY KEY,
 group_id INTEGER NOT NULL REFERENCES study_groups(id) ON DELETE CASCADE,
 user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
 kind TEXT NOT NULL CHECK (kind IN ('TEXT','AUDIO','VIDEO')),
 body TEXT NOT NULL,
 created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS chat_messages_group_id_idx ON chat_messages(group_id,id DESC);
