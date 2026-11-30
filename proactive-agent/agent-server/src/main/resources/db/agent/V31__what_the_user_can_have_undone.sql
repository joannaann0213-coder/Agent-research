-- What an agent did on its own initiative and can be undone, it reports with a notification that
-- the user can have undone: the notification offers it ('available') until they ask for it
-- ('requested'). Their request shows in the conversation as a message of its own, of kind 'undo',
-- which names the notification it is about.
ALTER TABLE message ADD COLUMN undo text CHECK (undo IN ('available', 'requested'));
ALTER TABLE message ADD COLUMN undoes text COLLATE "C";
ALTER TABLE message DROP CONSTRAINT message_kind_check;
ALTER TABLE message ADD CONSTRAINT message_kind_check
    CHECK (kind IN ('message', 'reply', 'notification', 'question', 'proposal', 'undo'));
