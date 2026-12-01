-- Where the user is, and the hours in which they do not want to hear from their agents unasked.
-- Quiet hours are times of the user's day, so they need the user's time zone; nobody has them unless
-- the application, the user or, at the user's word, their main agent set them.
ALTER TABLE app_user ADD COLUMN time_zone text;
ALTER TABLE app_user ADD COLUMN quiet_from time;
ALTER TABLE app_user ADD COLUMN quiet_until time;
ALTER TABLE app_user ADD COLUMN quiet_set_by text CHECK (quiet_set_by IN ('user', 'app', 'agent'));
ALTER TABLE app_user ADD CONSTRAINT quiet_hours_are_whole CHECK ((quiet_from IS NULL) = (quiet_until IS NULL));
ALTER TABLE app_user ADD CONSTRAINT quiet_hours_need_a_zone CHECK (quiet_from IS NULL OR time_zone IS NOT NULL);
ALTER TABLE app_user ADD CONSTRAINT quiet_hours_say_who_set_them CHECK ((quiet_from IS NULL) = (quiet_set_by IS NULL));

-- Work that was put aside says what holds it back now, which may be something else than what first
-- did. Whether it waited through the user's quiet hours at any time stays with it: the turn that
-- takes it up then tells the user of all of it in one message.
ALTER TABLE held_work ADD COLUMN through_quiet boolean NOT NULL DEFAULT false;
