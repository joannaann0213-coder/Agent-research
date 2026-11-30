-- What an application's users may cost in a day before their agents stop working on their own
-- initiative: all of them together, and each one unless the user has a limit of their own. In US
-- cents at list rates. The day is the current hour and the 23 before it.
ALTER TABLE app ADD COLUMN daily_limit_cents bigint;
ALTER TABLE app ADD COLUMN user_daily_limit_cents bigint;
ALTER TABLE app_user ADD COLUMN daily_limit_cents bigint;
-- When the application was last told that a limit is near, or reached: once a day each.
ALTER TABLE app ADD COLUMN near_told_at timestamptz;
ALTER TABLE app ADD COLUMN reached_told_at timestamptz;
ALTER TABLE app_user ADD COLUMN near_told_at timestamptz;
ALTER TABLE app_user ADD COLUMN reached_told_at timestamptz;

-- What turns cost, by the hour: for each user, and for the application in all, so that what a day
-- cost is a sum of 24 rows.
CREATE TABLE user_spend (
    app_id   text        COLLATE "C" NOT NULL,
    user_id  text        COLLATE "C" NOT NULL,
    hour     timestamptz NOT NULL,
    cents    bigint      NOT NULL,
    PRIMARY KEY (app_id, user_id, hour),
    FOREIGN KEY (app_id, user_id) REFERENCES app_user
);
CREATE TABLE app_spend (
    app_id   text        COLLATE "C" NOT NULL REFERENCES app,
    hour     timestamptz NOT NULL,
    cents    bigint      NOT NULL,
    PRIMARY KEY (app_id, hour)
);
CREATE INDEX user_spend_by_hour ON user_spend (hour);
CREATE INDEX app_spend_by_hour ON app_spend (hour);
