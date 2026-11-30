-- What an agent would do unasked while its user's day has cost what it may is put aside here, and
-- its run in the Event Inbox is acknowledged: the Inbox hands a run back only so often, and a run
-- that waited there would hold up whatever else comes in on its line. When the day has moved on, or
-- a limit is raised, what waits is announced to the Inbox anew, and its row stays as released, so
-- that a delivery of the old run that comes late does not hold it a second time.
CREATE TABLE held_work (
    app_id       text        COLLATE "C" NOT NULL,
    user_id      text        COLLATE "C" NOT NULL,
    -- The run that brought it, and its place in the run.
    run_id       text        COLLATE "C" NOT NULL,
    run_seq      integer     NOT NULL,
    merge_key    text        COLLATE "C" NOT NULL,
    lane         text        NOT NULL,
    type         text        NOT NULL,
    payload      jsonb       NOT NULL,
    held_at      timestamptz NOT NULL,
    released_at  timestamptz,
    PRIMARY KEY (run_id, run_seq),
    FOREIGN KEY (app_id, user_id) REFERENCES app_user
);
CREATE INDEX held_work_waiting ON held_work (app_id, user_id, held_at) WHERE released_at IS NULL;
CREATE INDEX held_work_by_time ON held_work (held_at);

-- What the user asked for goes on whatever the day has cost, and that is more than their own turns
-- and the tasks they asked for. A word that the main agent passes to a worker in a turn of the user's
-- is the user's too, whoever began the worker's task; and a follow-up that such a turn set is what
-- the user waits for when it is due.
ALTER TABLE task_note ADD COLUMN asked boolean NOT NULL DEFAULT false;
ALTER TABLE schedule ADD COLUMN asked boolean NOT NULL DEFAULT false;
