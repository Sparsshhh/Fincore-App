-- Decision 0042. An optional note the sender writes when money moves: why it was spent or added. Up to 140
-- characters, NULL when the user wrote nothing. It is stored with the transaction, so both ledger entries of a
-- payment show it, and it is part of the request hash so a retry with a different note is not mistaken for a replay.
ALTER TABLE transactions ADD COLUMN remarks VARCHAR(140) NULL;
