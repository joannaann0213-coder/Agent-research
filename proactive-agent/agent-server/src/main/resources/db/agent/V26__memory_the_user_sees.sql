-- What changed in what an agent remembers about a user, as far as the service knows: what the
-- user or the application changed through the API, and what the agent wrote or removed itself in
-- a session that may write it. Every session that has the memory is told, at its next turn, of
-- what changed outside it; and the user's clients are sent each change as it happens.
CREATE TABLE memory_change (
    change_id       bigserial   PRIMARY KEY,
    app_id          text        COLLATE "C" NOT NULL,
    user_id         text        COLLATE "C" NOT NULL,
    agent_key       text        COLLATE "C" NOT NULL,
    cma_memory_id   text        NOT NULL,
    -- Where the note is, or was. For a note that is forgotten it is kept only until every session
    -- that has the memory was told, and then cleared.
    path            text,
    change          text        NOT NULL CHECK (change IN ('added', 'changed', 'forgotten')),
    changed_by      text        NOT NULL CHECK (changed_by IN ('user', 'app', 'agent')),
    -- For a change of the agent's own: the session it made it in, and the version the platform keeps of it.
    cma_session_id  text,
    cma_version_id  text        UNIQUE,
    changed_at      timestamptz NOT NULL,
    FOREIGN KEY (app_id, user_id) REFERENCES app_user
);
CREATE INDEX memory_change_of_agent ON memory_change (app_id, user_id, agent_key, change_id);

-- The last change of the memory that the line's session knows of: it was told, or it was made after.
ALTER TABLE thread ADD COLUMN memory_known bigint NOT NULL DEFAULT 0;
-- Up to when the platform was asked what the agent of the line's session changed in the memory itself.
ALTER TABLE thread ADD COLUMN memory_read_at timestamptz;
