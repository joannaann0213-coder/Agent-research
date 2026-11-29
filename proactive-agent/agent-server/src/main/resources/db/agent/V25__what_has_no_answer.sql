-- A turn that took messages of the user and failed leaves them without an answer. They are given back,
-- and are answered with the user's next message, or when the application or the user asks for that.
-- How many turns failed on a message is counted, so that a message that every turn fails on is given up
-- after a few of them instead of holding up its conversation for good.
ALTER TABLE message ADD COLUMN failures integer NOT NULL DEFAULT 0;
CREATE INDEX message_unanswered ON message (app_id, user_id, conversation_id, seq) WHERE taken_by IS NULL AND failures > 0;
