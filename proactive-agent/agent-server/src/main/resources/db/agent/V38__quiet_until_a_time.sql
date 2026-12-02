-- A user can ask for quiet until a given time, once: "do not disturb me for two hours". It is a
-- moment and needs no time zone, and it is over by itself when the time has come.
ALTER TABLE app_user ADD COLUMN quiet_once_until timestamptz;
ALTER TABLE app_user ADD COLUMN quiet_once_set_by text CHECK (quiet_once_set_by IN ('user', 'app', 'agent'));
ALTER TABLE app_user ADD CONSTRAINT quiet_once_says_who_set_it CHECK ((quiet_once_until IS NULL) = (quiet_once_set_by IS NULL));
