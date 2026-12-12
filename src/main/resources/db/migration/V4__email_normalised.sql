-- Emails are stored lowercase and plain ASCII. The application already lowercases and rejects non-ASCII
-- addresses; this makes the database refuse anything else, so a future code path that forgets (an import,
-- an admin tool, the transfer lookup in Milestone 3) cannot create look-alike or duplicate accounts.
-- Since V3 the column uses a binary collation, so the unique index no longer folds case or accents by itself.
-- LENGTH counts bytes and CHAR_LENGTH counts characters: they are equal only when every character is ASCII.
ALTER TABLE users
    ADD CONSTRAINT ck_users_email_normalized CHECK (
        email = LOWER(email) AND CHAR_LENGTH(email) = LENGTH(email));
