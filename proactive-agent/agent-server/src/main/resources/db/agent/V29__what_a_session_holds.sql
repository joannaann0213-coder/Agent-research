-- How much the line's session holds: the input of its last request to the model, in tokens, as the
-- last turn that ended saw it. Near its limit, the platform condenses what the session holds.
ALTER TABLE thread ADD COLUMN context_tokens integer NOT NULL DEFAULT 0;
-- Whether the session was asked to keep what matters about the user in its notes, since it was made
-- or last condensed: it is asked once, before the platform condenses it.
ALTER TABLE thread ADD COLUMN asked_to_note boolean NOT NULL DEFAULT false;
