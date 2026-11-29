-- How a conversation stands for its user, as the last update about it said: whether the agent answers,
-- waits for the user, has the user's messages still to take up, or rests; and how far it has taken up
-- the user's messages, which only grows. An update is recorded when either changes, in the transaction
-- that changes it, so that it is recorded once and in its place among the user's updates.
ALTER TABLE thread
    ADD COLUMN conversation_status text NOT NULL DEFAULT 'idle',
    ADD COLUMN seen_through bigint NOT NULL DEFAULT 0,
    ADD COLUMN status_at timestamptz;

-- What a conversation had come to by now: everything the user wrote that does not wait is taken up. A
-- conversation whose turn is under way says so at its next change.
UPDATE thread t
   SET seen_through = coalesce((SELECT max(m.seq) FROM message m
                                 WHERE m.app_id = t.app_id AND m.user_id = t.user_id AND m.conversation_id = t.conversation_id
                                   AND m.role = 'user' AND NOT (m.announced AND m.taken_by IS NULL)), 0),
       status_at = t.updated_at
 WHERE t.kind = 'chat';
