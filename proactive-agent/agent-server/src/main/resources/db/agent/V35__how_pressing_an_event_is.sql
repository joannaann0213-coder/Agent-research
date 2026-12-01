-- An application says how pressing an event is. An urgent one is handled whatever holds the agents'
-- own work back, and what the user is told of it does not count against what they may be sent
-- unasked; a low one waits for the user's next batch.
ALTER TABLE app_event ADD COLUMN priority text NOT NULL DEFAULT 'normal' CHECK (priority IN ('urgent', 'normal', 'low'));
-- An urgent event that a worker of a main agent handles is urgent for the worker, and so is what
-- the worker reports of it.
ALTER TABLE task_note ADD COLUMN urgent boolean NOT NULL DEFAULT false;

-- Work is put aside for more than one reason, and each says when to look again: a limit on what the
-- user costs at the next hour, and whatever comes later at its own time. The service looks at the
-- users whose time has come, not at everybody who waits.
ALTER TABLE held_work ADD COLUMN reason text NOT NULL DEFAULT 'daily_limit';
ALTER TABLE held_work ADD COLUMN not_before timestamptz;
UPDATE held_work SET not_before = held_at;
ALTER TABLE held_work ALTER COLUMN not_before SET NOT NULL;
CREATE INDEX held_work_due ON held_work (not_before) WHERE released_at IS NULL;
