-- What a user may be sent in a day has a limit, so that an agent cannot wear them out. That limit is for
-- what the agent sends unasked. What came of work that the user asked for, or confirmed, is what they
-- are waiting for: it is told whatever else they were sent, and does not count towards the limit. A
-- notification says which of the two it is.
ALTER TABLE message ADD COLUMN asked boolean NOT NULL DEFAULT false;
