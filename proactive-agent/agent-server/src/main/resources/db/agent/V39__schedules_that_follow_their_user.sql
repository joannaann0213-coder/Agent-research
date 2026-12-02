-- A schedule that repeats and names no time zone follows its user: its rule is read where the user
-- is, and in UTC while nobody said where that is. When the user moves, its timer is replaced by one
-- that reads the rule there. time_zone says where the schedule's timer reads the rule now; retime,
-- that the timer is still to be replaced.
ALTER TABLE schedule ADD COLUMN follows_user boolean NOT NULL DEFAULT false;
ALTER TABLE schedule ADD COLUMN retime boolean NOT NULL DEFAULT false;
CREATE INDEX schedule_retime ON schedule (created_at) WHERE retime;
