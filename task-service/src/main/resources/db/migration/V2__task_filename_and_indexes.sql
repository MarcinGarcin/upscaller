ALTER TABLE tasks ADD COLUMN original_filename VARCHAR(255);

-- list/paginate by user, reaper scans by status + updated_at
CREATE INDEX IF NOT EXISTS idx_tasks_user_created ON tasks (user_id, created_at);
CREATE INDEX IF NOT EXISTS idx_tasks_status_updated ON tasks (status, updated_at);
