-- A user whose data the application asked to delete. The row stays until everything about the user
-- is deleted, here and on the agent platform, so that nothing is written for them meanwhile; then
-- it goes too, and the id is free for a new user.
ALTER TABLE app_user ADD COLUMN deletion_requested_at timestamptz;
CREATE INDEX app_user_to_delete ON app_user (deletion_requested_at) WHERE deletion_requested_at IS NOT NULL;
