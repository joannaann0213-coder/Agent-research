-- What a turn cost, as the platform prices it at public list rates: the model's tokens, web searches
-- and the time the session ran, in US cents. It is read from the session after the turn, as what the
-- session has cost more than when it was last looked at. The line keeps that figure, with the session
-- it was read from, so that whatever a session costs is counted once.
ALTER TABLE turn ADD COLUMN cost_cents bigint NOT NULL DEFAULT 0;
ALTER TABLE thread ADD COLUMN cost_seen_session text COLLATE "C";
ALTER TABLE thread ADD COLUMN cost_seen_cents bigint NOT NULL DEFAULT 0;
