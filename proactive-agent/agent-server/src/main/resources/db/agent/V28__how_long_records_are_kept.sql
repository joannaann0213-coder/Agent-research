-- How long an application's records of its users are kept, in days: what was said, the turns, the
-- updates, the events, the actions that were decided, the tasks that were closed, the schedules
-- that ended, and the sessions on the agent platform that hold what was said. NULL keeps
-- everything. What an agent remembers about a user is not among them: the user sees it and decides.
ALTER TABLE app ADD COLUMN retention_days integer CHECK (retention_days IS NULL OR retention_days BETWEEN 1 AND 3650);
