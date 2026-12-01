-- A turn that an agent takes unasked says so, and they are counted for each user by the hour: agents
-- that keep each other busy, or an application that sends events without end, are slowed down
-- however little a turn costs.
ALTER TABLE turn ADD COLUMN unasked boolean NOT NULL DEFAULT false;
CREATE INDEX turn_unasked ON turn (app_id, user_id, created_at) WHERE unasked;
-- When the application was last told that a user's agents were slowed down.
ALTER TABLE app_user ADD COLUMN activity_told_at timestamptz;
