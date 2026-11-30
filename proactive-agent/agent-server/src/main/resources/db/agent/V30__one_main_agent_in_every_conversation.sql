-- The last message of the agent's other conversations with the user that the line's session knows
-- of: it was told of them, at the turn after they were said. A new session knows none of them.
ALTER TABLE thread ADD COLUMN others_seen_seq bigint NOT NULL DEFAULT 0;
